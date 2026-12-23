package ir.shopmanager.feature.invoice

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PictureAsPdf
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.formatMoney
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.core.model.OrderDetail
import ir.shopmanager.core.model.OrderLine
import ir.shopmanager.ui.LoadingState
import ir.shopmanager.ui.MessageState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Invoice for one order: store name, Jalali date, order number, a line-item table and the
 * grand total, plus PDF export and sharing through a FileProvider.
 *
 * Navigation is not wired here on purpose; the caller supplies [onBack].
 */
@Composable
fun InvoiceScreen(
    container: AppContainer,
    orderId: Long,
    currency: String,
    onBack: () -> Unit,
) {
    val vm: InvoiceViewModel = viewModel(key = "invoice-$orderId") {
        InvoiceViewModel(container, orderId)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val exportPdf: (Boolean) -> Unit = { share ->
        val order = ui.order
        if (order != null && !ui.exporting) {
            vm.onExportStart()
            scope.launch {
                val result = runCatching {
                    val file = withContext(Dispatchers.IO) {
                        InvoicePdf.write(context, order, ui.storeName, currency)
                    }
                    if (share) sharePdf(context, file, order.number)
                    file
                }
                vm.onExportFinished(
                    result.fold(
                        onSuccess = { file ->
                            if (share) "فاکتور آماده اشتراک‌گذاری شد: ${file.name}"
                            else "فاکتور ذخیره شد: ${file.name}"
                        },
                        onFailure = { "ساخت یا اشتراک‌گذاری فاکتور ممکن نشد." },
                    ),
                )
            }
        }
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "بازگشت")
                }
                Text("فاکتور سفارش", style = MaterialTheme.typography.titleLarge)
            }

            when {
                ui.loading -> Box(Modifier.weight(1f)) { LoadingState() }

                ui.notConfigured -> MessageState(
                    title = "فروشگاه تنظیم نشده",
                    detail = "از بخش تنظیمات، آدرس فروشگاه و کلیدهای ووکامرس را وارد کن.",
                    modifier = Modifier.weight(1f),
                )

                ui.error != null -> MessageState(
                    title = "فاکتور دریافت نشد",
                    detail = ui.error,
                    action = { Button(onClick = vm::load) { Text("تلاش دوباره") } },
                    modifier = Modifier.weight(1f),
                )

                ui.order != null -> InvoiceContent(
                    order = ui.order ?: return@Column,
                    storeName = ui.storeName,
                    currency = currency,
                    exporting = ui.exporting,
                    pdfMessage = ui.pdfMessage,
                    onSavePdf = { exportPdf(false) },
                    onShare = { exportPdf(true) },
                    onCopyText = {
                        ui.order?.let { order ->
                            copyInvoiceText(context, InvoiceText.format(order, ui.storeName, currency))
                        }
                    },
                    modifier = Modifier.weight(1f),
                )

                else -> MessageState(
                    title = "فاکتور در دسترس نیست",
                    detail = "سفارش بارگذاری نشد.",
                    action = { Button(onClick = vm::load) { Text("تلاش دوباره") } },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun InvoiceContent(
    order: OrderDetail,
    storeName: String,
    currency: String,
    exporting: Boolean,
    pdfMessage: String?,
    onSavePdf: () -> Unit,
    onShare: () -> Unit,
    onCopyText: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val orderCurrency = order.currency.ifBlank { currency.ifBlank { "IRT" } }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    storeName.ifBlank { "فروشگاه" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text("فاکتور سفارش #${order.number}", style = MaterialTheme.typography.titleLarge)
                Text("تاریخ: ${jalaliDateText(order.dateCreated)}", style = MaterialTheme.typography.bodyMedium)
                Text("وضعیت: ${orderStatusLabelFa(order.status)}", style = MaterialTheme.typography.bodyMedium)
            }
        }

        Text("اقلام سفارش", style = MaterialTheme.typography.titleMedium)
        Card {
            Column(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Text("شرح کالا", style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                    Text(
                        "تعداد",
                        style = MaterialTheme.typography.labelLarge,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(52.dp),
                    )
                    Text("مبلغ", style = MaterialTheme.typography.labelLarge)
                }
                HorizontalDivider()
                if (order.lines.isEmpty()) {
                    Text(
                        "قلمی در این سفارش ثبت نشده.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(12.dp),
                    )
                }
                order.lines.forEachIndexed { index, line ->
                    if (index > 0) HorizontalDivider()
                    InvoiceLineRow(line, orderCurrency)
                }
            }
        }

        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("جمع کل", style = MaterialTheme.typography.titleMedium)
                Text(
                    formatMoney(order.total, orderCurrency),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onSavePdf, enabled = !exporting, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.PictureAsPdf, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text(if (exporting) "در حال ساخت…" else "ذخیره PDF")
            }
            OutlinedButton(onClick = onShare, enabled = !exporting, modifier = Modifier.weight(1f)) {
                Icon(Icons.Filled.Share, contentDescription = null)
                Spacer(Modifier.width(6.dp))
                Text("اشتراک‌گذاری")
            }
        }

        OutlinedButton(onClick = onCopyText, modifier = Modifier.fillMaxWidth()) {
            Icon(Icons.Filled.ContentCopy, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("کپی متن فاکتور")
        }

        pdfMessage?.takeIf { it.isNotBlank() }?.let { message ->
            Text(
                message,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }

        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun InvoiceLineRow(line: OrderLine, currency: String) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(line.name, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(
            line.quantity.toPersianDigits(),
            style = MaterialTheme.typography.bodyMedium,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(52.dp),
        )
        Text(formatMoney(line.total, currency), style = MaterialTheme.typography.bodyMedium)
    }
}

/**
 * Copies the plain-text invoice to the clipboard and confirms with a toast.
 * The text is built by [InvoiceText] so the same content is unit-tested.
 */
private fun copyInvoiceText(context: Context, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText("invoice", text))
    Toast.makeText(context, "متن فاکتور کپی شد", Toast.LENGTH_SHORT).show()
}

/**
 * Shares the generated PDF from cache. The FileProvider authority is
 * "<applicationId>.fileprovider" (see AndroidManifest.xml and res/xml/file_paths.xml),
 * and the URI grant is attached to both the send intent and the chooser.
 */
private fun sharePdf(context: Context, file: File, orderNumber: String) {
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "application/pdf"
        putExtra(Intent.EXTRA_STREAM, uri)
        putExtra(Intent.EXTRA_SUBJECT, "فاکتور سفارش $orderNumber")
        clipData = ClipData.newRawUri("invoice", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    val chooser = Intent.createChooser(send, "اشتراک‌گذاری فاکتور").apply {
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    context.startActivity(chooser)
}
