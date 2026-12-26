package screen

import Navigator
import Screen
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import component.DatePickerDialog
import data.model.SignSensitiveOperationRequest
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
import utils.AuthPrefs
import utils.CardManager
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.smartcardio.CommandAPDU

@Composable
fun UpdateExpiredScreen(navigator: Navigator, repository: CardRepository) {
    var expiredDate by remember { mutableStateOf("") }
    var showDatePicker by remember { mutableStateOf(false) }
    var isChecking by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var noInfoOnCard by remember { mutableStateOf<Boolean?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val vnFormatter = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }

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

    if (showDatePicker) {
        DatePickerDialog(
            initialDate = runCatching { LocalDate.parse(expiredDate, vnFormatter) }.getOrDefault(LocalDate.now().plusMonths(1)),
            minDate = LocalDate.now(),
            maxDate = LocalDate.now().plusYears(5),
            onDateSelected = { selected ->
                expiredDate = selected.format(vnFormatter)
            },
            onDismiss = { showDatePicker = false }
        )
    }

    val doUpdateExpired: () -> Unit = {
        scope.launch {
            errorText = null
            successText = null
            if (!isValidFutureOrTodayDate(expiredDate.trim())) {
                errorText = "Ngày hết hạn không hợp lệ (DD/MM/YYYY) hoặc đã qua ngày hiện tại"
                return@launch
            }

            isProcessing = true
            try {
                val parsed = LocalDate.parse(expiredDate.trim(), vnFormatter)
                val isoDate = parsed.format(DateTimeFormatter.ISO_LOCAL_DATE)
                val token = AuthPrefs.getToken()

                val dbId = withContext(Dispatchers.IO) {
                    if (!CardManager.verifySystemSecret()) {
                        throw Exception("Không thể xác thực thẻ với hệ thống")
                    }
                    val id = CardManager.getDatabaseId().toIntOrNull()
                        ?: throw Exception("Không đọc được ID thẻ từ chip")

                    // Xác thực RSA 2 chiều: thẻ ký INS 0x12 -> Backend verify & ký lệnh
                    val cardMsgBytes = "update_expired:$id:$isoDate:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                    val cardSigBytes = CardManager.signDataWithCard(cardMsgBytes)
                    val msgB64 = Base64.getEncoder().encodeToString(cardMsgBytes)
                    val sigB64 = Base64.getEncoder().encodeToString(cardSigBytes)

                    val dataJson = """{"newExpired":"$isoDate"}"""
                    val response = repository.signSensitiveOperation(
                        token,
                        SignSensitiveOperationRequest(
                            operation = "update_expired",
                            data = dataJson,
                            cardId = id,
                            cardMessage = msgB64,
                            cardSignature = sigB64
                        )
                    )
                    val messageBytes = Base64.getDecoder().decode(response.message)
                    val sigBytes = Base64.getDecoder().decode(response.signature)

                    // Chốt DB trước, thành công mới ghi xuống chip
                    repository.updateProfile(id = id, expiredDate = isoDate).getOrThrow()
                    CardManager.updateExpiredOnCard(messageBytes, sigBytes, isoDate)
                    id
                }

                successText = "Gia hạn vé tháng cho thẻ #$dbId đến ${parsed.format(vnFormatter)} thành công!"
                expiredDate = ""
            } catch (e: Exception) {
                errorText = "Lỗi gia hạn vé tháng: ${CardManager.formatCardError(e)}"
            } finally {
                isProcessing = false
            }
        }
    }

    FeatureScreenTemplate(
        title = "Gia hạn vé tháng",
        description = "Gia hạn thời hạn sử dụng vé tháng cho thẻ khách hàng",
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
                    else -> AppCard(modifier = Modifier.width(460.dp)) {
                        Text("Chọn ngày hết hạn mới", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                        Spacer(modifier = Modifier.height(14.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = expiredDate,
                                onValueChange = { expiredDate = it },
                                label = { Text("Ngày hết hạn (DD/MM/YYYY)") },
                                placeholder = { Text("VD: 31/12/2027") },
                                modifier = Modifier.weight(1f),
                                colors = lightTextFieldColors(),
                                shape = RoundedCornerShape(10.dp),
                                singleLine = true,
                                enabled = !isProcessing
                            )
                            IconButton(
                                onClick = { showDatePicker = true },
                                enabled = !isProcessing
                            ) {
                                Icon(Icons.Rounded.CalendarMonth, contentDescription = "Chọn lịch", tint = ParkColors.Primary)
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1L to "+1 tháng", 3L to "+3 tháng", 6L to "+6 tháng", 12L to "+1 năm").forEach { (months, label) ->
                                OutlinedButton(
                                    onClick = { expiredDate = LocalDate.now().plusMonths(months).format(vnFormatter) },
                                    enabled = !isProcessing,
                                    modifier = Modifier.weight(1f),
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 4.dp, vertical = 6.dp)
                                ) {
                                    Text(label, fontSize = 11.sp, color = ParkColors.Primary, maxLines = 1)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        StatusBanner(errorText, isError = true)
                        StatusBanner(successText)
                        if (errorText != null || successText != null) Spacer(modifier = Modifier.height(12.dp))

                        PrimaryButton(
                            text = if (isProcessing) "Đang gia hạn..." else "Cập nhật hạn thẻ",
                            onClick = doUpdateExpired,
                            enabled = !isProcessing && expiredDate.isNotBlank() && noInfoOnCard == false,
                            isLoading = isProcessing,
                            leadingIcon = Icons.Rounded.EventAvailable,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    )
}
