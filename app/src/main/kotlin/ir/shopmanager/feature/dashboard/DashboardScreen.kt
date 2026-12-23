package ir.shopmanager.feature.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.OrderSummary
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.ui.LoadingState
import ir.shopmanager.ui.MessageState
import ir.shopmanager.ui.components.DateRangeChips
import ir.shopmanager.ui.components.QuickActions
import ir.shopmanager.ui.components.SetupChecklist

/**
 * Home overview: setup checklist while incomplete, quick actions, sales/order stat cards,
 * low stock and recent orders (tap opens the order detail sheet).
 *
 * Navigation stays with the host: every callback defaults to a no-op and is wired by nav later.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    container: AppContainer,
    settings: ShopSettings,
    onInvoice: (OrderSummary) -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenInventory: () -> Unit = {},
    onOpenProducts: () -> Unit = {},
    onOpenChat: () -> Unit = {},
) {
    val vm: DashboardViewModel = viewModel(key = "dashboard-${settings.storeUrl}") {
        DashboardViewModel(container, settings)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()
    var rangeDays by rememberSaveable { mutableStateOf(0) }
    val currency = if (settings.currency.isBlank()) "IRT" else settings.currency
    var selectedOrder by remember { mutableStateOf<OrderSummary?>(null) }

    // Setup flags read secrets' presence from the container, so re-derive them when settings change.
    LaunchedEffect(settings) { vm.onSettingsChanged(settings) }

    when {
        ui.loading -> LoadingState()
        // A configured store that cannot be reached is a real connection error; an unconfigured
        // one falls through so the setup checklist can guide the user instead.
        ui.store == null && ui.error != null && ui.setup.storeConfigured -> MessageState(
            title = "اتصال برقرار نشد",
            detail = ui.error,
            action = {
                androidx.compose.material3.Button(onClick = { vm.load() }) { Text("تلاش دوباره") }
            },
        )
        else -> PullToRefreshBox(
            isRefreshing = ui.refreshing,
            onRefresh = { vm.load(refresh = true) },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                ui.store?.name?.takeIf { it.isNotBlank() } ?: settings.storeName.ifBlank { "داشبورد" },
                                style = MaterialTheme.typography.titleLarge,
                            )
                            Text(
                                if (ui.store != null) "نسخه ووکامرس: ${ui.store?.wcVersion ?: "?"}" else "فروشگاه متصل نشده",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        IconButton(onClick = { vm.load(refresh = true) }) {
                            Icon(Icons.Filled.Refresh, contentDescription = "به‌روزرسانی")
                        }
                    }
                }
                item {
                    SetupChecklist(setup = ui.setup, onOpenSettings = onOpenSettings)
                }
                item {
                    QuickActions(
                        onOpenInventory = onOpenInventory,
                        onOpenProducts = onOpenProducts,
                        onOpenChat = onOpenChat,
                    )
                }
                item {
                    DateRangeChips(selectedDays = rangeDays, onSelect = { rangeDays = it })
                }
                item {
                    StatCard(
                        title = if (rangeDays <= 1) "فروش امروز" else "فروش بازهٔ ${rangeDays.toPersianDigits()} روزه",
                        value = ui.sales?.let { formatMoney(it.totalSales, currency) } ?: "—",
                        icon = { Icon(Icons.Filled.ShoppingCart, contentDescription = null) },
                    )
                }
                item {
                    StatCard(
                        title = "سفارش‌های امروز",
                        value = ui.sales?.totalOrders?.toPersianDigits() ?: "—",
                        icon = { Icon(Icons.Filled.ShoppingCart, contentDescription = null) },
                    )
                }
                if (ui.orderStatusCounts.isNotEmpty()) {
                    item {
                        OrderStatusBreakdown(counts = ui.orderStatusCounts)
                    }
                }
                if (ui.offlineNotice) {
                    item {
                        Text(
                            "داده‌های فروش ممکن است کامل نباشد؛ اتصال را بررسی کن.",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                item {
                    Text("کم‌موجودها", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                }
                if (ui.lowStock.isEmpty()) {
                    item { Text("محصول کم‌موجودی نیست.", style = MaterialTheme.typography.bodyMedium) }
                }
                items(ui.lowStock, key = { "low-${it.id}" }) { p ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.WarningAmber, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(p.name, style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "SKU: ${p.sku.ifBlank { "—" }}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Text(
                                (p.stockQuantity ?: 0).toPersianDigits(),
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
                item {
                    Text("سفارش‌های اخیر", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                }
                if (ui.orders.isEmpty()) {
                    item {
                        Text(
                            if (ui.offlineNotice) "سفارش‌ها دریافت نشدند؛ اتصال را بررسی کن."
                            else "سفارشی در این بازه نیست.",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
                items(ui.orders, key = { "order-${it.id}" }) { o ->
                    Card(Modifier.clickable { selectedOrder = o }) {
                        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.Inventory2, contentDescription = null)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("سفارش #${o.number}", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    o.dateCreated.take(10),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text(formatMoney(o.total, o.currency.ifBlank { currency }), fontWeight = FontWeight.Bold)
                                Text(o.status, style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
            }
        }
    }

    selectedOrder?.let { order ->
        OrderDetailSheet(
            order = order,
            currency = currency,
            onDismiss = { selectedOrder = null },
            onInvoice = { onInvoice(it); selectedOrder = null },
            container = container,
            storeUrl = settings.storeUrl,
            onStatusChanged = { updated ->
                // Keep the open sheet and the recent list in sync with the confirmed status.
                selectedOrder = updated
                vm.onOrderUpdated(updated)
            },
        )
    }
}

/**
 * Compact counts of the recent orders per Persian status. A wrapping row via FlowRow keeps
 * it readable on narrow screens without a dependency.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun OrderStatusBreakdown(counts: Map<String, Int>) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("وضعیت سفارش‌های اخیر", style = MaterialTheme.typography.titleMedium)
            androidx.compose.foundation.layout.FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                counts.forEach { (label, count) ->
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = MaterialTheme.colorScheme.surfaceVariant,
                    ) {
                        Text(
                            "$label: ${count.toPersianDigits()}",
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                            style = MaterialTheme.typography.labelSmall,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun StatCard(title: String, value: String, icon: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
        Row(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(title, style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(4.dp))
                Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
            }
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surface.copy(alpha = 0.6f)) {
                Row(Modifier.padding(10.dp)) { icon() }
            }
        }
    }
}
