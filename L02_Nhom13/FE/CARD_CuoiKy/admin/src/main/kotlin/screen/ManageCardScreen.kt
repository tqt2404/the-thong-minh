package screen

import Navigator
import Screen
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import component.DatePickerDialog
import data.model.SignSensitiveOperationRequest
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import ui.*
import utils.AuthPrefs
import utils.CardManager
import utils.encodeAvatarToByteArray
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Base64
import javax.smartcardio.CommandAPDU

@Composable
fun ManageCardScreen(navigator: Navigator, cardRepository: CardRepository) {
    var showDatePicker by remember { mutableStateOf(false) }

    var isChecking by remember { mutableStateOf(true) }
    var isProcessing by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var noInfoOnCard by remember { mutableStateOf<Boolean?>(null) }
    var updateStatus by remember { mutableStateOf<String?>(null) }

    var idCard by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var dateOfBirth by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var phoneNumber by remember { mutableStateOf("") }
    var avatarImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var avatarBytes by remember { mutableStateOf<ByteArray?>(null) }

    val scope = rememberCoroutineScope()

    val trimmedName = fullName.trim()
    val trimmedAddr = address.trim()

    val totalInfoBytes by derivedStateOf {
        estimateInfoBytes(trimmedName, dateOfBirth, trimmedAddr, phoneNumber)
    }
    val oversizedField by derivedStateOf {
        findOversizedField(
            listOf(
                "Họ và tên" to trimmedName,
                "Địa chỉ" to trimmedAddr
            )
        )
    }

    val isUpdateInfoEnabled by derivedStateOf {
        !isProcessing &&
            isValidPhoneNumber(phoneNumber) &&
            trimmedName.isNotBlank() &&
            isValidBirthDate(dateOfBirth) &&
            trimmedAddr.isNotBlank() &&
            oversizedField == null &&
            totalInfoBytes <= CHIP_INFO_MAX_TOTAL_BYTES
    }

    if (showDatePicker) {
        DatePickerDialog(
            initialDate = runCatching {
                LocalDate.parse(dateOfBirth, DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            }.getOrDefault(LocalDate.now().minusYears(20)),
            minDate = LocalDate.of(1900, 1, 1),
            maxDate = LocalDate.now().minusDays(1),
            onDateSelected = { selectedDate ->
                dateOfBirth = selectedDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            },
            onDismiss = { showDatePicker = false }
        )
    }

    suspend fun readCardInfo() {
        isChecking = true
        errorText = null
        updateStatus = null
        try {
            val card = CardManager.activeCard ?: run {
                errorText = "Không kết nối được tới thẻ"
                return
            }
            val resp = withContext(Dispatchers.IO) {
                card.basicChannel.transmit(CommandAPDU(0x00, 0x05, 0x00, 0x00))
            }
            if (resp.sw != 0x9000 || resp.data.isEmpty() || resp.data.all { it == 0.toByte() }) {
                noInfoOnCard = true
                return
            }
            noInfoOnCard = false
            val buf = resp.data
            var offset = 0
            fun getField(): String {
                if (offset >= buf.size) return ""
                val len = buf[offset].toInt() and 0xFF
                if (offset + 1 + len > buf.size) return ""
                val v = buf.copyOfRange(offset + 1, offset + 1 + len)
                    .toString(Charsets.UTF_8)
                    .replace("\u0000", "")
                    .trim()
                offset += 1 + len
                return v
            }
            idCard = getField()
            fullName = getField()
            dateOfBirth = getField()
            address = getField()
            phoneNumber = getField()

            val respAvatar = withContext(Dispatchers.IO) {
                card.basicChannel.transmit(CommandAPDU(0x00, 0x11, 0x00, 0x00))
            }
            avatarImage = try {
                if (respAvatar.sw == 0x9000 && respAvatar.data.isNotEmpty()) {
                    val skiaImg = Image.makeFromEncoded(respAvatar.data)
                    org.jetbrains.skia.Bitmap.makeFromImage(skiaImg).asComposeImageBitmap()
                } else null
            } catch (_: Exception) {
                null
            }
        } catch (e: Exception) {
            errorText = "Lỗi đọc thẻ: ${CardManager.formatCardError(e)}"
        } finally {
            isChecking = false
        }
    }

    fun doUpdateInfo() {
        scope.launch {
            isProcessing = true
            errorText = null
            updateStatus = null
            try {
                val token = AuthPrefs.getToken()
                val dbId = withContext(Dispatchers.IO) {
                    val id = CardManager.getDatabaseId().toIntOrNull()
                        ?: throw Exception("Không đọc được ID thẻ từ chip")

                    // Ký RSA xác thực 2 chiều & rút gọn payload dataJson để không vượt giới hạn short APDU 255B
                    val cardMsgBytes = "update_info:$id:${System.currentTimeMillis()}".toByteArray(Charsets.UTF_8)
                    val cardSigBytes = CardManager.signDataWithCard(cardMsgBytes)
                    val msgB64 = Base64.getEncoder().encodeToString(cardMsgBytes)
                    val sigB64 = Base64.getEncoder().encodeToString(cardSigBytes)

                    val req = SignSensitiveOperationRequest(
                        operation = "update_info",
                        data = """{"cardId":$id}""",
                        cardId = id,
                        cardMessage = msgB64,
                        cardSignature = sigB64
                    )
                    val sigRes = cardRepository.signSensitiveOperation(token, req)
                    val messageBytes = Base64.getDecoder().decode(sigRes.message)
                    val sigBytes = Base64.getDecoder().decode(sigRes.signature)
                    val buffer = CardManager.buildUpdateInfoBuffer(
                        msgBytes = messageBytes,
                        sigBytes = sigBytes,
                        fullName = trimmedName,
                        dateOfBirth = dateOfBirth,
                        address = trimmedAddr,
                        phoneNumber = phoneNumber
                    )
                    // Đồng bộ DB trước -> ghi xuống chip
                    cardRepository.updateProfile(id = id, fullName = trimmedName, phoneNumber = phoneNumber).getOrThrow()
                    CardManager.updateCardInfoToCard(buffer)
                    id
                }
                CardManager.connectedCardLabel = "Đang cắm: Thẻ #$dbId — $trimmedName"
                updateStatus = "Cập nhật thông tin chủ thẻ #$dbId thành công!"
            } catch (e: Exception) {
                errorText = "Lỗi cập nhật thông tin: ${CardManager.formatCardError(e)}"
            } finally {
                isProcessing = false
            }
        }
    }

    fun doUpdateAvatar() {
        scope.launch {
            val avatarData = avatarBytes
            if (avatarData == null || avatarData.isEmpty()) {
                errorText = "Vui lòng chọn ảnh mới trước khi cập nhật."
                return@launch
            }
            if (avatarData.size > 8192) {
                errorText = "Kích thước ảnh vượt quá giới hạn cho phép (8 KB)!"
                return@launch
            }
            isProcessing = true
            errorText = null
            updateStatus = null
            try {
                withContext(Dispatchers.IO) {
                    val dbId = CardManager.getDatabaseId().toIntOrNull()
                        ?: throw Exception("Không đọc được ID thẻ từ chip")
                    val b64 = Base64.getEncoder().encodeToString(avatarData)
                    cardRepository.updateAvatar(dbId, b64).getOrThrow()
                    CardManager.updateAvatarOnCard(avatarData)
                }
                avatarBytes = null
                updateStatus = "Cập nhật ảnh đại diện lên thẻ và cơ sở dữ liệu thành công!"
            } catch (e: Exception) {
                errorText = "Lỗi cập nhật ảnh: ${CardManager.formatCardError(e)}"
            } finally {
                isProcessing = false
            }
        }
    }

    LaunchedEffect(Unit) { readCardInfo() }

    Column(modifier = Modifier.fillMaxSize().background(ParkColors.Background)) {
        SectionHeader(title = "Cập nhật thông tin", subtitle = "Chỉnh sửa thông tin cá nhân và ảnh đại diện trên thẻ & cơ sở dữ liệu")

        Box(modifier = Modifier.fillMaxSize().padding(top = 16.dp), contentAlignment = Alignment.TopCenter) {
            when {
                isChecking -> CircularProgressIndicator(color = ParkColors.Primary)
                noInfoOnCard == true -> StatusBanner("Thẻ chưa có dữ liệu. Vui lòng cấp thẻ mới trước.", isWarning = true)
                else -> Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    // Cột trái: Ảnh đại diện
                    AppCard(modifier = Modifier.width(290.dp)) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Ảnh đại diện", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                            Box(
                                modifier = Modifier.size(196.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(ParkColors.SurfaceMuted)
                                    .border(1.5.dp, ParkColors.PrimaryBorder, RoundedCornerShape(14.dp)),
                                contentAlignment = Alignment.Center
                            ) {
                                if (avatarImage != null) {
                                    Image(
                                        bitmap = avatarImage!!,
                                        contentDescription = "Avatar",
                                        modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                                        contentScale = ContentScale.Crop
                                    )
                                } else {
                                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Icon(Icons.Rounded.Person, null, tint = ParkColors.TextMuted, modifier = Modifier.size(64.dp))
                                        Text("Chưa có ảnh", fontSize = 13.sp, color = ParkColors.TextSecondary)
                                    }
                                }
                            }

                            SecondaryButton(
                                text = "Chọn ảnh mới",
                                leadingIcon = Icons.Rounded.Upload,
                                enabled = !isProcessing,
                                onClick = {
                                    val fileDialog = java.awt.FileDialog(null as? java.awt.Frame, "Chọn ảnh", java.awt.FileDialog.LOAD)
                                    fileDialog.file = "*.jpg;*.jpeg;*.png;*.bmp"
                                    fileDialog.isVisible = true
                                    fileDialog.file?.let { fileName ->
                                        val path = fileDialog.directory + fileName
                                        errorText = null
                                        updateStatus = null
                                        scope.launch {
                                            runCatching {
                                                withContext(Dispatchers.IO) {
                                                    val encoded = encodeAvatarToByteArray(path, maxSize = 8192)
                                                    val skiaImage = Image.makeFromEncoded(encoded)
                                                    Pair(encoded, org.jetbrains.skia.Bitmap.makeFromImage(skiaImage).asComposeImageBitmap())
                                                }
                                            }.onSuccess { (encoded, bmp) ->
                                                avatarBytes = encoded
                                                avatarImage = bmp
                                            }.onFailure {
                                                errorText = it.message ?: "Ảnh không hợp lệ hoặc vượt quá giới hạn 8 KB"
                                            }
                                        }
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )

                            PrimaryButton(
                                text = "Lưu ảnh mới",
                                leadingIcon = Icons.Rounded.PhotoCamera,
                                enabled = !isProcessing && avatarBytes != null,
                                isLoading = isProcessing,
                                onClick = { doUpdateAvatar() },
                                modifier = Modifier.fillMaxWidth()
                            )

                            if (avatarBytes != null) {
                                StatusBanner("Đã chọn ảnh mới — nhấn Lưu ảnh mới để áp dụng")
                            }
                        }
                    }

                    // Cột phải: Thông tin cá nhân
                    AppCard(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        Column(modifier = Modifier.fillMaxSize()) {
                            Text("Thông tin cá nhân", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                            Spacer(modifier = Modifier.height(14.dp))

                            StatusBanner(errorText, isError = true)
                            StatusBanner(updateStatus)
                            if (errorText != null || updateStatus != null) Spacer(modifier = Modifier.height(12.dp))

                            Column(
                                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        OutlinedTextField(
                                            value = idCard,
                                            onValueChange = {},
                                            label = { Text("Số CCCD (không thể sửa)") },
                                            readOnly = true,
                                            enabled = false,
                                            modifier = Modifier.fillMaxWidth(),
                                            colors = lightTextFieldColors(),
                                            shape = RoundedCornerShape(10.dp),
                                            singleLine = true
                                        )

                                        Column {
                                            FormTextField(value = fullName, onValueChange = { fullName = it }, label = "Họ và tên")
                                            if (!isWithinFieldByteLimit(trimmedName)) {
                                                Text("Họ tên quá dài so với dung lượng lưu trữ của thẻ", color = ParkColors.Error, fontSize = 12.sp)
                                            }
                                        }

                                        Column {
                                            Box(modifier = Modifier.fillMaxWidth().clickable { showDatePicker = true }) {
                                                OutlinedTextField(
                                                    value = dateOfBirth,
                                                    onValueChange = {},
                                                    label = { Text("Ngày sinh (DD/MM/YYYY)") },
                                                    trailingIcon = { Icon(Icons.Rounded.CalendarMonth, null, tint = ParkColors.Primary) },
                                                    readOnly = true,
                                                    enabled = false,
                                                    modifier = Modifier.fillMaxWidth(),
                                                    colors = TextFieldDefaults.outlinedTextFieldColors(
                                                        disabledTextColor = ParkColors.TextPrimary,
                                                        disabledBorderColor = ParkColors.BorderStrong,
                                                        disabledLabelColor = ParkColors.TextSecondary,
                                                        backgroundColor = ParkColors.Background
                                                    ),
                                                    shape = RoundedCornerShape(10.dp),
                                                    singleLine = true
                                                )
                                            }
                                            if (dateOfBirth.isNotEmpty() && !isValidBirthDate(dateOfBirth)) {
                                                Text("Ngày sinh phải nhỏ hơn ngày hiện tại (dd/MM/yyyy)", color = ParkColors.Error, fontSize = 12.sp)
                                            }
                                        }

                                        Column {
                                            FormTextField(
                                                value = phoneNumber,
                                                onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 10) phoneNumber = it },
                                                label = "Số điện thoại"
                                            )
                                            if (phoneNumber.isNotEmpty() && !isValidPhoneNumber(phoneNumber)) {
                                                val msg = if (!Regex("^(03|05|07|08|09).*").matches(phoneNumber))
                                                    "SĐT phải bắt đầu bằng 03, 05, 07, 08 hoặc 09"
                                                else "Số điện thoại phải đủ 10 số"
                                                Text(msg, color = ParkColors.Error, fontSize = 12.sp)
                                            }
                                        }
                                    }

                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                        Column {
                                            FormTextField(value = address, onValueChange = { address = it }, label = "Địa chỉ")
                                            if (!isWithinFieldByteLimit(trimmedAddr)) {
                                                Text("Địa chỉ quá dài so với dung lượng lưu trữ của thẻ", color = ParkColors.Error, fontSize = 12.sp)
                                            }
                                        }

                                        Surface(
                                            color = ParkColors.Background,
                                            shape = RoundedCornerShape(12.dp),
                                            border = BorderStroke(1.dp, ParkColors.Border),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                                Text("Dung lượng lưu trữ thẻ", color = ParkColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                                                Text(
                                                    "Thông tin sau khi lưu sẽ được đồng bộ trực tiếp lên thẻ và hệ thống.",
                                                    color = ParkColors.TextSecondary,
                                                    fontSize = 12.sp
                                                )
                                                Text(
                                                    "Đang dùng: $totalInfoBytes / $CHIP_INFO_MAX_TOTAL_BYTES byte",
                                                    color = if (totalInfoBytes <= CHIP_INFO_MAX_TOTAL_BYTES) ParkColors.Success else ParkColors.Error,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            }
                                        }
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(16.dp))

                            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
                                SecondaryButton(
                                    text = "Đọc lại thẻ",
                                    leadingIcon = Icons.Rounded.Refresh,
                                    enabled = !isProcessing,
                                    onClick = { scope.launch { readCardInfo() } },
                                    modifier = Modifier.weight(1f)
                                )
                                PrimaryButton(
                                    text = if (isProcessing) "Đang lưu..." else "Cập nhật thông tin",
                                    leadingIcon = Icons.Rounded.Save,
                                    enabled = isUpdateInfoEnabled,
                                    isLoading = isProcessing,
                                    onClick = { doUpdateInfo() },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun FormTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    isPassword: Boolean = false
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        modifier = modifier.fillMaxWidth(),
        colors = lightTextFieldColors(),
        shape = RoundedCornerShape(10.dp),
        singleLine = true,
        visualTransformation = if (isPassword) PasswordVisualTransformation() else VisualTransformation.None
    )
}
