package com.example.routes

import com.example.db.*
import com.example.model.*
import com.example.security.*

import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import java.util.Base64

@Serializable
data class VerifyPaymentRequest(
    val cardId: String,
    val amount: Long,
    val newBalance: Long,
    val message: String,
    val signature: String
)

@Serializable
data class VerifyPaymentResponse(
    val success: Boolean,
    val message: String
)

@Serializable
data class VerifyUpdatePinRequest(
    val cardId: String,
    val newPin: String,
    val message: String,
    val signature: String
)

@Serializable
data class VerifyUpdatePinResponse(
    val success: Boolean,
    val message: String
)

fun Route.paymentRoutes() {
    route("/verify-payment") {
        post {
            try {
                val req = call.receive<VerifyPaymentRequest>()
                val cardIdInt = req.cardId.toIntOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest, VerifyPaymentResponse(false, "Invalid card ID"))

                val card = CardDAO.findById(cardIdInt)
                    ?: return@post call.respond(HttpStatusCode.NotFound, VerifyPaymentResponse(false, "Card not found"))

                if (card.publicKey == null) {
                    return@post call.respond(HttpStatusCode.BadRequest, VerifyPaymentResponse(false, "Card not initialized"))
                }

                if (card.status != "ACTIVE") {
                    val reason = card.lockReason ?: "Thẻ đang bị khóa (${card.status})"
                    return@post call.respond(HttpStatusCode.Forbidden, VerifyPaymentResponse(false, reason))
                }

                val messageBytes = Base64.getDecoder().decode(req.message)
                val signatureBytes = Base64.getDecoder().decode(req.signature)

                if (!SignatureUtil.verifyCardSignature(card.publicKey, messageBytes, signatureBytes)) {
                    return@post call.respond(HttpStatusCode.Unauthorized, VerifyPaymentResponse(false, "Invalid signature"))
                }

                val parts = String(messageBytes, Charsets.UTF_8).split(":")
                if (parts.size < 4 || parts[0] != "pay" || parts[1] != req.cardId || parts[2].toLongOrNull() != req.amount ||
                    !SignatureUtil.isTimestampFresh(parts[3])
                ) {
                    return@post call.respond(HttpStatusCode.BadRequest, VerifyPaymentResponse(false, "Message mismatch"))
                }

                call.respond(VerifyPaymentResponse(success = true, message = "Payment verified successfully"))
            } catch (e: Exception) {
                e.printStackTrace()
                call.respond(HttpStatusCode.InternalServerError, VerifyPaymentResponse(false, e.message ?: "Unknown error"))
            }
        }
    }
}

fun Route.updatePinRoutes() {
    route("/verify-update-pin") {
        post {
            try {
                val req = call.receive<VerifyUpdatePinRequest>()
                val cardIdInt = req.cardId.toIntOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest, VerifyUpdatePinResponse(false, "Invalid card ID"))

                val card = CardDAO.findById(cardIdInt)
                    ?: return@post call.respond(HttpStatusCode.NotFound, VerifyUpdatePinResponse(false, "Card not found"))

                if (card.publicKey == null) {
                    return@post call.respond(HttpStatusCode.BadRequest, VerifyUpdatePinResponse(false, "Card not initialized"))
                }

                if (card.status != "ACTIVE") {
                    val reason = card.lockReason ?: "Thẻ đang bị khóa (${card.status})"
                    return@post call.respond(HttpStatusCode.Forbidden, VerifyUpdatePinResponse(false, reason))
                }

                val messageBytes = Base64.getDecoder().decode(req.message)
                val signatureBytes = Base64.getDecoder().decode(req.signature)

                if (!SignatureUtil.verifyCardSignature(card.publicKey, messageBytes, signatureBytes)) {
                    return@post call.respond(HttpStatusCode.Unauthorized, VerifyUpdatePinResponse(false, "Invalid signature"))
                }

                val parts = String(messageBytes, Charsets.UTF_8).split(":")
                if (parts.size < 4 || parts[0] != "update_pin" || parts[1] != req.cardId || parts[2] != req.newPin ||
                    !SignatureUtil.isTimestampFresh(parts[3])
                ) {
                    return@post call.respond(HttpStatusCode.BadRequest, VerifyUpdatePinResponse(false, "Message mismatch"))
                }

                call.respond(VerifyUpdatePinResponse(success = true, message = "PIN update verified successfully"))
            } catch (e: Exception) {
                e.printStackTrace()
                call.respond(HttpStatusCode.InternalServerError, VerifyUpdatePinResponse(false, e.message ?: "Unknown error"))
            }
        }
    }
}
