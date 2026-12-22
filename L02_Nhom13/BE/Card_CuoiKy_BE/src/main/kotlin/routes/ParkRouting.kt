package com.example.routes

import com.example.db.*
import com.example.model.*
import com.example.security.*

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.*
import org.jetbrains.exposed.sql.SqlExpressionBuilder.eq
import org.jetbrains.exposed.sql.transactions.transaction
import java.time.LocalDateTime
import java.util.Base64

@Serializable
data class CardStatusResponse(
    val id: Int,
    val fullName: String? = null,
    val status: String,
    val lockReason: String? = null,
    val mustChangePin: Boolean,
    val balance: Long,
    val expiredDate: String? = null,
    val isInside: Boolean
)

@Serializable
data class PinChangedRequest(
    val newPin: String,
    val message: String,
    val signature: String
)

@Serializable
data class GateActionRequest(
    val cardId: Int,
    val feeCharged: Long = 0L,
    val isMonthlyPass: Boolean = false,
    val message: String? = null,
    val signature: String? = null
)

@Serializable
data class GateActionResponse(
    val success: Boolean,
    val message: String,
    val balance: Long = 0L
)

@Serializable
data class BuyMonthlyPassRequest(
    val cardId: Int,
    val amount: Long,
    val expiredDate: String,
    val months: Int = 1,
    val message: String,
    val signature: String
)

@Serializable
data class GameUpsertRequest(
    val name: String,
    val pricePerTurn: Long,
    val status: String = "ACTIVE"
)

@Serializable
data class PlayGameRequest(
    val cardId: Int,
    val amount: Long,
    val newBalance: Long,
    val message: String,
    val signature: String
)

@Serializable
data class PlayGameResponse(
    val success: Boolean,
    val message: String,
    val balance: Long = 0L
)

private fun ApplicationCall.hasAdminRole(): Boolean = hasAdminJwt()

private fun ResultRow.toGameDTO() = GameDTO(
    id = this[GamesTable.id].value,
    name = this[GamesTable.name],
    pricePerTurn = this[GamesTable.pricePerTurn],
    status = this[GamesTable.status]
)

/** Helper validate game request. */

private fun validateGameRequest(req: GameUpsertRequest): String? = when {
    req.name.isBlank() -> "Tên trò chơi không được để trống"
    req.pricePerTurn <= 0L -> "Giá vé phải là số nguyên > 0"
    req.status !in listOf("ACTIVE", "CLOSED") -> "Trạng thái không hợp lệ"
    else -> null
}

