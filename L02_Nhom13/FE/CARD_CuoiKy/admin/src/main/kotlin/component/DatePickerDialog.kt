package component

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import ui.ParkColors
import java.time.LocalDate
import java.time.YearMonth

private val MONTHS_VI = listOf(
    "Tháng 1", "Tháng 2", "Tháng 3", "Tháng 4", "Tháng 5", "Tháng 6",
    "Tháng 7", "Tháng 8", "Tháng 9", "Tháng 10", "Tháng 11", "Tháng 12"
)
private val DAYS_HEADER_VI = listOf("CN", "T2", "T3", "T4", "T5", "T6", "T7")

@Composable
fun DatePickerDialog(
    initialDate: LocalDate = LocalDate.now(),
    minDate: LocalDate? = LocalDate.of(1900, 1, 1),
    maxDate: LocalDate? = null,
    onDateSelected: (LocalDate) -> Unit,
    onDismiss: () -> Unit
) {
    val safeInitial = remember(initialDate, minDate, maxDate) {
        var d = initialDate
        if (minDate != null && d.isBefore(minDate)) d = minDate
        if (maxDate != null && d.isAfter(maxDate)) d = maxDate
        d
    }
    var currentMonth by remember { mutableStateOf(YearMonth.of(safeInitial.year, safeInitial.month)) }
    var selectedDate by remember { mutableStateOf(safeInitial) }
    var showYearPicker by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ParkColors.Surface,
            border = BorderStroke(1.dp, ParkColors.BorderStrong),
            elevation = 8.dp
        ) {
            Column(
                modifier = Modifier
                    .padding(20.dp)
                    .width(320.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    IconButton(onClick = { currentMonth = currentMonth.minusMonths(1) }) {
                        Icon(Icons.Rounded.ChevronLeft, contentDescription = "Tháng trước", tint = ParkColors.TextPrimary)
                    }
                    Box(
                        Modifier
                            .clickable { showYearPicker = true }
                            .padding(horizontal = 12.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "${MONTHS_VI[currentMonth.monthValue - 1]} ${currentMonth.year}",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = ParkColors.TextPrimary
                        )
                    }
                    IconButton(onClick = { currentMonth = currentMonth.plusMonths(1) }) {
                        Icon(Icons.Rounded.ChevronRight, contentDescription = "Tháng sau", tint = ParkColors.TextPrimary)
                    }
                }

                if (showYearPicker) {
                    YearPickerDialog(
                        initialYear = currentMonth.year,
                        minYear = minDate?.year ?: 1900,
                        maxYear = maxDate?.year ?: (LocalDate.now().year + 5),
                        onDismiss = { showYearPicker = false },
                        onYearSelected = { year ->
                            currentMonth = YearMonth.of(year, currentMonth.monthValue)
                            showYearPicker = false
                        }
                    )
                }

                Spacer(Modifier.height(10.dp))
                Row(Modifier.fillMaxWidth()) {
                    DAYS_HEADER_VI.forEach {
                        Text(
                            it,
                            modifier = Modifier.weight(1f),
                            color = ParkColors.TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center
                        )
                    }
                }
                Spacer(Modifier.height(8.dp))

                val firstDayOfMonth = currentMonth.atDay(1)
                val daysInMonth = currentMonth.lengthOfMonth()
                val firstDayOfWeek = firstDayOfMonth.dayOfWeek.value % 7
                val weeks = ((firstDayOfWeek + daysInMonth - 1) / 7) + 1

                Column(modifier = Modifier.fillMaxWidth()) {
                    var dayCounter = 1 - firstDayOfWeek
                    repeat(weeks) {
                        Row(Modifier.fillMaxWidth()) {
                            repeat(7) {
                                if (dayCounter in 1..daysInMonth) {
                                    val thisDate = currentMonth.atDay(dayCounter)
                                    val isAllowed = (minDate == null || !thisDate.isBefore(minDate)) &&
                                        (maxDate == null || !thisDate.isAfter(maxDate))
                                    val isSelected = thisDate == selectedDate
                                    Button(
                                        modifier = Modifier
                                            .weight(1f)
                                            .aspectRatio(1f)
                                            .padding(2.dp),
                                        enabled = isAllowed,
                                        onClick = {
                                            selectedDate = thisDate
                                            onDateSelected(thisDate)
                                            onDismiss()
                                        },
                                        colors = ButtonDefaults.buttonColors(
                                            backgroundColor = if (isSelected) ParkColors.Primary else Color.Transparent,
                                            contentColor = if (isSelected) Color.White else ParkColors.TextPrimary,
                                            disabledBackgroundColor = Color.Transparent,
                                            disabledContentColor = ParkColors.TextMuted.copy(alpha = 0.4f)
                                        ),
                                        elevation = ButtonDefaults.elevation(0.dp, 0.dp, 0.dp),
                                        shape = CircleShape,
                                        contentPadding = PaddingValues(0.dp)
                                    ) {
                                        Text(
                                            text = dayCounter.toString(),
                                            fontSize = 13.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    }
                                } else {
                                    Spacer(Modifier.weight(1f).aspectRatio(1f))
                                }
                                dayCounter++
                            }
                        }
                    }
                }

                Spacer(Modifier.height(14.dp))
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, ParkColors.BorderStrong)
                ) {
                    Text("Đóng", color = ParkColors.TextPrimary)
                }
            }
        }
    }
}

@Composable
fun YearPickerDialog(
    initialYear: Int,
    minYear: Int = 1900,
    maxYear: Int = LocalDate.now().year,
    onDismiss: () -> Unit,
    onYearSelected: (Int) -> Unit
) {
    val years = remember(minYear, maxYear) { (minYear..maxYear).toList().reversed() }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = ParkColors.Surface,
            border = BorderStroke(1.dp, ParkColors.BorderStrong),
            elevation = 8.dp
        ) {
            Column(Modifier.padding(16.dp).width(220.dp)) {
                Text("Chọn năm", fontWeight = FontWeight.Bold, fontSize = 16.sp, color = ParkColors.TextPrimary)
                Spacer(Modifier.height(8.dp))

                LazyColumn(modifier = Modifier.height(340.dp)) {
                    items(years) { year ->
                        val isSelected = year == initialYear
                        OutlinedButton(
                            onClick = { onYearSelected(year) },
                            modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                            colors = ButtonDefaults.outlinedButtonColors(
                                backgroundColor = if (isSelected) ParkColors.Primary else ParkColors.SurfaceMuted,
                                contentColor = if (isSelected) Color.White else ParkColors.TextPrimary
                            ),
                            border = BorderStroke(1.dp, if (isSelected) ParkColors.Primary else ParkColors.Border),
                            shape = RoundedCornerShape(8.dp)
                        ) {
                            Text("$year", fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                    Text("Đóng", color = ParkColors.TextSecondary)
                }
            }
        }
    }
}
