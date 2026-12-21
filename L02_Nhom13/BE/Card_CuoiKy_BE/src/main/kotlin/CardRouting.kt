package com.example

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.insert
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.security.Signature
import java.security.interfaces.RSAPublicKey
import java.time.LocalDateTime
import java.util.Base64

data class UpdatePublicKeyRequest(val id: Int, val publicKey: String)
data class BackendPublicKeyResponse(val publicKey: String)

data class SignSensitiveOperationRequest(
    val operation: String,
    val data: String,
    val cardId: Int? = null,
    val cardMessage: String? = null,
    val cardSignature: String? = null
)

data class SignSensitiveOperationResponse(
    val message: String,
    val signature: String
)

@Serializable
data class UpdateCardProfileRequest(
    val fullName: String? = null,
    val phoneNumber: String? = null,
    val expiredDate: String? = null,
    val mustChangePin: Boolean? = null
)

@Serializable
data class UpdateAvatarRequest(val avatarBase64: String)

@Serializable
data class AvatarResponse(val avatarBase64: String? = null)

@Serializable
data class UpdateCardStatusRequest(
    val status: String,
    val lockReason: String? = null
)

@Serializable
data class TopupCardRequest(
    val amount: Long,
    val message: String? = null,
    val signature: String? = null
)

@Serializable
data class TopupCardResponse(
    val success: Boolean,
    val balance: Long
)

private fun ApplicationCall.isAdminRole(): Boolean {
    val principal = principal<JWTPrincipal>() ?: return false
    return principal.payload.getClaim("role").asString() == "admin"
}

