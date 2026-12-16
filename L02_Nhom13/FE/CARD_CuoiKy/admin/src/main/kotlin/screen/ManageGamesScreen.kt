package screen

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.GameDTO
import data.api.GameUpsertRequest
import data.repository.CardRepository
import kotlinx.coroutines.launch
import ui.ParkColors
import util.formatVnAmount

@Composable
fun ManageGamesScreen(repository: CardRepository) {
    var games by remember { mutableStateOf<List<GameDTO>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }

    var showDialog by remember { mutableStateOf(false) }
    var editingGame by remember { mutableStateOf<GameDTO?>(null) }
    var nameInput by remember { mutableStateOf("") }
    var priceInput by remember { mutableStateOf("") }
    var statusInput by remember { mutableStateOf("ACTIVE") }

    val scope = rememberCoroutineScope()

    fun loadGames() {
        scope.launch {
            isLoading = true
            errorText = null
            repository.getGames("ALL")
                .onSuccess { games = it }
                .onFailure { errorText = it.message }
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { loadGames() }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f)) {
                ui.SectionHeader(
                    title = "Quản lý Trò chơi",
                    subtitle = "Thêm, sửa giá vé lượt và trạng thái hoạt động (${games.size} trò chơi)"
                )
            }
            Button(
                onClick = {
                    editingGame = null
                    nameInput = ""
                    priceInput = ""
                    statusInput = "ACTIVE"
                    showDialog = true
                },
                colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                shape = RoundedCornerShape(10.dp)
            ) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text("Thêm trò chơi")
            }
        }

        ui.StatusBanner(errorText, isError = true)
        ui.StatusBanner(successText)
        if (errorText != null || successText != null) Spacer(Modifier.height(10.dp))

        if (isLoading) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ParkColors.Primary)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(games, key = { it.id }) { game ->
                    val isActive = game.status == "ACTIVE"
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
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text("#${game.id} — ${game.name}", fontWeight = FontWeight.Bold, fontSize = 15.sp, color = ParkColors.TextPrimary)
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isActive) ParkColors.SuccessBg else ParkColors.ErrorBg)
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            if (isActive) "HOẠT ĐỘNG" else "NGỪNG",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isActive) ParkColors.Success else ParkColors.Error
                                        )
                                    }
                                }
                                Text("Giá vé: ${formatVnAmount(game.pricePerTurn.toString())} / lượt", fontSize = 13.sp, color = ParkColors.TextSecondary)
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(
                                    onClick = {
                                        editingGame = game
                                        nameInput = game.name
                                        priceInput = game.pricePerTurn.toString()
                                        statusInput = game.status
                                        showDialog = true
                                    },
                                    shape = RoundedCornerShape(8.dp)
                                ) { Text("Sửa", fontSize = 12.sp) }

                                Button(
                                    onClick = {
                                        scope.launch {
                                            val nextStatus = if (isActive) "CLOSED" else "ACTIVE"
                                            repository.updateGame(game.id, GameUpsertRequest(game.name, game.pricePerTurn, nextStatus))
                                                .onSuccess {
                                                    successText = "Đã cập nhật trạng thái '${game.name}'"
                                                    loadGames()
                                                }
                                                .onFailure { errorText = it.message }
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = if (isActive) ParkColors.Warning else ParkColors.Success,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) { Text(if (isActive) "Tạm ngừng" else "Mở lại", fontSize = 12.sp) }

                                IconButton(
                                    onClick = {
                                        scope.launch {
                                            repository.deleteGame(game.id)
                                                .onSuccess {
                                                    successText = "Đã xóa '${game.name}'"
                                                    loadGames()
                                                }
                                                .onFailure { errorText = it.message }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Xóa", tint = ParkColors.Error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text(if (editingGame == null) "Thêm trò chơi mới" else "Sửa trò chơi", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { nameInput = it },
                        label = { Text("Tên trò chơi") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = priceInput,
                        onValueChange = { if (it.all { c -> c.isDigit() }) priceInput = it },
                        label = { Text("Giá vé lượt (VNĐ)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val price = priceInput.toLongOrNull() ?: 0L
                        if (nameInput.isBlank() || price <= 0L) {
                            errorText = "Tên và giá vé (> 0) không hợp lệ"
                            return@Button
                        }
                        scope.launch {
                            val req = GameUpsertRequest(nameInput.trim(), price, statusInput)
                            val res = if (editingGame == null) repository.createGame(req).map { } else repository.updateGame(editingGame!!.id, req)
                            res.onSuccess {
                                successText = if (editingGame == null) "Đã thêm trò chơi mới" else "Đã cập nhật trò chơi"
                                showDialog = false
                                loadGames()
                            }.onFailure { errorText = it.message }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White)
                ) { Text("Lưu") }
            },
            dismissButton = {
                TextButton(onClick = { showDialog = false }) { Text("Hủy") }
            }
        )
    }
}
