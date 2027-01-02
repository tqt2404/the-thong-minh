package component

import Navigator
import Screen
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Login
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import data.api.KtorApiClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ui.*
import utils.CardManager

@Composable
fun MemberPinLoginTab(navigator: Navigator) {
    var pin by remember { mutableStateOf("") }
    var isChecking by remember { mutableStateOf(true) }
    var isLoading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var triesRemaining by remember { mutableStateOf<Int?>(null) }
    var isCardLocked by remember { mutableStateOf(false) }
    var lockReason by remember { mutableStateOf<String?>(null) }
    var mustChangePin by remember { mutableStateOf(false) }
    var cardDbId by remember { mutableStateOf<Int?>(null) }
    val scope = rememberCoroutineScope()
    val repository = KtorApiClient.cardRepository

    LaunchedEffect(Unit) {
        isChecking = true
        try {
            val (dbIdInt, tries) = withContext(Dispatchers.IO) {
                val id = runCatching { CardManager.readCardIdFromChip().toIntOrNull() }.getOrNull()
                val t = runCatching { CardManager.getPinTriesRemaining() }.getOrDefault(3)
                Pair(id, t)
            }
            cardDbId = dbIdInt
            triesRemaining = tries

            if (dbIdInt != null) {
                if (tries == 0) {
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val (mB64, sB64) = CardManager.buildSignedPinLockProof(dbIdInt)
                            repository.markPinLocked(dbIdInt, mB64, sB64)
                        }
                    }
                }
                val statusRes = withContext(Dispatchers.IO) { repository.getCardStatus(dbIdInt).getOrNull() }
                if (statusRes != null) {
                    mustChangePin = statusRes.mustChangePin
                    if (statusRes.status != "ACTIVE" || tries == 0) {
                        isCardLocked = true
                        lockReason = statusRes.lockReason?.takeIf { it.isNotBlank() }
                            ?: if (tries == 0) "Nhập sai PIN quá 3 lần" else "Thẻ đang bị quản trị viên khóa"
                    }
                } else if (tries == 0) {
                    isCardLocked = true
                    lockReason = "Nhập sai PIN quá 3 lần"
                }
            } else if (tries == 0) {
                isCardLocked = true
                lockReason = "Nhập sai PIN quá 3 lần"
            }
        } finally {
            isChecking = false
        }
    }

    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.fillMaxWidth()
    ) {
        Text(
            "Đăng nhập thẻ",
            fontSize = 22.sp,
            fontWeight = FontWeight.Bold,
            color = ParkColors.TextPrimary,
            modifier = Modifier.padding(bottom = 6.dp)
        )

        when {
            isChecking -> {
                Spacer(modifier = Modifier.height(24.dp))
                CircularProgressIndicator(color = ParkColors.Primary)
            }
            isCardLocked -> {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = ParkColors.ErrorBg,
                    border = BorderStroke(1.dp, ParkColors.ErrorBorder),
                    elevation = 0.dp
                ) {
                    Row(modifier = Modifier.padding(20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Rounded.Lock, null, tint = ParkColors.Error, modifier = Modifier.size(22.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Thẻ đang bị khóa", color = ParkColors.Error, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("Lý do: ${lockReason ?: "Không xác định"}", color = ParkColors.Error, fontSize = 14.sp)
                            Text("Vui lòng liên hệ quầy Quản trị viên để mở khóa và cấp lại PIN.", color = ParkColors.TextSecondary, fontSize = 13.sp)
                        }
                    }
                }
            }
            else -> {
                Text(
                    if (mustChangePin) "Nhập PIN mặc định (123456) để kích hoạt & đổi PIN lần đầu" else "Nhập mã PIN 6 chữ số của bạn",
                    fontSize = 14.sp,
                    color = ParkColors.TextSecondary,
                    modifier = Modifier.padding(bottom = 20.dp)
                )

                AppTextField(
                    value = pin,
                    onValueChange = {
                        if (it.all { c -> c.isDigit() } && it.length <= 6) {
                            pin = it
                            if (errorMessage != null) errorMessage = null
                        }
                    },
                    label = "Mã PIN",
                    placeholder = "Nhập 6 chữ số",
                    isPassword = true,
                    enabled = !isLoading,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(16.dp))

                if (errorMessage != null) {
                    val detailMsg = if (triesRemaining != null && triesRemaining!! > 0) {
                        "$errorMessage (Số lần thử còn lại: $triesRemaining / 3)"
                    } else {
                        errorMessage!!
                    }
                    StatusBanner(detailMsg, isError = true)
                    Spacer(modifier = Modifier.height(14.dp))
                }

                PrimaryButton(
                    text = if (isLoading) "Đang xác thực..." else "Đăng nhập",
                    leadingIcon = Icons.Rounded.Login,
                    enabled = !isLoading && pin.length == 6,
                    isLoading = isLoading,
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            isLoading = true
                            errorMessage = null
                            try {
                                val (success, tries) = withContext(Dispatchers.IO) {
                                    CardManager.verifyPIN(pin)
                                }

                                if (success) {
                                    val latestStatus = cardDbId?.let { id ->
                                        withContext(Dispatchers.IO) { repository.getCardStatus(id).getOrNull() }
                                    }
                                    if (latestStatus != null && latestStatus.status != "ACTIVE") {
                                        isCardLocked = true
                                        lockReason = latestStatus.lockReason?.takeIf { it.isNotBlank() } ?: "Thẻ đang bị khóa"
                                        pin = ""
                                        return@launch
                                    }
                                    val needChange = latestStatus?.mustChangePin ?: mustChangePin
                                    if (needChange) {
                                        navigator.navigateTo(Screen.ForceChangePin)
                                    } else {
                                        navigator.navigateTo(Screen.MemberInfo)
                                    }
                                } else {
                                    triesRemaining = tries
                                    if (tries == 0) {
                                        cardDbId?.let { id ->
                                            withContext(Dispatchers.IO) {
                                                runCatching {
                                                    val (mB64, sB64) = CardManager.buildSignedPinLockProof(id)
                                                    repository.markPinLocked(id, mB64, sB64)
                                                }
                                            }
                                        }
                                        isCardLocked = true
                                        lockReason = "Nhập sai PIN quá 3 lần"
                                    } else {
                                        errorMessage = "Mã PIN không chính xác!"
                                    }
                                    pin = ""
                                }
                            } catch (e: Exception) {
                                errorMessage = CardManager.formatCardError(e)
                            } finally {
                                isLoading = false
                            }
                        }
                    }
                )
            }
        }
    }
}
