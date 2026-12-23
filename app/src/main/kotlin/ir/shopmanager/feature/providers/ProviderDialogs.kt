package ir.shopmanager.feature.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.data.local.relaySwitchAllowed

/**
 * Keys section of the provider editor: saved keys masked (last four chars), one delete icon
 * each, and a `+` button that reveals a password field plus «افزودن کلید». The text explains
 * that requests rotate through the keys, so a key hitting a limit is replaced by the next one.
 */
@Composable
fun ProviderKeysSection(
    keys: List<MaskedKey>,
    inputOpen: Boolean,
    busy: Boolean,
    message: String?,
    isError: Boolean,
    onOpenInput: () -> Unit,
    onCloseInput: () -> Unit,
    onAddKey: (String) -> Unit,
    onRemoveKey: (Int) -> Unit,
) {
    var keyInput by rememberSaveable { mutableStateOf("") }

    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "کلیدهای API",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (busy) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                IconButton(onClick = if (inputOpen) onCloseInput else onOpenInput) {
                    Icon(
                        if (inputOpen) Icons.Filled.Close else Icons.Filled.Add,
                        contentDescription = if (inputOpen) "بستن" else "افزودن کلید",
                    )
                }
            }
        }
        Text(
            "درخواست‌ها به‌نوبت از کلیدها استفاده می‌کنند؛ وقتی یک کلید به محدودیت بخورد، درخواست بعدی با کلید بعدی ارسال می‌شود (چرخشی).",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (keys.isEmpty()) {
            Text(
                "هنوز کلیدی ثبت نشده.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
        keys.forEach { key ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    key.masked,
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                )
                IconButton(onClick = { onRemoveKey(key.index) }, enabled = !busy) {
                    Icon(
                        Icons.Filled.Delete,
                        contentDescription = "حذف کلید",
                        tint = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
        if (inputOpen) {
            OutlinedTextField(
                value = keyInput,
                onValueChange = { keyInput = it },
                label = { Text("کلید API جدید") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
                OutlinedButton(
                    onClick = { onAddKey(keyInput); keyInput = "" },
                    enabled = !busy && keyInput.isNotBlank(),
                ) { Text("افزودن کلید") }
                OutlinedButton(onClick = { keyInput = ""; onCloseInput() }, enabled = !busy) { Text("انصراف") }
            }
        }
        if (message != null) {
            Text(
                message,
                style = MaterialTheme.typography.labelSmall,
                color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * Model picker of the provider dialog: a «بارگذاری مدل‌ها» button that fetches the endpoint's
 * model list (loading spinner, Persian error), then a modal with a search field, select all /
 * clear all, one Checkbox per model and sticky «ذخیره» / «انصراف» buttons.
 */
@Composable
fun ProviderModelPicker(
    models: List<String>,
    loading: Boolean,
    error: String?,
    message: String?,
    pickerOpen: Boolean,
    query: String,
    selection: Set<String>,
    draft: Set<String>,
    hasSavedProfile: Boolean,
    onFetch: () -> Unit,
    onOpenPicker: () -> Unit,
    onDismissPicker: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCheckedChange: (String, Boolean) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                "مدل‌های منتخب",
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f),
            )
            if (loading) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                TextButton(onClick = onFetch) { Text("بارگذاری مدل‌ها") }
            }
        }
        Text(
            if (models.isEmpty()) {
                "فهرست مدل‌های سرویس را دریافت کن، سپس مدل‌های دلخواه را برای گفتگو انتخاب کن."
            } else {
                "${selectedCount(models, selection).toPersianDigits()} از ${models.size.toPersianDigits()} مدل انتخاب شده؛ برای تغییر دوباره باز کن."
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (models.isNotEmpty()) {
            TextButton(onClick = onOpenPicker) { Text("انتخاب مدل‌ها") }
        }
        if (error != null) {
            Text(error, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
        }
        if (message != null) {
            Text(message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        if (!hasSavedProfile && selection.isNotEmpty()) {
            Text(
                "این پروفایل هنوز ذخیره نشده؛ انتخاب مدل‌ها پس از «ذخیره» ثبت می‌شود.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    if (pickerOpen) {
        ModelListDialog(
            models = models,
            query = query,
            selection = draft,
            onDismiss = onDismissPicker,
            onQueryChange = onQueryChange,
            onCheckedChange = onCheckedChange,
            onSelectAll = onSelectAll,
            onClearAll = onClearAll,
            onSave = onSave,
        )
    }
}

/** The modal: search field, bulk actions, a scrollable checkbox list and a sticky action row. */
@Composable
private fun ModelListDialog(
    models: List<String>,
    query: String,
    selection: Set<String>,
    onDismiss: () -> Unit,
    onQueryChange: (String) -> Unit,
    onCheckedChange: (String, Boolean) -> Unit,
    onSelectAll: () -> Unit,
    onClearAll: () -> Unit,
    onSave: () -> Unit,
) {
    val visible = filterModels(models, query)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("انتخاب مدل‌ها") },
        text = {
            Column(Modifier.fillMaxWidth()) {
                OutlinedTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    label = { Text("جستجوی مدل") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    TextButton(onClick = onSelectAll) { Text("انتخاب همه") }
                    TextButton(onClick = onClearAll) { Text("غیر انتخاب همه") }
                    Spacer(Modifier.weight(1f))
                    Text(
                        "${selectedCount(models, selection).toPersianDigits()} انتخاب‌شده",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
                if (visible.isEmpty()) {
                    Text(
                        "مدلی با این نام پیدا نشد.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp),
                    )
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(visible, key = { it }) { model ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Checkbox(
                                    checked = model in selection,
                                    onCheckedChange = { checked -> onCheckedChange(model, checked) },
                                )
                                Text(model, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                }
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    TextButton(onClick = onDismiss) { Text("انصراف") }
                    TextButton(onClick = onSave) {
                        Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("ذخیره")
                    }
                }
            }
        },
        confirmButton = {},
    )
}

/**
 * Relay card: an optional address (a Cloudflare/Vercel Worker) that every model request of
 * the service goes through, plus a switch that turns it on or off. The address is kept while
 * the relay is off, so the switch is reversible without retyping it; saving an empty field
 * still clears the address.
 */
@Composable
fun RelayCard(
    relayUrl: String,
    relayEnabled: Boolean,
    draft: String,
    message: String?,
    onDraftChange: (String) -> Unit,
    onEnabledChange: (Boolean) -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            label = { Text("رله (اختیاری)") },
            placeholder = { Text("https://my-worker.example.workers.dev") },
            supportingText = {
                Text("مثل یک Worker روی Cloudflare یا Vercel؛ همهٔ درخواست‌های سرویس مدل از این آدرس عبور می‌کنند.")
            },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // The address is not saved yet: switching on would route nowhere, so the switch
            // waits until a URL is stored (see relaySwitchAllowed).
            Switch(
                checked = relayEnabled && relaySwitchAllowed(relayUrl),
                onCheckedChange = onEnabledChange,
                enabled = relaySwitchAllowed(relayUrl),
            )
            Text("استفاده از رله", style = MaterialTheme.typography.bodyMedium)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = onSave) { Text("ذخیرهٔ رله") }
            if (relayUrl.isNotBlank()) {
                Text(
                    if (relayEnabled) "رله فعال: $relayUrl" else "رله خاموش است؛ آدرس ذخیره شده: $relayUrl",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        if (message != null) {
            Text(message, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(4.dp))
    }
}
