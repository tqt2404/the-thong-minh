package screen

import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.regex.Pattern

const val CHIP_FIELD_MAX_BYTES = 32
const val CHIP_INFO_MAX_TOTAL_BYTES = 115

fun isValidCCCD(input: String): Boolean = input.length == 12 && input.all { it.isDigit() }

// SĐT Việt Nam: 10 số, đầu số 03|05|07|08|09
fun isValidPhoneNumber(input: String): Boolean =
    Regex("^(03|05|07|08|09)\\d{8}$").matches(input)

fun isValidPin(input: String): Boolean = input.length == 6 && input.all { it.isDigit() }

fun isValidDate(input: String): Boolean {
    if (!Pattern.matches("""\d{2}/\d{2}/\d{4}""", input)) return false
    return try {
        val sdf = SimpleDateFormat("dd/MM/yyyy", Locale.getDefault())
        sdf.isLenient = false
        sdf.parse(input)
        true
    } catch (_: Exception) {
        false
    }
}

/** Ngày sinh hợp lệ dd/MM/yyyy và BẮT BUỘC nhỏ hơn ngày hiện tại. */
fun isValidBirthDate(input: String): Boolean {
    if (!isValidDate(input)) return false
    return try {
        val d = LocalDate.parse(input, DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        d.isBefore(LocalDate.now()) && d.year >= 1900
    } catch (_: Exception) {
        false
    }
}

/** Ngày hết hạn vé tháng hợp lệ dd/MM/yyyy và không nằm trong quá khứ. */
fun isValidFutureOrTodayDate(input: String): Boolean {
    if (!isValidDate(input)) return false
    return try {
        val d = LocalDate.parse(input, DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        !d.isBefore(LocalDate.now())
    } catch (_: Exception) {
        false
    }
}

fun utf8ByteLength(value: String): Int = value.toByteArray(Charsets.UTF_8).size

fun isWithinFieldByteLimit(value: String, maxBytes: Int = CHIP_FIELD_MAX_BYTES): Boolean =
    utf8ByteLength(value) <= maxBytes

fun findOversizedField(fields: List<Pair<String, String>>, maxBytes: Int = CHIP_FIELD_MAX_BYTES): String? =
    fields.firstOrNull { utf8ByteLength(it.second) > maxBytes }?.first

/** Tính tổng số byte UTF-8 (kèm 1 byte độ dài mỗi trường) để đảm bảo <= 115 bytes trên chip. */
fun estimateInfoBytes(vararg fields: String): Int =
    fields.sumOf { 1 + utf8ByteLength(it) }

fun estimateInfoBytes(
    idCard: String,
    fullName: String,
    dateOfBirth: String,
    address: String,
    phoneNumber: String,
    cardIdPlaceholderBytes: Int = 4
): Int = (1 + cardIdPlaceholderBytes) + listOf(idCard, fullName, dateOfBirth, address, phoneNumber)
    .sumOf { 1 + utf8ByteLength(it) }
