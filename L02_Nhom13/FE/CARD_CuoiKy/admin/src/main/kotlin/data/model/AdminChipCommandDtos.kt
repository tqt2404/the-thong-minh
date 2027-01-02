package data.model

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
