package com.example.routes

import com.example.security.CardRsaVerifier
import com.example.security.CardVerifyResult
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable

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

fun Route.pinVerifyRoutes() {
    route("/verify-update-pin") {
        post {
            try {
                val req = call.receive<VerifyUpdatePinRequest>()
                val cardIdInt = req.cardId.toIntOrNull()
                    ?: return@post call.respond(HttpStatusCode.BadRequest, VerifyUpdatePinResponse(false, "Invalid card ID"))
                if (!Regex("^\\d{6}$").matches(req.newPin)) {
                    return@post call.respond(HttpStatusCode.BadRequest, VerifyUpdatePinResponse(false, "Mã PIN mới phải gồm đúng 6 chữ số"))
                }

                val verified = CardRsaVerifier.verifyCardSignedAction(
                    cardId = cardIdInt,
                    expectedAction = "update_pin",
                    msgB64 = req.message,
                    sigB64 = req.signature,
                    requireActive = true,
                    expectedParts = 4,
                    replayScope = "VERIFY_UPDATE_PIN"
                )
                if (verified is CardVerifyResult.Fail) {
                    return@post call.respond(verified.status, VerifyUpdatePinResponse(false, verified.error))
                }
                val parts = (verified as CardVerifyResult.Ok).parts
                if (parts[2] != req.newPin) {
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
