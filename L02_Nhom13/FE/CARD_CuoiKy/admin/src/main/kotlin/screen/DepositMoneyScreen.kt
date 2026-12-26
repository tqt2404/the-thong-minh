package screen

import Navigator
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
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
import util.formatVnAmount
import utils.AuthPrefs
import utils.CardManager
import java.util.Base64
import javax.smartcardio.CommandAPDU

@Composable
fun DepositMoneyScreen(navigator: Navigator, repository: CardRepository) {
    var amount by remember { mutableStateOf("") }
    var currentBalance by remember { mutableStateOf<Long?>(null) }
    var isChecking by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    var noInfoOnCard by remember { mutableStateOf<Boolean?>(null) }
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
                val (empty, bal) = withContext(Dispatchers.IO) {
                    val resp = card.basicChannel.transmit(CommandAPDU(0x00, 0x05, 0x00, 0x00))
                    val isBlank = resp.sw != 0x9000 || resp.data.all { it == 0.toByte() }
                    val money = if (!isBlank) runCatching { CardManager.getMoneyFromCard() }.getOrNull() else null
                    Pair(isBlank, money)
                }
                noInfoOnCard = empty
                currentBalance = bal
            }
        } catch (e: Exception) {
            errorText = "Lỗi đọc thẻ: ${CardManager.formatCardError(e)}"
        } finally {
            isChecking = false
        }
    }

    val doTopUp: () -> Unit = {
        scope.launch {
            errorText = null
            successText = null
            val amountValue = amount.toLongOrNull()
            if (amountValue == null || amountValue !in 1L..50_000_000L) {
                errorText = "Số tiền nạp phải từ 1 đến 50.000.000 đ"
                return@launch
            }

            isProcessing = true
            try {
                val token = AuthPrefs.getToken()
                val finalBalance = withContext(Dispatchers.IO) {
                    val id = CardManager.getDatabaseId().toIntOrNull()
                        ?: throw Exception("Không đọc được ID thẻ từ chip")
                    val cardMsgBytes = "topup:$id:$amountValue:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                    val cardSigBytes = CardManager.signDataWithCard(cardMsgBytes)
                    val msgB64 = Base64.getEncoder().encodeToString(cardMsgBytes)
                    val sigB64 = Base64.getEncoder().encodeToString(cardSigBytes)

                    // 1. Ghi nhận & xác thực RSA trên Backend trước để lấy số dư chuẩn từ DB
                    val topupRes = repository.topupCard(id, amountValue, msgB64, sigB64).getOrThrow()
                    val authoritativeBalance = topupRes.balance

                    // 2. Xin chữ ký Admin RSA từ Backend cho INS 0x06
                    val dataJson = """{"newMoney":"${formatVnAmount(authoritativeBalance.toString())}"}"""
                    val response = repository.signSensitiveOperation(
                        token,
                        SignSensitiveOperationRequest(
                            operation = "update_money",
                            data = dataJson,
                            cardId = id,
                            cardMessage = msgB64,
                            cardSignature = sigB64
                        )
                    )
                    val messageBytes = Base64.getDecoder().decode(response.message)
                    val sigBytes = Base64.getDecoder().decode(response.signature)

                    // 3. Ghi số dư chuẩn xuống chip qua INS 0x06
                    CardManager.updateMoneyOnCard(messageBytes, sigBytes, authoritativeBalance.toString())
                    authoritativeBalance
                }

                currentBalance = finalBalance
                successText = "Nạp tiền thành công (+${formatVnAmount(amountValue.toString())})! Số dư mới: ${formatVnAmount(finalBalance.toString())}"
                amount = ""
            } catch (e: Exception) {
                errorText = "Lỗi nạp tiền: ${CardManager.formatCardError(e)}"
            } finally {
                isProcessing = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ParkColors.Background)
    ) {
        SectionHeader(title = "Nạp tiền tại quầy", subtitle = "Nạp tiền mặt trực tiếp vào số dư thẻ khách hàng")

        Column(
            modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when {
                isChecking -> CircularProgressIndicator(color = ParkColors.Primary)
                noInfoOnCard == true -> StatusBanner("Thẻ chưa có dữ liệu. Vui lòng cấp thẻ mới trước.", isWarning = true)
                else -> AppCard(modifier = Modifier.width(460.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Số dư hiện tại trên thẻ", fontSize = 13.sp, color = ParkColors.TextSecondary)
                        Text(
                            currentBalance?.let { formatVnAmount(it.toString()) } ?: "---",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkColors.Primary
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Divider(color = ParkColors.Border)
                    Spacer(Modifier.height(16.dp))

                    OutlinedTextField(
                        value = amount,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 8) amount = it },
                        label = { Text("Số tiền nạp (VNĐ)") },
                        placeholder = { Text("VD: 100000") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = lightTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        singleLine = true,
                        enabled = !isProcessing
                    )

                    Spacer(Modifier.height(10.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("50000" to "50k", "100000" to "100k", "200000" to "200k", "500000" to "500k").forEach { (v, label) ->
                            val selected = amount == v
                            OutlinedButton(
                                onClick = { amount = v },
                                enabled = !isProcessing,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, if (selected) ParkColors.Primary else ParkColors.BorderStrong),
                                colors = ButtonDefaults.outlinedButtonColors(
                                    backgroundColor = if (selected) ParkColors.PrimarySoft else ParkColors.Surface,
                                    contentColor = if (selected) ParkColors.Primary else ParkColors.TextPrimary
                                ),
                                contentPadding = PaddingValues(vertical = 8.dp)
                            ) {
                                Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    StatusBanner(errorText, isError = true)
                    StatusBanner(successText)
                    if (errorText != null || successText != null) Spacer(modifier = Modifier.height(12.dp))

                    val parsedAmount = amount.toLongOrNull() ?: 0L
                    PrimaryButton(
                        text = if (isProcessing) "Đang nạp tiền..." else "Nạp tiền",
                        onClick = doTopUp,
                        enabled = !isProcessing && parsedAmount > 0L && noInfoOnCard == false,
                        isLoading = isProcessing,
                        leadingIcon = Icons.Rounded.AccountBalanceWallet,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
