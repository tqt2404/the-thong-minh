package com.example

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

private fun ApplicationCall.hasAdminRole(): Boolean {
    val principal = principal<JWTPrincipal>() ?: return false
    return principal.payload.getClaim("role").asString() == "admin"
}

private fun ResultRow.toGameDTO() = GameDTO(
    id = this[GamesTable.id].value,
    name = this[GamesTable.name],
    pricePerTurn = this[GamesTable.pricePerTurn],
    status = this[GamesTable.status]
)

/** Verify chữ ký RSA của thẻ; trả về các phần của message (tách bởi ':') nếu hợp lệ, null nếu sai/thiếu. */
private fun verifyCardMessage(card: CardModel, msgB64: String?, sigB64: String?): List<String>? {
    if (card.publicKey == null || msgB64 == null || sigB64 == null) return null
    return try {
        val m = Base64.getDecoder().decode(msgB64)
        val s = Base64.getDecoder().decode(sigB64)
        if (!SignatureUtil.verifyCardSignature(card.publicKey, m, s)) null
        else String(m, Charsets.UTF_8).split(":")
    } catch (e: Exception) {
        null
    }
}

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
        val card = CardDAO.findById(id)
            ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        if (card.publicKey == null) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Card not initialized"))
        }

        val msgBytes = Base64.getDecoder().decode(req.message)
        val sigBytes = Base64.getDecoder().decode(req.signature)
        if (!SignatureUtil.verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
            return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Invalid signature"))
        }
        val parts = String(msgBytes, Charsets.UTF_8).split(":")
        if (parts.size < 4 || parts[0] != "update_pin" || parts[1] != id.toString() || parts[2] != req.newPin ||
            !SignatureUtil.isTimestampFresh(parts[3])
        ) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Message mismatch"))
        }

        CardDAO.markPinChanged(id)
        call.respond(mapOf("success" to true))
    }

    post("/gate/entry") {
        val req = call.receive<GateActionRequest>()
        val card = CardDAO.findById(req.cardId)
            ?: return@post call.respond(HttpStatusCode.NotFound, GateActionResponse(false, "Không tìm thấy thẻ"))
        if (card.status != "ACTIVE") {
            return@post call.respond(HttpStatusCode.Forbidden, GateActionResponse(false, card.lockReason ?: "Thẻ đang bị khóa"))
        }

        // BẮT BUỘC xác thực RSA của thẻ cho MỌI lượt vào cổng (vé tháng lẫn vé lượt)
        val parts = verifyCardMessage(card, req.message, req.signature)
            ?: return@post call.respond(HttpStatusCode.Unauthorized, GateActionResponse(false, "Thiếu hoặc sai chữ ký RSA của thẻ"))
        if (req.isMonthlyPass) {
            // message: gate_in:<cardId>:<timestamp>
            if (parts.size < 3 || parts[0] != "gate_in" || parts[1] != req.cardId.toString() || !SignatureUtil.isTimestampFresh(parts[2])) {
                return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Dữ liệu ký vào cổng không hợp lệ hoặc đã hết hạn"))
            }
            val exp = card.expiredDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            if (exp == null || java.time.LocalDate.now().isAfter(exp)) {
                return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Vé tháng không còn hạn"))
            }
        } else {
            // message: pay:<cardId>:<fee>:<timestamp>
            if (req.feeCharged <= 0L || parts.size < 4 || parts[0] != "pay" || parts[1] != req.cardId.toString() ||
                parts[2].toLongOrNull() != req.feeCharged || !SignatureUtil.isTimestampFresh(parts[3])
            ) {
                return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Dữ liệu ký vé cổng không hợp lệ hoặc đã hết hạn"))
            }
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

            CardLogsTable.insert {
                it[cardId] = req.cardId
                it[actionType] = "GATE_ENTRY"
                it[detail] = if (req.isMonthlyPass) "Vào cổng (Vé tháng - Miễn phí)" else "Vào cổng (Vé lượt)"
                it[amount] = fee
                it[balanceAfter] = newBalance
                it[createdAt] = LocalDateTime.now()
            }

            Pair(HttpStatusCode.OK, GateActionResponse(true, "Đã ghi nhận vào cổng", newBalance))
        }
        call.respond(outcome.first, outcome.second)
    }

    post("/gate/exit") {
        val req = call.receive<GateActionRequest>()
        val card = CardDAO.findById(req.cardId)
            ?: return@post call.respond(HttpStatusCode.NotFound, GateActionResponse(false, "Không tìm thấy thẻ"))
        if (card.status != "ACTIVE") {
            return@post call.respond(HttpStatusCode.Forbidden, GateActionResponse(false, card.lockReason ?: "Thẻ đang bị khóa"))
        }

        // message: gate_out:<cardId>:<timestamp>
        val exitParts = verifyCardMessage(card, req.message, req.signature)
            ?: return@post call.respond(HttpStatusCode.Unauthorized, GateActionResponse(false, "Thiếu hoặc sai chữ ký RSA của thẻ"))
        if (exitParts.size < 3 || exitParts[0] != "gate_out" || exitParts[1] != req.cardId.toString() || !SignatureUtil.isTimestampFresh(exitParts[2])) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Dữ liệu ký ra cổng không hợp lệ hoặc đã hết hạn"))
        }

        val newBal = transaction {
            val row = CardTable.select { CardTable.id eq req.cardId }.single()
            val bal = row[CardTable.balance]
            CardTable.update({ CardTable.id eq req.cardId }) {
                it[isInside] = false
            }
            CardLogsTable.insert {
                it[cardId] = req.cardId
                it[actionType] = "GATE_EXIT"
                it[detail] = "Ra khỏi cổng công viên"
                it[amount] = 0L
                it[balanceAfter] = bal
                it[createdAt] = LocalDateTime.now()
            }
            bal
        }
        call.respond(GateActionResponse(true, "Đã ghi nhận ra cổng", newBal))
    }

    post("/monthly-pass/buy") {
        val req = call.receive<BuyMonthlyPassRequest>()
        val card = CardDAO.findById(req.cardId)
            ?: return@post call.respond(HttpStatusCode.NotFound, GateActionResponse(false, "Không tìm thấy thẻ"))
        if (card.status != "ACTIVE") {
            return@post call.respond(HttpStatusCode.Forbidden, GateActionResponse(false, card.lockReason ?: "Thẻ đang bị khóa"))
        }
        if (card.publicKey == null) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Card not initialized"))
        }

        val msgBytes = Base64.getDecoder().decode(req.message)
        val sigBytes = Base64.getDecoder().decode(req.signature)
        if (!SignatureUtil.verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
            return@post call.respond(HttpStatusCode.Unauthorized, GateActionResponse(false, "Chữ ký RSA không hợp lệ"))
        }
        // message: pay:<cardId>:<amount>:<timestamp>
        val buyParts = String(msgBytes, Charsets.UTF_8).split(":")
        if (req.amount <= 0L || buyParts.size < 4 || buyParts[0] != "pay" || buyParts[1] != req.cardId.toString() ||
            buyParts[2].toLongOrNull() != req.amount || !SignatureUtil.isTimestampFresh(buyParts[3])
        ) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Dữ liệu ký mua vé tháng không hợp lệ hoặc đã hết hạn"))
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

            CardLogsTable.insert {
                it[cardId] = req.cardId
                it[actionType] = "MONTHLY_PASS"
                it[detail] = "Mua vé tháng (${req.months} tháng, HSD ${req.expiredDate})"
                it[amount] = req.amount
                it[balanceAfter] = newBalance
                it[createdAt] = LocalDateTime.now()
            }

            Pair(HttpStatusCode.OK, GateActionResponse(true, "Mua vé tháng thành công", newBalance))
        }
        call.respond(outcome.first, outcome.second)
    }

    post("/games/{id}/play") {
        val gameId = call.parameters["id"]?.toIntOrNull()
            ?: return@post call.respond(HttpStatusCode.BadRequest, PlayGameResponse(false, "Invalid game ID"))
        val req = call.receive<PlayGameRequest>()

        val card = CardDAO.findById(req.cardId)
            ?: return@post call.respond(HttpStatusCode.NotFound, PlayGameResponse(false, "Không tìm thấy thẻ"))
        if (card.status != "ACTIVE") {
            return@post call.respond(HttpStatusCode.Forbidden, PlayGameResponse(false, card.lockReason ?: "Thẻ đang bị khóa"))
        }
        if (card.publicKey == null) {
            return@post call.respond(HttpStatusCode.BadRequest, PlayGameResponse(false, "Card not initialized"))
        }

        val msgBytes = Base64.getDecoder().decode(req.message)
        val sigBytes = Base64.getDecoder().decode(req.signature)
        if (!SignatureUtil.verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
            return@post call.respond(HttpStatusCode.Unauthorized, PlayGameResponse(false, "Chữ ký RSA không hợp lệ"))
        }

        val parts = String(msgBytes, Charsets.UTF_8).split(":")
        if (parts.size < 4 || parts[0] != "play" || parts[1] != req.cardId.toString() || parts[2].toLongOrNull() != req.amount ||
            !SignatureUtil.isTimestampFresh(parts[3])
        ) {
            return@post call.respond(HttpStatusCode.BadRequest, PlayGameResponse(false, "Dữ liệu chữ ký không khớp hoặc đã hết hạn"))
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

            CardLogsTable.insert {
                it[cardId] = req.cardId
                it[actionType] = "GAME_PLAY"
                it[detail] = "Chơi: ${gameRow[GamesTable.name]}"
                it[amount] = price
                it[balanceAfter] = newBalance
                it[createdAt] = LocalDateTime.now()
            }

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
