package screen

import Navigator
import Screen
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.Icon
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Contactless
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.KtorApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
import utils.CardManager
import java.util.Base64

@Composable
fun ConnectCardScreen(navigator: Navigator) {
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun fail(msg: String, disconnectCard: Boolean = true) {
        if (disconnectCard) CardManager.disconnect()
        statusMessage = null
        errorMessage = msg
        isLoading = false
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(ParkColors.Background),
        contentAlignment = Alignment.Center
    ) {
        AppCard(
            modifier = Modifier
                .width(440.dp)
                .padding(24.dp),
            padding = 32.dp
        ) {
            Column(
                modifier = Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Box(
                    modifier = Modifier
                        .size(64.dp)
                        .background(ParkColors.PrimarySoft, RoundedCornerShape(16.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Rounded.Contactless, null, tint = ParkColors.Primary, modifier = Modifier.size(34.dp))
                }

                Spacer(Modifier.height(16.dp))

                Text(
                    "Kết nối thẻ thành viên",
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkColors.TextPrimary,
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                Text(
                    "Đặt thẻ lên đầu đọc và nhấn Kết nối để bắt đầu",
                    fontSize = 14.sp,
                    color = ParkColors.TextSecondary,
                    modifier = Modifier.padding(bottom = 24.dp)
                )

                StatusBanner(statusMessage)
                StatusBanner(errorMessage, isError = true)
                if (statusMessage != null || errorMessage != null) Spacer(Modifier.height(16.dp))

                PrimaryButton(
                    text = if (isLoading) "Đang xác thực..." else "Kết nối thẻ",
                    leadingIcon = Icons.Rounded.Contactless,
                    enabled = !isLoading,
                    isLoading = isLoading,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            isLoading = true
                            errorMessage = null
                            statusMessage = null

                            try {
                                statusMessage = "Đang kết nối với đầu đọc thẻ..."
                                val connectSuccess = withContext(Dispatchers.IO) { CardManager.connect() }
                                if (!connectSuccess) {
                                    fail(CardManager.lastErrorMessage ?: "Không thể kết nối với thẻ. Vui lòng kiểm tra đầu đọc.", disconnectCard = false)
                                    return@launch
                                }

                                statusMessage = "Đang kiểm tra trạng thái phôi thẻ..."
                                val isCardEmpty = withContext(Dispatchers.IO) { CardManager.isCardEmpty() }
                                if (isCardEmpty) {
                                    fail("Thẻ chưa được kích hoạt! Vui lòng liên hệ quản trị viên để cấp thẻ.")
                                    return@launch
                                }

                                statusMessage = "Đang xác thực khóa hệ thống..."
                                val isSecretVerified = withContext(Dispatchers.IO) { CardManager.unlockMasterKeyWithSystemSecret() }
                                if (!isSecretVerified) {
                                    fail("Thẻ không hợp lệ hoặc không thuộc hệ thống!")
                                    return@launch
                                }

                                statusMessage = "Đang đọc mã định danh thẻ..."
                                val cardId = withContext(Dispatchers.IO) { CardManager.readCardIdFromChip() }.trim()
                                val cardIdInt = cardId.toIntOrNull()
                                if (cardIdInt == null) {
                                    fail("Không đọc được ID hợp lệ từ chip thẻ!")
                                    return@launch
                                }

                                // Kiểm tra khóa PIN trên chip & đồng bộ trạng thái DB
                                val pinBlocked = withContext(Dispatchers.IO) {
                                    runCatching { CardManager.isCardBlocked() }.getOrDefault(false)
                                }
                                if (pinBlocked) {
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                            val (mB64, sB64) = CardManager.buildSignedPinLockProof(cardIdInt)
                                            KtorApiClient.cardRepository.markPinLocked(cardIdInt, mB64, sB64)
                                        }
                                    }
                                    fail("Thẻ #$cardIdInt đã bị khóa do nhập sai PIN quá 3 lần! Vui lòng liên hệ quầy Quản trị viên.")
                                    return@launch
                                }

                                val statusResult = withContext(Dispatchers.IO) {
                                    KtorApiClient.cardRepository.getCardStatus(cardIdInt)
                                }
                                val statusRes = statusResult.getOrNull()
                                if (statusRes != null && statusRes.status != "ACTIVE") {
                                    val reason = statusRes.lockReason?.takeIf { it.isNotBlank() } ?: "Thẻ đang bị khóa"
                                    fail("Thẻ #$cardIdInt đang bị khóa! Lý do: $reason. Vui lòng liên hệ quầy Quản trị viên.")
                                    return@launch
                                }

                                // Ký challenge RSA 1024-bit từ chip (INS 0x12)
                                statusMessage = "Đang xác thực thẻ..."
                                val messageBytes = "auth:$cardId:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                                val signatureBytes = withContext(Dispatchers.IO) {
                                    CardManager.signChallengeWithCardRsa(messageBytes)
                                }

                                statusMessage = "Đang xác nhận với hệ thống..."
                                val authResult = withContext(Dispatchers.IO) {
                                    runCatching {
                                        KtorApiClient.cardRepository.verifyCardAuth(
                                            cardId = cardId,
                                            message = Base64.getEncoder().encodeToString(messageBytes),
                                            signature = Base64.getEncoder().encodeToString(signatureBytes)
                                        )
                                    }
                                }

                                val authResponse = authResult.getOrNull()
                                if (authResponse == null) {
                                    val err = authResult.exceptionOrNull()?.message.orEmpty()
                                    val friendly = if (err.contains("Connection refused", true) || err.contains("ConnectException", true)) {
                                        "Không thể kết nối máy chủ! Vui lòng thử lại sau."
                                    } else {
                                        "Xác thực thẻ thất bại: Thẻ chưa đăng ký trên hệ thống hoặc máy chủ từ chối."
                                    }
                                    fail(friendly)
                                    return@launch
                                }

                                if (!authResponse.success) {
                                    val detail = if (authResponse.status != null && authResponse.status != "ACTIVE") {
                                        "Thẻ #$cardIdInt đang bị khóa: ${authResponse.lockReason ?: authResponse.message}"
                                    } else {
                                        "Xác thực thẻ thất bại: ${authResponse.message}"
                                    }
                                    fail(detail)
                                    return@launch
                                }

                                statusMessage = "Xác thực thẻ #$cardIdInt thành công!"
                                delay(500)
                                navigator.navigateTo(Screen.ParkKiosk)
                            } catch (e: Exception) {
                                fail("Lỗi kết nối thẻ: ${CardManager.formatCardError(e)}")
                            } finally {
                                isLoading = false
                            }
                        }
                    }
                )
            }
        }
    }
}