fun Route.cardRoutes() {
    authenticate("auth-jwt") {

        get("/backend-public-key") {
            if (!call.isAdminRole()) {
                return@get call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val pubKey = KeyUtil.getPublicKey() as RSAPublicKey
            val modulus = pubKey.modulus.toByteArray()
            val exponent = pubKey.publicExponent.toByteArray()
            val modulusHex = modulus.joinToString("") { "%02X".format(it) }
            val exponentHex = exponent.joinToString("") { "%02X".format(it) }
            val formatted = "${modulus.size}:$modulusHex:${exponent.size}:$exponentHex"
            call.respond(BackendPublicKeyResponse(formatted))
        }

        get("/cards") {
            if (!call.isAdminRole()) {
                return@get call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val search = call.request.queryParameters["search"]
            val status = call.request.queryParameters["status"]
            val cards = CardDAO.findAll(search, status).map { it.toSummaryDTO() }
            call.respond(cards)
        }

        post("/cards") {
            if (!call.isAdminRole()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = CardDAO.createCard()
            call.respond(mapOf("id" to id))
        }

        put("/cards") {
            if (!call.isAdminRole()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val request = call.receive<UpdatePublicKeyRequest>()
            val updated = CardDAO.updatePublicKey(request.id, request.publicKey)
            if (updated) {
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
            }
        }

        put("/cards/{id}/profile") {
            if (!call.isAdminRole()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val req = call.receive<UpdateCardProfileRequest>()
            if (req.fullName != null && req.fullName.isBlank()) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Họ tên không được để trống"))
            }
            if (req.phoneNumber != null && !Regex("^(03|05|07|08|09)\\d{8}$").matches(req.phoneNumber)) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Số điện thoại không hợp lệ (10 số, đầu 03/05/07/08/09)"))
            }
            if (req.expiredDate != null && req.expiredDate != "-" &&
                runCatching { java.time.LocalDate.parse(req.expiredDate.take(10)) }.isFailure
            ) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Ngày hết hạn không hợp lệ (yyyy-MM-dd)"))
            }
            val ok = CardDAO.updateProfile(
                id = id,
                fullName = req.fullName,
                phoneNumber = req.phoneNumber,
                expiredDate = req.expiredDate,
                mustChangePin = req.mustChangePin
            )
            if (ok) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        }

        put("/cards/{id}/avatar") {
            if (!call.isAdminRole()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val req = call.receive<UpdateAvatarRequest>()
            val raw = runCatching { Base64.getDecoder().decode(req.avatarBase64) }.getOrNull()
            if (raw == null || raw.isEmpty() || raw.size > 8192) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Ảnh không hợp lệ (Base64, tối đa 8192 bytes)"))
            }
            if (CardDAO.updateAvatar(id, req.avatarBase64)) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        }

        get("/cards/{id}/avatar") {
            if (!call.isAdminRole()) {
                return@get call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            call.respond(AvatarResponse(CardDAO.getAvatar(id)))
        }

        delete("/cards/{id}") {
            if (!call.isAdminRole()) {
                return@delete call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@delete call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val deleted = CardDAO.deleteDraftCard(id)
            if (deleted) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Only uninitialized draft cards can be deleted"))
        }

        put("/cards/{id}/status") {
            if (!call.isAdminRole()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val req = call.receive<UpdateCardStatusRequest>()
            if (req.status !in listOf("ACTIVE", "LOCKED")) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid status (ACTIVE or LOCKED)"))
            }
            val ok = CardDAO.updateStatus(id, req.status, req.lockReason)
            if (ok) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        }

        post("/cards/{id}/unlock-pin") {
            if (!call.isAdminRole()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val ok = CardDAO.unlockPin(id)
            if (ok) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        }

        post("/cards/{id}/topup") {
            if (!call.isAdminRole()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.parameters["id"]?.toIntOrNull()
                ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val req = call.receive<TopupCardRequest>()
            if (req.amount <= 0L) {
                return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Amount must be > 0"))
            }
            val card = CardDAO.findById(id)
                ?: return@post call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
            if (card.publicKey.isNullOrBlank() || req.message.isNullOrBlank() || req.signature.isNullOrBlank()) {
                println("[RSA] TOPUP REJECTED: missing card RSA signature for card #$id")
                return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Thiếu chữ ký RSA của thẻ khi nạp tiền"))
            }
            val msgBytes = runCatching { Base64.getDecoder().decode(req.message) }.getOrNull()
            val sigBytes = runCatching { Base64.getDecoder().decode(req.signature) }.getOrNull()
            if (msgBytes == null || sigBytes == null || !SignatureUtil.verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
                println("[RSA] TOPUP REJECTED: invalid card RSA signature for card #$id")
                return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Chữ ký RSA của thẻ không hợp lệ"))
            }
            val parts = String(msgBytes, Charsets.UTF_8).split(":")
            if (parts.size < 4 || parts[0] != "topup" || parts[1] != id.toString() ||
                parts[2].toLongOrNull() != req.amount || !SignatureUtil.isTimestampFresh(parts[3])
            ) {
                println("[RSA] TOPUP REJECTED: message mismatch or expired for card #$id")
                return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Dữ liệu ký nạp tiền không hợp lệ hoặc đã hết hạn"))
            }
            println("[RSA] TOPUP Card #$id verified OK (${req.amount} VND)")

            val newBal = transaction {
                val row = CardTable.select { CardTable.id eq id }.singleOrNull()
                    ?: return@transaction null
                val updatedBalance = row[CardTable.balance] + req.amount
                CardTable.update({ CardTable.id eq id }) {
                    it[balance] = updatedBalance
                }
                CardLogsTable.insert {
                    it[cardId] = id
                    it[actionType] = "TOPUP"
                    it[detail] = "Nạp tiền tại quầy"
                    it[amount] = req.amount
                    it[balanceAfter] = updatedBalance
                    it[createdAt] = LocalDateTime.now()
                }
                updatedBalance
            }

            if (newBal != null) {
                call.respond(TopupCardResponse(success = true, balance = newBal))
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
            }
        }

        post("/sign-sensitive") {
            if (!call.isAdminRole()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val req = call.receive<SignSensitiveOperationRequest>()
            if (req.operation == "update_money") {
                val cardId = req.cardId
                val card = cardId?.let { CardDAO.findById(it) }
                if (card == null || card.publicKey.isNullOrBlank() ||
                    req.cardMessage.isNullOrBlank() || req.cardSignature.isNullOrBlank()
                ) {
                    println("[RSA] SIGN-SENSITIVE update_money REJECTED: missing card RSA signature")
                    return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Thiếu chữ ký RSA của thẻ đang cắm"))
                }
                val msgBytes = runCatching { Base64.getDecoder().decode(req.cardMessage) }.getOrNull()
                val sigBytes = runCatching { Base64.getDecoder().decode(req.cardSignature) }.getOrNull()
                if (msgBytes == null || sigBytes == null || !SignatureUtil.verifyCardSignature(card.publicKey, msgBytes, sigBytes)) {
                    println("[RSA] SIGN-SENSITIVE update_money REJECTED: invalid signature for card #$cardId")
                    return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Chữ ký RSA của thẻ không hợp lệ"))
                }
                val parts = String(msgBytes, Charsets.UTF_8).split(":")
                if (parts.size < 4 || parts[0] != "topup" || parts[1] != cardId.toString() || !SignatureUtil.isTimestampFresh(parts[3])) {
                    println("[RSA] SIGN-SENSITIVE update_money REJECTED: message mismatch/expired for card #$cardId")
                    return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Dữ liệu ký nạp tiền không hợp lệ hoặc đã hết hạn"))
                }
                println("[RSA] SIGN-SENSITIVE update_money VERIFIED for card #$cardId")
            }
            val message = buildOperationMessage(req)
            val sigBytes = signWithBackendKey(message)
            println("[RSA] BACKEND SIGNED operation='${req.operation}' | sigLen=${sigBytes.size}")
            call.respond(
                SignSensitiveOperationResponse(
                    message = Base64.getEncoder().encodeToString(message),
                    signature = Base64.getEncoder().encodeToString(sigBytes)
                )
            )
        }
    }
}

fun buildOperationMessage(req: SignSensitiveOperationRequest): ByteArray {
    val role: Byte = 0x01
    val operationBytes = req.operation.toByteArray(Charsets.UTF_8)
    val dataBytes = req.data.toByteArray(Charsets.UTF_8)
    return operationBytes + dataBytes + byteArrayOf(role)
}

fun signWithBackendKey(message: ByteArray): ByteArray {
    val privateKey = KeyUtil.getPrivateKey()
    val signature = Signature.getInstance("SHA1withRSA")
    signature.initSign(privateKey)
    signature.update(message)
    return signature.sign()
}
