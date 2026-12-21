package screen

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.CardLogDTO
import data.api.CardSummaryDTO
import data.repository.CardRepository
import kotlinx.coroutines.launch
import org.jetbrains.skia.Image as SkiaImage
import ui.ParkColors
import util.formatVnAmount
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Base64

@Composable
fun CardListScreen(repository: CardRepository) {
    var cards by remember { mutableStateOf<List<CardSummaryDTO>>(emptyList()) }
    var search by remember { mutableStateOf("") }
    var statusFilter by remember { mutableStateOf("ALL") }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }

    // Lock dialog
    var lockTargetCard by remember { mutableStateOf<CardSummaryDTO?>(null) }
    var lockReasonInput by remember { mutableStateOf("") }

    // History & Avatar dialog
    var historyTargetCard by remember { mutableStateOf<CardSummaryDTO?>(null) }
    var historyLogs by remember { mutableStateOf<List<CardLogDTO>>(emptyList()) }
    var historyAvatar by remember { mutableStateOf<ImageBitmap?>(null) }
    var isHistoryLoading by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    fun loadCards() {
        scope.launch {
            isLoading = true
            errorText = null
            repository.getCards(
                search = search.takeIf { it.isNotBlank() },
                status = statusFilter.takeIf { it != "ALL" }
            ).onSuccess {
                cards = it
            }.onFailure {
                errorText = it.message
            }
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { loadCards() }

    Column(modifier = Modifier.fillMaxSize()) {
        ui.SectionHeader(
            title = "Danh sách thẻ công viên",
            subtitle = "Tra cứu, khóa/mở khóa từ xa và xem lịch sử hoạt động (${cards.size} thẻ)"
        )

        ui.StatusBanner(errorText, isError = true)
        ui.StatusBanner(successText)
        if (errorText != null || successText != null) Spacer(Modifier.height(10.dp))

        // Thanh tìm kiếm & lọc
        Row(
            modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                placeholder = { Text("Tìm theo ID, họ tên, SĐT...") },
                modifier = Modifier.weight(1f),
                colors = ui.lightTextFieldColors(),
                shape = RoundedCornerShape(10.dp),
                singleLine = true
            )
            listOf("ALL" to "Tất cả", "ACTIVE" to "Hoạt động", "LOCKED" to "Bị khóa").forEach { (key, label) ->
                val selected = statusFilter == key
                Button(
                    onClick = { statusFilter = key; loadCards() },
                    colors = ButtonDefaults.buttonColors(
                        backgroundColor = if (selected) ParkColors.Primary else ParkColors.Surface,
                        contentColor = if (selected) Color.White else ParkColors.TextPrimary
                    ),
                    shape = RoundedCornerShape(10.dp),
                    elevation = ButtonDefaults.elevation(0.dp)
                ) {
                    Text(label, fontSize = 13.sp)
                }
            }
            Button(
                onClick = { loadCards() },
                colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.PrimaryDark, contentColor = Color.White),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Rounded.Search, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text("Tìm", fontSize = 13.sp)
            }
        }

        if (isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ParkColors.Primary)
            }
        } else if (cards.isEmpty()) {
            ui.AppCard(modifier = Modifier.fillMaxWidth()) {
                Text("Chưa có thẻ nào phù hợp.", color = ParkColors.TextSecondary)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(cards, key = { it.id }) { card ->
                    val isLocked = card.status != "ACTIVE"
                    Card(
                        modifier = Modifier.fillMaxWidth().border(1.dp, ParkColors.Border, RoundedCornerShape(12.dp)),
                        shape = RoundedCornerShape(12.dp),
                        backgroundColor = ParkColors.Surface,
                        elevation = 0.dp
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(16.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("#${card.id} — ${card.fullName ?: "(Chưa có tên)"}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ParkColors.TextPrimary)
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isLocked) ParkColors.ErrorBg else ParkColors.SuccessBg)
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            if (isLocked) "BỊ KHÓA" else "HOẠT ĐỘNG",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isLocked) ParkColors.Error else ParkColors.Success
                                        )
                                    }
                                    if (card.isInside) {
                                        Box(
                                            modifier = Modifier.clip(RoundedCornerShape(6.dp)).background(ParkColors.PrimarySoft).padding(horizontal = 8.dp, vertical = 2.dp)
                                        ) {
                                            Text("TRONG CÔNG VIÊN", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ParkColors.PrimaryDark)
                                        }
                                    }
                                }
                                Text(
                                    "SĐT: ${card.phoneNumber ?: "-"}  |  Số dư: ${formatVnAmount(card.balance.toString())}  |  HSD vé tháng: ${card.expiredDate ?: "-"}  |  Đổi PIN lần đầu: ${if (card.mustChangePin) "Chưa đổi" else "Đã đổi"}",
                                    fontSize = 13.sp,
                                    color = ParkColors.TextSecondary
                                )
                                if (isLocked && !card.lockReason.isNullOrBlank()) {
                                    Text("Lý do khóa: ${card.lockReason}", fontSize = 12.sp, color = ParkColors.Error, fontWeight = FontWeight.Medium)
                                }
                            }

                            Spacer(Modifier.width(12.dp))
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        historyTargetCard = card
                                        historyAvatar = null
                                        isHistoryLoading = true
                                        scope.launch {
                                            repository.getCardAvatar(card.id).onSuccess { b64 ->
                                                historyAvatar = if (!b64.isNullOrBlank()) {
                                                    runCatching {
                                                        val bytes = Base64.getDecoder().decode(b64)
                                                        val skiaImg = SkiaImage.makeFromEncoded(bytes)
                                                        org.jetbrains.skia.Bitmap.makeFromImage(skiaImg).asComposeImageBitmap()
                                                    }.getOrNull()
                                                } else null
                                            }
                                            repository.getCardHistory(card.id)
                                                .onSuccess { historyLogs = it }
                                                .onFailure { errorText = it.message }
                                            isHistoryLoading = false
                                        }
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                ) {
                                    Icon(Icons.Rounded.History, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Lịch sử", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                }

                                if (isLocked) {
                                    Button(
                                        onClick = {
                                            scope.launch {
                                                repository.updateCardStatus(card.id, "ACTIVE", null)
                                                    .onSuccess {
                                                        successText = "Đã mở khóa thẻ #${card.id}"
                                                        loadCards()
                                                    }
                                                    .onFailure { errorText = it.message }
                                            }
                                        },
                                        colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Success, contentColor = Color.White),
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                    ) {
                                        Text("Mở khóa", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            lockTargetCard = card
                                            lockReasonInput = ""
                                        },
                                        colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Error, contentColor = Color.White),
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp)
                                    ) {
                                        Text("Khóa thẻ", fontSize = 12.sp, maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Dialog khóa thẻ
    lockTargetCard?.let { target ->
        AlertDialog(
            onDismissRequest = { lockTargetCard = null },
            title = { Text("Khóa thẻ #${target.id} — ${target.fullName ?: ""}", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nhập lý do khóa (sẽ hiển thị cho khách hàng khi quẹt thẻ):", fontSize = 13.sp, color = ParkColors.TextSecondary)
                    OutlinedTextField(
                        value = lockReasonInput,
                        onValueChange = { lockReasonInput = it },
                        placeholder = { Text("VD: Khách báo mất thẻ / Khóa tạm thời") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val reason = lockReasonInput.trim().ifEmpty { "Bị khóa bởi quản trị viên" }
                        scope.launch {
                            repository.updateCardStatus(target.id, "LOCKED", reason)
                                .onSuccess {
                                    successText = "Đã khóa thẻ #${target.id}"
                                    lockTargetCard = null
                                    loadCards()
                                }
                                .onFailure { errorText = it.message }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Error, contentColor = Color.White)
                ) { Text("Xác nhận khóa") }
            },
            dismissButton = {
                TextButton(onClick = { lockTargetCard = null }) { Text("Hủy") }
            }
        )
    }

    // Dialog chi tiết & lịch sử thẻ (kèm ảnh đại diện từ DB)
    historyTargetCard?.let { target ->
        androidx.compose.ui.window.Dialog(onDismissRequest = { historyTargetCard = null }) {
            Surface(
                modifier = Modifier.width(560.dp),
                shape = RoundedCornerShape(16.dp),
                color = ParkColors.Surface,
                border = BorderStroke(1.dp, ParkColors.BorderStrong),
                elevation = 8.dp
            ) {
                Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            if (historyAvatar != null) {
                                Image(
                                    bitmap = historyAvatar!!,
                                    contentDescription = "Avatar",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(50.dp).clip(CircleShape).border(1.5.dp, ParkColors.Primary, CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(50.dp).clip(CircleShape).background(ParkColors.PrimarySoft),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Person, null, tint = ParkColors.Primary)
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text("Thẻ #${target.id} — ${target.fullName ?: "(Chưa có tên)"}", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = ParkColors.TextPrimary)
                                Text("SĐT: ${target.phoneNumber ?: "-"}", fontSize = 12.sp, color = ParkColors.TextSecondary)
                            }
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(ParkColors.SuccessBg)
                                .border(1.dp, ParkColors.SuccessBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 10.dp, vertical = 5.dp)
                        ) {
                            Text(formatVnAmount(target.balance.toString()), fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ParkColors.Success)
                        }
                    }

                    Divider(color = ParkColors.Border)

                    Text("Lịch sử hoạt động", fontSize = 13.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary)

                    Box(modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 380.dp)) {
                        when {
                            isHistoryLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = ParkColors.Primary)
                            historyLogs.isEmpty() -> Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                                Text("Thẻ chưa có lịch sử giao dịch/hoạt động.", color = ParkColors.TextSecondary, fontSize = 13.sp)
                            }
                            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                items(historyLogs) { log ->
                                    val (badgeText, badgeBg, badgeFg) = formatActionBadge(log.actionType)
                                    val (shortTitle, codeMeta) = parseLogTitleAndMeta(log.actionType, log.detail)
                                    val timeStr = formatLogDateTime(log.createdAt)
                                    val metaLine = listOfNotNull(codeMeta, timeStr).joinToString(" • ")

                                    Row(
                                        modifier = Modifier.fillMaxWidth()
                                            .background(ParkColors.SurfaceMuted, RoundedCornerShape(10.dp))
                                            .border(1.dp, ParkColors.Border, RoundedCornerShape(10.dp))
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                Box(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(6.dp))
                                                        .background(badgeBg)
                                                        .padding(horizontal = 7.dp, vertical = 2.dp)
                                                ) {
                                                    Text(badgeText, fontSize = 10.sp, fontWeight = FontWeight.Bold, color = badgeFg, maxLines = 1, softWrap = false)
                                                }
                                                Text(shortTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = ParkColors.TextPrimary, maxLines = 1)
                                            }
                                            Text(metaLine, fontSize = 11.sp, color = ParkColors.TextSecondary, maxLines = 1)
                                        }
                                        Spacer(Modifier.width(12.dp))
                                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            val isTopup = log.actionType == "TOPUP"
                                            Text(
                                                if (log.amount > 0) "${if (isTopup) "+" else "-"}${formatVnAmount(log.amount.toString())}" else "0 đ",
                                                fontWeight = FontWeight.Bold,
                                                fontSize = 13.sp,
                                                color = if (isTopup) ParkColors.Success else ParkColors.TextPrimary,
                                                maxLines = 1, softWrap = false
                                            )
                                            Text("Sau GD: ${formatVnAmount(log.balanceAfter.toString())}", fontSize = 11.sp, color = ParkColors.TextSecondary, maxLines = 1, softWrap = false)
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        Button(
                            onClick = { historyTargetCard = null },
                            colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                        ) { Text("Đóng", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                    }
                }
            }
        }
    }
}

