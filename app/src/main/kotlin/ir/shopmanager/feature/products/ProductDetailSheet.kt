package ir.shopmanager.feature.products

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Image
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.common.toPriceLong
import ir.shopmanager.core.model.Product
import ir.shopmanager.core.model.StockStatus

/**
 * Read-only bottom sheet with a product's (or variation's) details.
 * When [canEdit] is true (a store is configured), a button opens [ProductEditSheet] and
 * [onSaved] refreshes the shown product after a confirmed write.
 * Coil is not a dependency, so the image is shown as a placeholder box.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ProductDetailSheet(
    product: Product,
    currency: String,
    onDismiss: () -> Unit,
    onCopySku: (String) -> Unit,
    canEdit: Boolean = false,
    container: AppContainer? = null,
    storeUrl: String = "",
    onSaved: (Product) -> Unit = {},
) {
    val context = LocalContext.current
    val moneyCurrency = currency.ifBlank { "IRT" }
    // The sheet refreshes its own copy after a save; the caller may also replace the list item.
    var shown by remember(product) { mutableStateOf(product) }
    var editing by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(shown.name, style = MaterialTheme.typography.titleLarge)

            // Coil is not a dependency: show a placeholder instead of the remote image.
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(120.dp)
                    .clip(MaterialTheme.shapes.medium)
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(
                        Icons.Filled.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        if (shown.imageUrl.isNullOrBlank()) "بدون تصویر" else "پیش‌نمایش تصویر در دسترس نیست",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "SKU: ${shown.sku.ifBlank { "—" }}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                IconButton(
                    enabled = shown.sku.isNotBlank(),
                    onClick = {
                        copyToClipboard(context, "SKU", shown.sku)
                        Toast.makeText(context, "کپی شد", Toast.LENGTH_SHORT).show()
                        onCopySku(shown.sku)
                    },
                ) {
                    Icon(Icons.Filled.ContentCopy, contentDescription = "کپی SKU")
                }
            }

            Text(
                formatMoney(shown.price, moneyCurrency),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            if (shown.regularPrice.isNotBlank() && priceDiffers(shown.regularPrice, shown.price)) {
                Text(
                    "قیمت اصلی: ${formatMoney(shown.regularPrice, moneyCurrency)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textDecoration = TextDecoration.LineThrough,
                )
            }

            StockBadge(shown)

            HorizontalDivider()

            DetailRow("نوع محصول", productTypeLabelFa(shown.type))
            if (shown.status.isNotBlank()) {
                DetailRow("وضعیت", ir.shopmanager.data.woo.ProductStatus.labelFa(shown.status))
            }
            if (shown.description.isNotBlank()) {
                Text(
                    shown.description,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (shown.isVariation) {
                DetailRow("تنوع محصول", "از محصول والد")
                DetailRow("شناسه محصول والد", shown.parentId?.toString() ?: "—")
            }
            if (shown.manageStock && shown.stockQuantity != null) {
                DetailRow("موجودی انبار", shown.stockQuantity?.toPersianDigits() ?: "—")
            }

            if (canEdit && container != null) {
                Button(
                    onClick = { editing = true },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Filled.Edit, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("ویرایش محصول")
                }
            }

            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text("بستن") }
        }
    }

    if (editing && canEdit && container != null) {
        ProductEditSheet(
            product = shown,
            container = container,
            storeUrl = storeUrl,
            currency = moneyCurrency,
            onSaved = { updated ->
                shown = updated
                onSaved(updated)
            },
            onDismiss = { editing = false },
        )
    }
}

@Composable
private fun StockBadge(product: Product) {
    val color = stockColor(product.stockStatus)
    Surface(
        color = color.copy(alpha = 0.12f),
        contentColor = color,
        shape = MaterialTheme.shapes.small,
    ) {
        Text(
            product.stockLabelFa,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun stockColor(status: StockStatus): Color = when (status) {
    StockStatus.InStock -> MaterialTheme.colorScheme.primary
    StockStatus.OutOfStock -> MaterialTheme.colorScheme.error
    StockStatus.OnBackorder -> MaterialTheme.colorScheme.tertiary
    StockStatus.Unknown -> MaterialTheme.colorScheme.onSurfaceVariant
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

private fun productTypeLabelFa(type: String): String = when (type.lowercase()) {
    "simple" -> "ساده"
    "variable" -> "متغیر"
    "variation" -> "تنوع"
    "grouped" -> "گروهی"
    "external" -> "خارجی"
    else -> type.ifBlank { "نامشخص" }
}

private fun priceDiffers(a: String, b: String): Boolean {
    val first = a.toPriceLong()
    val second = b.toPriceLong()
    return if (first != null && second != null) first != second else a.trim() != b.trim()
}

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}
