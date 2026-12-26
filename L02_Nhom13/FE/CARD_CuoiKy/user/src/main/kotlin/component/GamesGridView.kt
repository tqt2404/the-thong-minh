package component

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Attractions
import androidx.compose.material.icons.rounded.ExitToApp
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.GameDTO
import ui.ParkColors
import utils.formatVnAmount

@Composable
fun GamesGridView(
    games: List<GameDTO>,
    hasMonthlyPass: Boolean,
    entryTimeText: String?,
    isLoading: Boolean,
    isCardBlocked: Boolean,
    errorMessage: String?,
    successMessage: String?,
    onExitPark: () -> Unit,
    onPlayGame: (GameDTO) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().height(480.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // Thanh trạng thái đang trong công viên + nút Ra cổng duy nhất
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = ParkColors.SurfaceMuted,
            border = BorderStroke(1.dp, ParkColors.Border),
            elevation = 0.dp
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Khu Trò chơi Công viên", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                        Box(
                            modifier = Modifier
                                .background(ParkColors.WarningBg, RoundedCornerShape(6.dp))
                                .border(1.dp, ParkColors.WarningBorder, RoundedCornerShape(6.dp))
                                .padding(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            Text("Đang trong công viên", fontSize = 11.sp, fontWeight = FontWeight.SemiBold, color = ParkColors.Warning, maxLines = 1, softWrap = false)
                        }
                    }
                    val metaText = buildString {
                        append(if (hasMonthlyPass) "Vé tháng (Miễn phí cổng)" else "Vé lượt")
                        if (!entryTimeText.isNullOrBlank()) append(" • Giờ vào: $entryTimeText")
                        append(" • ${games.size} trò chơi")
                    }
                    Text(metaText, fontSize = 12.sp, color = ParkColors.TextSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }

                Spacer(Modifier.width(12.dp))
                Button(
                    onClick = onExitPark,
                    enabled = !isLoading && !isCardBlocked,
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Warning, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) {
                    Icon(Icons.Rounded.ExitToApp, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(if (isLoading) "Đang xử lý..." else "Ra cổng", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        ui.StatusBanner(errorMessage, isError = true)
        ui.StatusBanner(successMessage)

        if (games.isEmpty()) {
            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text("Hiện chưa có trò chơi nào đang hoạt động.", color = ParkColors.TextSecondary)
            }
        } else {
            val rows = games.chunked(2)
            val listState = rememberLazyListState()
            Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxSize().padding(end = 10.dp)
                ) {
                    items(rows) { pair ->
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            pair.forEach { game ->
                                Card(
                                    modifier = Modifier.weight(1f).border(1.dp, ParkColors.Border, RoundedCornerShape(12.dp)),
                                    shape = RoundedCornerShape(12.dp),
                                    backgroundColor = ParkColors.Surface,
                                    elevation = 0.dp
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                                            modifier = Modifier.weight(1f)
                                        ) {
                                            Box(
                                                modifier = Modifier.size(40.dp).background(ParkColors.PrimarySoft, RoundedCornerShape(10.dp)),
                                                contentAlignment = Alignment.Center
                                            ) {
                                                Icon(Icons.Rounded.Attractions, null, tint = ParkColors.Primary, modifier = Modifier.size(22.dp))
                                            }
                                            Column {
                                                Text(game.name, fontWeight = FontWeight.Bold, fontSize = 14.sp, color = ParkColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text("${formatVnAmount(game.pricePerTurn.toString())} / lượt", fontSize = 12.sp, color = ParkColors.TextSecondary)
                                            }
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Button(
                                            onClick = { onPlayGame(game) },
                                            enabled = !isLoading && !isCardBlocked,
                                            colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                                            shape = RoundedCornerShape(8.dp),
                                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                                        ) {
                                            Text("Chơi ngay", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                                        }
                                    }
                                }
                            }
                            if (pair.size == 1) Spacer(Modifier.weight(1f))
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

@Composable
fun PinConfirmDialog(
    title: String,
    description: String,
    pin: String,
    onPinChange: (String) -> Unit,
    errorText: String?,
    confirmLabel: String,
    confirmColor: Color = ParkColors.Primary,
    isLoading: Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = { if (!isLoading) onDismiss() },
        backgroundColor = ParkColors.Surface,
        shape = RoundedCornerShape(14.dp),
        title = { Text(title, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(description, fontSize = 13.sp, color = ParkColors.TextSecondary)
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) onPinChange(it) },
                    label = { Text("Mã PIN (6 chữ số)") },
                    visualTransformation = PasswordVisualTransformation(),
                    colors = ui.lightTextFieldColors(),
                    shape = RoundedCornerShape(10.dp),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorText != null) Text(errorText, color = ParkColors.Error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isLoading && pin.length == 6,
                colors = ButtonDefaults.buttonColors(backgroundColor = confirmColor, contentColor = Color.White),
                shape = RoundedCornerShape(8.dp)
            ) { Text(if (isLoading) "Đang xử lý..." else confirmLabel) }
        },
        dismissButton = {
            TextButton(onClick = { if (!isLoading) onDismiss() }) {
                Text("Hủy", color = ParkColors.TextSecondary)
            }
        }
    )
}
