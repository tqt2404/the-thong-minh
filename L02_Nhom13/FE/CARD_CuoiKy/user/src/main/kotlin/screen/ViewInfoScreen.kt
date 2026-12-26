package screen

import Navigator
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image as SkiaImage
import ui.*
import utils.CardManager
import utils.formatVnAmount
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import javax.smartcardio.CommandAPDU

@Composable
fun ViewInfoScreen(navigator: Navigator) {
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var noInfoOnCard by remember { mutableStateOf<Boolean?>(null) }

    var dbId by remember { mutableStateOf("") }
    var idCard by remember { mutableStateOf("") }
    var fullName by remember { mutableStateOf("") }
    var dob by remember { mutableStateOf("") }
    var address by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    var balance by remember { mutableStateOf("0") }
    var expiredDisplay by remember { mutableStateOf("Chưa đăng ký") }
    var isInside by remember { mutableStateOf(false) }
    var entryTimeStr by remember { mutableStateOf<String?>(null) }
    var avatarImage by remember { mutableStateOf<ImageBitmap?>(null) }

    val scope = rememberCoroutineScope()

    fun parseCardInfo(data: ByteArray): Map<String, String> {
        val fields = mutableListOf<String>()
        var pos = 0
        while (pos < data.size) {
            val len = data[pos].toInt() and 0xFF
            if (len == 0 || pos + 1 + len > data.size) break
            val value = data.copyOfRange(pos + 1, pos + 1 + len)
                .toString(Charsets.UTF_8)
                .replace("\u0000", "")
                .trim()
            fields.add(value)
            pos += 1 + len
        }
        val keys = listOf("idCard", "fullName", "dob", "address", "phone", "balance", "expired")
        val safeFields = if (fields.size >= keys.size) fields else fields + List(keys.size - fields.size) { "" }
        return keys.zip(safeFields).toMap()
    }

    fun formatExpiry(raw: String?): String {
        val clean = raw?.replace("\u0000", "")?.trim().orEmpty()
        if (clean.isBlank() || clean == "-" || clean == "0") return "Chưa đăng ký"
        return runCatching {
            val d = LocalDate.parse(clean.take(10))
            val vn = d.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            if (LocalDate.now().isAfter(d)) "$vn (Đã hết hạn)" else "$vn (Còn hạn)"
        }.getOrDefault(clean)
    }

    suspend fun loadCardInfo() {
        isLoading = true
        errorText = null
        noInfoOnCard = null
        try {
            val card = CardManager.activeCard ?: run {
                errorText = "Không kết nối được tới thẻ"
                return
            }
            val result = withContext(Dispatchers.IO) {
                val infoResp = card.basicChannel.transmit(CommandAPDU(0x00, 0x05, 0x00, 0x00))
                if (infoResp.sw != 0x9000 || infoResp.data.all { it == 0.toByte() }) {
                    return@withContext null
                }
                val avatarResp = card.basicChannel.transmit(CommandAPDU(0x00, 0x11, 0x00, 0x00))
                val idStr = runCatching { CardManager.getDatabaseId() }.getOrDefault("")
                val entryPair = runCatching { CardManager.getEntryState() }.getOrDefault(Pair(false, 0L))
                Triple(infoResp.data, avatarResp, Pair(idStr, entryPair))
            }

            if (result == null) {
                noInfoOnCard = true
            } else {
                noInfoOnCard = false
                val cardInfo = parseCardInfo(result.first)
                idCard = cardInfo["idCard"].orEmpty()
                fullName = cardInfo["fullName"].orEmpty()
                dob = cardInfo["dob"].orEmpty()
                address = cardInfo["address"].orEmpty()
                phone = cardInfo["phone"].orEmpty()
                balance = cardInfo["balance"].orEmpty().ifBlank { "0" }
                expiredDisplay = formatExpiry(cardInfo["expired"])

                dbId = result.third.first
                val entryPair = result.third.second
                isInside = entryPair.first
                entryTimeStr = if (entryPair.first && entryPair.second > 0L) {
                    LocalDateTime.ofInstant(Instant.ofEpochMilli(entryPair.second), ZoneId.systemDefault())
                        .format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
                } else null

                val avatarResp = result.second
                avatarImage = if (avatarResp.sw == 0x9000 && avatarResp.data.isNotEmpty()) {
                    runCatching {
                        val skiaImg = SkiaImage.makeFromEncoded(avatarResp.data)
                        Bitmap.makeFromImage(skiaImg).asImageBitmap()
                    }.getOrNull()
                } else null
            }
        } catch (e: Exception) {
            errorText = "Lỗi đọc thẻ: ${CardManager.formatCardError(e)}"
        } finally {
            isLoading = false
        }
    }

    LaunchedEffect(Unit) { loadCardInfo() }

    Column(
        modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SectionHeader(title = "Thông tin thẻ thành viên", subtitle = "Thông tin cá nhân, số dư và hạn vé tháng của bạn")
            }
            SecondaryButton(
                text = if (isLoading) "Đang đọc..." else "Làm mới",
                enabled = !isLoading,
                leadingIcon = Icons.Rounded.Refresh,
                onClick = { scope.launch { loadCardInfo() } }
            )
        }

        when {
            isLoading -> Box(Modifier.fillMaxWidth().height(260.dp), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = ParkColors.Primary)
            }
            errorText != null -> StatusBanner(errorText, isError = true)
            noInfoOnCard == true -> StatusBanner("Thẻ chưa có dữ liệu", isWarning = true)
            else -> AppCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(bottom = 18.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            if (avatarImage != null) {
                                Image(
                                    bitmap = avatarImage!!,
                                    contentDescription = "Ảnh đại diện",
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(88.dp).clip(CircleShape).border(2.dp, ParkColors.Primary, CircleShape)
                                )
                            } else {
                                Box(
                                    modifier = Modifier.size(88.dp).clip(CircleShape).background(ParkColors.PrimarySoft)
                                        .border(1.5.dp, ParkColors.PrimaryBorder, CircleShape),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(Icons.Rounded.Person, null, tint = ParkColors.Primary, modifier = Modifier.size(44.dp))
                                }
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    fullName.ifEmpty { "Chưa có thông tin" },
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.Bold,
                                    color = ParkColors.TextPrimary
                                )
                                Text(
                                    buildString {
                                        if (dbId.isNotBlank()) append("Thẻ #$dbId • ")
                                        append("CCCD: ${idCard.ifEmpty { "---" }}")
                                    },
                                    fontSize = 13.sp,
                                    color = ParkColors.TextSecondary
                                )
                            }
                        }

                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isInside) ParkColors.WarningBg else ParkColors.SurfaceMuted,
                            border = BorderStroke(1.dp, if (isInside) ParkColors.WarningBorder else ParkColors.Border),
                            elevation = 0.dp
                        ) {
                            Text(
                                if (isInside) "Đang trong công viên${entryTimeStr?.let { " ($it)" } ?: ""}" else "Đang ở ngoài cổng",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = if (isInside) ParkColors.Warning else ParkColors.TextSecondary,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }

                    Divider(color = ParkColors.Border, modifier = Modifier.padding(bottom = 8.dp))

                    InfoRow("Số CCCD", idCard.ifEmpty { "Chưa có dữ liệu" })
                    InfoRow("Họ và tên", fullName.ifEmpty { "Chưa có dữ liệu" })
                    InfoRow("Ngày sinh", dob.ifEmpty { "Chưa có dữ liệu" })
                    InfoRow("Địa chỉ", address.ifEmpty { "Chưa có dữ liệu" })
                    InfoRow("Số điện thoại", phone.ifEmpty { "Chưa có dữ liệu" })
                    InfoRow("Số dư", formatVnAmount(balance), valueColor = ParkColors.Primary)
                    InfoRow("Hạn vé tháng", expiredDisplay, showDivider = false)
                }
            }
        }
    }
}
