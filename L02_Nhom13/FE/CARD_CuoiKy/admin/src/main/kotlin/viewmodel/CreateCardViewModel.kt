package viewmodel

import androidx.compose.runtime.*
import cafe.adriel.voyager.core.model.ScreenModel
import cafe.adriel.voyager.core.model.screenModelScope
import data.model.CardInfo
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import utils.CardManager
import java.util.Base64

sealed class CreateCardState {
    object Idle : CreateCardState()
    object Loading : CreateCardState()
    data class Success(val cardId: Int) : CreateCardState()
    data class Error(val msg: String) : CreateCardState()
}

class CreateCardViewModel(
    private val cardRepository: CardRepository
) : ScreenModel {

    var state by mutableStateOf<CreateCardState>(CreateCardState.Idle)
        private set

    fun createCard(cardInfo: CardInfo) {
        state = CreateCardState.Loading
        screenModelScope.launch(Dispatchers.IO) {
            var createdCardId: Int? = null
            var chipInitialized = false
            try {
                if (!CardManager.isCardBlank()) {
                    throw Exception("Thẻ hiện tại đã có dữ liệu! Vui lòng sử dụng phôi thẻ trắng.")
                }

                // Kiểm tra giới hạn từng trường (<= 32 bytes UTF-8 trên chip) trước khi tạo draft DB
                val oversized = screen.findOversizedField(
                    listOf(
                        "Số CCCD" to cardInfo.idCard,
                        "Họ và tên" to cardInfo.fullName,
                        "Ngày sinh" to cardInfo.dateOfBirth,
                        "Địa chỉ" to cardInfo.address,
                        "Số điện thoại" to cardInfo.phoneNumber
                    )
                )
                if (oversized != null) {
                    throw IllegalArgumentException("Trường '$oversized' quá dài so với dung lượng lưu trữ của thẻ!")
                }

                // 1. Lấy Backend Public Key
                val backendPubKey = cardRepository.getBackendPublicKey().getOrThrow()

                // 2. Tạo card trên backend, nhận ID
                val cardId = cardRepository.createCard().getOrThrow()
                createdCardId = cardId

                // 3. Build & kiểm tra <= 115 bytes
                val cardDataBuffer = buildCreateCardBuffer(cardId, cardInfo)

                // 4. Tạo PIN mặc định & Verify PIN
                CardManager.createPinOnCard(cardInfo.pin.toByteArray(Charsets.UTF_8))
                CardManager.verifyPinOnCard(cardInfo.pin.toByteArray(Charsets.UTF_8))

                // 5. Tạo card data trên thẻ, nhận Card Public Key
                val cardPublicKey = CardManager.sendCreateCardCommand(cardDataBuffer)
                chipInitialized = true

                // 6. Gửi Backend Public Key xuống thẻ
                CardManager.setBackendPublicKeyOnCard(backendPubKey)

                // 7. Update Card Public Key & Profile lên backend
                cardRepository.updatePublicKey(cardId, cardPublicKey).getOrThrow()
                cardRepository.updateProfile(
                    id = cardId,
                    fullName = cardInfo.fullName,
                    phoneNumber = cardInfo.phoneNumber,
                    expiredDate = "-",
                    mustChangePin = true
                ).getOrThrow()

                // 8. Ghi avatar lên chip & đồng bộ lên DB
                if (cardInfo.avatarBytes.isNotEmpty()) {
                    CardManager.updateAvatarOnCard(cardInfo.avatarBytes)
                    val b64 = Base64.getEncoder().encodeToString(cardInfo.avatarBytes)
                    cardRepository.updateAvatar(cardId, b64).getOrThrow()
                }

                state = CreateCardState.Success(cardId)
            } catch (e: Exception) {
                if (createdCardId != null && !chipInitialized) {
                    runCatching { cardRepository.deleteDraftCard(createdCardId) }
                }
                state = CreateCardState.Error(CardManager.formatCardError(e))
                e.printStackTrace()
            }
        }
    }

    private fun buildCreateCardBuffer(cardId: Int, info: CardInfo): ByteArray {
        val fields = listOf(
            cardId.toString().toByteArray(Charsets.UTF_8),
            info.idCard.toByteArray(Charsets.UTF_8),
            info.fullName.toByteArray(Charsets.UTF_8),
            info.dateOfBirth.toByteArray(Charsets.UTF_8),
            info.address.toByteArray(Charsets.UTF_8),
            info.phoneNumber.toByteArray(Charsets.UTF_8)
        )

        val totalLen = screen.estimateInfoBytes(
            idCard = info.idCard,
            fullName = info.fullName,
            dateOfBirth = info.dateOfBirth,
            address = info.address,
            phoneNumber = info.phoneNumber,
            cardIdPlaceholderBytes = cardId.toString().toByteArray(Charsets.UTF_8).size
        )
        if (totalLen > 115) {
            throw IllegalArgumentException("Tổng độ dài thông tin vượt quá dung lượng lưu trữ của thẻ!")
        }

        val buffer = ByteArray(totalLen)
        var pos = 0
        for (field in fields) {
            buffer[pos++] = field.size.toByte()
            System.arraycopy(field, 0, buffer, pos, field.size)
            pos += field.size
        }
        return buffer
    }
}
