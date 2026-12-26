package screen

import Navigator
import Screen
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Password
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.model.SignSensitiveOperationRequest
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
import utils.AuthPrefs
import utils.CardManager
import java.util.Base64
import javax.smartcardio.CommandAPDU

@Composable
fun UpdatePinScreen(navigator: Navigator, repository: CardRepository) {
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var isChecking by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var noInfoOnCard by remember { mutableStateOf<Boolean?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        isChecking = true
        noInfoOnCard = null
        errorText = null
        try {
            val card = CardManager.activeCard
            if (card == null) {
                errorText = "Không kết nối được tới thẻ"
            } else {
                val resp = withContext(Dispatchers.IO) {
                    card.basicChannel.transmit(CommandAPDU(0x00, 0x05, 0x00, 0x00))
                }
                noInfoOnCard = resp.sw != 0x9000 || resp.data.all { it == 0.toByte() }
            }
        } catch (e: Exception) {
            errorText = "Lỗi đọc thẻ: ${CardManager.formatCardError(e)}"
        } finally {
            isChecking = false
        }
    }

    val doUpdatePin: () -> Unit = {
        scope.launch {
            errorText = null
            successText = null
            if (!isValidPin(newPin)) {
                errorText = "Mã PIN mới phải gồm đúng 6 chữ số"
                return@launch
            }
            if (newPin != confirmPin) {
                errorText = "Mã PIN xác nhận không khớp"
                return@launch
            }

            isProcessing = true
            try {
                val token = AuthPrefs.getToken()
                val dbId = withContext(Dispatchers.IO) {
                    if (!CardManager.verifySystemSecret()) {
                        throw Exception("Không thể xác thực thẻ với hệ thống")
                    }
                    val dataJson = """{"newPin":"$newPin"}"""
                    val response = repository.signSensitiveOperation(
                        token,
                        SignSensitiveOperationRequest(operation = "update_pin", data = dataJson)
                    )
                    val messageBytes = Base64.getDecoder().decode(response.message)
                    val sigBytes = Base64.getDecoder().decode(response.signature)
                    CardManager.updatePinOnCard(messageBytes, sigBytes, newPin)
                    CardManager.getDatabaseId().toIntOrNull()
                }

                if (dbId != null) {
                    repository.updateProfile(id = dbId, mustChangePin = (newPin == "123456")).getOrThrow()
                }

                successText = if (newPin == "123456") {
                    "Đặt lại PIN mặc định thành công! Khách hàng sẽ phải đổi PIN khi đăng nhập."
                } else {
                    "Cập nhật mã PIN thành công!"
                }
                newPin = ""
                confirmPin = ""
            } catch (e: Exception) {
                errorText = "Lỗi cập nhật PIN: ${CardManager.formatCardError(e)}"
            } finally {
                isProcessing = false
            }
        }
    }

    FeatureScreenTemplate(
        title = "Đổi PIN (Quản trị)",
        description = "Cấp lại mã PIN 6 chữ số cho thẻ thông qua xác thực quản trị viên",
        onBack = { navigator.navigateTo(Screen.FeatureMenu) },
        gradientColor = ParkColors.Primary,
        content = {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when {
                    isChecking -> CircularProgressIndicator(color = ParkColors.Primary)
                    noInfoOnCard == true -> StatusBanner("Thẻ chưa có dữ liệu. Vui lòng cấp thẻ mới trước.", isWarning = true)
                    else -> AppCard(modifier = Modifier.width(440.dp)) {
                        Text("Thiết lập mã PIN mới", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                        Spacer(modifier = Modifier.height(14.dp))

                        AppTextField(
                            value = newPin,
                            onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) newPin = it },
                            label = "Mã PIN mới (đúng 6 số)",
                            placeholder = "Nhập 6 chữ số",
                            isPassword = true,
                            enabled = !isProcessing,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(12.dp))

                        AppTextField(
                            value = confirmPin,
                            onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) confirmPin = it },
                            label = "Xác nhận mã PIN mới",
                            placeholder = "Nhập lại 6 chữ số",
                            isPassword = true,
                            enabled = !isProcessing,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        StatusBanner(errorText, isError = true)
                        StatusBanner(successText)
                        if (errorText != null || successText != null) Spacer(modifier = Modifier.height(12.dp))

                        PrimaryButton(
                            text = if (isProcessing) "Đang cập nhật..." else "Cập nhật PIN",
                            onClick = doUpdatePin,
                            enabled = !isProcessing && newPin.length == 6 && confirmPin.length == 6 && noInfoOnCard == false,
                            isLoading = isProcessing,
                            leadingIcon = Icons.Rounded.Password,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    )
}
