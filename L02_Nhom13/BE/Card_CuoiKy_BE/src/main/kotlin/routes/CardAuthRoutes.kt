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
data class VerifyCardAuthRequest(
    val cardId: String,
    val message: String,
    val signature: String
)

@Serializable
data class VerifyCardAuthResponse(
    val success: Boolean,
    val message: String,
    val status: String? = null,
    val lockReason: String? = null
)

fun Route.cardAuthRoutes() {
    route("/verify-card-auth") {
        post {
            try {
                val req = call.receive<VerifyCardAuthRequest>()
                val cardIdInt = req.cardId.toIntOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest, VerifyCardAuthResponse(false, "Invalid card ID"))

                val card = CardDAO.findById(cardIdInt)
                    ?: return@post call.respond(HttpStatusCode.NotFound, VerifyCardAuthResponse(false, "Card not found"))

                if (card.publicKey == null) {
                    return@post call.respond(HttpStatusCode.BadRequest, VerifyCardAuthResponse(false, "Card not initialized"))
                }

                if (card.status != "ACTIVE") {
                    val reasonMsg = card.lockReason?.takeIf { it.isNotBlank() } ?: "Thẻ đang ở trạng thái ${card.status}"
                    return@post call.respond(
                        HttpStatusCode.Forbidden,
                        VerifyCardAuthResponse(false, reasonMsg, status = card.status, lockReason = card.lockReason)
                    )
                }

                val messageBytes = Base64.getDecoder().decode(req.message)
                val signatureBytes = Base64.getDecoder().decode(req.signature)

                val isValid = SignatureUtil.verifyCardSignature(card.publicKey, messageBytes, signatureBytes)
                if (!isValid) {
                    return@post call.respond(HttpStatusCode.Unauthorized, VerifyCardAuthResponse(false, "Invalid signature"))
                }

                val messageStr = String(messageBytes, Charsets.UTF_8)
                val parts = messageStr.split(":")
                if (parts.size < 3 || parts[0] != "auth" || parts[1] != req.cardId || !SignatureUtil.isTimestampFresh(parts[2])) {
                    return@post call.respond(HttpStatusCode.BadRequest, VerifyCardAuthResponse(false, "Invalid message format"))
                }

                call.respond(
                    VerifyCardAuthResponse(
                        success = true,
                        message = "Card authenticated successfully",
                        status = card.status
                    )
                )
            } catch (e: Exception) {
                e.printStackTrace()
                call.respond(HttpStatusCode.InternalServerError, VerifyCardAuthResponse(false, e.message ?: "Unknown error"))
            }
        }
    }
}
