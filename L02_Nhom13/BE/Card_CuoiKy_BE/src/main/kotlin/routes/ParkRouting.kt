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
data class PinLockedRequest(
    val message: String? = null,
    val signature: String? = null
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

private fun ResultRow.toGameDTO() = GameDTO(
    id = this[GamesTable.id].value,
    name = this[GamesTable.name],
    pricePerTurn = this[GamesTable.pricePerTurn],
    status = this[GamesTable.status]
)

private val VN_ZONE = java.time.ZoneId.of("Asia/Ho_Chi_Minh")

private val MONTHLY_PASS_PRICES = mapOf(
    1 to 100_000L,
    3 to 270_000L,
    6 to 540_000L,
    12 to 1_000_000L
)

private fun calculateExpectedGateFee(dt: java.time.ZonedDateTime): Long {
    val isWeekend = dt.dayOfWeek == java.time.DayOfWeek.SATURDAY || dt.dayOfWeek == java.time.DayOfWeek.SUNDAY
    if (isWeekend) return 100_000L
    return if (dt.hour in 6..17) 50_000L else 80_000L
}

private fun validateGameRequest(req: GameUpsertRequest): String? = when {
    req.name.isBlank() -> "Tên trò chơi không được để trống"
    req.name.trim().length > 100 -> "Tên trò chơi tối đa 100 ký tự"
    req.pricePerTurn !in 1L..50_000_000L -> "Giá vé phải từ 1 đến 50.000.000 đ"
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
            if (!call.hasAdminJwt()) return@post call.respond(HttpStatusCode.Forbidden, "Forbidden")
            val req = call.receive<GameUpsertRequest>()
            validateGameRequest(req)?.let { return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to it)) }
            val trimmedName = req.name.trim()
            val duplicate = transaction {
                GamesTable.select { GamesTable.name eq trimmedName }.count() > 0
            }
            if (duplicate) {
                return@post call.respond(HttpStatusCode.Conflict, mapOf("error" to "Trò chơi '$trimmedName' đã tồn tại"))
            }
            val newId = transaction {
                GamesTable.insertAndGetId {
                    it[name] = trimmedName
                    it[pricePerTurn] = req.pricePerTurn
                    it[status] = req.status
                }.value
            }
            call.respond(HttpStatusCode.Created, mapOf("id" to newId))
        }

        put("/games/{id}") {
            if (!call.hasAdminJwt()) return@put call.respond(HttpStatusCode.Forbidden, "Forbidden")
            val id = call.intIdParam()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid game ID"))
            val req = call.receive<GameUpsertRequest>()
            validateGameRequest(req)?.let { return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to it)) }
            val trimmedName = req.name.trim()
            val duplicate = transaction {
                GamesTable.select { (GamesTable.name eq trimmedName) and (GamesTable.id neq id) }.count() > 0
            }
            if (duplicate) {
                return@put call.respond(HttpStatusCode.Conflict, mapOf("error" to "Trò chơi '$trimmedName' đã tồn tại"))
            }
            val updated = transaction {
                GamesTable.update({ GamesTable.id eq id }) {
                    it[name] = trimmedName
                    it[pricePerTurn] = req.pricePerTurn
                    it[status] = req.status
                } > 0
            }
            if (updated) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Game not found"))
        }

        delete("/games/{id}") {
            if (!call.hasAdminJwt()) return@delete call.respond(HttpStatusCode.Forbidden, "Forbidden")
            val id = call.intIdParam()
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
        val id = call.intIdParam()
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
        val id = call.intIdParam()
            ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
        val req = runCatching { call.receive<PinLockedRequest>() }.getOrNull()
        val verified = SignatureUtil.verifySignedCardAction(
            cardId = id,
            expectedAction = "pin_locked",
            msgB64 = req?.message,
            sigB64 = req?.signature,
            requireActive = false,
            minParts = 3,
            context = "PIN_LOCKED"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, mapOf("error" to verified.error))
        }
        val card = (verified as CardVerifyResult.Ok).card
        if (card.status == "ACTIVE") {
            CardDAO.updateStatus(id, "LOCKED", "Nhập sai PIN quá 3 lần")
        }
        call.respond(mapOf("success" to true))
    }

    post("/cards/{id}/pin-changed") {
        val id = call.intIdParam()
            ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
        val req = call.receive<PinChangedRequest>()
        if (!Regex("^\\d{6}$").matches(req.newPin)) {
            return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Mã PIN mới phải gồm đúng 6 chữ số"))
        }
        val verified = SignatureUtil.verifySignedCardAction(
            cardId = id,
            expectedAction = "update_pin",
            msgB64 = req.message,
            sigB64 = req.signature,
            requireActive = true,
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
        val nowVn = java.time.ZonedDateTime.now(VN_ZONE)
        if (req.isMonthlyPass) {
            val exp = card.expiredDate?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            if (exp == null || nowVn.toLocalDate().isAfter(exp)) {
                return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Vé tháng không còn hạn"))
            }
        } else {
            val allowedFees = setOf(calculateExpectedGateFee(nowVn), calculateExpectedGateFee(nowVn.minusMinutes(2)))
            if (req.feeCharged !in allowedFees || parts[2].toLongOrNull() != req.feeCharged) {
                return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Phí vé cổng không hợp lệ hoặc không khớp biểu giá"))
            }
        }

        val outcome = transaction {
            val row = CardTable.select { CardTable.id eq req.cardId }.single()
            if (row[CardTable.isInside]) {
                return@transaction Pair(HttpStatusCode.BadRequest, GateActionResponse(false, "Thẻ đang ở trong công viên"))
            }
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

        val outcome = transaction {
            val row = CardTable.select { CardTable.id eq req.cardId }.single()
            val bal = row[CardTable.balance]
            if (!row[CardTable.isInside]) {
                return@transaction Pair(HttpStatusCode.BadRequest, GateActionResponse(false, "Thẻ chưa vào công viên", bal))
            }
            CardTable.update({ CardTable.id eq req.cardId }) {
                it[isInside] = false
            }
            insertCardLog(req.cardId, "GATE_EXIT", "Ra khỏi cổng công viên", 0L, bal)
            Pair(HttpStatusCode.OK, GateActionResponse(true, "Đã ghi nhận ra cổng", bal))
        }
        call.respond(outcome.first, outcome.second)
    }

    post("/monthly-pass/buy") {
        val req = call.receive<BuyMonthlyPassRequest>()
        val expectedPrice = MONTHLY_PASS_PRICES[req.months]
            ?: return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Gói vé tháng không hợp lệ (1/3/6/12 tháng)"))
        if (req.amount != expectedPrice) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Giá gói vé tháng không khớp biểu giá ($expectedPrice đ)"))
        }
        val verified = SignatureUtil.verifySignedCardAction(
            cardId = req.cardId,
            expectedAction = "buy_monthly",
            msgB64 = req.message,
            sigB64 = req.signature,
            minParts = 5,
            context = "MONTHLY_PASS"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, GateActionResponse(false, verified.error))
        }
        val buyParts = (verified as CardVerifyResult.Ok).parts
        if (buyParts[2].toLongOrNull() != expectedPrice || buyParts[3] != req.expiredDate) {
            return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Dữ liệu ký mua vé tháng không khớp"))
        }
        val requestedExpiry = runCatching { java.time.LocalDate.parse(req.expiredDate) }.getOrNull()
            ?: return@post call.respond(HttpStatusCode.BadRequest, GateActionResponse(false, "Ngày hết hạn không hợp lệ (yyyy-MM-dd)"))

        val outcome = transaction {
            val row = CardTable.select { CardTable.id eq req.cardId }.single()
            val today = java.time.ZonedDateTime.now(VN_ZONE).toLocalDate()
            val existingExp = row[CardTable.expiredDate]?.take(10)?.let { runCatching { java.time.LocalDate.parse(it) }.getOrNull() }
            val baseDate = if (existingExp != null && existingExp.isAfter(today)) existingExp else today
            val expectedExpiry = baseDate.plusMonths(req.months.toLong())
            if (requestedExpiry != expectedExpiry) {
                return@transaction Pair(
                    HttpStatusCode.BadRequest,
                    GateActionResponse(false, "Hạn mới không khớp (kỳ vọng $expectedExpiry)")
                )
            }

            val oldBalance = row[CardTable.balance]
            if (oldBalance < expectedPrice) {
                return@transaction Pair(HttpStatusCode.BadRequest, GateActionResponse(false, "Số dư không đủ mua vé tháng"))
            }
            val newBalance = oldBalance - expectedPrice

            CardTable.update({ CardTable.id eq req.cardId }) {
                it[balance] = newBalance
                it[expiredDate] = expectedExpiry.toString()
            }

            insertCardLog(
                cardId = req.cardId,
                actionType = "MONTHLY_PASS",
                detail = "Mua vé tháng (${req.months} tháng, HSD $expectedExpiry)",
                amount = expectedPrice,
                balanceAfter = newBalance
            )

            Pair(HttpStatusCode.OK, GateActionResponse(true, "Mua vé tháng thành công", newBalance))
        }
        call.respond(outcome.first, outcome.second)
    }

    post("/games/{id}/play") {
        val gameId = call.intIdParam()
            ?: return@post call.respond(HttpStatusCode.BadRequest, PlayGameResponse(false, "Invalid game ID"))
        val req = call.receive<PlayGameRequest>()

        val verified = SignatureUtil.verifySignedCardAction(
            cardId = req.cardId,
            expectedAction = "play",
            msgB64 = req.message,
            sigB64 = req.signature,
            minParts = 5,
            context = "GAME_PLAY"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, PlayGameResponse(false, verified.error))
        }
        val parts = (verified as CardVerifyResult.Ok).parts
        if (parts[2].toIntOrNull() != gameId || parts[3].toLongOrNull() != req.amount) {
            return@post call.respond(HttpStatusCode.BadRequest, PlayGameResponse(false, "Dữ liệu chữ ký trò chơi không khớp"))
        }

        val outcome = transaction {
            val gameRow = GamesTable.select { GamesTable.id eq gameId }.singleOrNull()
                ?: return@transaction Pair(HttpStatusCode.NotFound, PlayGameResponse(false, "Không tìm thấy trò chơi"))
            if (gameRow[GamesTable.status] != "ACTIVE") {
                return@transaction Pair(HttpStatusCode.BadRequest, PlayGameResponse(false, "Trò chơi đang ngừng hoạt động"))
            }

            val cardRow = CardTable.select { CardTable.id eq req.cardId }.single()
            if (!cardRow[CardTable.isInside]) {
                return@transaction Pair(HttpStatusCode.BadRequest, PlayGameResponse(false, "Vui lòng quẹt thẻ vào cổng trước khi chơi trò chơi"))
            }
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
                balanceAfter = newBalance,
                gameId = gameId
            )

            Pair(HttpStatusCode.OK, PlayGameResponse(true, "Chơi ${gameRow[GamesTable.name]} thành công!", newBalance))
        }
        call.respond(outcome.first, outcome.second)
    }

    get("/cards/{id}/history") {
        val id = call.intIdParam()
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
            if (!call.hasAdminJwt()) return@get call.respond(HttpStatusCode.Forbidden, "Forbidden")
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

                val gamePlayLogs = allLogs.filter { it[CardLogsTable.actionType] == "GAME_PLAY" }
                val gameLogsById = gamePlayLogs
                    .filter { it[CardLogsTable.gameId] != null }
                    .groupBy { it[CardLogsTable.gameId]!! }
                val legacyLogsByName = gamePlayLogs
                    .filter { it[CardLogsTable.gameId] == null }
                    .groupBy { it[CardLogsTable.detail].removePrefix("Chơi: ").trim() }

                val gameStats = GamesTable.selectAll().orderBy(GamesTable.id, SortOrder.ASC).map { g ->
                    val gId = g[GamesTable.id].value
                    val gName = g[GamesTable.name]
                    val matched = gameLogsById[gId].orEmpty() + legacyLogsByName[gName].orEmpty()
                    GameStatDTO(
                        gameId = gId,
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
