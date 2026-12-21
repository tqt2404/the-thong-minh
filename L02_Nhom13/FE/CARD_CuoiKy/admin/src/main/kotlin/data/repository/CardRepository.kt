package data.repository

import data.api.*
import data.api.RetrofitInstance.cardApi
import data.model.SignSensitiveOperationRequest
import data.model.SignSensitiveOperationResponse
import utils.AuthPrefs

class CardRepository(private val api: CardApi) {

    private fun authHeader() = "Bearer ${AuthPrefs.getToken()}"

    suspend fun getBackendPublicKey(): Result<String> {
        val resp = api.getBackendPublicKey(authHeader())
        return if (resp.isSuccessful && resp.body() != null) {
            Result.success(resp.body()!!.publicKey)
        } else {
            Result.failure(Exception(resp.errorBody()?.string() ?: "Unknown error"))
        }
    }

    suspend fun getCards(search: String? = null, status: String? = null): Result<List<CardSummaryDTO>> = runCatching {
        val resp = api.getCards(authHeader(), search, status)
        if (resp.isSuccessful && resp.body() != null) resp.body()!!
        else throw Exception(resp.errorBody()?.string() ?: "Lỗi tải danh sách thẻ")
    }

    suspend fun createCard(): Result<Int> {
        val resp = api.createCard(authHeader())
        return if (resp.isSuccessful && resp.body() != null) {
            Result.success(resp.body()!!.id)
        } else {
            Result.failure(Exception(resp.errorBody()?.string() ?: "Unknown error"))
        }
    }

    suspend fun updatePublicKey(id: Int, publicKey: String): Result<Unit> {
        val resp = api.updatePublicKey(authHeader(), UpdatePublicKeyRequest(id, publicKey))
        return if (resp.isSuccessful && resp.body()?.success == true) {
            Result.success(Unit)
        } else {
            Result.failure(Exception(resp.body()?.error ?: resp.errorBody()?.string() ?: "Unknown error"))
        }
    }

    suspend fun updateProfile(
        id: Int,
        fullName: String? = null,
        phoneNumber: String? = null,
        expiredDate: String? = null,
        mustChangePin: Boolean? = null
    ): Result<Unit> = runCatching {
        val resp = api.updateProfile(
            authHeader(),
            id,
            UpdateCardProfileRequest(fullName, phoneNumber, expiredDate, mustChangePin)
        )
        if (!resp.isSuccessful) throw Exception(resp.errorBody()?.string() ?: "Lỗi cập nhật hồ sơ")
    }

    suspend fun updateAvatar(id: Int, avatarBase64: String): Result<Unit> = runCatching {
        val resp = api.updateAvatar(authHeader(), id, UpdateAvatarRequest(avatarBase64))
        if (!resp.isSuccessful) throw Exception(resp.errorBody()?.string() ?: "Lỗi lưu ảnh lên hệ thống")
    }

    suspend fun getCardAvatar(id: Int): Result<String?> = runCatching {
        val resp = api.getAvatar(authHeader(), id)
        if (resp.isSuccessful && resp.body() != null) resp.body()!!.avatarBase64
        else null
    }

    suspend fun deleteDraftCard(id: Int): Result<Unit> = runCatching {
        api.deleteDraftCard(authHeader(), id)
    }

    suspend fun updateCardStatus(id: Int, status: String, lockReason: String?): Result<Unit> = runCatching {
        val resp = api.updateCardStatus(authHeader(), id, UpdateCardStatusRequest(status, lockReason))
        if (!resp.isSuccessful) throw Exception(resp.errorBody()?.string() ?: "Lỗi cập nhật trạng thái thẻ")
    }

    suspend fun unlockPin(id: Int): Result<Unit> = runCatching {
        val resp = api.unlockPin(authHeader(), id)
        if (!resp.isSuccessful) throw Exception(resp.errorBody()?.string() ?: "Lỗi mở khóa PIN")
    }

    suspend fun topupCard(id: Int, amount: Long, message: String, signature: String): Result<TopupCardResponse> = runCatching {
        val resp = api.topupCard(authHeader(), id, TopupCardRequest(amount, message, signature))
        if (resp.isSuccessful && resp.body() != null) resp.body()!!
        else throw Exception(resp.errorBody()?.string() ?: "Lỗi nạp tiền lên hệ thống")
    }

    suspend fun getCardStatus(id: Int): Result<CardStatusResponse> = runCatching {
        val resp = api.getCardStatus(id)
        if (resp.isSuccessful && resp.body() != null) resp.body()!!
        else throw Exception(resp.errorBody()?.string() ?: "Không tìm thấy thẻ")
    }

    suspend fun getCardHistory(id: Int): Result<List<CardLogDTO>> = runCatching {
        val resp = api.getCardHistory(id)
        if (resp.isSuccessful && resp.body() != null) resp.body()!!
        else throw Exception(resp.errorBody()?.string() ?: "Lỗi tải lịch sử thẻ")
    }

    suspend fun getGames(status: String? = null): Result<List<GameDTO>> = runCatching {
        val resp = api.getGames(status)
        if (resp.isSuccessful && resp.body() != null) resp.body()!!
        else throw Exception(resp.errorBody()?.string() ?: "Lỗi tải trò chơi")
    }

    suspend fun createGame(req: GameUpsertRequest): Result<Int> = runCatching {
        val resp = api.createGame(authHeader(), req)
        if (resp.isSuccessful && resp.body() != null) resp.body()!!.id
        else throw Exception(resp.errorBody()?.string() ?: "Lỗi thêm trò chơi")
    }

    suspend fun updateGame(id: Int, req: GameUpsertRequest): Result<Unit> = runCatching {
        val resp = api.updateGame(authHeader(), id, req)
        if (!resp.isSuccessful) throw Exception(resp.errorBody()?.string() ?: "Lỗi cập nhật trò chơi")
    }

    suspend fun deleteGame(id: Int): Result<Unit> = runCatching {
        val resp = api.deleteGame(authHeader(), id)
        if (!resp.isSuccessful) throw Exception(resp.errorBody()?.string() ?: "Lỗi xóa trò chơi")
    }

    suspend fun getAdminStats(): Result<AdminStatsResponse> = runCatching {
        val resp = api.getAdminStats(authHeader())
        if (resp.isSuccessful && resp.body() != null) resp.body()!!
        else throw Exception(resp.errorBody()?.string() ?: "Lỗi tải thống kê")
    }

    suspend fun signSensitiveOperation(token: String, req: SignSensitiveOperationRequest): SignSensitiveOperationResponse {
        return cardApi.signSensitiveOperation("Bearer $token", req)
    }
}
