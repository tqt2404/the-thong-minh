package com.example.routes

import com.example.db.*
import com.example.security.*

import io.ktor.client.*
import io.ktor.client.engine.cio.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.config.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jetbrains.exposed.sql.and
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.random.Random

@Serializable
data class ZaloPayCreateRequest(
    val cardId: Int,
    val amount: Long,
    val message: String,
    val signature: String
)

@Serializable
data class ZaloPayCreateResponse(
    val success: Boolean,
    val orderId: String? = null,
    val payUrl: String? = null,
    val message: String? = null
)

@Serializable
data class ZaloPayStatusResponse(
    val orderId: String,
    val status: String,
    val amount: Long,
    val gatewayTransId: String? = null
)

@Serializable
data class ZaloPayConfirmRequest(
    val orderId: String,
    val cardId: Int,
    val newBalance: Long,
    val message: String,
    val signature: String
)

@Serializable
data class ZaloPayConfirmResponse(
    val success: Boolean,
    val message: String = "",
    val signature: String = "",
    val balance: Long = 0L,
    val gatewayTransId: String? = null,
    val error: String? = null
)

private data class ZaloPayConfig(
    val appId: Int,
    val key1: String,
    val endpointCreate: String,
    val endpointQuery: String,
    val redirectUrl: String
)

private fun loadZaloPayConfig(config: ApplicationConfig): ZaloPayConfig {
    val sec = config.config("zalopay")
    return ZaloPayConfig(
        appId = sec.property("appId").getString().toInt(),
        key1 = sec.property("key1").getString(),
        endpointCreate = sec.property("endpointCreate").getString(),
        endpointQuery = sec.property("endpointQuery").getString(),
        redirectUrl = sec.property("redirectUrl").getString()
    )
}

private fun hmacSha256Hex(data: String, key: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

private val zaloHttpClient = HttpClient(CIO) {
    engine {
        requestTimeout = 15_000
    }
}
private val zaloJson = Json { ignoreUnknownKeys = true }
private val vnDateFmt = DateTimeFormatter.ofPattern("yyMMdd")
private val validOrderIdRegex = Regex("^[0-9A-Za-z_]{1,64}$")

private suspend fun queryZaloPayAndSyncStatus(cfg: ZaloPayConfig, orderId: String): ZaloPayStatusResponse? {
    val existing = transaction {
        PaymentOrdersTable.select { PaymentOrdersTable.orderId eq orderId }.singleOrNull()
    } ?: return null

    var currentStatus = existing[PaymentOrdersTable.status]
    val amount = existing[PaymentOrdersTable.amount]
    var gatewayTransId = existing[PaymentOrdersTable.gatewayTransId]

    if (currentStatus == "PENDING") {
        try {
            val rawMac = "${cfg.appId}|$orderId|${cfg.key1}"
            val mac = hmacSha256Hex(rawMac, cfg.key1)
            val bodyJson = buildJsonObject {
                put("app_id", cfg.appId)
                put("app_trans_id", orderId)
                put("mac", mac)
            }.toString()

            val httpResp = zaloHttpClient.post(cfg.endpointQuery) {
                contentType(ContentType.Application.Json)
                setBody(bodyJson)
            }
            if (!httpResp.status.isSuccess()) {
                println("[ZALOPAY] QUERY HTTP ERROR orderId=$orderId status=${httpResp.status}")
                return ZaloPayStatusResponse(orderId, currentStatus, amount, gatewayTransId)
            }

            val parsed = zaloJson.parseToJsonElement(httpResp.bodyAsText()).jsonObject
            val returnCode = parsed["return_code"]?.jsonPrimitive?.intOrNull
            val zpTransId = parsed["zp_trans_id"]?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }?.toString()
            println("[ZALOPAY] QUERY orderId=$orderId return_code=$returnCode zp_trans_id=$zpTransId")

            if (returnCode == 1) {
                transaction {
                    PaymentOrdersTable.update({
                        (PaymentOrdersTable.orderId eq orderId) and (PaymentOrdersTable.status eq "PENDING")
                    }) {
                        it[status] = "PAID"
                        if (zpTransId != null) it[PaymentOrdersTable.gatewayTransId] = zpTransId
                    }
                }
                currentStatus = "PAID"
                if (zpTransId != null) gatewayTransId = zpTransId
            } else if (returnCode == 2) {
                transaction {
                    PaymentOrdersTable.update({
                        (PaymentOrdersTable.orderId eq orderId) and (PaymentOrdersTable.status eq "PENDING")
                    }) {
                        it[status] = "FAILED"
                    }
                }
                currentStatus = "FAILED"
            }
        } catch (e: Exception) {
            println("[ZALOPAY] QUERY ERROR orderId=$orderId: ${e.message}")
        }
    }

    return ZaloPayStatusResponse(
        orderId = orderId,
        status = currentStatus,
        amount = amount,
        gatewayTransId = gatewayTransId
    )
}

