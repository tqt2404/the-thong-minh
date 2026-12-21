package component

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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.GameDTO
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.ParkColors
import utils.CardManager
import utils.calculateParkFee
import utils.formatVnAmount
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Base64

@Composable
fun EntryExitTab(repository: CardRepository) {
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }
    var isInside by remember { mutableStateOf(false) }
    var hasMonthlyPass by remember { mutableStateOf(false) }
    var entryTime by remember { mutableStateOf<LocalDateTime?>(null) }
    var pendingFee by remember { mutableStateOf<Long?>(null) }
    var showPaymentDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var isCardBlocked by remember { mutableStateOf(false) }

    // Chuyển sang màn hình riêng chỉ có Trò chơi sau khi vào được cổng
    var showGamesScreen by remember { mutableStateOf(false) }
    var games by remember { mutableStateOf<List<GameDTO>>(emptyList()) }
    var gameToPlayConfirm by remember { mutableStateOf<GameDTO?>(null) }
    var gamePin by remember { mutableStateOf("") }
    var gamePinError by remember { mutableStateOf<String?>(null) }
    var isSessionPinVerified by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) {
        val (blocked, expiryStr, statePair) = withContext(Dispatchers.IO) {
            val b = runCatching { CardManager.isCardBlocked() }.getOrDefault(false)
            val exp = runCatching { CardManager.getCardExpiryDate() }.getOrNull()
            val st = runCatching { CardManager.getEntryState() }.getOrDefault(Pair(false, 0L))
            Triple(b, exp, st)
        }
        isCardBlocked = blocked
        hasMonthlyPass = if (!expiryStr.isNullOrEmpty() && expiryStr != "0" && expiryStr.trim() != "-") {
            runCatching {
                val expiryDate = LocalDate.parse(expiryStr.trim().take(10), DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                !LocalDate.now().isAfter(expiryDate)
            }.getOrDefault(false)
        } else false

        isInside = statePair.first
        if (statePair.first) {
            showGamesScreen = true
            if (statePair.second > 0) {
                entryTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(statePair.second), ZoneId.systemDefault())
            }
        }

        repository.getActiveGames().onSuccess { games = it }
    }

    val handleEntry: () -> Unit = {
        scope.launch {
            isLoading = true
            errorMessage = null
            successMessage = null
            try {
                val blocked = withContext(Dispatchers.IO) { CardManager.isCardBlocked() }
                if (blocked) {
                    isCardBlocked = true
                    errorMessage = "🔒 Thẻ đã bị khóa do nhập sai PIN quá số lần cho phép!"
                    return@launch
                }

                val expiryStr = withContext(Dispatchers.IO) { CardManager.getCardExpiryDate() }
                val isPassValid = if (!expiryStr.isNullOrEmpty() && expiryStr != "0" && expiryStr.trim() != "-") {
                    runCatching {
                        val expiryDate = LocalDate.parse(expiryStr.trim().take(10), DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                        !LocalDate.now().isAfter(expiryDate)
                    }.getOrDefault(false)
                } else false
                hasMonthlyPass = isPassValid

                if (isPassValid) {
                    val (dbIdInt, msgB64, sigB64) = withContext(Dispatchers.IO) {
                        if (!isSessionPinVerified) CardManager.verifySystemSecret()
                        val dbIdStr = CardManager.getDatabaseId()
                        val id = dbIdStr.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ")
                        val txMsg = "gate_in:$dbIdStr:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                        val sig = CardManager.signDataWithCard(txMsg)
                        Triple(
                            id,
                            Base64.getEncoder().encodeToString(txMsg),
                            Base64.getEncoder().encodeToString(sig)
                        )
                    }

                    val gateRes = repository.gateEntry(
                        cardId = dbIdInt,
                        feeCharged = 0L,
                        isMonthlyPass = true,
                        message = msgB64,
                        signature = sigB64
                    ).getOrThrow()
                    if (!gateRes.success) throw Exception(gateRes.message)

                    val success = withContext(Dispatchers.IO) {
                        CardManager.entryGate(System.currentTimeMillis())
                    }
                    if (success) {
                        isInside = true
                        entryTime = LocalDateTime.now()
                        val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
                        successMessage = "✅ Vào khu vui chơi thành công lúc ${entryTime!!.format(formatter)} (Vé tháng - Miễn phí)"
                        showGamesScreen = true
                    } else {
                        errorMessage = "❌ Thẻ đã ở trong khu vui chơi!"
                    }
                } else {
                    pendingFee = calculateParkFee(LocalDateTime.now())
                    showPaymentDialog = true
                }
            } catch (e: Exception) {
                errorMessage = "Lỗi vào khu vui chơi: ${e.message}"
            } finally {
                isLoading = false
            }
        }
    }

    val handleExitRequest: () -> Unit = {
        scope.launch {
            isLoading = true
            errorMessage = null
            successMessage = null
            try {
                val (inside, dbIdInt, msgB64, sigB64) = withContext(Dispatchers.IO) {
                    val (ins, _) = CardManager.getEntryState()
                    if (!ins) {
                        listOf(false, null, null, null)
                    } else {
                        if (!isSessionPinVerified) CardManager.verifySystemSecret()
                        val dbIdStr = CardManager.getDatabaseId()
                        val id = dbIdStr.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ")
                        val txMsg = "gate_out:$dbIdStr:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                        val sig = CardManager.signDataWithCard(txMsg)
                        listOf(
                            true,
                            id,
                            Base64.getEncoder().encodeToString(txMsg),
                            Base64.getEncoder().encodeToString(sig)
                        )
                    }
                }
                if (inside == false) {
                    errorMessage = "❌ Thẻ chưa vào khu vui chơi!"
                } else {
                    val exitRes = repository.gateExit(dbIdInt as Int, msgB64 as String, sigB64 as String).getOrThrow()
                    if (!exitRes.success) throw Exception(exitRes.message)

                    val (status, _) = withContext(Dispatchers.IO) {
                        CardManager.exitGate(System.currentTimeMillis())
                    }
                    if (status == 0x01) {
                        isInside = false
                        entryTime = null
                        showGamesScreen = false
                        val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
                        successMessage = "✅ Ra khỏi khu vui chơi thành công lúc ${LocalDateTime.now().format(formatter)}"
                    } else {
                        errorMessage = "❌ Lỗi ra cổng (Thẻ từ chối lệnh Exit)"
                    }
                }
            } catch (e: Exception) {
                errorMessage = "Lỗi hệ thống: ${e.message}"
            } finally {
                isLoading = false
            }
        }
    }

    val handlePaymentWithPin: () -> Unit = {
        scope.launch {
            isLoading = true
            pinError = null
            try {
                val (pinSuccess, tries) = withContext(Dispatchers.IO) { CardManager.verifyPIN(pin) }
                if (!pinSuccess) {
                    if (tries == 0) {
                        isCardBlocked = true
                        pinError = "🔒 PIN đã bị khóa! Liên hệ quản trị viên."
                    } else {
                        pinError = "❌ Mã PIN không chính xác! Còn $tries lần thử."
                    }
                    pin = ""
                    return@launch
                }
                isSessionPinVerified = true

                val currentBalance = withContext(Dispatchers.IO) { CardManager.getMoneyFromCard() }
                if (currentBalance < pendingFee!!) {
                    pinError = "❌ Số dư không đủ! Hiện có: ${formatVnAmount(currentBalance.toString())}, Vé: ${formatVnAmount(pendingFee.toString())}"
                    return@launch
                }

                val feePaid = pendingFee!!
                val newBalance = currentBalance - feePaid
                val (dbIdStr, msgB64, sigB64) = withContext(Dispatchers.IO) {
                    val dbId = CardManager.getDatabaseId()
                    val txMessage = "pay:$dbId:$feePaid:${System.currentTimeMillis()}"
                    val txMessageBytes = txMessage.toByteArray(Charsets.UTF_8)
                    val cardSignature = CardManager.signDataWithCard(txMessageBytes)
                    val msgEncoded = Base64.getEncoder().encodeToString(txMessageBytes)
                    val sigEncoded = Base64.getEncoder().encodeToString(cardSignature)
                    Triple(dbId, msgEncoded, sigEncoded)
                }

                val dbIdInt = dbIdStr.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ")
                val gateRes = repository.gateEntry(dbIdInt, feePaid, false, msgB64, sigB64).getOrThrow()
                if (!gateRes.success) throw Exception(gateRes.message)

                withContext(Dispatchers.IO) {
                    CardManager.updateMoneyOnCardDirect(newBalance.toString())
                    val entered = CardManager.entryGate(System.currentTimeMillis())
                    if (!entered) throw Exception("Entry gate failed after payment")
                }

                isInside = true
                val now = LocalDateTime.now()
                entryTime = now
                val formatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")
                successMessage = "✅ Vào khu vui chơi thành công (${formatVnAmount(feePaid.toString())}) lúc ${now.format(formatter)}"
                showPinDialog = false
                showPaymentDialog = false
                pendingFee = null
                pin = ""
                showGamesScreen = true
            } catch (e: Exception) {
                pinError = "Lỗi thanh toán: ${e.message}"
            } finally {
                isLoading = false
            }
        }
    }

    val handlePlayGame: (GameDTO, String?) -> Unit = { game, inputPin ->
        scope.launch {
            isLoading = true
            gamePinError = null
            errorMessage = null
            successMessage = null
            try {
                if (!isSessionPinVerified) {
                    val pinToCheck = inputPin ?: ""
                    if (pinToCheck.length !in 4..6) {
                        gamePinError = "Vui lòng nhập PIN 4-6 số"
                        return@launch
                    }
                    val (ok, tries) = withContext(Dispatchers.IO) { CardManager.verifyPIN(pinToCheck) }
                    if (!ok) {
                        if (tries == 0) {
                            isCardBlocked = true
                            gamePinError = "🔒 Thẻ đã bị khóa do sai PIN 5 lần!"
                        } else {
                            gamePinError = "❌ PIN không đúng! Còn $tries lần thử."
                        }
                        gamePin = ""
                        return@launch
                    }
                    isSessionPinVerified = true
                }

                val (dbId, currentBal) = withContext(Dispatchers.IO) {
                    val id = CardManager.getDatabaseId().toIntOrNull()
                        ?: throw Exception("Không đọc được ID thẻ từ chip")
                    val bal = CardManager.getMoneyFromCard()
                    Pair(id, bal)
                }

                if (currentBal < game.pricePerTurn) {
                    val msg = "❌ Số dư không đủ chơi '${game.name}'! Hiện có: ${formatVnAmount(currentBal.toString())}, Giá: ${formatVnAmount(game.pricePerTurn.toString())}"
                    if (gameToPlayConfirm != null) gamePinError = msg else errorMessage = msg
                    return@launch
                }

                val newBalance = currentBal - game.pricePerTurn
                val (msgB64, sigB64) = withContext(Dispatchers.IO) {
                    val txMessage = "play:$dbId:${game.pricePerTurn}:${System.currentTimeMillis()}"
                    val msgBytes = txMessage.toByteArray(Charsets.UTF_8)
                    val sigBytes = CardManager.signDataWithCard(msgBytes)
                    Pair(Base64.getEncoder().encodeToString(msgBytes), Base64.getEncoder().encodeToString(sigBytes))
                }

                val res = repository.playGame(game.id, dbId, game.pricePerTurn, newBalance, msgB64, sigB64).getOrThrow()
                if (!res.success) throw Exception(res.message)

                withContext(Dispatchers.IO) {
                    CardManager.updateMoneyOnCardDirect(newBalance.toString())
                }

                successMessage = "🎢 ${res.message} Số dư còn lại: ${formatVnAmount(newBalance.toString())}"
                gameToPlayConfirm = null
                gamePin = ""
            } catch (e: Exception) {
                if (gameToPlayConfirm != null) gamePinError = "Lỗi: ${e.message}"
                else errorMessage = "Lỗi chơi trò chơi: ${e.message}"
            } finally {
                isLoading = false
            }
        }
    }

    if (showGamesScreen && isInside) {
        // MÀN HÌNH RIÊNG CHỈ CÓ TRÒ CHƠI (sau khi đã vào được cổng)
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
                    OutlinedButton(
                        onClick = { showGamesScreen = false; errorMessage = null; successMessage = null },
                        shape = RoundedCornerShape(8.dp)
                    ) {
                        Icon(Icons.Rounded.ArrowBack, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Quay lại Cổng", fontSize = 13.sp)
                    }
                    Button(
                        onClick = handleExitRequest,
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
                                            onClick = {
                                                if (isSessionPinVerified) handlePlayGame(game, null)
                                                else {
                                                    gamePin = ""
                                                    gamePinError = null
                                                    gameToPlayConfirm = game
                                                }
                                            },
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
    } else {
        // MÀN HÌNH VÀO/RA CỔNG NHƯ CŨ
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                if (isInside) "Ra khỏi khu vui chơi" else "Vào khu vui chơi",
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                color = ParkColors.TextPrimary,
                modifier = Modifier.padding(bottom = 6.dp)
            )
            Text(
                if (isInside) "Nhấn nút để ra khỏi khu vui chơi hoặc mở khu trò chơi" else "Quẹt thẻ để vào khu vui chơi",
                fontSize = 14.sp,
                color = ParkColors.TextSecondary,
                modifier = Modifier.padding(bottom = 20.dp)
            )

            Card(
                modifier = Modifier.fillMaxWidth().border(1.dp, ParkColors.Border, RoundedCornerShape(12.dp)),
                shape = RoundedCornerShape(12.dp),
                backgroundColor = ParkColors.SurfaceMuted,
                elevation = 0.dp
            ) {
                Column(modifier = Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Trạng thái", color = ParkColors.TextSecondary, fontSize = 14.sp)
                        Text(
                            if (isInside) "Đang trong khu vui chơi" else "Đang ở ngoài cổng",
                            color = if (isInside) ParkColors.Warning else ParkColors.TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 14.sp
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Loại vé", color = ParkColors.TextSecondary, fontSize = 14.sp)
                        Text(
                            if (hasMonthlyPass) "Vé tháng (Miễn phí)" else "Vé lượt",
                            color = ParkColors.PrimaryDark,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp
                        )
                    }
                    if (isInside && entryTime != null) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Giờ vào", color = ParkColors.TextSecondary, fontSize = 14.sp)
                            Text(
                                entryTime!!.format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss")),
                                color = ParkColors.TextPrimary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
            ui.StatusBanner(errorMessage, isError = true)
            ui.StatusBanner(successMessage)
            if (errorMessage != null || successMessage != null) Spacer(Modifier.height(12.dp))

            if (isInside) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(
                        onClick = { showGamesScreen = true; errorMessage = null; successMessage = null },
                        colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Text("Vào khu trò chơi", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                    Button(
                        onClick = handleExitRequest,
                        enabled = !isLoading && !isCardBlocked,
                        colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Warning, contentColor = Color.White),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.weight(1f).height(50.dp)
                    ) {
                        Text("Ra cửa", fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }
                }
            } else {
                Button(
                    onClick = handleEntry,
                    enabled = !isLoading && !isCardBlocked,
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) {
                    Text(if (isLoading) "Đang xử lý..." else "Vào cửa", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }

    if (showPaymentDialog && pendingFee != null) {
        AlertDialog(
            onDismissRequest = { if (!isLoading) showPaymentDialog = false },
            title = { Text("Thanh toán vé vào cổng", fontWeight = FontWeight.Bold) },
            text = { Text("Thẻ chưa có vé tháng. Phí vào cổng hiện tại là ${formatVnAmount(pendingFee.toString())}. Bạn có muốn thanh toán để vào cửa?") },
            confirmButton = {
                Button(
                    onClick = { showPaymentDialog = false; showPinDialog = true; pin = ""; pinError = null },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White)
                ) { Text("Tiếp tục") }
            },
            dismissButton = { TextButton(onClick = { showPaymentDialog = false }) { Text("Hủy") } }
        )
    }

    if (showPinDialog) {
        AlertDialog(
            onDismissRequest = { if (!isLoading) showPinDialog = false },
            title = { Text("Xác nhận mã PIN", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Nhập PIN để thanh toán ${formatVnAmount((pendingFee ?: 0L).toString())}:", fontSize = 13.sp)
                    OutlinedTextField(
                        value = pin,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) pin = it },
                        label = { Text("Mã PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (pinError != null) Text(pinError!!, color = ParkColors.Error, fontSize = 12.sp)
                }
            },
            confirmButton = {
                Button(
                    onClick = handlePaymentWithPin,
                    enabled = !isLoading && pin.length >= 4,
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White)
                ) { Text(if (isLoading) "Đang xử lý..." else "Xác nhận") }
            },
            dismissButton = { TextButton(onClick = { if (!isLoading) showPinDialog = false }) { Text("Hủy") } }
        )
    }

    gameToPlayConfirm?.let { g ->
        AlertDialog(
            onDismissRequest = { if (!isLoading) gameToPlayConfirm = null },
            title = { Text("Quẹt thẻ chơi: ${g.name}", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Giá vé: ${formatVnAmount(g.pricePerTurn.toString())}. Nhập mã PIN để xác thực thẻ:", fontSize = 13.sp)
                    OutlinedTextField(
                        value = gamePin,
                        onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 6) gamePin = it },
                        label = { Text("Mã PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    if (gamePinError != null) Text(gamePinError!!, color = ParkColors.Error, fontSize = 12.sp)
                }
            },
            confirmButton = {
                Button(
                    onClick = { handlePlayGame(g, gamePin) },
                    enabled = !isLoading && gamePin.length >= 4,
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Success, contentColor = Color.White)
                ) { Text(if (isLoading) "Đang xử lý..." else "Thanh toán & Chơi") }
            },
            dismissButton = { TextButton(onClick = { if (!isLoading) gameToPlayConfirm = null }) { Text("Hủy") } }
        )
    }
}
