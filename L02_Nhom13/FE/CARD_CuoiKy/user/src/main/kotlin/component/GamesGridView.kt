package component

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Attractions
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
    isLoading: Boolean,
    isCardBlocked: Boolean,
    errorMessage: String?,
    successMessage: String?,
    onBackToGate: () -> Unit,
    onExitPark: () -> Unit,
    onPlayGame: (GameDTO) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth().height(460.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text("Khu Trò chơi Công viên", fontSize = 20.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                Text("Chọn trò chơi để quẹt thẻ thanh toán lượt chơi (${games.size} trò chơi)", fontSize = 13.sp, color = ParkColors.TextSecondary)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onBackToGate, shape = RoundedCornerShape(8.dp)) {
                    Icon(Icons.Rounded.ArrowBack, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Quay lại Cổng", fontSize = 13.sp)
                }
                Button(
                    onClick = onExitPark,
                    enabled = !isLoading && !isCardBlocked,
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Warning, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text("Ra cổng", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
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
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
                modifier = Modifier.fillMaxWidth().weight(1f)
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
        title = { Text(title, fontWeight = FontWeight.Bold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(description, fontSize = 13.sp)
                OutlinedTextField(
                    value = pin,
                    onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) onPinChange(it) },
                    label = { Text("Mã PIN") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (errorText != null) Text(errorText, color = ParkColors.Error, fontSize = 12.sp)
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = !isLoading && pin.length >= 4,
                colors = ButtonDefaults.buttonColors(backgroundColor = confirmColor, contentColor = Color.White)
            ) { Text(if (isLoading) "Đang xử lý..." else confirmLabel) }
        },
        dismissButton = { TextButton(onClick = { if (!isLoading) onDismiss() }) { Text("Hủy") } }
    )
}