fun Route.zaloPayRoutes(appConfig: ApplicationConfig) {
    val cfg = loadZaloPayConfig(appConfig)

    post("/payment/zalopay/create") {
        val req = call.receive<ZaloPayCreateRequest>()
        if (req.amount !in 1_000L..50_000_000L) {
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayCreateResponse(false, message = "Số tiền nạp phải từ 1.000 đến 50.000.000 đ"))
        }

        val verified = CardRsaVerifier.verifyCardSignedAction(
            cardId = req.cardId,
            expectedAction = "zalopay_create",
            msgB64 = req.message,
            sigB64 = req.signature,
            expectedParts = 4,
            replayScope = "ZALOPAY CREATE"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, ZaloPayCreateResponse(false, message = verified.error))
        }
        val parts = (verified as CardVerifyResult.Ok).parts
        if (parts[2].toLongOrNull() != req.amount) {
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayCreateResponse(false, message = "Số tiền ký không khớp"))
        }
        println("[RSA] ZALOPAY CREATE Card #${req.cardId} verified OK (${req.amount} VND)")

        val datePart = ZonedDateTime.now(ZoneId.of("Asia/Ho_Chi_Minh")).format(vnDateFmt)
        val rand6 = Random.nextInt(100000, 999999)
        val appTransId = "${datePart}_${req.cardId}_$rand6"
        val appUser = "parkcard_${req.cardId}"
        val appTime = System.currentTimeMillis()
        val embedData = """{"redirecturl":"${cfg.redirectUrl}"}"""
        val item = "[]"
        val description = "Nap tien the cong vien #${req.cardId}"

        val rawMac = "${cfg.appId}|$appTransId|$appUser|${req.amount}|$appTime|$embedData|$item"
        val mac = hmacSha256Hex(rawMac, cfg.key1)

        val bodyJson = buildJsonObject {
            put("app_id", cfg.appId)
            put("app_user", appUser)
            put("app_time", appTime)
            put("amount", req.amount)
            put("app_trans_id", appTransId)
            put("embed_data", embedData)
            put("item", item)
            put("description", description)
            put("bank_code", "")
            put("mac", mac)
        }.toString()

        try {
            val httpResp = zaloHttpClient.post(cfg.endpointCreate) {
                contentType(ContentType.Application.Json)
                setBody(bodyJson)
            }
            if (!httpResp.status.isSuccess()) {
                println("[ZALOPAY] CREATE HTTP ERROR status=${httpResp.status}")
                return@post call.respond(HttpStatusCode.BadGateway, ZaloPayCreateResponse(false, message = "ZaloPay Sandbox trả lỗi HTTP ${httpResp.status.value}"))
            }

            val parsed = zaloJson.parseToJsonElement(httpResp.bodyAsText()).jsonObject
            val returnCode = parsed["return_code"]?.jsonPrimitive?.intOrNull ?: -1
            val orderUrl = parsed["order_url"]?.jsonPrimitive?.contentOrNull
            val returnMsg = parsed["sub_return_message"]?.jsonPrimitive?.contentOrNull
                ?: parsed["return_message"]?.jsonPrimitive?.contentOrNull
                ?: "Lỗi tạo đơn ZaloPay"
            println("[ZALOPAY] CREATE orderId=$appTransId return_code=$returnCode")

            if (returnCode != 1 || orderUrl.isNullOrBlank()) {
                return@post call.respond(HttpStatusCode.BadGateway, ZaloPayCreateResponse(false, message = "ZaloPay từ chối: $returnMsg (code=$returnCode)"))
            }

            transaction {
                PaymentOrdersTable.insert {
                    it[orderId] = appTransId
                    it[cardId] = req.cardId
                    it[amount] = req.amount
                    it[status] = "PENDING"
                    it[payUrl] = orderUrl
                    it[gatewayTransId] = null
                    it[createdAt] = LocalDateTime.now()
                }
            }

            call.respond(ZaloPayCreateResponse(success = true, orderId = appTransId, payUrl = orderUrl, message = "Tạo đơn ZaloPay thành công"))
        } catch (e: Exception) {
            println("[ZALOPAY] CREATE ERROR: ${e.message}")
            call.respond(HttpStatusCode.BadGateway, ZaloPayCreateResponse(false, message = "Không thể kết nối ZaloPay Sandbox: ${e.message}"))
        }
    }

    get("/payment/zalopay/return") {
        val orderId = call.request.queryParameters["apptransid"].orEmpty()
        if (!validOrderIdRegex.matches(orderId)) {
            return@get call.respondText("Mã đơn hàng apptransid không hợp lệ", status = HttpStatusCode.BadRequest)
        }
        val statusRes = queryZaloPayAndSyncStatus(cfg, orderId)
        val initialStatus = statusRes?.status ?: "NOT_FOUND"
        val (iconClass, iconText, title, desc) = when (initialStatus) {
            "COMPLETED" -> listOf("ok", "✓", "Đã nạp tiền vào thẻ thành công!", "Bạn có thể đóng tab này.")
            "PAID" -> listOf("pending", "⏳", "Thanh toán ZaloPay thành công!", "Đang tự động ghi tiền vào thẻ...")
            "PENDING" -> listOf("pending", "⏳", "Đang xác nhận thanh toán ZaloPay...", "Vui lòng giữ tab này mở trong giây lát.")
            "FAILED" -> listOf("fail", "✕", "Thanh toán ZaloPay thất bại hoặc đã hủy", "Vui lòng thử lại trên ứng dụng.")
            else -> listOf("fail", "✕", "Không tìm thấy đơn hàng", "Mã đơn: $orderId")
        }
        val template = object {}.javaClass.getResource("/zalopay_return.html")?.readText()
            ?: error("Missing zalopay_return.html resource")
        val html = template
            .replace("{{ICON_CLASS}}", iconClass)
            .replace("{{ICON_TEXT}}", iconText)
            .replace("{{TITLE}}", title)
            .replace("{{DESC}}", desc)
            .replace("{{ORDER_ID}}", orderId)
        call.respondText(html, ContentType.Text.Html)
    }

    get("/payment/zalopay/status/{orderId}") {
        val orderId = call.parameters["orderId"].orEmpty()
        if (orderId.isBlank()) {
            return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid orderId"))
        }
        val statusRes = queryZaloPayAndSyncStatus(cfg, orderId)
            ?: return@get call.respond(HttpStatusCode.NotFound, mapOf("error" to "Order not found"))
        call.respond(statusRes)
    }

    post("/payment/zalopay/confirm") {
        val req = call.receive<ZaloPayConfirmRequest>()
        val verified = CardRsaVerifier.verifyCardSignedAction(
            cardId = req.cardId,
            expectedAction = "zalopay_confirm",
            msgB64 = req.message,
            sigB64 = req.signature,
            expectedParts = 4,
            replayScope = "ZALOPAY CONFIRM"
        )
        if (verified is CardVerifyResult.Fail) {
            return@post call.respond(verified.status, ZaloPayConfirmResponse(false, error = verified.error))
        }
        val parts = (verified as CardVerifyResult.Ok).parts
        if (parts[2] != req.orderId) {
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayConfirmResponse(false, error = "Mã đơn đã ký không khớp"))
        }

        // Nếu đơn vẫn PENDING, chủ động đồng bộ trạng thái từ ZaloPay trước khi chốt
        queryZaloPayAndSyncStatus(cfg, req.orderId)

        val result = transaction {
            val orderRow = PaymentOrdersTable.select { PaymentOrdersTable.orderId eq req.orderId }.singleOrNull()
                ?: return@transaction Pair(HttpStatusCode.NotFound, ZaloPayConfirmResponse(false, error = "Không tìm thấy đơn ZaloPay"))
            if (orderRow[PaymentOrdersTable.cardId] != req.cardId) {
                return@transaction Pair(HttpStatusCode.Forbidden, ZaloPayConfirmResponse(false, error = "Đơn hàng không thuộc thẻ này"))
            }
            val currentStatus = orderRow[PaymentOrdersTable.status]
            if (currentStatus == "COMPLETED") {
                return@transaction Pair(HttpStatusCode.Conflict, ZaloPayConfirmResponse(false, error = "Đơn hàng này đã được nạp vào thẻ trước đó"))
            }
            if (currentStatus != "PAID") {
                return@transaction Pair(HttpStatusCode.BadRequest, ZaloPayConfirmResponse(false, error = "Đơn hàng chưa thanh toán (status=$currentStatus)"))
            }

            // Chốt nguyên tử PAID -> COMPLETED để chống race-condition nạp trùng
            val updatedRows = PaymentOrdersTable.update({
                (PaymentOrdersTable.orderId eq req.orderId) and (PaymentOrdersTable.status eq "PAID")
            }) {
                it[status] = "COMPLETED"
            }
            if (updatedRows == 0) {
                return@transaction Pair(HttpStatusCode.Conflict, ZaloPayConfirmResponse(false, error = "Đơn hàng này đã được nạp vào thẻ trước đó"))
            }

            val orderAmount = orderRow[PaymentOrdersTable.amount]
            val zpTransId = orderRow[PaymentOrdersTable.gatewayTransId] ?: "N/A"
            val cardRow = CardTable.select { CardTable.id eq req.cardId }.single()
            // Tính số dư hoàn toàn phía server (không tin req.newBalance từ client)
            val finalBalance = cardRow[CardTable.balance] + orderAmount

            CardTable.update({ CardTable.id eq req.cardId }) {
                it[balance] = finalBalance
            }
            insertCardLog(
                cardId = req.cardId,
                actionType = "TOPUP",
                detail = "Nạp tiền qua ZaloPay (Mã ZP: $zpTransId)",
                amount = orderAmount,
                balanceAfter = finalBalance
            )

            val formattedMoney = String.format(java.util.Locale.US, "%,d", finalBalance).replace(",", ".")
            val dataJson = """{"newMoney":"$formattedMoney đ"}"""
            val backendCmdBytes = buildAdminChipCommandPayload(operation = "update_money", dataJson = dataJson)
            val backendSigBytes = BackendRsaKeyUtil.signAdminCommand(backendCmdBytes)

            println("[RSA] ZALOPAY CONFIRM Card #${req.cardId} order=${req.orderId} ZP=$zpTransId balance=$finalBalance SIGNED update_money OK")
            Pair(
                HttpStatusCode.OK,
                ZaloPayConfirmResponse(
                    success = true,
                    message = Base64.getEncoder().encodeToString(backendCmdBytes),
                    signature = Base64.getEncoder().encodeToString(backendSigBytes),
                    balance = finalBalance,
                    gatewayTransId = zpTransId
                )
            )
        }
        call.respond(result.first, result.second)
    }
}