fun Route.parkRoutes() {
    // 1. Public Games list
    get("/games") {
        val status = call.request.queryParameters["status"]
        val games = transaction {
            val q = if (!status.isNullOrBlank() && status != "ALL") {
                GamesTable.select { GamesTable.status eq status }
            } else {
                GamesTable.selectAll()
            }
            q.orderBy(GamesTable.id, SortOrder.ASC).map { it.toGameDTO() }
        }
        call.respond(games)
    }

    // 2. Admin Game CRUD
    authenticate("auth-jwt") {
        post("/games") {
            if (!call.hasAdminRole()) return@post call.respond(HttpStatusCode.Forbidden, "Forbidden")
            val req = call.receive<GameUpsertRequest>()
            validateGameRequest(req)?.let { return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to it)) }
            val newId = transaction {
                GamesTable.insertAndGetId {
                    it[name] = req.name
                    it[pricePerTurn] = req.pricePerTurn
                    it[status] = req.status
                }.value
            }
            call.respond(HttpStatusCode.Created, mapOf("id" to newId))
        }

        put("/games/{id}") {
            if (!call.hasAdminRole()) return@put call.respond(HttpStatusCode.Forbidden, "Forbidden")
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid game ID"))
            val req = call.receive<GameUpsertRequest>()
            validateGameRequest(req)?.let { return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to it)) }
            val updated = transaction {
                GamesTable.update({ GamesTable.id eq id }) {
                    it[name] = req.name
                    it[pricePerTurn] = req.pricePerTurn
                    it[status] = req.status
                } > 0
            }
            if (updated) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Game not found"))
        }

        delete("/games/{id}") {
            if (!call.hasAdminRole()) return@delete call.respond(HttpStatusCode.Forbidden, "Forbidden")
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@delete call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid game ID"))
            val deleted = transaction {
                GamesTable.deleteWhere { GamesTable.id eq id } > 0
            }
            if (deleted) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Game not found"))
        }
    }

    // 3. User / Public Card & Park Operations
    get("/cards/{id}/status") {
        val id = call.parameters["id"]?.toIntOrNull()
            ?: return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
        val card = CardDAO.findById(id)
            ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))

        call.respond(
            CardStatusResponse(
                id = card.id,
                fullName = card.fullName,
                status = card.status,
                lockReason = card.lockReason,
                mustChangePin = card.mustChangePin,
                balance = card.balance,
                expiredDate = card.expiredDate,
                isInside = card.isInside
            )
        )
    }

    post("/cards/{id}/pin-locked") {
        val id = call.parameters["id"]?.toIntOrNull()
            ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
        val card = CardDAO.findById(id)
            ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        if (card.status == "ACTIVE") {
            CardDAO.updateStatus(id, "LOCKED", "Nhập sai PIN quá 3 lần")
        }
        call.respond(mapOf("success" to true))
    }

    post("/cards/{id}/pin-changed") {
        val id = call.parameters["id"]?.toIntOrNull()
            ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
        val req = call.receive<PinChangedRequest>()
        val verified = SignatureUtil.verifySignedCardAction(
            cardId = id,
            expectedAction = "update_pin",
            msgB64 = req.message,
            sigB64 = req.signature,
            requireActive = false,
            minParts = 4,
            context = "PIN_CHANGED"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, mapOf("error" to verified.error))
        }
        val parts = (verified as CardVerifyResult.Ok).parts
        if (parts[2] != req.newPin) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Message mismatch"))
        }

        CardDAO.markPinChanged(id)
        call.respond(mapOf("success" to true))
    }

    post("/gate/entry") {
        val req = call.receive<GateActionRequest>()
        val verified = SignatureUtil.verifySignedCardAction(
            cardId = req.cardId,
            expectedAction = if (req.isMonthlyPass) "gate_in" else "pay",
            msgB64 = req.message,
            sigB64 = req.signature,
            minParts = if (req.isMonthlyPass) 3 else 4,
            context = "GATE_ENTRY"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, GateActionResponse(false, verified.error))
        }
        val ok = verified as CardVerifyResult.Ok
        val card = ok.card
        val parts = ok.parts
        if (req.isMonthlyPass) {
            val exp = card.expiredDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            if (exp == null || java.time.LocalDate.now().isAfter(exp)) {
                return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Vé tháng không còn hạn"))
            }
        } else if (req.feeCharged <= 0L || parts[2].toLongOrNull() != req.feeCharged) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Dữ liệu ký vé cổng không hợp lệ"))
        }

        val outcome = transaction {
            val row = CardTable.select { CardTable.id eq req.cardId }.single()
            val oldBalance = row[CardTable.balance]
            val fee = if (req.isMonthlyPass) 0L else req.feeCharged
            if (oldBalance < fee) {
                return@transaction Pair(HttpStatusCode.BadRequest, GateActionResponse(false, "Số dư không đủ trả vé cổng"))
            }
            val newBalance = oldBalance - fee

            CardTable.update({ CardTable.id eq req.cardId }) {
                it[isInside] = true
                it[balance] = newBalance
            }

            insertCardLog(
                cardId = req.cardId,
                actionType = "GATE_ENTRY",
                detail = if (req.isMonthlyPass) "Vào cổng (Vé tháng - Miễn phí)" else "Vào cổng (Vé lượt)",
                amount = fee,
                balanceAfter = newBalance
            )

            Pair(HttpStatusCode.OK, GateActionResponse(true, "Đã ghi nhận vào cổng", newBalance))
        }
        call.respond(outcome.first, outcome.second)
    }

    post("/gate/exit") {
        val req = call.receive<GateActionRequest>()
        val verified = SignatureUtil.verifySignedCardAction(
            cardId = req.cardId,
            expectedAction = "gate_out",
            msgB64 = req.message,
            sigB64 = req.signature,
            minParts = 3,
            context = "GATE_EXIT"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, GateActionResponse(false, verified.error))
        }

        val newBal = transaction {
            val row = CardTable.select { CardTable.id eq req.cardId }.single()
            val bal = row[CardTable.balance]
            CardTable.update({ CardTable.id eq req.cardId }) {
                it[isInside] = false
            }
            insertCardLog(req.cardId, "GATE_EXIT", "Ra khỏi cổng công viên", 0L, bal)
            bal
        }
        call.respond(GateActionResponse(true, "Đã ghi nhận ra cổng", newBal))
    }

    post("/monthly-pass/buy") {
        val req = call.receive<BuyMonthlyPassRequest>()
        val verified = SignatureUtil.verifySignedCardAction(
            cardId = req.cardId,
            expectedAction = "pay",
            msgB64 = req.message,
            sigB64 = req.signature,
            minParts = 4,
            context = "MONTHLY_PASS"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, GateActionResponse(false, verified.error))
        }
        val buyParts = (verified as CardVerifyResult.Ok).parts
        if (req.amount <= 0L || buyParts[2].toLongOrNull() != req.amount) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Dữ liệu ký mua vé tháng không hợp lệ"))
        }
        if (runCatching { java.time.LocalDate.parse(req.expiredDate.take(10)) }.isFailure) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Ngày hết hạn không hợp lệ"))
        }

        val outcome = transaction {
            val row = CardTable.select { CardTable.id eq req.cardId }.single()
            val oldBalance = row[CardTable.balance]
            if (oldBalance < req.amount) {
                return@transaction Pair(HttpStatusCode.BadRequest, GateActionResponse(false, "Số dư không đủ mua vé tháng"))
            }
            val newBalance = oldBalance - req.amount

            CardTable.update({ CardTable.id eq req.cardId }) {
                it[balance] = newBalance
                it[expiredDate] = req.expiredDate
            }

            insertCardLog(
                cardId = req.cardId,
                actionType = "MONTHLY_PASS",
                detail = "Mua vé tháng (${req.months} tháng, HSD ${req.expiredDate})",
                amount = req.amount,
                balanceAfter = newBalance
            )

            Pair(HttpStatusCode.OK, GateActionResponse(true, "Mua vé tháng thành công", newBalance))
        }
        call.respond(outcome.first, outcome.second)
    }

    post("/games/{id}/play") {
        val gameId = call.parameters["id"]?.toIntOrNull()
            ?: return@post call.respond(HttpStatusCode.BadRequest, PlayGameResponse(false, "Invalid game ID"))
        val req = call.receive<PlayGameRequest>()

        val verified = SignatureUtil.verifySignedCardAction(
            cardId = req.cardId,
            expectedAction = "play",
            msgB64 = req.message,
            sigB64 = req.signature,
            minParts = 4,
            context = "GAME_PLAY"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, PlayGameResponse(false, verified.error))
        }
        val parts = (verified as CardVerifyResult.Ok).parts
        if (parts[2].toLongOrNull() != req.amount) {
            return@post call.respond(HttpStatusCode.BadRequest, PlayGameResponse(false, "Dữ liệu chữ ký không khớp"))
        }

        val outcome = transaction {
            val gameRow = GamesTable.select { GamesTable.id eq gameId }.singleOrNull()
                ?: return@transaction Pair(HttpStatusCode.NotFound, PlayGameResponse(false, "Không tìm thấy trò chơi"))
            if (gameRow[GamesTable.status] != "ACTIVE") {
                return@transaction Pair(HttpStatusCode.BadRequest, PlayGameResponse(false, "Trò chơi đang ngừng hoạt động"))
            }

            val cardRow = CardTable.select { CardTable.id eq req.cardId }.single()
            val oldBalance = cardRow[CardTable.balance]
            val price = gameRow[GamesTable.pricePerTurn]
            if (req.amount != price) {
                return@transaction Pair(HttpStatusCode.BadRequest, PlayGameResponse(false, "Giá vé đã ký không khớp giá trò chơi hiện tại"))
            }
            if (oldBalance < price) {
                return@transaction Pair(HttpStatusCode.BadRequest, PlayGameResponse(false, "Số dư không đủ chơi trò chơi"))
            }
            val newBalance = oldBalance - price

            CardTable.update({ CardTable.id eq req.cardId }) {
                it[balance] = newBalance
            }

            insertCardLog(
                cardId = req.cardId,
                actionType = "GAME_PLAY",
                detail = "Chơi: ${gameRow[GamesTable.name]}",
                amount = price,
                balanceAfter = newBalance
            )

            Pair(HttpStatusCode.OK, PlayGameResponse(true, "Chơi ${gameRow[GamesTable.name]} thành công!", newBalance))
        }
        call.respond(outcome.first, outcome.second)
    }

    get("/cards/{id}/history") {
        val id = call.parameters["id"]?.toIntOrNull()
            ?: return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
        val logs = transaction {
            CardLogsTable
                .select { CardLogsTable.cardId eq id }
                .orderBy(CardLogsTable.id, SortOrder.DESC)
                .map {
                    CardLogDTO(
                        id = it[CardLogsTable.id].value,
                        cardId = it[CardLogsTable.cardId],
                        actionType = it[CardLogsTable.actionType],
                        detail = it[CardLogsTable.detail],
                        amount = it[CardLogsTable.amount],
                        balanceAfter = it[CardLogsTable.balanceAfter],
                        createdAt = it[CardLogsTable.createdAt].toString()
                    )
                }
        }
        call.respond(logs)
    }

    authenticate("auth-jwt") {
        get("/admin/stats") {
            if (!call.hasAdminRole()) return@get call.respond(HttpStatusCode.Forbidden, "Forbidden")
            val stats = transaction {
                val allCards = CardTable.select { CardTable.publicKey.isNotNull() }.toList()
                val totalCards = allCards.size
                val activeCards = allCards.count { it[CardTable.status] == "ACTIVE" }
                val lockedCards = allCards.count { it[CardTable.status] == "LOCKED" }
                val insidePark = allCards.count { it[CardTable.isInside] }

                val allLogs = CardLogsTable.selectAll().toList()
                val totalTopup = allLogs.filter { it[CardLogsTable.actionType] == "TOPUP" }.sumOf { it[CardLogsTable.amount] }
                val totalServiceRevenue = allLogs
                    .filter { it[CardLogsTable.actionType] in listOf("GATE_ENTRY", "MONTHLY_PASS", "GAME_PLAY") }
                    .sumOf { it[CardLogsTable.amount] }

                val gameLogsByDetail = allLogs
                    .filter { it[CardLogsTable.actionType] == "GAME_PLAY" }
                    .groupBy { it[CardLogsTable.detail].removePrefix("Chơi: ").trim() }

                val gameStats = GamesTable.selectAll().orderBy(GamesTable.id, SortOrder.ASC).map { g ->
                    val gName = g[GamesTable.name]
                    val matched = gameLogsByDetail[gName].orEmpty()
                    GameStatDTO(
                        gameId = g[GamesTable.id].value,
                        name = gName,
                        status = g[GamesTable.status],
                        pricePerTurn = g[GamesTable.pricePerTurn],
                        playCount = matched.size,
                        revenue = matched.sumOf { it[CardLogsTable.amount] }
                    )
                }

                AdminStatsResponse(
                    totalCards = totalCards,
                    activeCards = activeCards,
                    lockedCards = lockedCards,
                    insidePark = insidePark,
                    totalTopup = totalTopup,
                    totalServiceRevenue = totalServiceRevenue,
                    gameStats = gameStats
                )
            }
            call.respond(stats)
        }
    }
}

@Serializable
data class GameStatDTO(
    val gameId: Int,
    val name: String,
    val status: String,
    val pricePerTurn: Long,
    val playCount: Int,
    val revenue: Long
)

@Serializable
data class AdminStatsResponse(
    val totalCards: Int,
    val activeCards: Int,
    val lockedCards: Int,
    val insidePark: Int,
    val totalTopup: Long,
    val totalServiceRevenue: Long,
    val gameStats: List<GameStatDTO>
)
