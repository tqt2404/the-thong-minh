package data.model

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