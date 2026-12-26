package utils

import java.util.Locale

fun formatVnAmount(amountString: String): String {
    val digits = amountString.filter { it.isDigit() }
    if (digits.isBlank()) return "0 đ"
    return digits.toLongOrNull()?.let {
        String.format(Locale.US, "%,d", it).replace(',', '.') + " đ"
    } ?: "$amountString đ"
}
