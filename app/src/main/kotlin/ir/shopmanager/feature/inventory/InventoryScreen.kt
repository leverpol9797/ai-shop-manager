package ir.shopmanager.feature.inventory

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.ui.MessageState

@Composable
fun InventoryScreen(container: AppContainer, settings: ShopSettings) {
    val vm: InventoryViewModel = viewModel(key = "inventory-${settings.storeUrl}") {
        InventoryViewModel(container, settings.storeUrl)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()

    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("استعلام موجودی با SKU", style = MaterialTheme.typography.titleLarge)
        Text(
            "این جستجو مستقیم از ووکامرس خوانده می‌شود و به دستیار یا مدل زبانی وابسته نیست.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(
            value = ui.sku,
            onValueChange = vm::onSkuChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            label = { Text("SKU محصول") },
        )
        Spacer(Modifier.height(12.dp))
        Button(onClick = vm::lookup, enabled = !ui.loading && ui.sku.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.Search, contentDescription = null)
            Text("  جستجو")
        }
        Spacer(Modifier.height(24.dp))
        when {
            ui.notConfigured -> MessageState("فروشگاه تنظیم نشده", "از بخش تنظیمات، آدرس فروشگاه و کلیدهای ووکامرس را وارد کن.")
            ui.error != null -> MessageState("خطا در استعلام", ui.error)
            ui.notFound -> MessageState("محصولی با این SKU پیدا نشد", "SKU را دقیق و بدون فاصله وارد کن.")
            ui.result != null -> ui.result?.let { p ->
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp)) {
                        Text(p.name, style = MaterialTheme.typography.titleLarge)
                        Text("SKU: ${p.sku}", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(8.dp))
                        Text(p.stockLabelFa, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(
                            formatMoney(p.price, settings.currency),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        if (p.isVariation) {
                            Text(
                                "تنوع محصول (والد: ${p.parentId})",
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
