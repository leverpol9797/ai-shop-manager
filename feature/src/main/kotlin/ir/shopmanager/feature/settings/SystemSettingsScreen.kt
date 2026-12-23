package ir.shopmanager.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.local.SystemLimitGroup
import ir.shopmanager.data.local.SystemLimitSpec
import ir.shopmanager.feature.systemsettings.SystemLimitRow
import ir.shopmanager.feature.systemsettings.SystemSettingsViewModel
import ir.shopmanager.feature.systemsettings.defaultTextFa

/**
 * «تنظیمات سیستمی»: every tunable runtime limit in one scrollable form, grouped by area.
 *
 * Each row shows the Persian label, a one-line explanation, the allowed range and a numeric field
 * with its validation message. «بازگردانی به پیش‌فرض» resets one field or all of them in the form,
 * and «ذخیره» writes the valid changed values to DataStore. Consumers read the settings snapshot
 * of the next turn, so a running agent finishes with the limits it started with.
 */
@Composable
fun SystemSettingsScreen(
    container: AppContainer,
    settings: ShopSettings,
    onBack: () -> Unit = {},
) {
    val vm: SystemSettingsViewModel = viewModel { SystemSettingsViewModel(container, settings) }
    val ui by vm.ui.collectAsStateWithLifecycle()

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column {
                    Text("تنظیمات سیستمی", style = MaterialTheme.typography.headlineMedium)
                    Text(
                        "همهٔ سقف‌های زمان اجرا یک‌جا؛ مقدار پیش‌فرض هر فیلد همان رفتار قبلی برنامه است. " +
                            "مقادیر پس از «ذخیره» در نوبت بعدی دستیار اعمال می‌شوند.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            ui.groups.forEach { (group, rows) ->
                item(key = "group-${group.name}") { GroupTitle(group) }
                rows.forEach { row ->
                    item(key = row.spec.id) { LimitField(row = row, onEdit = { vm.edit(row.spec, it) }, onReset = { vm.reset(row.spec) }) }
                }
            }

            item {
                HorizontalDivider()
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = vm::save, enabled = ui.canSave) {
                        Text(if (ui.saved) "ذخیره شد ✓" else "ذخیره")
                    }
                    OutlinedButton(onClick = vm::resetAll) { Text("بازگردانی همه به پیش‌فرض") }
                    TextButton(onClick = vm::resetAndSave) { Text("پیش‌فرض‌ها را ذخیره کن") }
                }
            }
            item {
                TextButton(onClick = onBack) { Text("بازگشت") }
            }
        }
    }
}

@Composable
private fun GroupTitle(group: SystemLimitGroup) {
    Text(
        group.labelFa,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(top = 6.dp),
    )
}

/** One limit: label, explanation, range/default hint, the numeric field and a per-field reset. */
@Composable
private fun LimitField(
    row: SystemLimitRow,
    onEdit: (String) -> Unit,
    onReset: () -> Unit,
) {
    val spec: SystemLimitSpec = row.spec
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(spec.labelFa, style = MaterialTheme.typography.titleMedium)
            Text(
                spec.hintFa,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "محدوده: ${spec.min.toPersianDigits()} تا ${spec.max.toPersianDigits()} · پیش‌فرض: ${spec.defaultTextFa()}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedTextField(
                value = row.text,
                onValueChange = onEdit,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                isError = row.error != null,
                supportingText = row.error?.let { error -> { Text(error) } },
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onReset) { Text("بازگردانی به پیش‌فرض") }
                if (row.dirty) {
                    Text(
                        "تغییر ذخیره‌نشده",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                    )
                }
            }
        }
    }
}
