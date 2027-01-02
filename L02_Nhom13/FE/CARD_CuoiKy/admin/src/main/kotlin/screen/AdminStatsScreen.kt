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
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.AdminStatsResponse
import data.repository.CardRepository
import kotlinx.coroutines.launch
import ui.*
import utils.formatVnAmount

@Composable
fun AdminStatsScreen(repository: CardRepository) {
    var stats by remember { mutableStateOf<AdminStatsResponse?>(null) }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun loadStats() {
        scope.launch {
            isLoading = true
            errorText = null
            repository.getAdminStats()
                .onSuccess { stats = it }
                .onFailure { errorText = it.message ?: "Không thể tải dữ liệu thống kê" }
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { loadStats() }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SectionHeader(
                    title = "Thống kê công viên",
                    subtitle = "Tổng quan thẻ thành viên, lưu lượng khách và doanh thu dịch vụ"
                )
            }
            SecondaryButton(
                text = if (isLoading) "Đang tải..." else "Làm mới",
                enabled = !isLoading,
                onClick = { loadStats() },
                leadingIcon = Icons.Rounded.Refresh
            )
        }

        StatusBanner(errorText, isError = true)

        when {
            isLoading && stats == null -> {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = ParkColors.Primary)
                }
            }
            stats != null -> {
                val data = stats!!

                val totalPlays = data.gameStats.sumOf { it.playCount }

                Row(
                    modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    StatKpiCard(
                        title = "Tổng thẻ",
                        value = "${data.totalCards}",
                        subtitle = "Hoạt động: ${data.activeCards} • Khóa: ${data.lockedCards} • Trong CV: ${data.insidePark}",
                        icon = Icons.Rounded.CreditCard,
                        accentColor = ParkColors.Primary,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    StatKpiCard(
                        title = "Tổng lượt chơi",
                        value = "$totalPlays",
                        subtitle = "${data.gameStats.count { it.status == "ACTIVE" }} trò đang mở",
                        icon = Icons.Rounded.Attractions,
                        accentColor = ParkColors.Warning,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    StatKpiCard(
                        title = "Tổng tiền đã nạp",
                        value = formatVnAmount(data.totalTopup.toString()),
                        subtitle = "Tại quầy + ZaloPay",
                        icon = Icons.Rounded.AccountBalanceWallet,
                        accentColor = ParkColors.Success,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                    StatKpiCard(
                        title = "Doanh thu dịch vụ",
                        value = formatVnAmount(data.totalServiceRevenue.toString()),
                        subtitle = "Cổng + Vé tháng + Trò chơi",
                        icon = Icons.Rounded.TrendingUp,
                        accentColor = ParkColors.PrimaryDark,
                        modifier = Modifier.weight(1f).fillMaxHeight()
                    )
                }

                AppCard(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("Lượt chơi & doanh thu theo trò chơi", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)

                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .background(ParkColors.SurfaceMuted, RoundedCornerShape(8.dp))
                                .padding(horizontal = 14.dp, vertical = 10.dp)
                        ) {
                            Text("Trò chơi", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary, modifier = Modifier.weight(2f))
                            Text("Giá vé", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary, modifier = Modifier.weight(1f))
                            Text("Trạng thái", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary, modifier = Modifier.weight(1f))
                            Text("Lượt chơi", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary, modifier = Modifier.weight(0.8f))
                            Text("Doanh thu", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextSecondary, modifier = Modifier.weight(1.2f))
                        }

                        if (data.gameStats.isEmpty()) {
                            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                                Text("Chưa có trò chơi nào trong hệ thống.", color = ParkColors.TextSecondary, fontSize = 14.sp)
                            }
                        } else {
                            val listState = rememberLazyListState()
                            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize().padding(end = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                items(data.gameStats) { game ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth()
                                            .border(1.dp, ParkColors.Border, RoundedCornerShape(8.dp))
                                            .padding(horizontal = 14.dp, vertical = 12.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(game.name, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = ParkColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(2f))
                                        Text(formatVnAmount(game.pricePerTurn.toString()), fontSize = 13.sp, color = ParkColors.TextSecondary, modifier = Modifier.weight(1f))
                                        Box(modifier = Modifier.weight(1f)) {
                                            val isActive = game.status == "ACTIVE"
                                            Box(
                                                modifier = Modifier
                                                    .background(if (isActive) ParkColors.SuccessBg else ParkColors.ErrorBg, RoundedCornerShape(6.dp))
                                                    .border(1.dp, if (isActive) ParkColors.SuccessBorder else ParkColors.ErrorBorder, RoundedCornerShape(6.dp))
                                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                                            ) {
                                                Text(
                                                    if (isActive) "HOẠT ĐỘNG" else "TẠM NGỪNG",
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    color = if (isActive) ParkColors.Success else ParkColors.Error,
                                                    maxLines = 1,
                                                    softWrap = false
                                                )
                                            }
                                        }
                                        Text("${game.playCount}", fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary, modifier = Modifier.weight(0.8f))
                                        Text(formatVnAmount(game.revenue.toString()), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = ParkColors.Primary, modifier = Modifier.weight(1.2f))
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
            else -> {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text("Chưa có dữ liệu thống kê.", color = ParkColors.TextSecondary, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun StatKpiCard(
    title: String,
    value: String,
    subtitle: String,
    icon: ImageVector,
    accentColor: Color,
    modifier: Modifier = Modifier
) {
    AppCard(modifier = modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier.size(34.dp).background(accentColor.copy(alpha = 0.12f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(icon, null, tint = accentColor, modifier = Modifier.size(20.dp))
                }
                Text(
                    title,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = ParkColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Text(value, fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
            Text(subtitle, fontSize = 11.sp, color = ParkColors.TextSecondary)
        }
    }
}
