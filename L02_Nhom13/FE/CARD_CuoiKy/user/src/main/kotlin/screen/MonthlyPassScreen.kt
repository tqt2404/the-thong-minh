package screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountBalanceWallet
import androidx.compose.material.icons.rounded.EventAvailable
import androidx.compose.material.icons.rounded.Verified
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
import utils.formatVnAmount
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64

data class MonthlyPassPackage(
    val name: String,
    val months: Int,
    val price: Long
)

@OptIn(ExperimentalMaterialApi::class)
@Composable
fun MonthlyPassScreen(repository: CardRepository) {
    val monthlyPassPackages = remember {
        listOf(
            MonthlyPassPackage("1 tháng", 1, 100_000L),
            MonthlyPassPackage("3 tháng", 3, 270_000L),
            MonthlyPassPackage("6 tháng", 6, 540_000L),
            MonthlyPassPackage("1 năm", 12, 1_000_000L)
        )
    }

    var selectedPackage by remember { mutableStateOf(monthlyPassPackages[0]) }
    var expanded by remember { mutableStateOf(false) }
    var currentBalance by remember { mutableStateOf<Long?>(null) }
    var currentExpiry by remember { mutableStateOf<LocalDate?>(null) }
    var isChecking by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    val vnDateFmt = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy") }
    val vnZone = remember { ZoneId.of("Asia/Ho_Chi_Minh") }

    val today = LocalDate.now(vnZone)
    val hasActivePass = currentExpiry != null && !today.isAfter(currentExpiry)
    val baseDateForRenewal = if (hasActivePass) currentExpiry!! else today
    val projectedNewExpiry = baseDateForRenewal.plusMonths(selectedPackage.months.toLong())

    LaunchedEffect(Unit) {
        isChecking = true
        errorText = null
        try {
            val (bal, parsedExp) = withContext(Dispatchers.IO) {
                val money = CardManager.getMoneyFromCard()
                val cardInfo = CardManager.getCardInfo()
                val rawExpiry = cardInfo?.get("expired")?.replace("\u0000", "")?.trim()?.take(10)
                val parsed = if (!rawExpiry.isNullOrBlank() && rawExpiry != "-" && rawExpiry != "0") {
                    runCatching { LocalDate.parse(rawExpiry) }.getOrNull()
                } else null
                Pair(money, parsed)
            }
            currentBalance = bal
            currentExpiry = parsedExp
        } catch (e: Exception) {
            errorText = "Lỗi đọc thông tin thẻ: ${CardManager.formatCardError(e)}"
        } finally {
            isChecking = false
        }
    }

    val doPayment: () -> Unit = {
        scope.launch {
            isProcessing = true
            errorText = null
            successText = null
            try {
                val paymentAmount = selectedPackage.price
                val freshBalance = withContext(Dispatchers.IO) { CardManager.getMoneyFromCard() }
                currentBalance = freshBalance

                if (freshBalance < paymentAmount) {
                    errorText = "Số dư không đủ! Hiện có: ${formatVnAmount(freshBalance.toString())}, cần: ${formatVnAmount(paymentAmount.toString())}"
                    return@launch
                }

                val nowVn = LocalDate.now(vnZone)
                val base = if (currentExpiry != null && !nowVn.isAfter(currentExpiry)) currentExpiry!! else nowVn
                val newExpiryDate = base.plusMonths(selectedPackage.months.toLong())
                val expiryDateForCard = newExpiryDate.format(DateTimeFormatter.ISO_LOCAL_DATE)

                val (dbIdStr, msgB64, sigB64) = withContext(Dispatchers.IO) {
                    val dbId = CardManager.readCardIdFromChip()
                    // Tách riêng action "buy_monthly" và gắn hạn mới vào chữ ký RSA của thẻ
                    val txMessage = "buy_monthly:$dbId:$paymentAmount:$expiryDateForCard:${System.currentTimeMillis()}"
                    val txMessageBytes = txMessage.toByteArray(Charsets.UTF_8)
                    val cardSignature = CardManager.signChallengeWithCardRsa(txMessageBytes)
                    Triple(
                        dbId,
                        Base64.getEncoder().encodeToString(txMessageBytes),
                        Base64.getEncoder().encodeToString(cardSignature)
                    )
                }

                val dbIdInt = dbIdStr.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ")
                val buyRes = repository.buyMonthlyPass(
                    cardId = dbIdInt,
                    amount = paymentAmount,
                    expiredDate = expiryDateForCard,
                    months = selectedPackage.months,
                    message = msgB64,
                    signature = sigB64
                ).getOrThrow()
                if (!buyRes.success) throw Exception(buyRes.message)

                val authoritativeBalance = buyRes.balance
                withContext(Dispatchers.IO) {
                    CardManager.writeBalanceInPinSession(authoritativeBalance.toString())
                    CardManager.writeMonthlyPassExpiryToCard(expiryDateForCard)
                }

                currentBalance = authoritativeBalance
                currentExpiry = newExpiryDate
                successText = "${if (hasActivePass) "Gia hạn" else "Mua"} gói ${selectedPackage.name} thành công! " +
                    "Số dư mới: ${formatVnAmount(authoritativeBalance.toString())} • HSD mới: ${newExpiryDate.format(vnDateFmt)}"
            } catch (e: Exception) {
                errorText = "Lỗi thanh toán: ${CardManager.formatCardError(e)}"
            } finally {
                isProcessing = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        SectionHeader(
            title = "Vé tháng công viên",
            subtitle = "Mua mới hoặc gia hạn nối tiếp vé tháng bằng số dư thẻ"
        )

        if (isChecking) {
            Box(modifier = Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ParkColors.Primary)
            }
        } else {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                AppCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Icon(Icons.Rounded.AccountBalanceWallet, null, tint = ParkColors.Primary, modifier = Modifier.size(28.dp))
                            Column {
                                Text("Số dư hiện tại", fontSize = 12.sp, color = ParkColors.TextSecondary)
                                Text(
                                    formatVnAmount((currentBalance ?: 0L).toString()),
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ParkColors.Primary
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (hasActivePass) ParkColors.SuccessBg else ParkColors.SurfaceMuted,
                            border = BorderStroke(1.dp, if (hasActivePass) ParkColors.SuccessBorder else ParkColors.Border),
                            elevation = 0.dp
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    if (hasActivePass) Icons.Rounded.Verified else Icons.Rounded.EventAvailable,
                                    null,
                                    tint = if (hasActivePass) ParkColors.Success else ParkColors.TextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Text(
                                    if (hasActivePass) "Còn hạn đến ${currentExpiry!!.format(vnDateFmt)}" else "Chưa có / Đã hết hạn",
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (hasActivePass) ParkColors.Success else ParkColors.TextSecondary
                                )
                            }
                        }
                    }
                }

                AppCard(modifier = Modifier.fillMaxWidth()) {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text(
                            if (hasActivePass) "Gia hạn nối tiếp vé tháng" else "Chọn gói vé tháng",
                            fontSize = 17.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkColors.TextPrimary
                        )

                        ExposedDropdownMenuBox(
                            expanded = expanded,
                            onExpandedChange = { if (!isProcessing) expanded = !expanded }
                        ) {
                            OutlinedTextField(
                                value = "${selectedPackage.name} — ${formatVnAmount(selectedPackage.price.toString())}",
                                onValueChange = {},
                                readOnly = true,
                                label = { Text("Gói vé") },
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
                                modifier = Modifier.fillMaxWidth(),
                                colors = darkTextFieldColors(),
                                shape = RoundedCornerShape(10.dp)
                            )

                            ExposedDropdownMenu(
                                expanded = expanded,
                                onDismissRequest = { expanded = false }
                            ) {
                                monthlyPassPackages.forEach { pkg ->
                                    DropdownMenuItem(
                                        onClick = {
                                            selectedPackage = pkg
                                            expanded = false
                                        }
                                    ) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween
                                        ) {
                                            Text(pkg.name, fontWeight = FontWeight.SemiBold, color = ParkColors.TextPrimary)
                                            Text(formatVnAmount(pkg.price.toString()), fontWeight = FontWeight.Bold, color = ParkColors.Primary)
                                        }
                                    }
                                }
                            }
                        }

                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(10.dp),
                            color = ParkColors.SurfaceMuted,
                            border = BorderStroke(1.dp, ParkColors.Border),
                            elevation = 0.dp
                        ) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Gói đã chọn", fontSize = 13.sp, color = ParkColors.TextSecondary)
                                    Text(selectedPackage.name, fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Hạn mới sau khi thanh toán", fontSize = 13.sp, color = ParkColors.TextSecondary)
                                    Text(projectedNewExpiry.format(vnDateFmt), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ParkColors.Success)
                                }
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Số tiền thanh toán", fontSize = 13.sp, color = ParkColors.TextSecondary)
                                    Text(formatVnAmount(selectedPackage.price.toString()), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ParkColors.Primary)
                                }
                            }
                        }

                        StatusBanner(errorText, isError = true)
                        StatusBanner(successText)

                        PrimaryButton(
                            text = if (isProcessing) "Đang thanh toán..." else "${if (hasActivePass) "Gia hạn" else "Thanh toán"} ${formatVnAmount(selectedPackage.price.toString())}",
                            leadingIcon = Icons.Rounded.EventAvailable,
                            onClick = doPayment,
                            enabled = !isProcessing,
                            isLoading = isProcessing,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }
    }
}
