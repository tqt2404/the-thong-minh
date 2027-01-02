package component

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.GameDTO
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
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
fun GateAndGamesTab(repository: CardRepository) {
    var isInitializing by remember { mutableStateOf(true) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var successMessage by remember { mutableStateOf<String?>(null) }
    var isInside by remember { mutableStateOf(false) }
    var hasMonthlyPass by remember { mutableStateOf(false) }
    var mustChangePin by remember { mutableStateOf(false) }
    var entryTime by remember { mutableStateOf<LocalDateTime?>(null) }
    var pendingFee by remember { mutableStateOf<Long?>(null) }
    var showPaymentDialog by remember { mutableStateOf(false) }
    var showPinDialog by remember { mutableStateOf(false) }
    var pin by remember { mutableStateOf("") }
    var pinError by remember { mutableStateOf<String?>(null) }
    var isCardBlocked by remember { mutableStateOf(false) }

    var games by remember { mutableStateOf<List<GameDTO>>(emptyList()) }
    var gamePendingPinConfirm by remember { mutableStateOf<GameDTO?>(null) }
    var gamePendingQuickConfirm by remember { mutableStateOf<GameDTO?>(null) }
    var gamePin by remember { mutableStateOf("") }
    var gamePinError by remember { mutableStateOf<String?>(null) }
    var isSessionPinVerified by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()
    val dtFormatter = remember { DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm:ss") }

    suspend fun syncPinLockedToDb() {
        withContext(Dispatchers.IO) {
            runCatching {
                val id = CardManager.readCardIdFromChip().toIntOrNull() ?: return@runCatching
                val (mB64, sB64) = CardManager.buildSignedPinLockProof(id)
                repository.markPinLocked(id, mB64, sB64)
            }
        }
    }

    LaunchedEffect(Unit) {
        isInitializing = true
        try {
            val (blocked, expiryStr, statePair, dbIdInt) = withContext(Dispatchers.IO) {
                val b = runCatching { CardManager.isCardBlocked() }.getOrDefault(false)
                val exp = runCatching { CardManager.readMonthlyPassExpiryFromCard() }.getOrNull()
                val st = runCatching { CardManager.getEntryState() }.getOrDefault(Pair(false, 0L))
                val id = runCatching { CardManager.readCardIdFromChip().toIntOrNull() }.getOrNull()
                listOf(b, exp, st, id)
            }
            isCardBlocked = blocked as Boolean
            val expText = expiryStr as String?
            hasMonthlyPass = if (!expText.isNullOrEmpty() && expText != "0" && expText.trim() != "-") {
                runCatching {
                    val expiryDate = LocalDate.parse(expText.trim().take(10), DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                    !LocalDate.now().isAfter(expiryDate)
                }.getOrDefault(false)
            } else false

            @Suppress("UNCHECKED_CAST")
            val entryPair = statePair as Pair<Boolean, Long>
            isInside = entryPair.first
            if (entryPair.first && entryPair.second > 0) {
                entryTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(entryPair.second), ZoneId.systemDefault())
            }

            (dbIdInt as Int?)?.let { id ->
                repository.getCardStatus(id).onSuccess { st ->
                    mustChangePin = st.mustChangePin
                    if (st.status != "ACTIVE") {
                        isCardBlocked = true
                        errorMessage = st.lockReason?.takeIf { it.isNotBlank() } ?: "Thẻ đang bị khóa"
                    }
                }
            }

            repository.getActiveGames()
                .onSuccess { games = it }
                .onFailure { errorMessage = "Không tải được danh sách trò chơi: ${it.message}" }
        } finally {
            isInitializing = false
        }
    }

    val handleEntry: () -> Unit = {
        scope.launch {
            isLoading = true
            errorMessage = null
            successMessage = null
            try {
                if (mustChangePin) {
                    errorMessage = "Thẻ đang dùng PIN mặc định 123456. Vui lòng chuyển sang tab 'Đăng nhập' để đổi PIN trước."
                    return@launch
                }
                val blocked = withContext(Dispatchers.IO) { CardManager.isCardBlocked() }
                if (blocked) {
                    isCardBlocked = true
                    syncPinLockedToDb()
                    errorMessage = "Thẻ đã bị khóa do nhập sai PIN quá 3 lần!"
                    return@launch
                }

                val expiryStr = withContext(Dispatchers.IO) { CardManager.readMonthlyPassExpiryFromCard() }
                val isPassValid = if (!expiryStr.isNullOrEmpty() && expiryStr != "0" && expiryStr.trim() != "-") {
                    runCatching {
                        val expiryDate = LocalDate.parse(expiryStr.trim().take(10), DateTimeFormatter.ofPattern("yyyy-MM-dd"))
                        !LocalDate.now().isAfter(expiryDate)
                    }.getOrDefault(false)
                } else false
                hasMonthlyPass = isPassValid

                if (isPassValid) {
                    val (dbIdInt, msgB64, sigB64) = withContext(Dispatchers.IO) {
                        if (!isSessionPinVerified) CardManager.unlockMasterKeyWithSystemSecret()
                        val dbIdStr = CardManager.readCardIdFromChip()
                        val id = dbIdStr.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ")
                        val txMsg = "gate_in:$dbIdStr:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                        val sig = CardManager.signChallengeWithCardRsa(txMsg)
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
                        CardManager.recordGateEntryOnCard(System.currentTimeMillis())
                    }
                    if (success) {
                        isInside = true
                        entryTime = LocalDateTime.now()
                        successMessage = "Vào khu vui chơi thành công lúc ${entryTime!!.format(dtFormatter)} (Vé tháng - Miễn phí)"
                    } else {
                        errorMessage = "Thẻ đã ở trong khu vui chơi!"
                    }
                } else {
                    pendingFee = calculateParkFee(LocalDateTime.now())
                    showPaymentDialog = true
                }
            } catch (e: Exception) {
                errorMessage = "Lỗi vào khu vui chơi: ${CardManager.formatCardError(e)}"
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
                        if (!isSessionPinVerified) CardManager.unlockMasterKeyWithSystemSecret()
                        val dbIdStr = CardManager.readCardIdFromChip()
                        val id = dbIdStr.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ")
                        val txMsg = "gate_out:$dbIdStr:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                        val sig = CardManager.signChallengeWithCardRsa(txMsg)
                        listOf(
                            true,
                            id,
                            Base64.getEncoder().encodeToString(txMsg),
                            Base64.getEncoder().encodeToString(sig)
                        )
                    }
                }
                if (inside == false) {
                    errorMessage = "Thẻ chưa vào khu vui chơi!"
                } else {
                    val exitRes = repository.gateExit(dbIdInt as Int, msgB64 as String, sigB64 as String).getOrThrow()
                    if (!exitRes.success) throw Exception(exitRes.message)

                    val (status, _) = withContext(Dispatchers.IO) {
                        CardManager.recordGateExitOnCard()
                    }
                    if (status == 0x01) {
                        isInside = false
                        entryTime = null
                        successMessage = "Ra khỏi khu vui chơi thành công lúc ${LocalDateTime.now().format(dtFormatter)}"
                    } else {
                        errorMessage = "Lỗi ra cổng (Thẻ từ chối lệnh Exit)"
                    }
                }
            } catch (e: Exception) {
                errorMessage = "Lỗi ra cổng: ${CardManager.formatCardError(e)}"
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
                        syncPinLockedToDb()
                        pinError = "Thẻ đã bị khóa do sai PIN quá 3 lần! Vui lòng liên hệ quản trị viên."
                    } else {
                        pinError = "Mã PIN không chính xác! Còn $tries / 3 lần thử."
                    }
                    pin = ""
                    return@launch
                }
                isSessionPinVerified = true

                val currentBalance = withContext(Dispatchers.IO) { CardManager.getMoneyFromCard() }
                val feePaid = pendingFee!!
                if (currentBalance < feePaid) {
                    pinError = "Số dư không đủ! Hiện có: ${formatVnAmount(currentBalance.toString())}, Vé: ${formatVnAmount(feePaid.toString())}"
                    return@launch
                }

                val (dbIdStr, msgB64, sigB64) = withContext(Dispatchers.IO) {
                    val dbId = CardManager.readCardIdFromChip()
                    val txMessage = "pay:$dbId:$feePaid:${System.currentTimeMillis()}"
                    val txMessageBytes = txMessage.toByteArray(Charsets.UTF_8)
                    val cardSignature = CardManager.signChallengeWithCardRsa(txMessageBytes)
                    Triple(
                        dbId,
                        Base64.getEncoder().encodeToString(txMessageBytes),
                        Base64.getEncoder().encodeToString(cardSignature)
                    )
                }

                val dbIdInt = dbIdStr.toIntOrNull() ?: throw Exception("Không đọc được ID thẻ")
                val gateRes = repository.gateEntry(dbIdInt, feePaid, false, msgB64, sigB64).getOrThrow()
                if (!gateRes.success) throw Exception(gateRes.message)

                val authoritativeBalance = gateRes.balance
                withContext(Dispatchers.IO) {
                    CardManager.writeBalanceInPinSession(authoritativeBalance.toString())
                    val entered = CardManager.recordGateEntryOnCard(System.currentTimeMillis())
                    if (!entered) throw Exception("Không thể ghi trạng thái vào cổng xuống thẻ")
                }

                isInside = true
                val now = LocalDateTime.now()
                entryTime = now
                successMessage = "Vào khu vui chơi thành công (${formatVnAmount(feePaid.toString())}) lúc ${now.format(dtFormatter)}"
                showPinDialog = false
                showPaymentDialog = false
                pendingFee = null
                pin = ""
            } catch (e: Exception) {
                pinError = "Lỗi thanh toán: ${CardManager.formatCardError(e)}"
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
                    if (pinToCheck.length != 6) {
                        gamePinError = "Vui lòng nhập đủ mã PIN 6 chữ số"
                        return@launch
                    }
                    val (ok, tries) = withContext(Dispatchers.IO) { CardManager.verifyPIN(pinToCheck) }
                    if (!ok) {
                        if (tries == 0) {
                            isCardBlocked = true
                            syncPinLockedToDb()
                            gamePinError = "Thẻ đã bị khóa do sai PIN quá 3 lần!"
                        } else {
                            gamePinError = "PIN không đúng! Còn $tries / 3 lần thử."
                        }
                        gamePin = ""
                        return@launch
                    }
                    isSessionPinVerified = true
                }

                val (dbId, currentBal) = withContext(Dispatchers.IO) {
                    val id = CardManager.readCardIdFromChip().toIntOrNull()
                        ?: throw Exception("Không đọc được ID thẻ từ chip")
                    val bal = CardManager.getMoneyFromCard()
                    Pair(id, bal)
                }

                if (currentBal < game.pricePerTurn) {
                    val msg = "Số dư không đủ chơi '${game.name}'! Hiện có: ${formatVnAmount(currentBal.toString())}, Giá: ${formatVnAmount(game.pricePerTurn.toString())}"
                    if (gamePendingPinConfirm != null) gamePinError = msg else errorMessage = msg
                    return@launch
                }

                val (msgB64, sigB64) = withContext(Dispatchers.IO) {
                    // Gắn gameId + amount vào chuỗi ký RSA của thẻ (chống tráo trò chơi)
                    val txMessage = "play:$dbId:${game.id}:${game.pricePerTurn}:${System.currentTimeMillis()}"
                    val msgBytes = txMessage.toByteArray(Charsets.UTF_8)
                    val sigBytes = CardManager.signChallengeWithCardRsa(msgBytes)
                    Pair(Base64.getEncoder().encodeToString(msgBytes), Base64.getEncoder().encodeToString(sigBytes))
                }

                val res = repository.playGame(game.id, dbId, game.pricePerTurn, currentBal - game.pricePerTurn, msgB64, sigB64).getOrThrow()
                if (!res.success) throw Exception(res.message)

                val authoritativeBalance = res.balance
                withContext(Dispatchers.IO) {
                    CardManager.writeBalanceInPinSession(authoritativeBalance.toString())
                }

                successMessage = "${res.message} Số dư còn lại: ${formatVnAmount(authoritativeBalance.toString())}"
                gamePendingPinConfirm = null
                gamePendingQuickConfirm = null
                gamePin = ""
            } catch (e: Exception) {
                val friendly = CardManager.formatCardError(e)
                if (gamePendingPinConfirm != null) gamePinError = "Lỗi: $friendly"
                else errorMessage = "Lỗi chơi trò chơi: $friendly"
            } finally {
                isLoading = false
            }
        }
    }

    when {
        isInitializing -> {
            Box(modifier = Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ParkColors.Primary)
            }
        }
        isInside -> {
            GamesGridView(
                games = games,
                hasMonthlyPass = hasMonthlyPass,
                entryTimeText = entryTime?.format(dtFormatter),
                isLoading = isLoading,
                isCardBlocked = isCardBlocked,
                errorMessage = errorMessage,
                successMessage = successMessage,
                onExitPark = handleExitRequest,
                onPlayGame = { game ->
                    if (isSessionPinVerified) {
                        gamePendingQuickConfirm = game
                    } else {
                        gamePin = ""
                        gamePinError = null
                        gamePendingPinConfirm = game
                    }
                }
            )
        }
        else -> {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    "Vào khu vui chơi",
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    color = ParkColors.TextPrimary,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                Text(
                    "Quẹt thẻ để vào cổng và mở khóa khu trò chơi công viên",
                    fontSize = 14.sp,
                    color = ParkColors.TextSecondary,
                    modifier = Modifier.padding(bottom = 20.dp)
                )

                if (mustChangePin) {
                    StatusBanner(
                        "Thẻ đang dùng PIN mặc định 123456. Vui lòng chuyển sang tab 'Đăng nhập' để đổi mã PIN trước khi vào cổng.",
                        isWarning = true
                    )
                    Spacer(Modifier.height(14.dp))
                }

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
                                "Đang ở ngoài cổng",
                                color = ParkColors.TextPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp
                            )
                        }
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text("Loại vé", color = ParkColors.TextSecondary, fontSize = 14.sp)
                            Text(
                                if (hasMonthlyPass) "Vé tháng (Miễn phí)" else "Vé lượt",
                                color = ParkColors.Primary,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp
                            )
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                StatusBanner(errorMessage, isError = true)
                StatusBanner(successMessage)
                if (errorMessage != null || successMessage != null) Spacer(Modifier.height(12.dp))

                PrimaryButton(
                    text = if (isLoading) "Đang xử lý..." else "Vào cổng",
                    onClick = handleEntry,
                    enabled = !isLoading && !isCardBlocked && !mustChangePin,
                    isLoading = isLoading,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showPaymentDialog && pendingFee != null) {
        AlertDialog(
            onDismissRequest = { if (!isLoading) showPaymentDialog = false },
            backgroundColor = ParkColors.Surface,
            shape = RoundedCornerShape(14.dp),
            title = { Text("Thanh toán vé vào cổng", fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary) },
            text = {
                Text(
                    "Thẻ chưa có vé tháng. Phí vào cổng hiện tại là ${formatVnAmount(pendingFee.toString())}. Bạn có muốn thanh toán để vào cửa?",
                    color = ParkColors.TextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = { showPaymentDialog = false; showPinDialog = true; pin = ""; pinError = null },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text("Tiếp tục") }
            },
            dismissButton = {
                TextButton(onClick = { showPaymentDialog = false }) {
                    Text("Hủy", color = ParkColors.TextSecondary)
                }
            }
        )
    }

    if (showPinDialog) {
        PinConfirmDialog(
            title = "Xác nhận mã PIN",
            description = "Nhập mã PIN 6 chữ số để thanh toán ${formatVnAmount((pendingFee ?: 0L).toString())}:",
            pin = pin,
            onPinChange = { pin = it },
            errorText = pinError,
            confirmLabel = "Xác nhận",
            confirmColor = ParkColors.Primary,
            isLoading = isLoading,
            onConfirm = handlePaymentWithPin,
            onDismiss = { showPinDialog = false }
        )
    }

    gamePendingPinConfirm?.let { g ->
        PinConfirmDialog(
            title = "Quẹt thẻ chơi: ${g.name}",
            description = "Giá vé: ${formatVnAmount(g.pricePerTurn.toString())}. Nhập mã PIN 6 chữ số để xác thực thẻ:",
            pin = gamePin,
            onPinChange = { gamePin = it },
            errorText = gamePinError,
            confirmLabel = "Thanh toán & Chơi",
            confirmColor = ParkColors.Success,
            isLoading = isLoading,
            onConfirm = { handlePlayGame(g, gamePin) },
            onDismiss = { gamePendingPinConfirm = null }
        )
    }

    gamePendingQuickConfirm?.let { g ->
        AlertDialog(
            onDismissRequest = { if (!isLoading) gamePendingQuickConfirm = null },
            backgroundColor = ParkColors.Surface,
            shape = RoundedCornerShape(14.dp),
            title = { Text("Xác nhận chơi: ${g.name}", fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary) },
            text = {
                Text(
                    "Hệ thống sẽ trừ ${formatVnAmount(g.pricePerTurn.toString())} từ số dư thẻ cho lượt chơi này. Tiếp tục?",
                    color = ParkColors.TextSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                Button(
                    enabled = !isLoading,
                    onClick = { handlePlayGame(g, null) },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Success, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text(if (isLoading) "Đang xử lý..." else "Thanh toán & Chơi") }
            },
            dismissButton = {
                TextButton(enabled = !isLoading, onClick = { gamePendingQuickConfirm = null }) {
                    Text("Hủy", color = ParkColors.TextSecondary)
                }
            }
        )
    }
}
