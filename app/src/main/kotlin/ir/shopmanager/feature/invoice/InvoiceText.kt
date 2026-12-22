package ir.shopmanager.feature.invoice

import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.OrderDetail
import kotlinx.datetime.Instant

/**
 * Plain-text invoice, shared by the copy action and its unit tests.
 * Kept free of Android types so it runs on the JVM; the PDF stays in [InvoicePdf].
 */
object InvoiceText {

    /**
     * Multi-line invoice text: store, order header, one line per item and the total.
     * Uses the order currency, falling back to [currency] and then to the app default.
     */
    fun format(order: OrderDetail, storeName: String, currency: String): String {
        val orderCurrency = order.currency.ifBlank { currency.ifBlank { "IRT" } }
        return buildString {
            appendLine(storeName.ifBlank { "فروشگاه" })
            appendLine("فاکتور سفارش #${toPersianDigitsText(order.number)}")
            appendLine("تاریخ: ${jalaliDateText(order.dateCreated)}")
            appendLine("وضعیت: ${orderStatusLabelFa(order.status)}")
            appendLine()
            appendLine("اقلام سفارش:")
            if (order.lines.isEmpty()) {
                appendLine("- قلمی در این سفارش ثبت نشده.")
            } else {
                order.lines.forEach { line ->
                    appendLine(
                        "- ${line.name} × ${line.quantity.toPersianDigits()}: " +
                            formatMoney(line.total, orderCurrency),
                    )
                }
            }
            append("جمع کل: ${formatMoney(order.total, orderCurrency)}")
        }
    }
}

/** Persian label for a WooCommerce order status. */
internal fun orderStatusLabelFa(status: String): String = when (status.lowercase()) {
    "pending" -> "در انتظار پرداخت"
    "processing" -> "در حال آماده‌سازی"
    "on-hold" -> "معلق"
    "completed" -> "تکمیل‌شده"
    "cancelled" -> "لغو‌شده"
    "refunded" -> "مسترد‌شده"
    "failed" -> "ناموفق"
    "checkout-draft" -> "پیش‌نویس"
    else -> status.ifBlank { "نامشخص" }
}

/**
 * Renders a WooCommerce date as a Jalali date with Persian digits.
 * WooCommerce sometimes omits the timezone offset, which is then treated as UTC.
 */
internal fun jalaliDateText(raw: String): String {
    if (raw.isBlank()) return "—"
    val trimmed = raw.trim()
    val normalized = when {
        trimmed.length == 10 -> "${trimmed}T00:00:00Z"
        trimmed.endsWith("Z") || Regex("[+-]\\d{2}:?\\d{2}$").containsMatchIn(trimmed) -> trimmed
        else -> "${trimmed}Z"
    }
    val instant = runCatching { Instant.parse(normalized) }.getOrNull() ?: return raw
    val date = JalaliDate.fromInstant(instant)
    return toPersianDigitsText("${date.year}/${date.month}/${date.day}")
}

/** Digits to Persian ones; [Long.toPersianDigits] also groups thousands, which is wrong for order numbers. */
internal fun toPersianDigitsText(text: String): String =
    text.map { c -> if (c in '0'..'9') '۰' + (c - '0') else c }.joinToString("")
