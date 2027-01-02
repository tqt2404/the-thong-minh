package data.api

import data.model.AuthorizeAdminChipCommandRequest
import data.model.AuthorizeAdminChipCommandResponse
import retrofit2.Response
import retrofit2.http.*

data class CreatedIdResponse(val id: Int)
data class UpdatePublicKeyRequest(val id: Int, val publicKey: String)
data class ApiResponse(val success: Boolean, val error: String? = null)
data class BackendPublicKeyResponse(val publicKey: String)

data class CardSummaryDTO(
    val id: Int,
    val fullName: String? = null,
    val phoneNumber: String? = null,
    val balance: Long = 0L,
    val expiredDate: String? = null,
    val isInside: Boolean = false,
    val status: String = "ACTIVE",
    val lockReason: String? = null,
    val mustChangePin: Boolean = true
)

data class UpdateCardProfileRequest(
    val fullName: String? = null,
    val phoneNumber: String? = null,
    val expiredDate: String? = null,
    val mustChangePin: Boolean? = null
)

data class UpdateCardStatusRequest(
    val status: String,
    val lockReason: String? = null
)

data class TopupCardRequest(
    val amount: Long,
    val message: String? = null,
    val signature: String? = null
)
data class TopupCardResponse(
    val success: Boolean,
    val balance: Long
)

data class UpdateAvatarRequest(val avatarBase64: String)
data class AvatarResponse(val avatarBase64: String? = null)

data class CardStatusResponse(
    val id: Int,
    val fullName: String? = null,
    val status: String,
    val lockReason: String? = null,
    val mustChangePin: Boolean,
    val balance: Long,
    val expiredDate: String? = null,
    val isInside: Boolean
)

data class CardLogDTO(
    val id: Int,
    val cardId: Int,
    val actionType: String,
    val detail: String,
    val amount: Long,
    val balanceAfter: Long,
    val createdAt: String
)

data class GameDTO(
    val id: Int,
    val name: String,
    val pricePerTurn: Long,
    val status: String
)

data class GameUpsertRequest(
    val name: String,
    val pricePerTurn: Long,
    val status: String = "ACTIVE"
)

data class GameStatDTO(
    val gameId: Int,
    val name: String,
    val status: String,
    val pricePerTurn: Long,
    val playCount: Int,
    val revenue: Long
)

data class AdminStatsResponse(
    val totalCards: Int,
    val activeCards: Int,
    val lockedCards: Int,
    val insidePark: Int,
    val totalTopup: Long,
    val totalServiceRevenue: Long,
    val gameStats: List<GameStatDTO>
)

interface CardApi {
    @GET("/backend-public-key")
    suspend fun getBackendPublicKey(@Header("Authorization") token: String): Response<BackendPublicKeyResponse>

    @GET("/cards")
    suspend fun getCards(
        @Header("Authorization") token: String,
        @Query("search") search: String? = null,
        @Query("status") status: String? = null
    ): Response<List<CardSummaryDTO>>

    @POST("/cards")
    suspend fun createCard(@Header("Authorization") token: String): Response<CreatedIdResponse>

    @PUT("/cards")
    suspend fun updatePublicKey(
        @Header("Authorization") token: String,
        @Body request: UpdatePublicKeyRequest
    ): Response<ApiResponse>

    @PUT("/cards/{id}/profile")
    suspend fun updateProfile(
        @Header("Authorization") token: String,
        @Path("id") id: Int,
        @Body request: UpdateCardProfileRequest
    ): Response<ApiResponse>

    @PUT("/cards/{id}/avatar")
    suspend fun updateAvatar(
        @Header("Authorization") token: String,
        @Path("id") id: Int,
        @Body request: UpdateAvatarRequest
    ): Response<ApiResponse>

    @GET("/cards/{id}/avatar")
    suspend fun getAvatar(
        @Header("Authorization") token: String,
        @Path("id") id: Int
    ): Response<AvatarResponse>

    @DELETE("/cards/{id}")
    suspend fun deleteDraftCard(
        @Header("Authorization") token: String,
        @Path("id") id: Int
    ): Response<ApiResponse>

    @PUT("/cards/{id}/status")
    suspend fun updateCardStatus(
        @Header("Authorization") token: String,
        @Path("id") id: Int,
        @Body request: UpdateCardStatusRequest
    ): Response<ApiResponse>

    @POST("/cards/{id}/unlock-pin")
    suspend fun unlockPin(
        @Header("Authorization") token: String,
        @Path("id") id: Int
    ): Response<ApiResponse>

    @POST("/cards/{id}/topup")
    suspend fun topupCard(
        @Header("Authorization") token: String,
        @Path("id") id: Int,
        @Body request: TopupCardRequest
    ): Response<TopupCardResponse>

    @GET("/cards/{id}/status")
    suspend fun getCardStatus(@Path("id") id: Int): Response<CardStatusResponse>

    @GET("/cards/{id}/history")
    suspend fun getCardHistory(@Path("id") id: Int): Response<List<CardLogDTO>>

    @GET("/games")
    suspend fun getGames(@Query("status") status: String? = null): Response<List<GameDTO>>

    @POST("/games")
    suspend fun createGame(
        @Header("Authorization") token: String,
        @Body request: GameUpsertRequest
    ): Response<CreatedIdResponse>

    @PUT("/games/{id}")
    suspend fun updateGame(
        @Header("Authorization") token: String,
        @Path("id") id: Int,
        @Body request: GameUpsertRequest
    ): Response<ApiResponse>

    @DELETE("/games/{id}")
    suspend fun deleteGame(
        @Header("Authorization") token: String,
        @Path("id") id: Int
    ): Response<ApiResponse>

    @GET("/admin/stats")
    suspend fun getAdminStats(@Header("Authorization") token: String): Response<AdminStatsResponse>

    @POST("/sign-sensitive")
    suspend fun requestBackendSignedChipCommand(
        @Header("Authorization") token: String,
        @Body req: AuthorizeAdminChipCommandRequest
    ): AuthorizeAdminChipCommandResponse
}
