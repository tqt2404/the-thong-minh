package screen

import Navigator
import Screen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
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
fun UnlockCardScreen(navigator: Navigator, repository: CardRepository) {
    var isChecking by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var noInfoOnCard by remember { mutableStateOf<Boolean?>(null) }
    var isActive by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    var showConfirmDialog by remember { mutableStateOf(false) }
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
                if (noInfoOnCard == false) {
                    isActive = withContext(Dispatchers.IO) { runCatching { CardManager.getDatabaseId().toIntOrNull() }.getOrNull() }
                        ?.let { repository.getCardStatus(it).getOrNull()?.status == "ACTIVE" } == true
                }
            }
        } catch (e: Exception) {
            errorText = "Lỗi đọc thẻ: ${CardManager.formatCardError(e)}"
        } finally {
            isChecking = false
        }
    }

    val doUnlock: () -> Unit = {
        scope.launch {
            isProcessing = true
            errorText = null
            successText = null
            try {
                val dbId = withContext(Dispatchers.IO) {
                    // 1. Mở masterKey bằng System Secret (không cần PIN cũ)
                    val secretOk = CardManager.verifySystemSecret()
                    if (!secretOk) throw Exception("Không thể xác thực thẻ với hệ thống")

                    // 2. Xin chữ ký reset_pin từ Backend -> INS 0x09 (đưa bộ đếm về 3 lần thử)
                    val token = AuthPrefs.getToken()
                    val resetResp = repository.signSensitiveOperation(
                        token,
                        SignSensitiveOperationRequest(operation = "reset_pin", data = """{"action":"reset_pin"}""")
                    )
                    CardManager.resetPinOnCard(
                        Base64.getDecoder().decode(resetResp.message),
                        Base64.getDecoder().decode(resetResp.signature)
                    )

                    // 3. Xin chữ ký update_pin -> INS 0x03 (đặt lại PIN mặc định 123456 & wrap lại masterKey)
                    val defaultPin = "123456"
                    val pinResp = repository.signSensitiveOperation(
                        token,
                        SignSensitiveOperationRequest(operation = "update_pin", data = """{"newPin":"$defaultPin"}""")
                    )
                    CardManager.updatePinOnCard(
                        Base64.getDecoder().decode(pinResp.message),
                        Base64.getDecoder().decode(pinResp.signature),
                        defaultPin
                    )

                    CardManager.getDatabaseId().toIntOrNull()
                        ?: throw Exception("Không đọc được ID thẻ từ chip")
                }

                // 4. Mở khóa & bật mustChangePin = true trên Backend
                repository.unlockPin(dbId).getOrThrow()

                successText = "Mở khóa thẻ #$dbId thành công! PIN đã đặt lại về mặc định 123456 (khách phải đổi khi đăng nhập)."
            } catch (e: Exception) {
                errorText = "Lỗi mở khóa: ${CardManager.formatCardError(e)}"
            } finally {
                isProcessing = false
            }
        }
    }

    if (showConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            backgroundColor = ParkColors.Surface,
            shape = RoundedCornerShape(14.dp),
            title = { Text(if (isActive) "Cảnh báo: Thẻ đang hoạt động" else "Xác nhận mở khóa & cấp lại PIN", fontWeight = FontWeight.Bold, color = if (isActive) ParkColors.Warning else ParkColors.TextPrimary) },
            text = { Text(if (isActive) "Thẻ đang hoạt động bình thường. Tiếp tục sẽ đặt lại PIN về 123456 và bắt khách đổi PIN khi đăng nhập lại." else "Khôi phục 3 lần thử PIN và đặt lại PIN về mặc định 123456. Dữ liệu, ảnh và số dư vẫn giữ nguyên. Tiếp tục?", fontSize = 13.sp, color = ParkColors.TextSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        showConfirmDialog = false
                        doUnlock()
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Warning, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text("Xác nhận mở khóa", fontWeight = FontWeight.SemiBold) }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) {
                    Text("Hủy", color = ParkColors.TextSecondary)
                }
            }
        )
    }

    FeatureScreenTemplate(
        title = "Mở khóa thẻ",
        description = "Khôi phục thẻ bị khóa do nhập sai PIN quá 3 lần hoặc quên PIN",
        onBack = { navigator.navigateTo(Screen.FeatureMenu) },
        gradientColor = ParkColors.Warning,
        content = {
            Column(
                modifier = Modifier.fillMaxSize().padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                when {
                    isChecking -> CircularProgressIndicator(color = ParkColors.Primary)
                    noInfoOnCard == true -> StatusBanner("Thẻ chưa có dữ liệu. Vui lòng cấp thẻ mới trước.", isWarning = true)
                    else -> Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        AppCard(modifier = Modifier.width(480.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                Icon(Icons.Rounded.LockOpen, null, tint = ParkColors.Warning, modifier = Modifier.size(22.dp))
                                Text("Mở khóa thẻ bị chặn", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                            }
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "Khi thẻ bị khóa do nhập sai PIN 3 lần hoặc khách quên mã PIN, sử dụng chức năng này để mở khóa và cấp lại PIN mặc định.",
                                fontSize = 14.sp,
                                color = ParkColors.TextSecondary
                            )
                            Spacer(modifier = Modifier.height(16.dp))
                            StatusBanner(errorText, isError = true)
                            StatusBanner(successText)
                            if (errorText != null || successText != null) Spacer(modifier = Modifier.height(12.dp))
                            PrimaryButton(
                                text = if (isProcessing) "Đang mở khóa..." else "Mở khóa thẻ",
                                onClick = { showConfirmDialog = true },
                                enabled = !isProcessing && noInfoOnCard == false,
                                isLoading = isProcessing,
                                leadingIcon = Icons.Rounded.LockOpen,
                                backgroundColor = ParkColors.Warning,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Surface(
                            modifier = Modifier.width(480.dp),
                            shape = RoundedCornerShape(12.dp),
                            color = ParkColors.PrimarySoft,
                            border = BorderStroke(1.dp, ParkColors.PrimaryBorder),
                            elevation = 0.dp
                        ) {
                            Row(modifier = Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Icon(Icons.Rounded.Info, null, tint = ParkColors.Primary, modifier = Modifier.size(20.dp))
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text("Lưu ý", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ParkColors.Primary)
                                    Text(
                                        text = "• Khôi phục bộ đếm sai PIN về 3 lần thử\n• Cấp lại PIN mặc định 123456 mà không cần PIN cũ\n• Toàn bộ thông tin cá nhân, ảnh đại diện và số dư vẫn được giữ nguyên\n• Khách hàng bắt buộc đổi PIN mới ở lần đăng nhập tiếp theo",
                                        fontSize = 12.sp,
                                        color = ParkColors.TextSecondary,
                                        lineHeight = 18.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    )
}
