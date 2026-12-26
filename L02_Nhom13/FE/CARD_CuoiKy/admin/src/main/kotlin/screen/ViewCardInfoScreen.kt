package screen

import Navigator
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image as SkiaImage
import ui.*
import util.formatVnAmount
import utils.CardManager
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.smartcardio.CommandAPDU

@Composable
fun ViewCardInfoScreen(navigator: Navigator) {
    var isLoading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }
    var noInfoOnCard by remember { mutableStateOf<Boolean?>(null) }

    var idCard by remember { mutableStateOf("Chưa có dữ liệu") }
    var fullName by remember { mutableStateOf("Chưa có dữ liệu") }
    var dob by remember { mutableStateOf("Chưa có dữ liệu") }
    var address by remember { mutableStateOf("Chưa có dữ liệu") }
    var phone by remember { mutableStateOf("Chưa có dữ liệu") }
    var balance by remember { mutableStateOf("0") }
    var expired by remember { mutableStateOf("Chưa đăng ký") }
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

    fun formatExpiryDisplay(raw: String?): String {
        val clean = raw?.replace("\u0000", "")?.trim().orEmpty()
        if (clean.isBlank() || clean == "-" || clean == "0") return "Chưa đăng ký"
        return runCatching {
            val d = LocalDate.parse(clean.take(10))
            val vn = d.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
            if (LocalDate.now().isAfter(d)) "$vn (Đã hết hạn)" else "$vn (Còn hạn)"
        }.getOrDefault(clean)
    }

    suspend fun loadCardData() {
        isLoading = true
        errorText = null
        noInfoOnCard = null
        try {
            val card = CardManager.activeCard ?: run {
                errorText = "Không kết nối được tới thẻ"
                return
            }
            val (infoResp, avatarResp) = withContext(Dispatchers.IO) {
                val r1 = card.basicChannel.transmit(CommandAPDU(0x00, 0x05, 0x00, 0x00))
                val r2 = if (r1.sw == 0x9000 && r1.data.any { it != 0.toByte() }) {
                    card.basicChannel.transmit(CommandAPDU(0x00, 0x11, 0x00, 0x00))
                } else null
                Pair(r1, r2)
            }
            if (infoResp.sw != 0x9000 || infoResp.data.all { it == 0.toByte() }) {
                noInfoOnCard = true
            } else {
                noInfoOnCard = false
                val cardInfo = parseCardInfo(infoResp.data)
                idCard = cardInfo["idCard"].orEmpty().ifBlank { "Chưa có dữ liệu" }
                fullName = cardInfo["fullName"].orEmpty().ifBlank { "Chưa có dữ liệu" }
                dob = cardInfo["dob"].orEmpty().ifBlank { "Chưa có dữ liệu" }
                address = cardInfo["address"].orEmpty().ifBlank { "Chưa có dữ liệu" }
                phone = cardInfo["phone"].orEmpty().ifBlank { "Chưa có dữ liệu" }
                balance = cardInfo["balance"].orEmpty().ifBlank { "0" }
                expired = formatExpiryDisplay(cardInfo["expired"])

                avatarImage = if (avatarResp != null && avatarResp.sw == 0x9000 && avatarResp.data.isNotEmpty()) {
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

    LaunchedEffect(Unit) { loadCardData() }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Box(modifier = Modifier.weight(1f)) {
                SectionHeader(title = "Thông tin thẻ", subtitle = "Thông tin chủ thẻ, số dư và hạn vé tháng đang lưu trên chip")
            }
            SecondaryButton(
                text = if (isLoading) "Đang đọc..." else "Đọc lại",
                enabled = !isLoading,
                leadingIcon = Icons.Rounded.Refresh,
                onClick = { scope.launch { loadCardData() } }
            )
        }

        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            when {
                isLoading -> CircularProgressIndicator(color = ParkColors.Primary)
                errorText != null -> StatusBanner(errorText, isError = true)
                noInfoOnCard == true -> StatusBanner("Thẻ chưa có thông tin", isWarning = true)
                else -> AppCard(modifier = Modifier.fillMaxWidth()) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (avatarImage != null) {
                            Image(
                                bitmap = avatarImage!!,
                                contentDescription = "Ảnh đại diện",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.size(110.dp).clip(CircleShape).border(2.dp, ParkColors.Primary, CircleShape)
                            )
                        } else {
                            Box(
                                modifier = Modifier.size(110.dp).clip(CircleShape).background(ParkColors.PrimarySoft)
                                    .border(1.5.dp, ParkColors.PrimaryBorder, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Rounded.Person, null, tint = ParkColors.Primary, modifier = Modifier.size(48.dp))
                            }
                        }
                        Spacer(modifier = Modifier.height(14.dp))
                        InfoRow("Số CCCD", idCard)
                        InfoRow("Họ và tên", fullName)
                        InfoRow("Ngày sinh", dob)
                        InfoRow("Địa chỉ", address)
                        InfoRow("Số điện thoại", phone)
                        InfoRow("Số dư", formatVnAmount(balance), valueColor = ParkColors.Primary)
                        InfoRow("Hạn vé tháng", expired, showDivider = false)
                    }
                }
            }
        }
    }
}
