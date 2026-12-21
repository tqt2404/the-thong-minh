package screen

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

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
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
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Icon(Icons.Rounded.History, null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("Lịch sử", fontSize = 12.sp)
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
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Mở khóa", fontSize = 12.sp)
                                    }
                                } else {
                                    Button(
                                        onClick = {
                                            lockTargetCard = card
                                            lockReasonInput = ""
                                        },
                                        colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Error, contentColor = Color.White),
                                        shape = RoundedCornerShape(8.dp)
                                    ) {
                                        Text("Khóa thẻ", fontSize = 12.sp)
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
        AlertDialog(
            onDismissRequest = { historyTargetCard = null },
            title = {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (historyAvatar != null) {
                        Image(
                            bitmap = historyAvatar!!,
                            contentDescription = "Avatar",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(48.dp).clip(CircleShape).border(1.5.dp, ParkColors.Primary, CircleShape)
                        )
                    } else {
                        Box(
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(ParkColors.PrimarySoft),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(Icons.Rounded.Person, null, tint = ParkColors.Primary)
                        }
                    }
                    Column {
                        Text("Thẻ #${target.id} — ${target.fullName ?: "(Chưa có tên)"}", fontWeight = FontWeight.Bold, fontSize = 16.sp)
                        Text("SĐT: ${target.phoneNumber ?: "-"} • Số dư: ${formatVnAmount(target.balance.toString())}", fontSize = 12.sp, color = ParkColors.TextSecondary)
                    }
                }
            },
            text = {
                Box(modifier = Modifier.width(520.dp).heightIn(min = 160.dp, max = 380.dp)) {
                    when {
                        isHistoryLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                        historyLogs.isEmpty() -> Text("Thẻ chưa có lịch sử giao dịch/hoạt động.", color = ParkColors.TextSecondary)
                        else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(historyLogs) { log ->
                                Row(
                                    modifier = Modifier.fillMaxWidth().border(1.dp, ParkColors.Border, RoundedCornerShape(8.dp)).padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text("${log.actionType} — ${log.detail}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                        Text(log.createdAt.take(19).replace('T', ' '), fontSize = 11.sp, color = ParkColors.TextSecondary)
                                    }
                                    Column(horizontalAlignment = Alignment.End) {
                                        Text(
                                            if (log.amount > 0) "${if (log.actionType == "TOPUP") "+" else "-"}${formatVnAmount(log.amount.toString())}" else "0 đ",
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 13.sp,
                                            color = if (log.actionType == "TOPUP") ParkColors.Success else ParkColors.TextPrimary
                                        )
                                        Text("Sau GD: ${formatVnAmount(log.balanceAfter.toString())}", fontSize = 11.sp, color = ParkColors.TextSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(onClick = { historyTargetCard = null }) { Text("Đóng") }
            }
        )
    }
}
