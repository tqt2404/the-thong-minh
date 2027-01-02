package com.example.routes

import com.example.db.*
import com.example.model.*
import com.example.security.*

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.sql.select
import org.jetbrains.exposed.sql.transactions.transaction
import org.jetbrains.exposed.sql.update
import java.security.interfaces.RSAPublicKey
import java.util.Base64

data class UpdatePublicKeyRequest(val id: Int, val publicKey: String)
data class BackendPublicKeyResponse(val publicKey: String)

data class AuthorizeAdminChipCommandRequest(
    val operation: String,
    val data: String,
    val cardId: Int? = null,
    val cardMessage: String? = null,
    val cardSignature: String? = null
)

data class AuthorizeAdminChipCommandResponse(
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

fun Route.cardRoutes() {
    authenticate("auth-jwt") {

        get("/backend-public-key") {
            if (!call.hasAdminJwt()) {
                return@get call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val pubKey = BackendRsaKeyUtil.loadPublicKey() as RSAPublicKey
            val modulus = pubKey.modulus.toByteArray()
            val exponent = pubKey.publicExponent.toByteArray()
            val modulusHex = modulus.joinToString("") { "%02X".format(it) }
            val exponentHex = exponent.joinToString("") { "%02X".format(it) }
            val formatted = "${modulus.size}:$modulusHex:${exponent.size}:$exponentHex"
            call.respond(BackendPublicKeyResponse(formatted))
        }

        get("/cards") {
            if (!call.hasAdminJwt()) {
                return@get call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val search = call.request.queryParameters["search"]
            val status = call.request.queryParameters["status"]
            val cards = CardDAO.findAll(search, status).map { it.toSummaryDTO() }
            call.respond(cards)
        }

        post("/cards") {
            if (!call.hasAdminJwt()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = CardDAO.createDraftCard()
            call.respond(mapOf("id" to id))
        }

        put("/cards") {
            if (!call.hasAdminJwt()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val request = call.receive<UpdatePublicKeyRequest>()
            if (request.publicKey.isBlank() || request.publicKey.length % 2 != 0 ||
                !Regex("^[0-9A-Fa-f]+$").matches(request.publicKey)
            ) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Public key không hợp lệ"))
            }
            val updated = CardDAO.bindInitialPublicKey(request.id, request.publicKey)
            if (updated) {
                call.respond(HttpStatusCode.OK, mapOf("success" to true))
            } else {
                call.respond(HttpStatusCode.Conflict, mapOf("error" to "Thẻ không tồn tại hoặc đã được khởi tạo trước đó"))
            }
        }

        put("/cards/{id}/profile") {
            if (!call.hasAdminJwt()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.intIdParam()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val req = call.receive<UpdateCardProfileRequest>()
            if (req.fullName == null && req.phoneNumber == null && req.expiredDate == null && req.mustChangePin == null) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Không có trường nào cần cập nhật"))
            }
            if (req.fullName != null && (req.fullName.isBlank() || req.fullName.trim().length > 100)) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Họ tên không hợp lệ (1–100 ký tự)"))
            }
            if (req.phoneNumber != null && !Regex("^(03|05|07|08|09)\\d{8}$").matches(req.phoneNumber)) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Số điện thoại không hợp lệ (10 số, đầu 03/05/07/08/09)"))
            }
            if (req.expiredDate != null && req.expiredDate != "-") {
                val parsed = runCatching { java.time.LocalDate.parse(req.expiredDate) }.getOrNull()
                if (parsed == null) {
                    return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Ngày hết hạn không hợp lệ (yyyy-MM-dd)"))
                }
            }
            val ok = CardDAO.updateProfile(
                id = id,
                fullName = req.fullName?.trim(),
                phoneNumber = req.phoneNumber,
                expiredDate = req.expiredDate,
                mustChangePin = req.mustChangePin,
                adminId = call.adminJwtId()
            )
            if (ok) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        }

        put("/cards/{id}/avatar") {
            if (!call.hasAdminJwt()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.intIdParam()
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
            if (!call.hasAdminJwt()) {
                return@get call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.intIdParam()
                ?: return@get call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            call.respond(AvatarResponse(CardDAO.getAvatar(id)))
        }

        delete("/cards/{id}") {
            if (!call.hasAdminJwt()) {
                return@delete call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.intIdParam()
                ?: return@delete call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val deleted = CardDAO.deleteDraftCard(id)
            if (deleted) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Only uninitialized draft cards can be deleted"))
        }

        put("/cards/{id}/status") {
            if (!call.hasAdminJwt()) {
                return@put call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.intIdParam()
                ?: return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val req = call.receive<UpdateCardStatusRequest>()
            if (req.status !in listOf("ACTIVE", "LOCKED")) {
                return@put call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid status (ACTIVE or LOCKED)"))
            }
            val ok = CardDAO.updateStatus(id, req.status, req.lockReason, adminId = call.adminJwtId())
            if (ok) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        }

        post("/cards/{id}/unlock-pin") {
            if (!call.hasAdminJwt()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.intIdParam()
                ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val ok = CardDAO.unlockCardAndRequirePinChange(id, adminId = call.adminJwtId())
            if (ok) call.respond(mapOf("success" to true))
            else call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
        }

        post("/cards/{id}/topup") {
            if (!call.hasAdminJwt()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val id = call.intIdParam()
                ?: return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Invalid card ID"))
            val req = call.receive<TopupCardRequest>()
            if (req.amount !in 1L..50_000_000L) {
                return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Số tiền nạp phải từ 1 đến 50.000.000 đ"))
            }
            val verified = CardRsaVerifier.verifyCardSignedAction(
                cardId = id,
                expectedAction = "topup",
                msgB64 = req.message,
                sigB64 = req.signature,
                requireActive = true,
                expectedParts = 4,
                replayScope = "TOPUP"
            )
            if (verified is CardVerifyResult.Fail) {
                return@post call.respond(verified.status, mapOf("error" to verified.error))
            }
            val parts = (verified as CardVerifyResult.Ok).parts
            if (parts[2].toLongOrNull() != req.amount) {
                println("[RSA] TOPUP REJECTED: amount mismatch for card #$id")
                return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Số tiền ký không khớp"))
            }
            println("[RSA] TOPUP Card #$id verified OK (${req.amount} VND)")

            val currentAdminId = call.adminJwtId()
            val newBal = transaction {
                val row = CardTable.select { CardTable.id eq id }.singleOrNull()
                    ?: return@transaction null
                val updatedBalance = row[CardTable.balance] + req.amount
                CardTable.update({ CardTable.id eq id }) {
                    it[balance] = updatedBalance
                }
                insertCardLog(id, "TOPUP", "Nạp tiền tại quầy", req.amount, updatedBalance, adminId = currentAdminId)
                updatedBalance
            }

            if (newBal != null) {
                call.respond(TopupCardResponse(success = true, balance = newBal))
            } else {
                call.respond(HttpStatusCode.NotFound, mapOf("error" to "Card not found"))
            }
        }

        post("/sign-sensitive") {
            if (!call.hasAdminJwt()) {
                return@post call.respond(HttpStatusCode.Forbidden, "You don't have admin permission")
            }
            val req = call.receive<AuthorizeAdminChipCommandRequest>()
            when (req.operation) {
                "update_money" -> {
                    val cardId = req.cardId
                        ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Thiếu ID thẻ đang cắm"))
                    val verified = CardRsaVerifier.verifyCardSignedAction(
                        cardId = cardId,
                        expectedAction = "topup",
                        msgB64 = req.cardMessage,
                        sigB64 = req.cardSignature,
                        requireActive = true,
                        expectedParts = 4,
                        replayScope = "SIGN-SENSITIVE update_money"
                    )
                    if (verified is CardVerifyResult.Fail) {
                        return@post call.respond(verified.status, mapOf("error" to verified.error))
                    }
                    val parts = (verified as CardVerifyResult.Ok).parts
                    val signedAmount = parts[2].toLongOrNull()
                    if (signedAmount == null || signedAmount !in 1L..50_000_000L) {
                        return@post call.respond(HttpStatusCode.BadRequest, mapOf("error" to "Số tiền đã ký không hợp lệ"))
                    }
                    println("[RSA] SIGN-SENSITIVE update_money VERIFIED for card #$cardId (+$signedAmount VND)")
                }
                "update_expired" -> {
                    val cardId = req.cardId
                        ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Thiếu ID thẻ đang cắm"))
                    val verified = CardRsaVerifier.verifyCardSignedAction(
                        cardId = cardId,
                        expectedAction = "update_expired",
                        msgB64 = req.cardMessage,
                        sigB64 = req.cardSignature,
                        requireActive = true,
                        expectedParts = 4,
                        replayScope = "SIGN-SENSITIVE update_expired"
                    )
                    if (verified is CardVerifyResult.Fail) {
                        return@post call.respond(verified.status, mapOf("error" to verified.error))
                    }
                    println("[RSA] SIGN-SENSITIVE update_expired VERIFIED for card #$cardId")
                }
                "update_info" -> {
                    val cardId = req.cardId
                        ?: return@post call.respond(HttpStatusCode.Unauthorized, mapOf("error" to "Thiếu ID thẻ đang cắm"))
                    val verified = CardRsaVerifier.verifyCardSignedAction(
                        cardId = cardId,
                        expectedAction = "update_info",
                        msgB64 = req.cardMessage,
                        sigB64 = req.cardSignature,
                        requireActive = true,
                        expectedParts = 3,
                        replayScope = "SIGN-SENSITIVE update_info"
                    )
                    if (verified is CardVerifyResult.Fail) {
                        return@post call.respond(verified.status, mapOf("error" to verified.error))
                    }
                    println("[RSA] SIGN-SENSITIVE update_info VERIFIED for card #$cardId")
                }
            }
            val commandBytes = buildAdminChipCommandPayload(req.operation, req.data)
            val sigBytes = BackendRsaKeyUtil.signAdminCommand(commandBytes)
            println("[RSA] BACKEND SIGNED operation='${req.operation}' | sigLen=${sigBytes.size}")
            call.respond(
                AuthorizeAdminChipCommandResponse(
                    message = Base64.getEncoder().encodeToString(commandBytes),
                    signature = Base64.getEncoder().encodeToString(sigBytes)
                )
            )
        }
    }
}

fun buildAdminChipCommandPayload(operation: String, dataJson: String): ByteArray {
    val adminRoleFlag: Byte = 0x01
    val operationBytes = operation.toByteArray(Charsets.UTF_8)
    val dataBytes = dataJson.toByteArray(Charsets.UTF_8)
    return operationBytes + dataBytes + byteArrayOf(adminRoleFlag)
}
