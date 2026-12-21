package data.api

import io.ktor.client.*
import io.ktor.client.call.*
import io.ktor.client.request.*
import io.ktor.http.*
import kotlinx.serialization.Serializable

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

@Serializable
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

@Serializable
data class PinChangedRequest(
    val newPin: String,
    val message: String,
    val signature: String
)

@Serializable
data class GateActionRequest(
    val cardId: Int,
    val feeCharged: Long = 0L,
    val isMonthlyPass: Boolean = false,
    val message: String? = null,
    val signature: String? = null
)

@Serializable
data class GateActionResponse(
    val success: Boolean,
    val message: String,
    val balance: Long = 0L
)

@Serializable
data class BuyMonthlyPassRequest(
    val cardId: Int,
    val amount: Long,
    val expiredDate: String,
    val months: Int = 1,
    val message: String,
    val signature: String
)

@Serializable
data class GameDTO(
    val id: Int,
    val name: String,
    val pricePerTurn: Long,
    val status: String
)

@Serializable
data class PlayGameRequest(
    val cardId: Int,
    val amount: Long,
    val newBalance: Long,
    val message: String,
    val signature: String
)

@Serializable
data class PlayGameResponse(
    val success: Boolean,
    val message: String,
    val balance: Long = 0L
)

@Serializable
data class CardLogDTO(
    val id: Int,
    val cardId: Int,
    val actionType: String,
    val detail: String,
    val amount: Long,
    val balanceAfter: Long,
    val createdAt: String
)

@Serializable
data class ZaloPayCreateRequest(
    val cardId: Int,
    val amount: Long,
    val message: String,
    val signature: String
)

@Serializable
data class ZaloPayCreateResponse(
    val success: Boolean,
    val orderId: String? = null,
    val payUrl: String? = null,
    val message: String? = null
)

@Serializable
data class ZaloPayStatusResponse(
    val orderId: String,
    val status: String,
    val amount: Long,
    val gatewayTransId: String? = null
)

@Serializable
data class ZaloPayConfirmRequest(
    val orderId: String,
    val cardId: Int,
    val newBalance: Long,
    val message: String,
    val signature: String
)

@Serializable
data class ZaloPayConfirmResponse(
    val success: Boolean,
    val message: String = "",
    val signature: String = "",
    val balance: Long = 0L,
    val gatewayTransId: String? = null,
    val error: String? = null
)

interface CardApi {
    suspend fun verifyPayment(request: VerifyPaymentRequest): VerifyPaymentResponse
    suspend fun verifyUpdatePin(request: VerifyUpdatePinRequest): VerifyUpdatePinResponse
    suspend fun verifyCardAuth(request: VerifyCardAuthRequest): VerifyCardAuthResponse
    suspend fun getCardStatus(cardId: Int): CardStatusResponse
    suspend fun markPinLocked(cardId: Int)
    suspend fun markPinChanged(cardId: Int, request: PinChangedRequest)
    suspend fun gateEntry(request: GateActionRequest): GateActionResponse
    suspend fun gateExit(request: GateActionRequest): GateActionResponse
    suspend fun buyMonthlyPass(request: BuyMonthlyPassRequest): GateActionResponse
    suspend fun getActiveGames(): List<GameDTO>
    suspend fun playGame(gameId: Int, request: PlayGameRequest): PlayGameResponse
    suspend fun getCardHistory(cardId: Int): List<CardLogDTO>
    suspend fun createZaloPayOrder(request: ZaloPayCreateRequest): ZaloPayCreateResponse
    suspend fun getZaloPayStatus(orderId: String): ZaloPayStatusResponse
    suspend fun confirmZaloPayOrder(request: ZaloPayConfirmRequest): ZaloPayConfirmResponse
}

class CardApiImpl(private val client: HttpClient, private val baseUrl: String) : CardApi {
    override suspend fun verifyPayment(request: VerifyPaymentRequest): VerifyPaymentResponse {
        return client.post("$baseUrl/verify-payment") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun verifyUpdatePin(request: VerifyUpdatePinRequest): VerifyUpdatePinResponse {
        return client.post("$baseUrl/verify-update-pin") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun verifyCardAuth(request: VerifyCardAuthRequest): VerifyCardAuthResponse {
        return client.post("$baseUrl/verify-card-auth") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun getCardStatus(cardId: Int): CardStatusResponse {
        return client.get("$baseUrl/cards/$cardId/status").body()
    }

    override suspend fun markPinLocked(cardId: Int) {
        client.post("$baseUrl/cards/$cardId/pin-locked")
    }

    override suspend fun markPinChanged(cardId: Int, request: PinChangedRequest) {
        client.post("$baseUrl/cards/$cardId/pin-changed") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }
    }

    override suspend fun gateEntry(request: GateActionRequest): GateActionResponse {
        return client.post("$baseUrl/gate/entry") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun gateExit(request: GateActionRequest): GateActionResponse {
        return client.post("$baseUrl/gate/exit") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun buyMonthlyPass(request: BuyMonthlyPassRequest): GateActionResponse {
        return client.post("$baseUrl/monthly-pass/buy") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun getActiveGames(): List<GameDTO> {
        return client.get("$baseUrl/games?status=ACTIVE").body()
    }

    override suspend fun playGame(gameId: Int, request: PlayGameRequest): PlayGameResponse {
        return client.post("$baseUrl/games/$gameId/play") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun getCardHistory(cardId: Int): List<CardLogDTO> {
        return client.get("$baseUrl/cards/$cardId/history").body()
    }

    override suspend fun createZaloPayOrder(request: ZaloPayCreateRequest): ZaloPayCreateResponse {
        return client.post("$baseUrl/payment/zalopay/create") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }

    override suspend fun getZaloPayStatus(orderId: String): ZaloPayStatusResponse {
        return client.get("$baseUrl/payment/zalopay/status/$orderId").body()
    }

    override suspend fun confirmZaloPayOrder(request: ZaloPayConfirmRequest): ZaloPayConfirmResponse {
        return client.post("$baseUrl/payment/zalopay/confirm") {
            contentType(ContentType.Application.Json)
            setBody(request)
        }.body()
    }
}
