package screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
import utils.CardManager
import utils.formatVnAmount
import java.awt.Desktop
import java.net.URI
import java.util.Base64

@Composable
fun UserTopUpZaloPayScreen(repository: CardRepository) {
    var currentBalance by remember { mutableStateOf<Long?>(null) }
    var cardId by remember { mutableStateOf<Int?>(null) }
    var amountText by remember { mutableStateOf("100000") }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successTitle by remember { mutableStateOf<String?>(null) }
    var successSubtitle by remember { mutableStateOf<String?>(null) }
    var waitingOrderId by remember { mutableStateOf<String?>(null) }
    var waitingPayUrl by remember { mutableStateOf<String?>(null) }
    var waitingAmount by remember { mutableStateOf(0L) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var pollJob by remember { mutableStateOf<Job?>(null) }
    val scope = rememberCoroutineScope()

    val quickAmounts = listOf(50_000L, 100_000L, 200_000L, 500_000L)

    fun openBrowser(url: String) {
        runCatching {
            if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                Desktop.getDesktop().browse(URI(url))
            }
        }
    }

    fun cancelWaiting() {
        pollJob?.cancel()
        pollJob = null
        waitingOrderId = null
        waitingPayUrl = null
        waitingAmount = 0L
        statusMessage = null
        isLoading = false
    }

    LaunchedEffect(Unit) {
        runCatching {
            withContext(Dispatchers.IO) {
                val id = CardManager.getDatabaseId().toIntOrNull()
                val bal = CardManager.getMoneyFromCard()
                Pair(id, bal)
            }
        }.onSuccess { (id, bal) ->
            cardId = id
            currentBalance = bal
        }.onFailure {
            errorText = "Không đọc được thông tin thẻ: ${it.message}"
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            pollJob?.cancel()
        }
    }

    fun startPolling(orderId: String, dbId: Int, orderAmount: Long) {
        pollJob?.cancel()
        pollJob = scope.launch {
            while (waitingOrderId == orderId) {
                delay(2000L)
                val statusRes = repository.getZaloPayStatus(orderId).getOrNull() ?: continue
                when (statusRes.status) {
                    "PAID" -> {
                        statusMessage = "Thanh toán ZaloPay thành công! Đang tự động ghi tiền vào thẻ..."
                        try {
                            val (newBal, msgB64, sigB64) = withContext(Dispatchers.IO) {
                                val chipBal = CardManager.getMoneyFromCard()
                                val targetBal = chipBal + orderAmount
                                val msgBytes = "zalopay_confirm:$dbId:$orderId:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                                val sigBytes = CardManager.signDataWithCard(msgBytes)
                                Triple(
                                    targetBal,
                                    Base64.getEncoder().encodeToString(msgBytes),
                                    Base64.getEncoder().encodeToString(sigBytes)
                                )
                            }
                            val confirmRes = repository.confirmZaloPayOrder(orderId, dbId, newBal, msgB64, sigB64).getOrThrow()
                            if (!confirmRes.success) {
                                errorText = confirmRes.error ?: "Xác nhận nạp tiền thất bại"
                                cancelWaiting()
                                return@launch
                            }
                            val adminMsgBytes = Base64.getDecoder().decode(confirmRes.message)
                            val adminSigBytes = Base64.getDecoder().decode(confirmRes.signature)
                            withContext(Dispatchers.IO) {
                                CardManager.updateMoneyOnCard(adminMsgBytes, adminSigBytes, newBal.toString())
                            }
                            currentBalance = newBal
                            cancelWaiting()
                            successTitle = "Nạp tiền ZaloPay thành công (+${formatVnAmount(orderAmount.toString())})"
                            val zpCode = confirmRes.gatewayTransId ?: orderId
                            successSubtitle = "Mã GD: $zpCode • Số dư mới: ${formatVnAmount(newBal.toString())}"
                            return@launch
                        } catch (e: Exception) {
                            errorText = "Lỗi ghi tiền vào thẻ: ${e.message}"
                            cancelWaiting()
                            return@launch
                        }
                    }
                    "COMPLETED" -> {
                        cancelWaiting()
                        successTitle = "Giao dịch đã hoàn tất"
                        successSubtitle = "Mã đơn: $orderId"
                        return@launch
                    }
                    "FAILED" -> {
                        cancelWaiting()
                        errorText = "Thanh toán ZaloPay thất bại hoặc đã bị hủy."
                        return@launch
                    }
                }
            }
        }
    }

    fun startZaloPayTopup() {
        scope.launch {
            errorText = null
            successTitle = null
            successSubtitle = null
            val amount = amountText.toLongOrNull()
            if (amount == null || amount < 1000L) {
                errorText = "Vui lòng nhập số tiền hợp lệ (tối thiểu 1.000 đ)"
                return@launch
            }
            val dbId = cardId ?: withContext(Dispatchers.IO) { CardManager.getDatabaseId().toIntOrNull() }
            if (dbId == null) {
                errorText = "Không đọc được ID thẻ từ chip"
                return@launch
            }
            cardId = dbId
            isLoading = true
            try {
                val (msgB64, sigB64) = withContext(Dispatchers.IO) {
                    val msgBytes = "zalopay_create:$dbId:$amount:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                    val sigBytes = CardManager.signDataWithCard(msgBytes)
                    Pair(
                        Base64.getEncoder().encodeToString(msgBytes),
                        Base64.getEncoder().encodeToString(sigBytes)
                    )
                }
                val res = repository.createZaloPayOrder(dbId, amount, msgB64, sigB64).getOrThrow()
                if (!res.success || res.orderId.isNullOrBlank() || res.payUrl.isNullOrBlank()) {
                    errorText = res.message ?: "Không tạo được đơn ZaloPay"
                    isLoading = false
                    return@launch
                }
                waitingOrderId = res.orderId
                waitingPayUrl = res.payUrl
                waitingAmount = amount
                statusMessage = "Đang chờ thanh toán ZaloPay... (Đơn: ${res.orderId})"
                isLoading = false
                openBrowser(res.payUrl)
                startPolling(res.orderId, dbId, amount)
            } catch (e: Exception) {
                errorText = "Lỗi tạo thanh toán ZaloPay: ${e.message}"
                isLoading = false
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        SectionHeader(
            title = "Nạp tiền qua ZaloPay (Sandbox)",
            subtitle = "Thanh toán trực tuyến ZaloPay Sandbox và tự động ghi tiền vào chip qua chữ ký RSA"
        )

        AppCard(modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth()) {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(Icons.Rounded.AccountBalanceWallet, null, tint = ParkColors.Primary, modifier = Modifier.size(26.dp))
                        Column {
                            Text("Số dư hiện tại trên thẻ", fontSize = 12.sp, color = ParkColors.TextSecondary)
                            Text(
                                currentBalance?.let { formatVnAmount(it.toString()) } ?: "Đang đọc...",
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                color = ParkColors.PrimaryDark
                            )
                        }
                    }
                    if (cardId != null) {
                        Text("Thẻ #$cardId", fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = ParkColors.TextSecondary)
                    }
                }

                Divider(color = ParkColors.Border)

                OutlinedTextField(
                    value = amountText,
                    onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 9) amountText = it },
                    label = { Text("Số tiền muốn nạp (VNĐ)") },
                    enabled = waitingOrderId == null && !isLoading,
                    singleLine = true,
                    colors = lightTextFieldColors(),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                )

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    quickAmounts.forEach { preset ->
                        OutlinedButton(
                            onClick = { amountText = preset.toString() },
                            enabled = waitingOrderId == null && !isLoading,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                "${preset / 1000}k",
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (amountText == preset.toString()) ParkColors.Primary else ParkColors.TextPrimary
                            )
                        }
                    }
                }

                StatusBanner(errorText, isError = true)
                if (successTitle != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ParkColors.SuccessBg, RoundedCornerShape(10.dp))
                            .border(1.dp, ParkColors.SuccessBorder, RoundedCornerShape(10.dp))
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Rounded.CheckCircle, null, tint = ParkColors.Success, modifier = Modifier.size(20.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(successTitle!!, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ParkColors.Success)
                            if (!successSubtitle.isNullOrBlank()) {
                                Text(successSubtitle!!, fontSize = 12.sp, color = ParkColors.TextSecondary)
                            }
                        }
                    }
                }

                if (waitingOrderId != null) {
                    AppCard(modifier = Modifier.fillMaxWidth()) {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp, color = ParkColors.Primary)
                                Text(statusMessage ?: "Đang chờ thanh toán ZaloPay...", fontSize = 13.sp, fontWeight = FontWeight.Medium, color = ParkColors.TextPrimary)
                            }
                            Text("Số tiền: ${formatVnAmount(waitingAmount.toString())}", fontSize = 12.sp, color = ParkColors.TextSecondary)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SecondaryButton(
                                    text = "Mở lại trang ZaloPay",
                                    onClick = { waitingPayUrl?.let { openBrowser(it) } },
                                    leadingIcon = Icons.Rounded.OpenInBrowser,
                                    modifier = Modifier.weight(1f)
                                )
                                SecondaryButton(
                                    text = "Hủy",
                                    onClick = { cancelWaiting() },
                                    textColor = ParkColors.Error,
                                    borderColor = ParkColors.ErrorBorder,
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                } else {
                    PrimaryButton(
                        text = if (isLoading) "Đang tạo đơn ZaloPay..." else "Nạp tiền qua ZaloPay",
                        onClick = { startZaloPayTopup() },
                        enabled = !isLoading && amountText.isNotBlank(),
                        isLoading = isLoading,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }
    }
}
