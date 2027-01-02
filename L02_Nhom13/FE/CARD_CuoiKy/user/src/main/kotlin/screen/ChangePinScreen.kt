package screen

import Navigator
import Screen
import androidx.compose.foundation.layout.*
import androidx.compose.material.Text
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Logout
import androidx.compose.material.icons.rounded.Password
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
import utils.CardManager
import java.util.Base64

@Composable
fun ChangePinScreen(
    navigator: Navigator,
    repository: CardRepository,
    forceFirstTime: Boolean = false
) {
    var currentPin by remember { mutableStateOf(if (forceFirstTime) "123456" else "") }
    var newPin by remember { mutableStateOf("") }
    var confirmPin by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    val doUpdatePin: () -> Unit = {
        scope.launch {
            isLoading = true
            errorText = null
            successText = null
            try {
                if (currentPin.length != 6 || newPin.length != 6 || confirmPin.length != 6) {
                    errorText = "Mã PIN phải gồm đúng 6 chữ số!"
                    return@launch
                }
                if (newPin != confirmPin) {
                    errorText = "PIN mới và xác nhận không khớp!"
                    return@launch
                }
                if (currentPin == newPin) {
                    errorText = "PIN mới phải khác PIN hiện tại!"
                    return@launch
                }
                if (newPin == "123456") {
                    errorText = "Không được đặt lại PIN mặc định 123456!"
                    return@launch
                }

                val verifyResult = withContext(Dispatchers.IO) {
                    CardManager.verifyPIN(currentPin)
                }
                if (!verifyResult.first) {
                    val tries = verifyResult.second
                    if (tries == 0) {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                val id = CardManager.readCardIdFromChip().toIntOrNull() ?: return@runCatching
                                val (mB64, sB64) = CardManager.buildSignedPinLockProof(id)
                                repository.markPinLocked(id, mB64, sB64)
                            }
                        }
                        CardManager.disconnect()
                        navigator.navigateTo(Screen.ConnectCard)
                    } else {
                        errorText = "PIN hiện tại sai! Còn $tries / 3 lần thử."
                    }
                    return@launch
                }

                withContext(Dispatchers.IO) {
                    val dbId = CardManager.readCardIdFromChip()
                    val idInt = dbId.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ từ chip")
                    val timestamp = System.currentTimeMillis()
                    val txMessage = "update_pin:$dbId:$newPin:$timestamp"
                    val txMessageBytes = txMessage.toByteArray(Charsets.UTF_8)
                    val cardSignature = CardManager.signChallengeWithCardRsa(txMessageBytes)
                    val msgB64 = Base64.getEncoder().encodeToString(txMessageBytes)
                    val sigB64 = Base64.getEncoder().encodeToString(cardSignature)

                    val response = repository.verifyUpdatePin(
                        cardId = dbId,
                        newPin = newPin,
                        message = msgB64,
                        signature = sigB64
                    )
                    if (!response.success) {
                        throw Exception(response.message.ifBlank { "Xác thực giao dịch trên hệ thống thất bại" })
                    }

                    // Đổi PIN trực tiếp trên chip và đồng bộ trạng thái lên máy chủ
                    CardManager.changeUserPinInSession(newPin)
                    repository.markPinChanged(idInt, newPin, msgB64, sigB64).getOrThrow()
                }

                if (forceFirstTime) {
                    navigator.navigateTo(Screen.MemberInfo)
                } else {
                    successText = "Đổi PIN thành công! Vui lòng sử dụng mã PIN mới từ lần đăng nhập sau."
                    currentPin = ""
                    newPin = ""
                    confirmPin = ""
                }
            } catch (e: Exception) {
                errorText = "Lỗi đổi PIN: ${CardManager.formatCardError(e)}"
            } finally {
                isLoading = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(if (forceFirstTime) 28.dp else 0.dp)
    ) {
        SectionHeader(
            title = if (forceFirstTime) "Bắt buộc đổi PIN lần đầu" else "Đổi mã PIN",
            subtitle = if (forceFirstTime) "Vui lòng đổi từ PIN mặc định 123456 sang PIN bảo mật 6 chữ số của riêng bạn" else "Thay đổi mã PIN 6 chữ số của thẻ thành viên"
        )

        Box(
            modifier = Modifier.fillMaxSize().padding(top = 20.dp),
            contentAlignment = if (forceFirstTime) Alignment.Center else Alignment.TopCenter
        ) {
            AppCard(modifier = Modifier.width(480.dp)) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    if (forceFirstTime) {
                        StatusBanner("Thẻ đang dùng PIN mặc định 123456. Hãy đổi sang PIN mới để tiếp tục sử dụng.", isWarning = true)
                    } else {
                        Text("Cập nhật mã PIN", fontSize = 17.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                        AppTextField(
                            value = currentPin,
                            onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) currentPin = it },
                            label = "PIN hiện tại (6 số)",
                            placeholder = "Nhập 6 chữ số",
                            isPassword = true,
                            enabled = !isLoading,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    AppTextField(
                        value = newPin,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) newPin = it },
                        label = "PIN mới (đúng 6 số)",
                        placeholder = "Nhập 6 chữ số khác 123456",
                        isPassword = true,
                        enabled = !isLoading,
                        modifier = Modifier.fillMaxWidth()
                    )

                    AppTextField(
                        value = confirmPin,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) confirmPin = it },
                        label = "Xác nhận PIN mới",
                        placeholder = "Nhập lại 6 chữ số",
                        isPassword = true,
                        enabled = !isLoading,
                        modifier = Modifier.fillMaxWidth()
                    )

                    StatusBanner(errorText, isError = true)
                    StatusBanner(successText)

                    PrimaryButton(
                        text = if (forceFirstTime) "Xác nhận đổi PIN & Tiếp tục" else "Đổi mã PIN",
                        leadingIcon = Icons.Rounded.Password,
                        onClick = doUpdatePin,
                        enabled = !isLoading && currentPin.length == 6 && newPin.length == 6 && confirmPin.length == 6,
                        isLoading = isLoading,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (forceFirstTime) {
                        SecondaryButton(
                            text = "Rút thẻ",
                            leadingIcon = Icons.Rounded.Logout,
                            textColor = ParkColors.Error,
                            borderColor = ParkColors.ErrorBorder,
                            onClick = {
                                CardManager.disconnect()
                                navigator.navigateTo(Screen.ConnectCard)
                            },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
