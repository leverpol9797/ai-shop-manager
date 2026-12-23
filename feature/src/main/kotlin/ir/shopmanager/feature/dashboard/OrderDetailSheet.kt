package ir.shopmanager.feature.dashboard

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.OrderSummary
import ir.shopmanager.agent.shop.WooWriteValidation
import ir.shopmanager.agent.shop.orderStatusLabelFa
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

/**
 * Bottom sheet with an order summary and, when a store is configured, a status change.
 * The Jalali date is derived from the parsed [OrderSummary.dateCreated] when possible,
 * otherwise the raw value is shown.
 *
 * [onInvoice] opens the invoice screen for this order; the host owns navigation.
 * [onStatusChanged] is called with the new status only after the store confirmed it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OrderDetailSheet(
    order: OrderSummary,
    currency: String,
    onDismiss: () -> Unit,
    onInvoice: (OrderSummary) -> Unit = {},
    container: AppContainer? = null,
    storeUrl: String = "",
    onStatusChanged: (OrderSummary) -> Unit = {},
) {
    val moneyCurrency = order.currency.ifBlank { currency.ifBlank { "IRT" } }
    val scope = rememberCoroutineScope()
    var selectedStatus by remember(order.status) { mutableStateOf(order.status.trim().lowercase()) }
    var saving by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    var pendingStatus by remember { mutableStateOf<String?>(null) }
    val canEdit = container != null && storeUrl.isNotBlank() && !saving
    // Current status first when it is not one of the editable ones, so it is never hidden.
    val statusChoices = remember(order.status) {
        val current = order.status.trim().lowercase()
        if (current.isNotBlank() && !WooWriteValidation.isAllowedOrderStatus(current)) {
            listOf(current) + WooWriteValidation.orderStatuses
        } else {
            WooWriteValidation.orderStatuses
        }
    }

    fun writeStatus(newStatus: String) {
        val writer = container?.wooWriter(storeUrl) ?: run {
            message = "فروشگاه تنظیم نشده است؛ ابتدا در تنظیمات آدرس فروشگاه و کلیدهای ووکامرس را وارد کن." to false
            return
        }
        scope.launch {
            saving = true
            message = null
            when (val outcome = writer.updateOrderStatus(order.id, order.status, newStatus)) {
                is Outcome.Ok -> {
                    if (outcome.value.confirmed) {
                        val confirmed = outcome.value.currentValue ?: newStatus
                        selectedStatus = confirmed
                        message = "وضعیت سفارش ذخیره و تأیید شد: ${orderStatusLabelFa(confirmed)}" to true
                        onStatusChanged(order.copy(status = confirmed))
                    } else {
                        val current = outcome.value.currentValue ?: "نامعلوم"
                        message = "تغییر اعمال نشد. وضعیت فعلی فروشگاه: $current. هیچ تغییری تأیید نشد." to false
                    }
                }
                is Outcome.Err -> message = outcome.error.messageFa to false
            }
            saving = false
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!saving) onDismiss() }) {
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

            if (canEdit || saving || message != null) {
                HorizontalDivider()
                Text("تغییر وضعیت سفارش", style = MaterialTheme.typography.labelLarge)
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    // Two compact rows of chips keep the six statuses readable on a narrow screen.
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        statusChoices.chunked(3).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                row.forEach { status ->
                                    FilterChip(
                                        selected = selectedStatus == status,
                                        onClick = { selectedStatus = status },
                                        enabled = !saving,
                                        label = { Text(orderStatusLabelFa(status)) },
                                    )
                                }
                            }
                        }
                    }
                }
                Button(
                    onClick = {
                        if (selectedStatus != order.status.trim().lowercase()) pendingStatus = selectedStatus
                    },
                    enabled = canEdit && selectedStatus != order.status.trim().lowercase(),
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("ذخیره وضعیت جدید") }

                if (saving) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        "در حال ارسال به فروشگاه و خواندن وضعیت جدید…",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                message?.let { (text, ok) ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (ok) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.errorContainer
                            },
                        ),
                    ) {
                        Text(
                            text,
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (ok) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onErrorContainer
                            },
                        )
                    }
                }
            }

            Button(
                onClick = { onInvoice(order) },
                modifier = Modifier.fillMaxWidth(),
            ) { Text("صدور فاکتور") }

            TextButton(onClick = onDismiss, enabled = !saving, modifier = Modifier.fillMaxWidth()) { Text("بستن") }
        }
    }

    pendingStatus?.let { newStatus ->
        AlertDialog(
            onDismissRequest = { pendingStatus = null },
            title = { Text("تأیید تغییر وضعیت") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("وضعیت فعلی فروشگاه: ${orderStatusLabelFa(order.status)}")
                    Text("وضعیت جدید: ${orderStatusLabelFa(newStatus)}")
                    Text(
                        "پس از ذخیره، وضعیت جدید از فروشگاه خوانده و تأیید می‌شود؛ اگر وضعیت فعلی فروشگاه تغییر کرده باشد، چیزی نوشته نمی‌شود.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pendingStatus = null
                        writeStatus(newStatus)
                    },
                ) { Text("تأیید و ذخیره") }
            },
            dismissButton = {
                TextButton(onClick = { pendingStatus = null }) { Text("انصراف") }
            },
        )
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
