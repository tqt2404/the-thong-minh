package component

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import data.api.CardLogDTO
import data.api.CardSummaryDTO
import ui.ParkColors
import utils.formatVnAmount
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

@Composable
fun CardHistoryDialog(
    target: CardSummaryDTO,
    avatar: ImageBitmap?,
    logs: List<CardLogDTO>,
    isLoading: Boolean,
    onDismiss: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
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
                        if (avatar != null) {
                            Image(
                                bitmap = avatar,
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
                        isLoading -> CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = ParkColors.Primary)
                        logs.isEmpty() -> Box(Modifier.fillMaxWidth().padding(vertical = 32.dp), contentAlignment = Alignment.Center) {
                            Text("Thẻ chưa có lịch sử giao dịch/hoạt động.", color = ParkColors.TextSecondary, fontSize = 13.sp)
                        }
                        else -> {
                            val listState = rememberLazyListState()
                            Box(modifier = Modifier.fillMaxSize()) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize().padding(end = 10.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                            items(logs) { log ->
                                val (badgeText, badgeBg, badgeFg) = formatActionBadge(log.actionType)
                                val (shortTitle, codeMeta) = parseLogTitleAndMeta(log.actionType, log.detail)
                                val metaLine = listOfNotNull(codeMeta, formatLogDateTime(log.createdAt)).joinToString(" • ")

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
                                            Text(shortTitle, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, color = ParkColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        Text(metaLine, fontSize = 11.sp, color = ParkColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
                                VerticalScrollbar(
                                    adapter = rememberScrollbarAdapter(listState),
                                    modifier = Modifier.align(Alignment.CenterEnd).fillMaxHeight(),
                                    style = ui.darkScrollbarStyle()
                                )
                            }
                        }
                    }
                }

                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    Button(
                        onClick = onDismiss,
                        colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp)
                    ) { Text("Đóng", fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
                }
            }
        }
    }
}

private fun formatActionBadge(actionType: String): Triple<String, Color, Color> = when (actionType) {
    "TOPUP" -> Triple("Nạp tiền", ParkColors.SuccessBg, ParkColors.Success)
    "GAME_PLAY" -> Triple("Chơi game", Color(0xFF4C1D95).copy(alpha = 0.45f), Color(0xFFC4B5FD))
    "GATE_ENTRY" -> Triple("Vào cổng", ParkColors.PrimarySoft, ParkColors.Primary)
    "GATE_EXIT" -> Triple("Ra cổng", ParkColors.WarningBg, ParkColors.Warning)
    "MONTHLY_PASS" -> Triple("Vé tháng", Color(0xFF831843).copy(alpha = 0.45f), Color(0xFFF9A8D4))
    "CARD_LOCK" -> Triple("Khóa thẻ", ParkColors.ErrorBg, ParkColors.Error)
    "CARD_UNLOCK" -> Triple("Mở khóa", ParkColors.SuccessBg, ParkColors.Success)
    "PIN_CHANGE" -> Triple("Đổi PIN", ParkColors.PrimarySoft, ParkColors.Primary)
    else -> Triple(actionType, ParkColors.SurfaceMuted, ParkColors.TextSecondary)
}

private fun parseLogTitleAndMeta(actionType: String, detail: String): Pair<String, String?> {
    if (actionType == "TOPUP" && detail.contains("ZaloPay", ignoreCase = true)) {
        val zpMatch = Regex("""ZP:\s*([A-Za-z0-9_]+)""").find(detail)?.groupValues?.getOrNull(1)
        return Pair("Nạp tiền qua ZaloPay", zpMatch?.let { "Mã ZP: $it" })
    }
    return Pair(detail, null)
}

private fun formatLogDateTime(raw: String): String = runCatching {
    LocalDateTime.parse(raw.take(19)).format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
}.getOrElse { raw.take(16).replace('T', ' ') }
