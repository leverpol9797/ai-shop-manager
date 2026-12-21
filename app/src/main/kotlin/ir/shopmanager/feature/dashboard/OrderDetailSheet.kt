package ir.shopmanager.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.OrderSummary
import kotlinx.datetime.Instant

/**
 * Read-only bottom sheet with an order summary.
 * The Jalali date is derived from the parsed [OrderSummary.dateCreated] when possible,
 * otherwise the raw value is shown.
 *
 * [onInvoice] opens the invoice screen for this order; the host owns navigation, so the
 * default does nothing until it is wired.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderDetailSheet(
    order: OrderSummary,
    currency: String,
    onDismiss: () -> Unit,
    onInvoice: (OrderSummary) -> Unit = {},
) {
    val moneyCurrency = order.currency.ifBlank { currency.ifBlank { "IRT" } }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("جزئیات سفارش", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text("سفارش #${order.number}", style = MaterialTheme.typography.titleLarge)

            OrderStatusChip(order.status)

            HorizontalDivider()

            DetailRow("تاریخ ثبت", jalaliOrRaw(order.dateCreated))
            DetailRow("تعداد اقلام", order.itemsCount.toPersianDigits())
            DetailRow("شناسه سفارش", order.id.toPersianDigits())

            HorizontalDivider()

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "مبلغ کل",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    formatMoney(order.total, moneyCurrency),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }

            Button(
                onClick = { onInvoice(order) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("صدور فاکتور") }

            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("بستن") }
        }
    }
}

@Composable
private fun OrderStatusChip(status: String) {
    val color: Color = when (orderStatusColorKey(status)) {
        "success" -> MaterialTheme.colorScheme.primary
        "error" -> MaterialTheme.colorScheme.error
        "warning" -> MaterialTheme.colorScheme.tertiary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(color = color.copy(alpha = 0.12f), contentColor = color, shape = MaterialTheme.shapes.small) {
        Text(
            orderStatusLabelFa(status),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}

private fun orderStatusColorKey(status: String): String = when (status.lowercase()) {
    "completed", "processing" -> "success"
    "cancelled", "failed", "refunded" -> "error"
    "pending", "on-hold" -> "warning"
    else -> "neutral"
}

private fun orderStatusLabelFa(status: String): String = when (status.lowercase()) {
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

/** Parses WooCommerce's "YYYY-MM-DDTHH:mm:ss" (or with offset) and renders it as a Jalali date. */
private fun jalaliOrRaw(raw: String): String {
    if (raw.isBlank()) return "—"
    val parsed = runCatching { Instant.parse(normalizeInstant(raw)) }.getOrNull() ?: return raw
    val jalali = JalaliDate.fromInstant(parsed)
    return "${jalali.year}/${jalali.month}/${jalali.day}".map { c ->
        if (c in '0'..'9') '۰' + (c - '0') else c
    }.joinToString("")
}

/**
 * WooCommerce often omits the timezone offset ("2024-05-01T10:20:30") which
 * [Instant.parse] rejects, so a missing offset is treated as UTC.
 */
private fun normalizeInstant(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.length == 10) return "${trimmed}T00:00:00Z" // date only
    val hasOffset = trimmed.endsWith("Z") ||
        Regex("[+-]\\d{2}:?\\d{2}$").containsMatchIn(trimmed)
    return if (hasOffset) trimmed else "${trimmed}Z"
}

