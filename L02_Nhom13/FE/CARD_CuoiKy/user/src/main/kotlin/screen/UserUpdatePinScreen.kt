package screen

import Navigator
import Screen
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import utils.CardManager
import java.util.Base64

@Composable
fun UserUpdatePinScreen(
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
                if (currentPin.length !in 4..6 || newPin.length !in 4..6 || confirmPin.length !in 4..6) {
                    errorText = "PIN phải từ 4-6 số!"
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
                if (forceFirstTime && newPin == "123456") {
                    errorText = "Không được dùng lại PIN mặc định 123456!"
                    return@launch
                }

                val verifyResult = withContext(Dispatchers.IO) {
                    CardManager.verifyPIN(currentPin)
                }
                if (!verifyResult.first) {
                    val tries = verifyResult.second
                    errorText = if (tries == 0) "Thẻ đã bị khóa!" else "PIN hiện tại sai! Còn $tries lần thử"
                    return@launch
                }

                withContext(Dispatchers.IO) {
                    val dbId = CardManager.getDatabaseId()
                    val timestamp = System.currentTimeMillis()
                    val txMessage = "update_pin:$dbId:$newPin:$timestamp"
                    val txMessageBytes = txMessage.toByteArray(Charsets.UTF_8)
                    val cardSignature = CardManager.signDataWithCard(txMessageBytes)
                    val msgB64 = Base64.getEncoder().encodeToString(txMessageBytes)
                    val sigB64 = Base64.getEncoder().encodeToString(cardSignature)

                    val response = repository.verifyUpdatePin(
                        cardId = dbId,
                        newPin = newPin,
                        message = msgB64,
                        signature = sigB64
                    )
                    if (!response.success) {
                        throw Exception("Backend verification failed")
                    }

                    CardManager.updatePinOnCardDirect(newPin)
                    dbId.toIntOrNull()?.let { id ->
                        repository.markPinChanged(id, newPin, msgB64, sigB64)
                    }
                }

                if (forceFirstTime) {
                    navigator.navigateTo(Screen.ViewInfo)
                } else {
                    successText = "Đổi PIN thành công!\nVui lòng sử dụng PIN mới từ lần sau"
                    currentPin = ""
                    newPin = ""
                    confirmPin = ""
                }
            } catch (e: Exception) {
                errorText = "Lỗi đổi PIN: ${e.message}"
                e.printStackTrace()
            } finally {
                isLoading = false
            }
        }
    }

    FeatureScreenTemplate(
        title = if (forceFirstTime) "Bắt buộc đổi PIN lần đầu" else "Đổi PIN",
        description = if (forceFirstTime) "Vui lòng đổi từ PIN mặc định 123456 sang PIN bảo mật của riêng bạn" else "Thay đổi mã PIN của thẻ",
        onBack = { if (!forceFirstTime) navigator.navigateTo(Screen.FeatureMenu) },
        gradientColor = Color(0xFF06B6D4),
        content = {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                ui.AppCard(modifier = Modifier.width(480.dp)) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        if (forceFirstTime) {
                            ui.StatusBanner("Bạn đang dùng PIN mặc định 123456. Hãy đổi PIN mới để tiếp tục sử dụng thẻ!", isError = true)
                            Spacer(modifier = Modifier.height(14.dp))
                        } else {
                            Text(
                                "Cập nhật mã PIN",
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Bold,
                                color = ui.ParkColors.TextPrimary,
                                modifier = Modifier.padding(bottom = 20.dp)
                            )

                            OutlinedTextField(
                                value = currentPin,
                                onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) currentPin = it },
                                label = { Text("PIN hiện tại") },
                                placeholder = { Text("Nhập 4-6 số") },
                                modifier = Modifier.fillMaxWidth(),
                                colors = ui.lightTextFieldColors(),
                                shape = RoundedCornerShape(10.dp),
                                singleLine = true,
                                visualTransformation = PasswordVisualTransformation()
                            )
                            Spacer(modifier = Modifier.height(14.dp))
                        }

                        OutlinedTextField(
                            value = newPin,
                            onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) newPin = it },
                            label = { Text("PIN mới (4-6 số)") },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ui.lightTextFieldColors(),
                            shape = RoundedCornerShape(10.dp),
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation()
                        )

                        Spacer(modifier = Modifier.height(14.dp))

                        OutlinedTextField(
                            value = confirmPin,
                            onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) confirmPin = it },
                            label = { Text("Xác nhận PIN mới") },
                            modifier = Modifier.fillMaxWidth(),
                            colors = ui.lightTextFieldColors(),
                            shape = RoundedCornerShape(10.dp),
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation()
                        )

                        Spacer(modifier = Modifier.height(18.dp))

                        ui.StatusBanner(errorText, isError = true)
                        ui.StatusBanner(successText)
                        if (errorText != null || successText != null) Spacer(modifier = Modifier.height(12.dp))

                        ui.PrimaryButton(
                            text = if (forceFirstTime) "Xác nhận đổi PIN & Tiếp tục" else "Đổi PIN",
                            onClick = doUpdatePin,
                            enabled = !isLoading && currentPin.length in 4..6 && newPin.length in 4..6 && confirmPin.length in 4..6,
                            isLoading = isLoading,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    )
}