private fun formatActionBadge(actionType: String): Triple<String, Color, Color> = when (actionType) {
    "TOPUP" -> Triple("Nạp tiền", ParkColors.SuccessBg, ParkColors.Success)
    "GAME_PLAY" -> Triple("Chơi game", Color(0xFFEDE9FE), Color(0xFF6D28D9))
    "GATE_ENTRY" -> Triple("Vào cổng", ParkColors.PrimarySoft, ParkColors.PrimaryDark)
    "GATE_EXIT" -> Triple("Ra cổng", Color(0xFFFEF3C7), Color(0xFFB45309))
    "MONTHLY_PASS" -> Triple("Vé tháng", Color(0xFFFCE7F3), Color(0xFFBE185D))
    else -> Triple(actionType, ParkColors.SurfaceMuted, ParkColors.TextSecondary)
}

private fun parseLogTitleAndMeta(actionType: String, detail: String): Pair<String, String?> {
    if (actionType == "TOPUP" && detail.contains("ZaloPay", ignoreCase = true)) {
        val zpMatch = Regex("""ZP:\s*([A-Za-z0-9_]+)""").find(detail)?.groupValues?.getOrNull(1)
        val meta = zpMatch?.let { "Mã ZP: $it" }
        return Pair("Nạp tiền qua ZaloPay", meta)
    }
    return Pair(detail, null)
}

private fun formatLogDateTime(raw: String): String {
    return runCatching {
        val dt = LocalDateTime.parse(raw.take(19))
        dt.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
    }.getOrElse { raw.take(16).replace('T', ' ') }
}
