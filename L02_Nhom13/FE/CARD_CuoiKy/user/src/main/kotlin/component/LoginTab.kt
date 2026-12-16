package component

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
import data.api.RetrofitInstance
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import utils.CardManager

@Composable
fun LoginTab(navigator: Navigator) {
    var pin by remember { mutableStateOf("") }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var triesRemaining by remember { mutableStateOf<Int?>(null) }
    var isCardLocked by remember { mutableStateOf(false) }
    var lockReason by remember { mutableStateOf<String?>(null) }
    var mustChangePin by remember { mutableStateOf(false) }
    var cardDbId by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val repository = RetrofitInstance.cardRepository

    // Kiểm tra trạng thái khóa & mustChangePin TRƯỚC khi cho nhập PIN
    LaunchedEffect(Unit) {
        val (dbIdInt, tries) = withContext(Dispatchers.IO) {
            val id = runCatching { CardManager.getDatabaseId().toIntOrNull() }.getOrNull()
            val t = runCatching { CardManager.getPinTriesRemaining() }.getOrDefault(5)
            Pair(id, t)
        }
        cardDbId = dbIdInt
        triesRemaining = tries

        if (dbIdInt != null) {
            if (tries == 0) {
                withContext(Dispatchers.IO) { repository.markPinLocked(dbIdInt) }
            }
            val statusRes = withContext(Dispatchers.IO) { repository.getCardStatus(dbIdInt).getOrNull() }
            if (statusRes != null) {
                mustChangePin = statusRes.mustChangePin
                if (statusRes.status != "ACTIVE" || tries == 0) {
                    isCardLocked = true
                    lockReason = statusRes.lockReason?.takeIf { it.isNotBlank() } ?: "Nhập sai PIN quá 3 lần"
                }
            } else if (tries == 0) {
                isCardLocked = true
                lockReason = "Nhập sai PIN quá 3 lần"
            }
        } else if (tries == 0) {
            isCardLocked = true
            lockReason = "Nhập sai PIN quá 3 lần"
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            "Đăng nhập thẻ",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = ui.ParkColors.TextPrimary,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        if (isCardLocked) {
            Spacer(modifier = Modifier.height(12.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                backgroundColor = ui.ParkColors.ErrorBg,
                elevation = 0.dp
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("🔒 Thẻ đang bị khóa", color = ui.ParkColors.Error, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Lý do: ${lockReason ?: "Không xác định"}", color = ui.ParkColors.Error, fontSize = 14.sp)
                    Text("Vui lòng liên hệ quầy Quản trị viên để mở khóa và cấp lại PIN.", color = ui.ParkColors.TextSecondary, fontSize = 13.sp)
                }
            }
            return@Column
        }

        Text(
            if (mustChangePin) "Nhập PIN mặc định (123456) để kích hoạt & đổi PIN lần đầu" else "Nhập mã PIN của bạn",
            fontSize = 14.sp,
            color = ui.ParkColors.TextSecondary,
            modifier = Modifier.padding(bottom = 24.dp)
        )

        OutlinedTextField(
            value = pin,
            onValueChange = {
                if (it.all { c -> c.isDigit() } && it.length <= 6) {
                    pin = it
                    if (errorMessage != null) errorMessage = null
                }
            },
            label = { Text("Mã PIN") },
            placeholder = { Text("Nhập 4-6 số") },
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth(),
            colors = ui.lightTextFieldColors(),
            shape = RoundedCornerShape(10.dp),
            singleLine = true
        )

        Spacer(modifier = Modifier.height(24.dp))

        if (errorMessage != null) {
            Card(
                modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp),
                shape = RoundedCornerShape(12.dp),
                backgroundColor = ui.ParkColors.ErrorBg,
                elevation = 0.dp
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(errorMessage!!, color = ui.ParkColors.Error, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    if (triesRemaining != null && triesRemaining!! > 0) {
                        Text("Số lần thử còn lại: $triesRemaining / 3", color = ui.ParkColors.Error, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
                    }
                }
            }
        }

        Button(
            onClick = {
                scope.launch {
                    isLoading = true
                    errorMessage = null
                    try {
                        val (success, tries) = withContext(Dispatchers.IO) {
                            CardManager.verifyPIN(pin)
                        }

                        if (success) {
                            val latestStatus = cardDbId?.let { id ->
                                withContext(Dispatchers.IO) { repository.getCardStatus(id).getOrNull() }
                            }
                            val needChange = latestStatus?.mustChangePin ?: mustChangePin
                            if (needChange) {
                                navigator.navigateTo(Screen.ForceChangePin)
                            } else {
                                navigator.navigateTo(Screen.FeatureMenu)
                            }
                        } else {
                            triesRemaining = tries
                            if (tries == 0) {
                                cardDbId?.let { id -> withContext(Dispatchers.IO) { repository.markPinLocked(id) } }
                                isCardLocked = true
                                lockReason = "Nhập sai PIN quá 3 lần"
                            } else {
                                errorMessage = "Mã PIN không chính xác!"
                            }
                            pin = ""
                        }
                    } catch (e: Exception) {
                        errorMessage = "Lỗi: ${e.message}"
                    } finally {
                        isLoading = false
                    }
                }
            },
            enabled = !isLoading && pin.length >= 4,
            modifier = Modifier.fillMaxWidth().height(50.dp),
            colors = ButtonDefaults.buttonColors(backgroundColor = ui.ParkColors.Primary, contentColor = Color.White),
            shape = RoundedCornerShape(10.dp)
        ) {
            if (isLoading) {
                CircularProgressIndicator(modifier = Modifier.size(22.dp), color = Color.White)
            } else {
                Text("Đăng nhập", fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
