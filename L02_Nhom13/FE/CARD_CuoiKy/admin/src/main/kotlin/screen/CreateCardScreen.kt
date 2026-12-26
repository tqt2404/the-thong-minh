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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import component.DatePickerDialog
import data.api.RetrofitInstance
import data.model.CardInfo
import data.repository.CardRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Image
import ui.*
import utils.CardManager
import utils.encodeAvatarToByteArray
import viewmodel.CreateCardState
import viewmodel.CreateCardViewModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun CreateCardScreen(navigator: Navigator) {
    val cardRepository = remember { CardRepository(RetrofitInstance.cardApi) }
    val viewModel = remember { CreateCardViewModel(cardRepository) }
    val scope = rememberCoroutineScope()

    var idCard by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var dateOfBirth by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var phoneNumber by remember { mutableStateOf("") }
    val pin = "123456" // PIN mặc định khi phát hành thẻ mới
    var avatarImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var avatarBytes by remember { mutableStateOf(ByteArray(0)) }
    var avatarError by remember { mutableStateOf<String?>(null) }
    var showDialog by remember { mutableStateOf(false) }
    var isSuccessDialog by remember { mutableStateOf(false) }
    var dialogMessage by remember { mutableStateOf("") }
    var hasCardInfo by remember { mutableStateOf(false) }
    var showDatePicker by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        try {
            hasCardInfo = withContext(Dispatchers.IO) { !CardManager.isCardEmpty() }
        } catch (_: Exception) {
            hasCardInfo = false
        }
    }

    LaunchedEffect(viewModel.state) {
        when (val st = viewModel.state) {
            is CreateCardState.Success -> {
                val newId = st.cardId
                CardManager.isConnectedEmpty = false
                CardManager.connectedDbId = newId
                CardManager.connectedCardLabel = "Đang cắm: Thẻ #$newId${if (fullName.isNotBlank()) " — ${fullName.trim()}" else ""}"
                isSuccessDialog = true
                dialogMessage = "Tạo thẻ #$newId thành công! PIN mặc định là 123456 (khách hàng sẽ bắt buộc đổi PIN ở lần đăng nhập đầu tiên)."
                showDialog = true
            }
            is CreateCardState.Error -> {
                isSuccessDialog = false
                dialogMessage = st.msg
                showDialog = true
            }
            else -> Unit
        }
    }

    val trimmedName = fullName.trim()
    val trimmedAddr = address.trim()
    val estimatedBytes by derivedStateOf {
        estimateInfoBytes(idCard, trimmedName, dateOfBirth, trimmedAddr, phoneNumber, cardIdPlaceholderBytes = 4)
    }
    val oversizedField by derivedStateOf {
        findOversizedField(
            listOf(
                "Họ và tên" to trimmedName,
                "Địa chỉ" to trimmedAddr
            )
        )
    }

    val isFormValid by derivedStateOf {
        isValidCCCD(idCard) &&
            trimmedName.isNotBlank() &&
            trimmedAddr.isNotBlank() &&
            isValidPhoneNumber(phoneNumber) &&
            isValidBirthDate(dateOfBirth) &&
            oversizedField == null &&
            estimatedBytes <= CHIP_INFO_MAX_TOTAL_BYTES &&
            !hasCardInfo
    }

    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            backgroundColor = ParkColors.Surface,
            shape = RoundedCornerShape(14.dp),
            title = {
                Text(
                    if (isSuccessDialog) "Cấp thẻ thành công" else "Không thể tạo thẻ",
                    fontWeight = FontWeight.Bold,
                    color = if (isSuccessDialog) ParkColors.Success else ParkColors.Error
                )
            },
            text = { Text(dialogMessage, color = ParkColors.TextPrimary, fontSize = 14.sp) },
            confirmButton = {
                Button(
                    onClick = {
                        showDialog = false
                        if (isSuccessDialog) {
                            navigator.navigateTo(Screen.ViewCardInfo)
                        }
                    },
                    colors = ButtonDefaults.buttonColors(backgroundColor = ParkColors.Primary, contentColor = Color.White),
                    shape = RoundedCornerShape(8.dp)
                ) { Text("OK", fontWeight = FontWeight.SemiBold) }
            }
        )
    }

    if (showDatePicker) {
        DatePickerDialog(
            initialDate = runCatching { LocalDate.parse(dateOfBirth, DateTimeFormatter.ofPattern("dd/MM/yyyy")) }
                .getOrDefault(LocalDate.now().minusYears(20)),
            minDate = LocalDate.of(1900, 1, 1),
            maxDate = LocalDate.now().minusDays(1),
            onDateSelected = { selectedDate ->
                dateOfBirth = selectedDate.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            },
            onDismiss = { showDatePicker = false }
        )
    }

    Box(modifier = Modifier.fillMaxSize().background(ParkColors.Background)) {
        Column(modifier = Modifier.fillMaxSize()) {
            SectionHeader(title = "Cấp thẻ mới", subtitle = "Khởi tạo thẻ thành viên mới với mã PIN mặc định 123456")

            Box(
                modifier = Modifier.fillMaxSize().padding(top = 16.dp),
                contentAlignment = Alignment.TopCenter
            ) {
                if (hasCardInfo) {
                    StatusBanner(
                        message = "Thẻ đang cắm đã có dữ liệu. Vui lòng sử dụng phôi thẻ trắng để cấp thẻ mới.",
                        isWarning = true
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxSize(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        // Cột trái - Ảnh đại diện
                        AppCard(modifier = Modifier.width(290.dp)) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Ảnh đại diện", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)

                                Box(
                                    modifier = Modifier
                                        .size(200.dp)
                                        .clip(RoundedCornerShape(14.dp))
                                        .background(ParkColors.SurfaceMuted)
                                        .border(1.5.dp, ParkColors.PrimaryBorder, RoundedCornerShape(14.dp)),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (avatarImage != null) {
                                        androidx.compose.foundation.Image(
                                            bitmap = avatarImage!!,
                                            contentDescription = "Avatar",
                                            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(14.dp)),
                                            contentScale = ContentScale.Crop
                                        )
                                    } else {
                                        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Icon(Icons.Rounded.Person, null, tint = ParkColors.TextMuted, modifier = Modifier.size(64.dp))
                                            Text("Chưa chọn ảnh", color = ParkColors.TextSecondary, fontSize = 13.sp)
                                        }
                                    }
                                }

                                SecondaryButton(
                                    text = "Chọn ảnh",
                                    leadingIcon = Icons.Rounded.Upload,
                                    onClick = {
                                        val fileDialog = java.awt.FileDialog(
                                            null as java.awt.Frame?,
                                            "Chọn ảnh đại diện",
                                            java.awt.FileDialog.LOAD
                                        )
                                        fileDialog.file = "*.jpg;*.jpeg;*.png;*.bmp"
                                        fileDialog.isVisible = true
                                        fileDialog.file?.let { fileName ->
                                            val path = fileDialog.directory + fileName
                                            avatarError = null
                                            scope.launch {
                                                runCatching {
                                                    withContext(Dispatchers.IO) {
                                                        val encoded = encodeAvatarToByteArray(path, maxSize = 8192)
                                                        val skiaImg = Image.makeFromEncoded(encoded)
                                                        Pair(encoded, org.jetbrains.skia.Bitmap.makeFromImage(skiaImg).asComposeImageBitmap())
                                                    }
                                                }.onSuccess { (encoded, bmp) ->
                                                    avatarBytes = encoded
                                                    avatarImage = bmp
                                                }.onFailure {
                                                    avatarError = it.message ?: "Không đọc được tệp ảnh hợp lệ (<= 8KB)"
                                                }
                                            }
                                        }
                                    },
                                    modifier = Modifier.fillMaxWidth()
                                )

                                StatusBanner(avatarError, isError = true)
                                if (avatarBytes.isNotEmpty()) {
                                    StatusBanner("Đã chọn ảnh đại diện")
                                }
                            }
                        }

                        // Cột phải - Biểu mẫu thông tin cá nhân
                        AppCard(modifier = Modifier.weight(1f).fillMaxHeight()) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                Text("Thông tin chủ thẻ", fontSize = 16.sp, fontWeight = FontWeight.Bold, color = ParkColors.TextPrimary)
                                Spacer(modifier = Modifier.height(16.dp))

                                Column(
                                    modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(14.dp)
                                ) {
                                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                                        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                            Column {
                                                FormTextField(
                                                    value = idCard,
                                                    onValueChange = { if (it.all { c -> c.isDigit() } && it.length <= 12) idCard = it },
                                                    label = "Số CCCD (12 chữ số)"
                                                )
                                                if (idCard.isNotEmpty() && !isValidCCCD(idCard)) {
                                                    Text("CCCD phải đủ 12 chữ số", color = ParkColors.Error, fontSize = 12.sp)
                                                }
                                            }

                                            Column {
                                                FormTextField(
                                                    value = fullName,
                                                    onValueChange = { fullName = it },
                                                    label = "Họ và tên"
                                                )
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
                                                FormTextField(
                                                    value = address,
                                                    onValueChange = { address = it },
                                                    label = "Địa chỉ"
                                                )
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
                                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                        Icon(Icons.Rounded.VpnKey, null, tint = ParkColors.Primary, modifier = Modifier.size(16.dp))
                                                        Text("PIN mặc định: 123456", color = ParkColors.Primary, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                                                    }
                                                    Text(
                                                        "Khách hàng sẽ bắt buộc đổi mã PIN trong lần đăng nhập đầu tiên.",
                                                        color = ParkColors.TextSecondary,
                                                        fontSize = 12.sp
                                                    )
                                                    Text(
                                                        "Dung lượng đã dùng: $estimatedBytes / $CHIP_INFO_MAX_TOTAL_BYTES byte",
                                                        color = if (estimatedBytes <= CHIP_INFO_MAX_TOTAL_BYTES) ParkColors.Success else ParkColors.Error,
                                                        fontSize = 12.sp,
                                                        fontWeight = FontWeight.SemiBold
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                Spacer(modifier = Modifier.height(16.dp))

                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    SecondaryButton(
                                        text = "Hủy bỏ",
                                        onClick = { navigator.navigateTo(Screen.CardList) },
                                        textColor = ParkColors.Error,
                                        borderColor = ParkColors.ErrorBorder,
                                        modifier = Modifier.weight(1f)
                                    )
                                    PrimaryButton(
                                        text = "Tạo thẻ mới",
                                        leadingIcon = Icons.Rounded.PersonAdd,
                                        enabled = isFormValid && viewModel.state !is CreateCardState.Loading,
                                        isLoading = viewModel.state is CreateCardState.Loading,
                                        onClick = {
                                            viewModel.createCard(
                                                CardInfo(
                                                    idCard = idCard,
                                                    fullName = trimmedName,
                                                    dateOfBirth = dateOfBirth,
                                                    address = trimmedAddr,
                                                    phoneNumber = phoneNumber,
                                                    pin = pin,
                                                    avatarBytes = avatarBytes
                                                )
                                            )
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        if (viewModel.state is CreateCardState.Loading) {
            Box(
                modifier = Modifier.fillMaxSize().background(Color(0x990F172A)),
                contentAlignment = Alignment.Center
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator(color = ParkColors.Primary, strokeWidth = 4.dp, modifier = Modifier.size(48.dp))
                    Text("Đang khởi tạo thẻ, vui lòng chờ...", color = ParkColors.TextPrimary, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}
