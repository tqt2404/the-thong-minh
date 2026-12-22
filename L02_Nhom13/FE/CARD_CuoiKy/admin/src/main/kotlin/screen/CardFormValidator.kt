package screen

import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import java.util.regex.Pattern

fun isValidCCCD(input: String): Boolean = input.length == 12 && input.all { it.isDigit() }

// SĐT Việt Nam: 10 số, đầu số 03|05|07|08|09
fun isValidPhoneNumber(input: String): Boolean =
    Regex("^(03|05|07|08|09)\\d{8}$").matches(input)

fun isValidPin(input: String): Boolean = input.length in 4..6 && input.all { it.isDigit() }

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
