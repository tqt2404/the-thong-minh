package com.example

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

private fun zaloHmacSha256(data: String, key: String): String {
    val mac = Mac.getInstance("HmacSHA256")
    mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
    return mac.doFinal(data.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}

private val zaloHttpClient = HttpClient(CIO)
private val zaloJson = Json { ignoreUnknownKeys = true }
private val vnDateFmt = DateTimeFormatter.ofPattern("yyMMdd")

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
            val mac = zaloHmacSha256(rawMac, cfg.key1)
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
        if (req.amount < 1000L) {
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayCreateResponse(false, message = "Số tiền nạp tối thiểu 1.000 đ"))
        }

        val card = CardDAO.findById(req.cardId)
            ?: return@post call.respond(HttpStatusCode.NotFound, ZaloPayCreateResponse(false, message = "Không tìm thấy thẻ"))
        if (card.status != "ACTIVE") {
            return@post call.respond(HttpStatusCode.Forbidden, ZaloPayCreateResponse(false, message = card.lockReason ?: "Thẻ đang bị khóa"))
        }
        if (card.publicKey.isNullOrBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayCreateResponse(false, message = "Thẻ chưa được khởi tạo"))
        }

        val msgBytes = runCatching { Base64.getDecoder().decode(req.message) }.getOrNull()
        val sigBytes = runCatching { Base64.getDecoder().decode(req.signature) }.getOrNull()
        if (msgBytes == null || sigBytes == null || !SignatureUtil.verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
            println("[RSA] ZALOPAY CREATE REJECTED: invalid card signature for card #${req.cardId}")
            return@post call.respond(HttpStatusCode.Unauthorized, ZaloPayCreateResponse(false, message = "Chữ ký RSA của thẻ không hợp lệ"))
        }
        val parts = String(msgBytes, Charsets.UTF_8).split(":")
        if (parts.size < 4 || parts[0] != "zalopay_create" || parts[1] != req.cardId.toString() ||
            parts[2].toLongOrNull() != req.amount || !SignatureUtil.isTimestampFresh(parts[3])
        ) {
            println("[RSA] ZALOPAY CREATE REJECTED: message mismatch/expired for card #${req.cardId}")
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayCreateResponse(false, message = "Dữ liệu ký không hợp lệ hoặc đã hết hạn"))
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
        val mac = zaloHmacSha256(rawMac, cfg.key1)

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
        if (orderId.isBlank()) {
            return@get call.respondText("Thiếu mã đơn hàng apptransid", status = HttpStatusCode.BadRequest)
        }
        val statusRes = queryZaloPayAndSyncStatus(cfg, orderId)
        val initialStatus = statusRes?.status ?: "NOT_FOUND"
        val html = """
            <!DOCTYPE html>
            <html lang="vi">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>Thanh toán ZaloPay — Thẻ Công Viên</title>
              <style>
                body { font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, sans-serif; background: #f1f5f9; display: flex; align-items: center; justify-content: center; min-height: 100vh; margin: 0; }
                .card { background: #fff; border-radius: 16px; padding: 36px 32px; max-width: 440px; width: 92%; box-shadow: 0 10px 30px rgba(15,23,42,0.08); text-align: center; }
                .icon { width: 64px; height: 64px; border-radius: 50%; margin: 0 auto 18px; display: flex; align-items: center; justify-content: center; font-size: 30px; }
                .pending { background: #dbeafe; color: #2563eb; }
                .ok { background: #dcfce7; color: #16a34a; }
                .fail { background: #fee2e2; color: #dc2626; }
                h2 { margin: 0 0 8px; color: #0f172a; font-size: 20px; }
                p { margin: 0; color: #475569; font-size: 14px; line-height: 1.5; }
                .order { margin-top: 16px; padding: 8px 12px; background: #f8fafc; border-radius: 8px; font-family: monospace; font-size: 12px; color: #64748b; }
              </style>
            </head>
            <body>
              <div class="card">
                <div id="icon" class="icon ${if (initialStatus == "COMPLETED") "ok" else if (initialStatus == "NOT_FOUND" || initialStatus == "FAILED") "fail" else "pending"}">${if (initialStatus == "COMPLETED") "✓" else if (initialStatus == "NOT_FOUND" || initialStatus == "FAILED") "✕" else "⏳"}</div>
                <h2 id="title">${if (initialStatus == "COMPLETED") "Đã nạp tiền vào thẻ thành công!" else if (initialStatus == "PAID") "Thanh toán ZaloPay thành công!" else if (initialStatus == "PENDING") "Đang xác nhận thanh toán ZaloPay..." else "Không tìm thấy hoặc đơn lỗi"}</h2>
                <p id="desc">${if (initialStatus == "COMPLETED") "Bạn có thể đóng tab này." else if (initialStatus == "PAID") "Đang tự động ghi tiền vào thẻ..." else if (initialStatus == "PENDING") "Vui lòng giữ tab này mở trong giây lát." else "Mã đơn: $orderId"}</p>
                <div class="order">Mã đơn: $orderId</div>
              </div>
              <script>
                const orderId = "$orderId";
                async function poll() {
                  try {
                    const res = await fetch('/payment/zalopay/status/' + encodeURIComponent(orderId));
                    if (!res.ok) return;
                    const data = await res.json();
                    const icon = document.getElementById('icon');
                    const title = document.getElementById('title');
                    const desc = document.getElementById('desc');
                    if (data.status === 'COMPLETED') {
                      icon.className = 'icon ok'; icon.textContent = '✓';
                      title.textContent = 'Đã nạp tiền vào thẻ thành công!';
                      desc.textContent = 'Bạn có thể đóng tab này.';
                      clearInterval(timer);
                    } else if (data.status === 'PAID') {
                      icon.className = 'icon pending'; icon.textContent = '⏳';
                      title.textContent = 'Thanh toán ZaloPay thành công!';
                      desc.textContent = 'Đang tự động ghi tiền vào thẻ...';
                    } else if (data.status === 'FAILED') {
                      icon.className = 'icon fail'; icon.textContent = '✕';
                      title.textContent = 'Thanh toán thất bại';
                      desc.textContent = 'Vui lòng thử lại trên ứng dụng.';
                      clearInterval(timer);
                    }
                  } catch (_) {}
                }
                const timer = setInterval(poll, 1500);
                poll();
              </script>
            </body>
            </html>
        """.trimIndent()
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
        val card = CardDAO.findById(req.cardId)
            ?: return@post call.respond(HttpStatusCode.NotFound, ZaloPayConfirmResponse(false, error = "Không tìm thấy thẻ"))
        if (card.status != "ACTIVE") {
            return@post call.respond(HttpStatusCode.Forbidden, ZaloPayConfirmResponse(false, error = card.lockReason ?: "Thẻ đang bị khóa"))
        }
        if (card.publicKey.isNullOrBlank()) {
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayConfirmResponse(false, error = "Thẻ chưa được khởi tạo"))
        }

        val msgBytes = runCatching { Base64.getDecoder().decode(req.message) }.getOrNull()
        val sigBytes = runCatching { Base64.getDecoder().decode(req.signature) }.getOrNull()
        if (msgBytes == null || sigBytes == null || !SignatureUtil.verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
            println("[RSA] ZALOPAY CONFIRM REJECTED: invalid card signature for card #${req.cardId}")
            return@post call.respond(HttpStatusCode.Unauthorized, ZaloPayConfirmResponse(false, error = "Chữ ký RSA của thẻ không hợp lệ"))
        }
        val parts = String(msgBytes, Charsets.UTF_8).split(":")
        if (parts.size < 4 || parts[0] != "zalopay_confirm" || parts[1] != req.cardId.toString() ||
            parts[2] != req.orderId || !SignatureUtil.isTimestampFresh(parts[3])
        ) {
            println("[RSA] ZALOPAY CONFIRM REJECTED: message mismatch/expired for card #${req.cardId}")
            return@post call.respond(HttpStatusCode.BadRequest, ZaloPayConfirmResponse(false, error = "Dữ liệu ký xác nhận không hợp lệ hoặc đã hết hạn"))
        }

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

            val orderAmount = orderRow[PaymentOrdersTable.amount]
            val zpTransId = orderRow[PaymentOrdersTable.gatewayTransId] ?: "N/A"
            val cardRow = CardTable.select { CardTable.id eq req.cardId }.single()
            val expectedBalance = cardRow[CardTable.balance] + orderAmount
            val finalBalance = req.newBalance.coerceAtLeast(expectedBalance)

            PaymentOrdersTable.update({ PaymentOrdersTable.orderId eq req.orderId }) {
                it[status] = "COMPLETED"
            }
            CardTable.update({ CardTable.id eq req.cardId }) {
                it[balance] = finalBalance
            }
            CardLogsTable.insert {
                it[cardId] = req.cardId
                it[actionType] = "TOPUP"
                it[detail] = "Nạp tiền qua ZaloPay (Mã ZP: $zpTransId)"
                it[amount] = orderAmount
                it[balanceAfter] = finalBalance
                it[createdAt] = LocalDateTime.now()
            }

            val formattedMoney = "%,d".format(req.newBalance).replace(",", ".")
            val dataJson = """{"newMoney":"$formattedMoney đ"}"""
            val adminMsg = buildOperationMessage(SignSensitiveOperationRequest(operation = "update_money", data = dataJson))
            val adminSig = signWithBackendKey(adminMsg)

            println("[RSA] ZALOPAY CONFIRM Card #${req.cardId} order=${req.orderId} ZP=$zpTransId SIGNED update_money OK")
            Pair(
                HttpStatusCode.OK,
                ZaloPayConfirmResponse(
                    success = true,
                    message = Base64.getEncoder().encodeToString(adminMsg),
                    signature = Base64.getEncoder().encodeToString(adminSig),
                    balance = finalBalance,
                    gatewayTransId = zpTransId
                )
            )
        }
        call.respond(result.first, result.second)
    }
}
