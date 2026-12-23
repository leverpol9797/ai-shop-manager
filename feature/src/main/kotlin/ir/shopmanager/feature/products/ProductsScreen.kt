package ir.shopmanager.feature.products

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.StockStatus
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.ui.LoadingState
import ir.shopmanager.ui.MessageState

/**
 * Product search with a debounced query field, loading/empty/error states and
 * pull-to-refresh over the last results. Tapping a row opens the detail sheet;
 * the FAB opens the same sheet empty for creating a product.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductsScreen(container: AppContainer, settings: ShopSettings) {
    val vm: ProductsViewModel = viewModel(key = "products-${settings.storeUrl}") {
        ProductsViewModel(container, settings.storeUrl)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()
    var selected by remember { mutableStateOf<Product?>(null) }
    var creating by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            OutlinedTextField(
                value = ui.query,
                onValueChange = vm::onQueryChange,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                label = { Text("جستجوی محصول (نام یا SKU)") },
                placeholder = { Text("جستجوی محصول…") },
                leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
                trailingIcon = {
                    if (ui.query.isNotEmpty()) {
                        IconButton(onClick = { vm.onQueryChange("") }) {
                            Icon(Icons.Filled.Clear, contentDescription = "پاک کردن جستجو")
                        }
                    }
                },
            )
            if (ui.query.isNotBlank() && ProductSearch.normalize(ui.query).length < ProductSearch.MIN_QUERY_LENGTH) {
                Text(
                    "حداقل ${ProductSearch.MIN_QUERY_LENGTH} حرف برای جستجو لازم است.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
            when {
                ui.loading -> LoadingState()
                ui.notConfigured -> MessageState("فروشگاه تنظیم نشده", "از بخش تنظیمات، آدرس فروشگاه و کلیدهای ووکامرس را وارد کن.")
                ui.error != null -> MessageState("خطا در جستجو", ui.error, action = {
                    TextButton(onClick = vm::search) { Text("تلاش دوباره") }
                })
                ui.searched && ui.items.isEmpty() -> MessageState("نتیجه‌ای پیدا نشد", "عبارت دیگری را جستجو کن.")
                !ui.searched -> MessageState("محصولی را جستجو کن", "فهرست محصولات با اتصال به ووکامرس نمایش داده می‌شود.")
                else -> PullToRefreshBox(
                    isRefreshing = ui.refreshing,
                    onRefresh = vm::refresh,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                ) {
                    LazyColumn(
                        contentPadding = PaddingValues(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        items(ui.items, key = { it.id }) { p ->
                            Card(Modifier.clickable { selected = p }) {
                                Column(Modifier.fillMaxWidth().padding(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(p.name, style = MaterialTheme.typography.titleMedium)
                                            Text(
                                                "SKU: ${p.sku.ifBlank { "—" }}",
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            )
                                        }
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            formatMoney(p.price, settings.currency),
                                            style = MaterialTheme.typography.labelLarge,
                                            fontWeight = FontWeight.Bold,
                                        )
                                    }
                                    Text(
                                        p.stockLabelFa,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (p.stockStatus == StockStatus.OutOfStock) MaterialTheme.colorScheme.error
                                        else MaterialTheme.colorScheme.primary,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (settings.storeUrl.isNotBlank()) {
            ExtendedFloatingActionButton(
                onClick = { creating = true },
                modifier = Modifier.align(Alignment.BottomEnd).padding(16.dp),
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("افزودن محصول") },
            )
        }
        selected?.let { product ->
            ProductDetailSheet(
                product = product,
                currency = settings.currency,
                onDismiss = { selected = null },
                onCopySku = {}, // the sheet copies to the clipboard itself
                canEdit = settings.storeUrl.isNotBlank(),
                container = container,
                storeUrl = settings.storeUrl,
                onSaved = { updated ->
                    // Keep the open sheet and the list in sync with the confirmed value.
                    selected = updated
                    vm.onProductUpdated(updated)
                },
            )
        }
        if (creating) {
            ProductEditSheet(
                product = null,
                container = container,
                storeUrl = settings.storeUrl,
                currency = settings.currency,
                onSaved = { created ->
                    creating = false
                    vm.onProductUpdated(created)
                },
                onDismiss = { creating = false },
            )
        }
    }
}
