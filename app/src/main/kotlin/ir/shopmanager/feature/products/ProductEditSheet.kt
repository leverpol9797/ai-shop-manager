package ir.shopmanager.feature.products

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.Product
import ir.shopmanager.data.woo.ProductStatus

/**
 * Bottom sheet that edits a product (name, description, status, price, stock) or, when
 * [product] is null, creates a new one. Each change is confirmed in a dialog, then written
 * through [ProductEditViewModel]; an edit is refused when the store no longer holds the value
 * shown here. [onSaved] fires only after the store confirmed the new value.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductEditSheet(
    product: Product?,
    container: AppContainer,
    storeUrl: String,
    onSaved: (Product) -> Unit,
    onDismiss: () -> Unit,
    currency: String = "IRT",
) {
    // The sheet owns its ViewModel store so the ViewModel is cleared when the sheet leaves.
    // Not keyed on product: after a save the product changes but the result message must survive.
    val owner = remember { SheetViewModelOwner() }
    DisposableEffect(owner) {
        onDispose { owner.viewModelStore.clear() }
    }
    val vm: ProductEditViewModel = viewModel(viewModelStoreOwner = owner) {
        ProductEditViewModel(container, storeUrl, product)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()
    var pending by remember { mutableStateOf<PendingEdit?>(null) }
    val stockSupport: (@Composable () -> Unit)? = if (ui.manageStock) {
        null
    } else {
        { Text("مدیریت موجودی برای این محصول در فروشگاه فعال نیست.") }
    }
    val statusChoices = remember(ui.statusText) {
        if (ui.statusText.isNotBlank() && !ProductStatus.isAllowed(ui.statusText)) {
            ProductStatus.allowed.toList() + ui.statusText.trim()
        } else {
            ProductStatus.allowed.toList()
        }
    }

    LaunchedEffect(ui.savedProduct) {
        ui.savedProduct?.let { updated ->
            onSaved(updated)
            vm.consumeSaved()
        }
    }

    ModalBottomSheet(onDismissRequest = { if (!ui.saving) onDismiss() }) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                if (ui.isCreate) "افزودن محصول" else "ویرایش محصول",
                style = MaterialTheme.typography.titleLarge,
            )
            ui.product?.let {
                Text(
                    it.name,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        Icons.Filled.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                    Text(
                        if (ui.isCreate) {
                            "پس از ساخت، محصول از فروشگاه خوانده و تأیید می‌شود"
                        } else {
                            "فقط اگر مقدار فعلی فروشگاه با مقداری که الان می‌بینی یکی باشد تغییر اعمال می‌شود"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
            }

            // --- details (name / description / status) ---
            OutlinedTextField(
                value = ui.nameText,
                onValueChange = vm::onNameChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("نام محصول") },
                singleLine = true,
                enabled = !ui.saving,
            )
            OutlinedTextField(
                value = ui.descriptionText,
                onValueChange = vm::onDescriptionChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("توضیح محصول") },
                minLines = 2,
                maxLines = 5,
                enabled = !ui.saving,
            )
            Text(
                "وضعیت محصول",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                statusChoices.forEach { status ->
                    FilterChip(
                        selected = ui.statusText.trim().lowercase() == status,
                        onClick = { vm.onStatusChange(status) },
                        enabled = !ui.saving,
                        label = { Text(ProductStatus.labelFa(status)) },
                    )
                }
            }
            if (ui.isCreate) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Text(
                        "این تغییرات همراه با ساخت محصول ارسال می‌شوند.",
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            } else {
                Button(
                    onClick = {
                        pending = PendingEdit(
                            title = "تأیید تغییر جزئیات",
                            oldValue = "نام: ${ui.product?.name ?: "نامعلوم"} · وضعیت: ${
                                ProductStatus.labelFa(ui.product?.status.orEmpty())
                            } · توضیح: ${ui.product?.description.orEmpty().ifBlank { "—" }}",
                            newValue = "نام: ${ui.nameText.ifBlank { "بدون تغییر" }} · وضعیت: ${
                                ProductStatus.labelFa(ui.statusText.ifBlank { ui.product?.status.orEmpty() })
                            } · توضیح: ${ui.descriptionText.ifBlank { "—" }}",
                            confirm = { vm.saveDetails(ui.nameText, ui.descriptionText, ui.statusText) },
                        )
                    },
                    enabled = !ui.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("ذخیره جزئیات") }
            }

            HorizontalDivider()

            // --- price ---
            ui.product?.let {
                Text(
                    "قیمت فعلی: ${formatMoney(it.price, currency)}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedTextField(
                value = ui.priceText,
                onValueChange = vm::onPriceChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (ui.isCreate) "قیمت (الزامی)" else "قیمت") },
                singleLine = true,
                enabled = !ui.saving,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            if (!ui.isCreate) {
                Button(
                    onClick = {
                        pending = PendingEdit(
                            title = "تأیید تغییر قیمت",
                            oldValue = formatMoney(ui.product?.price.orEmpty(), currency),
                            newValue = formatMoney(ui.priceText, currency),
                            confirm = { vm.savePrice(ui.priceText) },
                        )
                    },
                    enabled = !ui.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("ذخیره قیمت") }
            }

            HorizontalDivider()

            // --- stock ---
            ui.product?.let {
                Text(
                    "موجودی فعلی: ${it.stockQuantity?.toPersianDigits() ?: "نامعلوم"}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (ui.isCreate) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = ui.manageStock,
                        onCheckedChange = vm::onManageStockChange,
                        enabled = !ui.saving,
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("مدیریت موجودی")
                }
            }
            OutlinedTextField(
                value = ui.stockText,
                onValueChange = vm::onStockChange,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(if (ui.isCreate) "موجودی اولیه (اختیاری)" else "موجودی") },
                singleLine = true,
                enabled = !ui.saving && ui.manageStock,
                supportingText = stockSupport,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            if (!ui.isCreate) {
                Button(
                    onClick = {
                        pending = PendingEdit(
                            title = "تأیید تغییر موجودی",
                            oldValue = ui.product?.stockQuantity?.toPersianDigits() ?: "نامعلوم",
                            newValue = ui.stockText.trim().toIntOrNull()?.toPersianDigits() ?: ui.stockText,
                            confirm = { vm.saveStock(ui.stockText) },
                        )
                    },
                    enabled = !ui.saving && ui.manageStock,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("ذخیره موجودی") }
            }

            if (ui.isCreate) {
                Button(
                    onClick = {
                        pending = PendingEdit(
                            title = "تأیید ساخت محصول",
                            oldValue = "محصول جدید",
                            newValue = "${ui.nameText} · قیمت: ${formatMoney(ui.priceText, currency)} · وضعیت: ${
                                ProductStatus.labelFa(ui.statusText.ifBlank { ProductStatus.DRAFT })
                            }",
                            confirm = { vm.createProduct() },
                        )
                    },
                    enabled = !ui.saving,
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("ساخت محصول") }
            }

            if (ui.saving) {
                Spacer(Modifier.height(4.dp))
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    "در حال ارسال به فروشگاه و خواندن مقدار جدید…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            ui.result?.let { result ->
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = if (result.isSuccess) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.errorContainer
                        },
                    ),
                ) {
                    Text(
                        result.text,
                        modifier = Modifier.fillMaxWidth().padding(12.dp),
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (result.isSuccess) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onErrorContainer
                        },
                    )
                }
            }

            TextButton(
                onClick = onDismiss,
                enabled = !ui.saving,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("بستن") }
        }
    }

    pending?.let { edit ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(edit.title) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("مقدار فعلی فروشگاه: ${edit.oldValue}")
                    Text("مقدار جدید: ${edit.newValue}")
                    Spacer(Modifier.height(4.dp))
                    Text(
                        "پس از ذخیره، مقدار جدید از فروشگاه خوانده و تأیید می‌شود؛ اگر مقدار فعلی فروشگاه با مقدار بالا یکی نباشد، تغییری اعمال نمی‌شود.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        pending = null
                        edit.confirm()
                    },
                ) { Text("تأیید و ذخیره") }
            },
            dismissButton = {
                TextButton(onClick = { pending = null }) { Text("انصراف") }
            },
        )
    }
}

/** One write waiting for the user's explicit confirmation. */
private data class PendingEdit(
    val title: String,
    val oldValue: String,
    val newValue: String,
    val confirm: () -> Unit,
)

/** A private ViewModel store so the edit ViewModel does not outlive the sheet. */
private class SheetViewModelOwner : ViewModelStoreOwner {
    override val viewModelStore = ViewModelStore()
}
