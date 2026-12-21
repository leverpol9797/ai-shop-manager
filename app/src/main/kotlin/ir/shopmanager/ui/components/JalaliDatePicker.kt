package ir.shopmanager.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.toPersianDigits
import java.time.LocalDate

// ---------------------------------------------------------------------------
// Jalali <-> Gregorian helpers (self-contained; PersianFormat.kt is untouched)
// ---------------------------------------------------------------------------

/** Days in a Jalali month: 31 for months 1-6, 30 for 7-11, 29/30 for Esfand. */
fun daysInJalaliMonth(jy: Int, jm: Int): Int = when (jm) {
    in 1..6 -> 31
    in 7..11 -> 30
    12 -> if (isJalaliLeap(jy)) 30 else 29
    else -> throw IllegalArgumentException("ماه نامعتبر: $jm")
}

/** Leap years follow the 33-year cycle used by [JalaliDate.fromGregorian]. */
fun isJalaliLeap(jy: Int): Boolean {
    val remainder = (jy + 1595) % 33
    return remainder % 4 == 0 && remainder != 32
}

/**
 * Converts a Jalali date to Gregorian. Inverse of [JalaliDate.fromGregorian].
 * @throws IllegalArgumentException if month or day is out of range.
 */
fun jalaliToGregorian(jy: Int, jm: Int, jd: Int): Triple<Int, Int, Int> {
    require(jm in 1..12) { "ماه نامعتبر: $jm" }
    require(jd in 1..daysInJalaliMonth(jy, jm)) { "روز نامعتبر: $jd" }

    val jy2 = jy + 1595
    var days = -355668 + 365 * jy2 + (jy2 / 33) * 8 + ((jy2 % 33 + 3) / 4) + jd
    if (jm < 7) days += (jm - 1) * 31 else days += (jm - 7) * 30 + 186

    var gy = 400 * (days / 146097)
    days %= 146097
    if (days > 36524) {
        gy += 100 * ((days - 1) / 36524)
        days = (days - 1) % 36524
        if (days >= 365) days += 1
    }
    gy += 4 * (days / 1461)
    days %= 1461
    if (days > 365) {
        gy += (days - 1) / 365
        days = (days - 1) % 365
    }
    var gd = days + 1
    val gMonthLengths = intArrayOf(
        31, if (isGregorianLeap(gy)) 29 else 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31,
    )
    var gm = 1
    while (gd > gMonthLengths[gm - 1]) {
        gd -= gMonthLengths[gm - 1]
        gm += 1
    }
    return Triple(gy, gm, gd)
}

private fun isGregorianLeap(gy: Int): Boolean =
    (gy % 4 == 0 && gy % 100 != 0) || gy % 400 == 0

/** Persian month names, index 0 = فروردین. */
val JalaliMonthNames = listOf(
    "فروردین", "اردیبهشت", "خرداد", "تیر", "مرداد", "شهریور",
    "مهر", "آبان", "آذر", "دی", "بهمن", "اسفند",
)

/** Saturday-first column headers for the day grid. */
private val WeekHeader = listOf("ش", "ی", "د", "س", "چ", "پ", "ج")

/** Week-day (ISO: 1 = Monday ... 7 = Sunday) of the first day of a Jalali month. */
fun jalaliFirstWeekDay(jy: Int, jm: Int): Int {
    val (gy, gm, gd) = jalaliToGregorian(jy, jm, 1)
    return LocalDate.of(gy, gm, gd).dayOfWeek.value
}

/** Formats a Jalali date as "۲۱ آذر ۱۴۰۳". */
fun JalaliDate.Date.toPersianLong(): String {
    val monthName = JalaliMonthNames[(month - 1).coerceIn(0, 11)]
    return "${day.toPersianDigits()} $monthName ${year.toPersianDigits()}"
}

// ---------------------------------------------------------------------------
// Date picker dialog
// ---------------------------------------------------------------------------

