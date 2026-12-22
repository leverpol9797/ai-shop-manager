package ir.shopmanager.feature.customers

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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.Customer
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.ui.LoadingState
import ir.shopmanager.ui.MessageState

/**
 * Customer management (read-only first version): a search field over the Woo customers
 * endpoint, a list with loading/empty/error states, pull-to-refresh, and a detail sheet
 * opened by tapping a row.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomersScreen(container: AppContainer, settings: ShopSettings) {
    val vm: CustomersViewModel = viewModel(key = "customers-${settings.storeUrl}") {
        CustomersViewModel(container, settings.storeUrl)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = ui.query,
            onValueChange = vm::onQueryChange,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            singleLine = true,
            label = { Text("جستجوی مشتری (نام یا ایمیل)") },
            placeholder = { Text("جستجوی مشتری…") },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            trailingIcon = {
                if (ui.query.isNotEmpty()) {
                    IconButton(onClick = { vm.onQueryChange("") }) {
                        Icon(Icons.Filled.Clear, contentDescription = "پاک کردن جستجو")
                    }
                }
            },
        )
        when {
            ui.loading -> LoadingState()
            ui.notConfigured -> MessageState("فروشگاه تنظیم نشده", "از بخش تنظیمات، آدرس فروشگاه و کلیدهای ووکامرس را وارد کن.")
            ui.error != null -> MessageState("خطا در دریافت مشتریان", ui.error, action = {
                TextButton(onClick = vm::search) { Text("تلاش دوباره") }
            })
            ui.searched && ui.items.isEmpty() -> MessageState("مشتری‌ای پیدا نشد", "عبارت دیگری را جستجو کن.")
            !ui.searched -> MessageState("مشتریان را جستجو کن", "فهرست مشتریان با اتصال به ووکامرس نمایش داده می‌شود.")
            else -> PullToRefreshBox(
                isRefreshing = ui.refreshing,
                onRefresh = vm::refresh,
                modifier = Modifier.fillMaxSize(),
            ) {
                LazyColumn(
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(ui.items, key = { it.id }) { customer ->
                        Card(Modifier.clickable { vm.open(customer) }) {
                            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        customer.displayName,
                                        style = MaterialTheme.typography.titleMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    customer.ordersCount?.let {
                                        Text(
                                            "${it.toPersianDigits()} سفارش",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                }
                                Text(
                                    customer.email.ifBlank { "—" },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    ui.selected?.let { customer ->
        CustomerDetailSheet(
            customer = customer,
            loading = ui.selectedDetailLoading,
            error = ui.selectedDetailError,
            onDismiss = vm::closeDetail,
        )
    }
}

/**
 * Read-only detail of one customer: name, e-mail, phone and orders count when the store
 * reports them. No editing in this version.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomerDetailSheet(
    customer: Customer,
    loading: Boolean,
    error: String?,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(customer.displayName, style = MaterialTheme.typography.titleLarge)
            if (loading) {
                Text(
                    "در حال به‌روزرسانی از فروشگاه…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (error != null) {
                Text(error, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            HorizontalDivider()
            DetailRow("شناسه مشتری", customer.id.toPersianDigits())
            customer.username.takeIf { it.isNotBlank() }?.let { DetailRow("نام کاربری", it) }
            DetailRow("ایمیل", customer.email.ifBlank { "—" })
            customer.phone?.let { DetailRow("تلفن", it) }
            customer.ordersCount?.let { DetailRow("تعداد سفارش", it.toPersianDigits()) }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("بستن") }
        }
    }
}

@Composable
private fun DetailRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
