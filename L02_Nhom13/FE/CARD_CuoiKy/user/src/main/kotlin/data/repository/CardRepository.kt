package data.repository

import data.api.*

class CardRepository(private val api: CardApi) {
    suspend fun verifyPayment(
        cardId: String,
        amount: Long,
        newBalance: Long,
        message: String,
        signature: String
    ): VerifyPaymentResponse = api.verifyPayment(
        VerifyPaymentRequest(cardId, amount, newBalance, message, signature)
    )

    suspend fun verifyUpdatePin(
        cardId: String,
        newPin: String,
        message: String,
        signature: String
    ): VerifyUpdatePinResponse = api.verifyUpdatePin(
        VerifyUpdatePinRequest(cardId, newPin, message, signature)
    )

    suspend fun verifyCardAuth(
        cardId: String,
        message: String,
        signature: String
    ): VerifyCardAuthResponse = api.verifyCardAuth(
        VerifyCardAuthRequest(cardId, message, signature)
    )

    suspend fun getCardStatus(cardId: Int): Result<CardStatusResponse> = runCatching {
        api.getCardStatus(cardId)
    }

    suspend fun markPinLocked(cardId: Int) = runCatching {
        api.markPinLocked(cardId)
    }

    suspend fun markPinChanged(cardId: Int, newPin: String, message: String, signature: String) = runCatching {
        api.markPinChanged(cardId, PinChangedRequest(newPin, message, signature))
    }

    suspend fun gateEntry(
        cardId: Int,
        feeCharged: Long,
        isMonthlyPass: Boolean,
        message: String? = null,
        signature: String? = null
    ): Result<GateActionResponse> = runCatching {
        api.gateEntry(GateActionRequest(cardId, feeCharged, isMonthlyPass, message, signature))
    }

    suspend fun gateExit(
        cardId: Int,
        message: String? = null,
        signature: String? = null
    ): Result<GateActionResponse> = runCatching {
        api.gateExit(GateActionRequest(cardId = cardId, message = message, signature = signature))
    }

    suspend fun buyMonthlyPass(
        cardId: Int,
        amount: Long,
        expiredDate: String,
        months: Int,
        message: String,
        signature: String
    ): Result<GateActionResponse> = runCatching {
        api.buyMonthlyPass(BuyMonthlyPassRequest(cardId, amount, expiredDate, months, message, signature))
    }

    suspend fun getActiveGames(): Result<List<GameDTO>> = runCatching {
        api.getActiveGames()
    }

    suspend fun playGame(
        gameId: Int,
        cardId: Int,
        amount: Long,
        newBalance: Long,
        message: String,
        signature: String
    ): Result<PlayGameResponse> = runCatching {
        api.playGame(gameId, PlayGameRequest(cardId, amount, newBalance, message, signature))
    }

    suspend fun getCardHistory(cardId: Int): Result<List<CardLogDTO>> = runCatching {
        api.getCardHistory(cardId)
    }

    suspend fun createZaloPayOrder(
        cardId: Int,
        amount: Long,
        message: String,
        signature: String
    ): Result<ZaloPayCreateResponse> = runCatching {
        api.createZaloPayOrder(ZaloPayCreateRequest(cardId, amount, message, signature))
    }

    suspend fun getZaloPayStatus(orderId: String): Result<ZaloPayStatusResponse> = runCatching {
        api.getZaloPayStatus(orderId)
    }

    suspend fun confirmZaloPayOrder(
        orderId: String,
        cardId: Int,
        newBalance: Long,
        message: String,
        signature: String
    ): Result<ZaloPayConfirmResponse> = runCatching {
        api.confirmZaloPayOrder(ZaloPayConfirmRequest(orderId, cardId, newBalance, message, signature))
    }
}
