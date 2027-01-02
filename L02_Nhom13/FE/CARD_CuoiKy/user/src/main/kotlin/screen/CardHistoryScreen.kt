package screen

import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.CardLogDTO
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
import utils.CardManager
import utils.formatVnAmount
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun CardHistoryScreen(repository: CardRepository) {
    var logs by remember { mutableStateOf<List<CardLogDTO>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    suspend fun loadHistory() {
        isLoading = true
        errorText = null
        try {
            val dbId = withContext(Dispatchers.IO) {
                CardManager.readCardIdFromChip().toIntOrNull()
            } ?: throw Exception("Không đọc được ID thẻ từ chip")

            repository.getCardHistory(dbId)
                .onSuccess { logs = it }
                .onFailure { errorText = it.message ?: "Không tải được lịch sử thẻ" }
        } catch (e: Exception) {
            errorText = CardManager.formatCardError(e)
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { loadHistory() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SectionHeader(
                    title = "Lịch sử thẻ",
                    subtitle = "Theo dõi toàn bộ lượt vào/ra cổng, chơi trò chơi và nạp/tiêu tiền (${logs.size} bản ghi)"
                )
            }
            IconButton(
                enabled = !isLoading,
                onClick = { scope.launch { loadHistory() } }
            ) {
                Icon(Icons.Rounded.Refresh, contentDescription = "Tải lại", tint = ParkColors.Primary)
            }
        }

        StatusBanner(errorText, isError = true)
        if (errorText != null) Spacer(Modifier.height(10.dp))

        when {
            isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ParkColors.Primary)
            }
            errorText != null && logs.isEmpty() -> Unit
            logs.isEmpty() -> AppCard(modifier = Modifier.fillMaxWidth()) {
                Text("Thẻ chưa có lịch sử giao dịch hoặc hoạt động nào.", color = ParkColors.TextSecondary)
            }
            else -> {
                val listState = rememberLazyListState()
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                items(logs, key = { it.id }) { log ->
                    val isTopup = log.actionType == "TOPUP"
                    val (badgeLabel, badgeBg, badgeFg) = when (log.actionType) {
                        "TOPUP" -> Triple("Nạp tiền", ParkColors.SuccessBg, ParkColors.Success)
                        "GATE_ENTRY" -> Triple("Vào cổng", ParkColors.PrimarySoft, ParkColors.Primary)
                        "GATE_EXIT" -> Triple("Ra cổng", ParkColors.WarningBg, ParkColors.Warning)
                        "MONTHLY_PASS" -> Triple("Vé tháng", Color(0xFF831843).copy(alpha = 0.45f), Color(0xFFF9A8D4))
                        "GAME_PLAY" -> Triple("Chơi game", Color(0xFF4C1D95).copy(alpha = 0.45f), Color(0xFFC4B5FD))
                        "CARD_LOCK" -> Triple("Khóa thẻ", ParkColors.ErrorBg, ParkColors.Error)
                        "CARD_UNLOCK" -> Triple("Mở khóa", ParkColors.SuccessBg, ParkColors.Success)
                        "PIN_CHANGE" -> Triple("Đổi PIN", ParkColors.PrimarySoft, ParkColors.Primary)
                        else -> Triple(log.actionType, ParkColors.SurfaceMuted, ParkColors.TextSecondary)
                    }
                    val (shortTitle, codeMeta) = if (isTopup && log.detail.contains("ZaloPay", ignoreCase = true)) {
                        val zp = Regex("""ZP:\s*([A-Za-z0-9_]+)""").find(log.detail)?.groupValues?.getOrNull(1)
                        Pair("Nạp tiền qua ZaloPay", zp?.let { "Mã ZP: $it" })
                    } else {
                        Pair(log.detail, null)
                    }
                    val timeStr = runCatching {
                        LocalDateTime.parse(log.createdAt.take(19)).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                    }.getOrElse { log.createdAt.take(16).replace('T', ' ') }
                    val metaLine = listOfNotNull(codeMeta, timeStr).joinToString(" • ")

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
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(badgeBg)
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(badgeLabel, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = badgeFg, maxLines = 1, softWrap = false)
                                    }
                                    Text(
                                        shortTitle,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = 14.sp,
                                        color = ParkColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(metaLine, fontSize = 12.sp, color = ParkColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    if (log.amount > 0L) "${if (isTopup) "+" else "-"}${formatVnAmount(log.amount.toString())}" else "0 đ",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 14.sp,
                                    color = if (isTopup) ParkColors.Success else ParkColors.TextPrimary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text("Số dư sau: ${formatVnAmount(log.balanceAfter.toString())}", fontSize = 12.sp, color = ParkColors.TextSecondary, maxLines = 1, softWrap = false)
                            }
                        }
                    }
                }
            }
                    VerticalScrollbar(
                        adapter = rememberScrollbarAdapter(listState),
                        modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                        style = darkScrollbarStyle()
                    )
                }
            }
        }
    }
}