@Composable
fun JalaliDatePickerDialog(
    initial: JalaliDate.Date,
    onConfirm: (JalaliDate.Date) -> Unit,
    onDismiss: () -> Unit,
) {
    var year by remember { mutableIntStateOf(initial.year) }
    var month by remember { mutableIntStateOf(initial.month) }
    var day by remember { mutableIntStateOf(initial.day.coerceAtMost(daysInJalaliMonth(initial.year, initial.month))) }

    // Clamp the day when the month/year changes (e.g. 31 -> Esfand 29/30).
    fun setYear(value: Int) {
        year = value
        day = day.coerceAtMost(daysInJalaliMonth(value, month))
    }

    fun setMonth(value: Int) {
        month = value
        day = day.coerceAtMost(daysInJalaliMonth(year, value))
    }

    Dialog(onDismissRequest = onDismiss) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
        ) {
            Column(Modifier.padding(20.dp)) {
                Text(
                    "انتخاب تاریخ",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    JalaliDate.Date(year, month, day).toPersianLong(),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(14.dp))

                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    MonthSelector(month = month, onMonth = ::setMonth, modifier = Modifier.weight(1.4f))
                    YearSelector(year = year, onYear = ::setYear, modifier = Modifier.weight(1f))
                }
                Spacer(Modifier.height(14.dp))

                WeekDayHeader()
                Spacer(Modifier.height(4.dp))
                DayGrid(year = year, month = month, selectedDay = day, onDay = { day = it })

                Spacer(Modifier.height(16.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    TextButton(onClick = onDismiss, modifier = Modifier.weight(1f)) {
                        Text("انصراف")
                    }
                    Button(
                        onClick = { onConfirm(JalaliDate.Date(year, month, day)) },
                        modifier = Modifier.weight(1f),
                    ) {
                        Text("تأیید")
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthSelector(month: Int, onMonth: (Int) -> Unit, modifier: Modifier = Modifier) {
    PickerField(label = "ماه", value = JalaliMonthNames[month - 1], modifier = modifier) { collapse ->
        JalaliMonthNames.forEachIndexed { index, name ->
            DropdownMenuItem(
                text = { Text(name) },
                onClick = {
                    onMonth(index + 1)
                    collapse()
                },
            )
        }
    }
}

@Composable
private fun YearSelector(year: Int, onYear: (Int) -> Unit, modifier: Modifier = Modifier) {
    val years = remember { (1350..1450).toList() }
    PickerField(label = "سال", value = year.toPersianDigits(), modifier = modifier) { collapse ->
        years.forEach { y ->
            DropdownMenuItem(
                text = { Text(y.toPersianDigits()) },
                onClick = {
                    onYear(y)
                    collapse()
                },
            )
        }
    }
}

/** A read-only field that opens a [DropdownMenu]. */
@Composable
private fun PickerField(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
    menu: @Composable (collapse: () -> Unit) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box(modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .clickable { expanded = true }
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .semantics { contentDescription = "$label: $value" },
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(value, style = MaterialTheme.typography.bodyLarge)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            menu { expanded = false }
        }
    }
}

@Composable
private fun WeekDayHeader() {
    Row(Modifier.fillMaxWidth()) {
        WeekHeader.forEach { label ->
            Text(
                label,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/**
 * Saturday-first day grid. [jalaliFirstWeekDay] returns an ISO week day
 * (1 = Monday ... 7 = Sunday); the grid starts on Saturday.
 */
@Composable
private fun DayGrid(year: Int, month: Int, selectedDay: Int, onDay: (Int) -> Unit) {
    val cells: List<Int?> = remember(year, month) {
        // Column index of day 1 in a Saturday-first grid: Saturday=0 ... Friday=6.
        val leadingBlanks = (jalaliFirstWeekDay(year, month) + 1) % 7
        val result = mutableListOf<Int?>()
        repeat(leadingBlanks) { result.add(null) }
        for (d in 1..daysInJalaliMonth(year, month)) result.add(d)
        while (result.size % 7 != 0) result.add(null)
        result
    }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        cells.chunked(7).forEach { week ->
            Row(Modifier.fillMaxWidth()) {
                week.forEach { d ->
                    DayCell(day = d, selected = d == selectedDay, onDay = onDay, modifier = Modifier.weight(1f))
                }
            }
        }
    }
}

@Composable
private fun DayCell(day: Int?, selected: Boolean, onDay: (Int) -> Unit, modifier: Modifier = Modifier) {
    val cellModifier = modifier
        .aspectRatio(1f)
        .padding(2.dp)
    if (day == null) {
        Spacer(cellModifier)
    } else {
        val background: Color = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
        val content: Color = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
        Box(
            modifier = cellModifier
                .clip(CircleShape)
                .background(background)
                .clickable { onDay(day) },
            contentAlignment = Alignment.Center,
        ) {
            Text(day.toPersianDigits(), style = MaterialTheme.typography.bodyMedium, color = content)
        }
    }
}
