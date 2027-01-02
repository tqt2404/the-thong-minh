package com.example.routes

import com.example.db.CardDAO
import com.example.security.CardRsaVerifier
import com.example.security.CardVerifyResult
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable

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

                // Kiểm tra trước trạng thái thẻ để trả kèm status và lockReason chi tiết trong VerifyCardAuthResponse
                val card = CardDAO.findById(cardIdInt)
                    ?: return@post call.respond(HttpStatusCode.NotFound, VerifyCardAuthResponse(false, "Thẻ chưa đăng ký trên hệ thống"))

                if (card.status != "ACTIVE") {
                    val reasonMsg = card.lockReason?.takeIf { it.isNotBlank() } ?: "Thẻ đang ở trạng thái ${card.status}"
                    return@post call.respond(
                        HttpStatusCode.Forbidden,
                        VerifyCardAuthResponse(false, reasonMsg, status = card.status, lockReason = card.lockReason)
                    )
                }

                val verified = CardRsaVerifier.verifyCardSignedAction(
                    cardId = cardIdInt,
                    expectedAction = "auth",
                    msgB64 = req.message,
                    sigB64 = req.signature,
                    requireActive = true,
                    expectedParts = 3,
                    replayScope = "CARD_AUTH"
                )
                if (verified is CardVerifyResult.Fail) {
                    return@post call.respond(verified.status, VerifyCardAuthResponse(false, verified.error))
                }

                call.respond(
                    VerifyCardAuthResponse(
                        success = true,
                        message = "Card authenticated successfully",
                        status = card.status
                    )
                )
            } catch (e: Exception) {
                call.respond(HttpStatusCode.BadRequest, VerifyCardAuthResponse(false, e.message ?: "Lỗi xác thực thẻ"))
            }
        }
    }
}
