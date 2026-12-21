package ir.shopmanager.core.common

import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/** Gregorian -> Jalali conversion (the standard 33-year cycle algorithm). */
object JalaliDate {
    data class Date(val year: Int, val month: Int, val day: Int) {
        override fun toString(): String = "$year/$month/$day"
    }

    fun fromGregorian(gy: Int, gm: Int, gd: Int): Date {
        val gDaysInMonth = intArrayOf(31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31)
        var gy2 = if (gm > 2) gy + 1 else gy
        var days = 355666 + (365 * gy) + ((gy2 + 3) / 4) - ((gy2 + 99) / 100) + ((gy2 + 399) / 400) + gd
        for (i in 0 until gm - 1) days += gDaysInMonth[i]
        var jy = -1595 + (33 * (days / 12053))
        days %= 12053
        jy += 4 * (days / 1461)
        days %= 1461
        if (days > 365) {
            jy += (days - 1) / 365
            days = (days - 1) % 365
        }
        val jm: Int
        val jd: Int
        if (days < 186) {
            jm = 1 + days / 31
            jd = 1 + days % 31
        } else {
            jm = 7 + (days - 186) / 30
            jd = 1 + (days - 186) % 30
        }
        return Date(jy, jm, jd)
    }

    fun fromInstant(instant: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): Date {
        val dt = instant.toLocalDateTime(zone)
        return fromGregorian(dt.year, dt.monthNumber, dt.dayOfMonth)
    }
}

/** Formats a number with Persian digits and thousands separators. */
fun Long.toPersianDigits(): String = toGroupedString().map { c ->
    if (c in '0'..'9') '۰' + (c - '0') else c
}.joinToString("")

fun Int.toPersianDigits(): String = toLong().toPersianDigits()

private fun Long.toGroupedString(): String {
    val s = kotlin.math.abs(this).toString()
    val grouped = s.reversed().chunked(3).joinToString(",").reversed()
    return if (this < 0) "-$grouped" else grouped
}

/** Parses a decimal price string ("120000.00") into a Long, tolerating separators. */
fun String.toPriceLong(): Long? =
    trim().replace(",", "").substringBefore('.').toLongOrNull()

/** Formats price with currency code (IRT = تومان, IRR = ریال). */
fun formatMoney(raw: String, currency: String): String {
    val code = currency.uppercase().ifEmpty { "IRT" }
    val value = raw.toPriceLong()
    return if (value == null) raw else "${value.toPersianDigits()} ${currencyLabel(code)}"
}

fun currencyLabel(code: String): String = when (code.uppercase()) {
    "IRR" -> "ریال"
    "IRT", "TOMAN" -> "تومان"
    "USD" -> "دلار"
    "EUR" -> "یورو"
    else -> code
}
