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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.GameDTO
import data.api.GameUpsertRequest
import data.repository.CardRepository
import kotlinx.coroutines.launch
import ui.*
import util.formatVnAmount

@Composable
fun ManageGamesScreen(repository: CardRepository) {
    var games by remember { mutableStateOf<List<GameDTO>>(emptyList()) }
    var isLoading by remember { mutableStateOf(false) }
    var isMutating by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var successText by remember { mutableStateOf<String?>(null) }

    var showDialog by remember { mutableStateOf(false) }
    var editingGame by remember { mutableStateOf<GameDTO?>(null) }
    var nameInput by remember { mutableStateOf("") }
    var priceInput by remember { mutableStateOf("") }
    var statusInput by remember { mutableStateOf("ACTIVE") }
    var dialogError by remember { mutableStateOf<String?>(null) }

    var deleteTargetGame by remember { mutableStateOf<GameDTO?>(null) }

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
                SectionHeader(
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
                    dialogError = null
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

        StatusBanner(errorText, isError = true)
        StatusBanner(successText)
        if (errorText != null || successText != null) Spacer(Modifier.height(10.dp))

        when {
            isLoading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ParkColors.Primary)
            }
            games.isEmpty() -> AppCard(modifier = Modifier.fillMaxWidth()) {
                Text("Chưa có trò chơi nào. Nhấn 'Thêm trò chơi' để tạo mới.", color = ParkColors.TextSecondary)
            }
            else -> {
                val listState = rememberLazyListState()
                Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize().padding(end = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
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
                            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Text(
                                        "#${game.id} — ${game.name}",
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 15.sp,
                                        color = ParkColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (isActive) ParkColors.SuccessBg else ParkColors.ErrorBg)
                                            .padding(horizontal = 8.dp, vertical = 2.dp)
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
                                Text("Giá vé: ${formatVnAmount(game.pricePerTurn.toString())} / lượt", fontSize = 13.sp, color = ParkColors.TextSecondary)
                            }

                            Spacer(Modifier.width(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                OutlinedButton(
                                    enabled = !isMutating,
                                    onClick = {
                                        editingGame = game
                                        nameInput = game.name
                                        priceInput = game.pricePerTurn.toString()
                                        statusInput = game.status
                                        dialogError = null
                                        showDialog = true
                                    },
                                    shape = RoundedCornerShape(8.dp)
                                ) { Text("Sửa", fontSize = 12.sp) }

                                Button(
                                    enabled = !isMutating,
                                    onClick = {
                                        scope.launch {
                                            isMutating = true
                                            errorText = null
                                            successText = null
                                            val nextStatus = if (isActive) "CLOSED" else "ACTIVE"
                                            repository.updateGame(game.id, GameUpsertRequest(game.name, game.pricePerTurn, nextStatus))
                                                .onSuccess {
                                                    successText = "Đã cập nhật trạng thái '${game.name}'"
                                                    loadGames()
                                                }
                                                .onFailure { errorText = it.message }
                                            isMutating = false
                                        }
                                    },
                                    colors = ButtonDefaults.buttonColors(
                                        backgroundColor = if (isActive) ParkColors.Warning else ParkColors.Success,
                                        contentColor = Color.White
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) { Text(if (isActive) "Tạm ngừng" else "Mở lại", fontSize = 12.sp) }

                                IconButton(
                                    enabled = !isMutating,
                                    onClick = { deleteTargetGame = game }
                                ) {
                                    Icon(Icons.Rounded.Delete, contentDescription = "Xóa", tint = ParkColors.Error)
                                }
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

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { if (!isMutating) showDialog = false },
            backgroundColor = ParkColors.Surface,
            shape = RoundedCornerShape(14.dp),
            title = { Text(if (editingGame == null) "Thêm trò chơi mới" else "Sửa trò chơi", fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatusBanner(dialogError, isError = true)
                    OutlinedTextField(
                        value = nameInput,
                        onValueChange = { if (it.length <= 100) nameInput = it },
                        label = { Text("Tên trò chơi") },
                        singleLine = true,
                        colors = lightTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = priceInput,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 8) priceInput = it },
                        label = { Text("Giá vé lượt (VNĐ)") },
                        singleLine = true,
                        colors = lightTextFieldColors(),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    enabled = !isMutating,
                    onClick = {
                        dialogError = null
                        val price = priceInput.toLongOrNull() ?: 0L
                        if (nameInput.isBlank()) {
                            dialogError = "Tên trò chơi không được để trống"
                            return@Button
                        }
                        if (price !in 1L..50_000_000L) {
                            dialogError = "Giá vé phải từ 1 đến 50.000.000 đ"
                            return@Button
                        }
                        scope.launch {
                            isMutating = true
                            val req = GameUpsertRequest(nameInput.trim(), price, statusInput)
                            val res = if (editingGame == null) repository.createGame(req).map { } else repository.updateGame(editingGame!!.id, req)
                            res.onSuccess {
                                successText = if (editingGame == null) "Đã thêm trò chơi mới" else "Đã cập nhật trò chơi"
                                showDialog = false
                                loadGames()
                            }.onFailure { dialogError = it.message ?: "Lưu trò chơi thất bại" }
                            isMutating = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text(if (isMutating) "Đang lưu..." else "Lưu") }
            },
            dismissButton = {
                TextButton(enabled = !isMutating, onClick = { showDialog = false }) {
                    Text("Hủy", color = ParkColors.TextSecondary)
                }
            }
        )
    }

    deleteTargetGame?.let { target ->
        AlertDialog(
            onDismissRequest = { if (!isMutating) deleteTargetGame = null },
            backgroundColor = ParkColors.Surface,
            shape = RoundedCornerShape(14.dp),
            title = { Text("Xác nhận xóa trò chơi", fontWeight = FontWeight.Bold, color = ParkColors.Error) },
            text = {
                Text(
                    "Bạn có chắc muốn xóa trò chơi '#${target.id} — ${target.name}' không? Hành động này không thể hoàn tác.",
                    fontSize = 13.sp,
                    color = ParkColors.TextSecondary
                )
            },
            confirmButton = {
                Button(
                    enabled = !isMutating,
                    onClick = {
                        scope.launch {
                            isMutating = true
                            errorText = null
                            successText = null
                            repository.deleteGame(target.id)
                                .onSuccess {
                                    successText = "Đã xóa '${target.name}'"
                                    deleteTargetGame = null
                                    loadGames()
                                }
                                .onFailure { errorText = it.message }
                            isMutating = false
                        }
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Error, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text("Xóa trò chơi") }
            },
            dismissButton = {
                TextButton(enabled = !isMutating, onClick = { deleteTargetGame = null }) {
                    Text("Hủy", color = ParkColors.TextSecondary)
                }
            }
        )
    }
}
