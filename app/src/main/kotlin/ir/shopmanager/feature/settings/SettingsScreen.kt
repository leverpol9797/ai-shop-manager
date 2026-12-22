package ir.shopmanager.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.data.local.ShopSettings

@Composable
fun SettingsScreen(
    container: AppContainer,
    settings: ShopSettings,
    onOpenMcp: () -> Unit = {},
    onOpenProviders: () -> Unit = {},
    onOpenExtensions: () -> Unit = {},
    onOpenPermissions: () -> Unit = {},
    onOpenSystem: () -> Unit = {},
) {
    val vm: SettingsViewModel = viewModel { SettingsViewModel(container, settings) }
    val ui by vm.ui.collectAsStateWithLifecycle()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { SectionTitle("فروشگاه ووکامرس") }
        item {
            OutlinedTextField(
                value = ui.storeUrl,
                onValueChange = { v -> vm.update { copy(storeUrl = v) } },
                label = { Text("آدرس فروشگاه (https)") },
                placeholder = { Text("https://shop.example.com") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item {
            OutlinedTextField(
                value = ui.storeName,
                onValueChange = { v -> vm.update { copy(storeName = v) } },
                label = { Text("نام نمایشی فروشگاه (اختیاری)") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item {
            OutlinedTextField(
                value = ui.consumerKey,
                onValueChange = { v -> vm.update { copy(consumerKey = v) } },
                label = { Text("Consumer Key") },
                placeholder = { Text("ck_…") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item {
            OutlinedTextField(
                value = ui.consumerSecret,
                onValueChange = { v -> vm.update { copy(consumerSecret = v) } },
                label = { Text("Consumer Secret") },
                placeholder = { Text("cs_…") },
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item { HorizontalDivider() }
        item { SectionTitle("سرویس مدل (OpenAI-compatible)") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenProviders),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("سرویس‌های مدل", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "چند پروفایل ذخیره‌شده با یک پروفایل فعال؛ افزودن، ویرایش و تست",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("‹", style = MaterialTheme.typography.titleLarge)
                }
            }
        }
        item {
            OutlinedTextField(
                value = ui.providerBaseUrl,
                onValueChange = { v -> vm.update { copy(providerBaseUrl = v) } },
                label = { Text("Base URL") },
                placeholder = { Text("https://api.openai.com/v1") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = ui.providerModel,
                    onValueChange = { v -> vm.update { copy(providerModel = v) } },
                    label = { Text("نام مدل") },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                )
                OutlinedButton(onClick = vm::fetchModels, enabled = !ui.fetchingModels) {
                    Text(if (ui.fetchingModels) "…" else "دریافت مدل‌ها")
                }
            }
        }
        ui.modelsMessage?.let { msg ->
            item { Text(msg, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
        if (ui.availableModels.isNotEmpty()) {
            item {
                Text("انتخاب سریع مدل", style = MaterialTheme.typography.labelLarge)
                FlowChips(
                    items = ui.availableModels,
                    selected = ui.providerModel,
                    onSelect = vm::selectModel,
                )
            }
        }
        item {
            var key by rememberSaveable { mutableStateOf("") }
            Column {
                OutlinedTextField(
                    value = key,
                    onValueChange = { key = it },
                    label = { Text(if (ui.providerKeySet) "کلید API (ثبت شده است)" else "کلید API") },
                    supportingText = {
                        Text("فقط کلید را بچسبان؛ فاصله و کاراکترهای نامرئی خودکار پاک می‌شوند. کلیدهای کوتاه معمولاً ناقص کپی شده‌اند.")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                )
                Spacer(Modifier.height(6.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.saveProviderKey(key); key = "" }) { Text("ثبت کلید") }
                    OutlinedButton(onClick = vm::testProvider, enabled = !ui.providerTesting) {
                        Text(if (ui.providerTesting) "در حال تست…" else "تست سرویس مدل")
                    }
                }
            }
        }
        ui.providerTestMessage?.let { msg ->
            item {
                Text(
                    msg,
                    color = if (ui.providerTestOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = ui.agentEnabled, onCheckedChange = { v -> vm.update { copy(agentEnabled = v) } })
                Spacer(Modifier.width(10.dp))
                Text("فعال بودن دستیار")
            }
        }

        item {
            Text("موتور اجرای دستیار", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("kmp" to "KMP Agent Runtime", "local" to "Harness محلی").forEach { (code, label) ->
                    FilterChip(
                        selected = ui.runtimeEngine == code,
                        onClick = { vm.update { copy(runtimeEngine = code) } },
                        label = { Text(label) },
                    )
                }
            }
        }
        item {
            Text("نقش دستیار", style = MaterialTheme.typography.labelLarge)
            Text(
                "مصرف‌کننده فقط ابزارهای فروشگاه را دارد؛ توسعه‌دهنده به ترمینال، فایل، Patch و همه ابزارها دسترسی دارد (عملیات حساس همچنان تأیید می‌خواهد).",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("consumer" to "مصرف‌کننده", "developer" to "توسعه‌دهنده").forEach { (code, label) ->
                    FilterChip(
                        selected = ui.agentProfile == code,
                        onClick = { vm.setAgentProfile(code) },
                        label = { Text(label) },
                    )
                }
            }
        }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = ui.terminalEnabled, onCheckedChange = vm::setTerminalEnabled)
                Spacer(Modifier.width(10.dp))
                Column {
                    Text("ابزار ترمینال و فایل برای دستیار")
                    Text(
                        "دستورهای خواندنی مجاز در فضای کاری خصوصی اپ؛ هر اجرا تأیید می‌خواهد.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("تنظیمات سیستمی") }
        item {
            Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenSystem)) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("سقف‌ها و محدودیت‌های زمان اجرا", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "بودجهٔ زمینه، گام‌های حلقه، تلاش دوباره، مهلت ترمینال، حجم فایل، شبکه و پیوست‌ها",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("‹", style = MaterialTheme.typography.titleLarge)
                }
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("افزونه‌ها و مهارت‌ها") }
        item {
            Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenExtensions)) {
                Text(
                    "مدیریت افزونه‌ها و مهارت‌ها",
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenPermissions)) {
                Text(
                    "مجوزهای دستیار (هر ابزار برای هر نقش)",
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("MCP Server (اختیاری)") }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onOpenMcp),
            ) {
                Row(
                    Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("مدیریت سرورهای MCP", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "افزودن، ویرایش، تست اتصال و دریافت ابزارهای سرورهای MCP",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("‹", style = MaterialTheme.typography.titleLarge)
                }
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("نمایش و قالب") }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Switch(checked = ui.darkTheme, onCheckedChange = { v -> vm.update { copy(darkTheme = v) } })
                Spacer(Modifier.width(10.dp))
                Text("حالت تاریک")
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("IRT" to "تومان", "IRR" to "ریال").forEach { (code, label) ->
                    FilterChip(
                        selected = ui.currency == code,
                        onClick = { vm.update { copy(currency = code) } },
                        label = { Text(label) },
                    )
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("jalali" to "شمسی", "gregorian" to "میلادی").forEach { (code, label) ->
                    FilterChip(
                        selected = ui.calendar == code,
                        onClick = { vm.update { copy(calendar = code) } },
                        label = { Text(label) },
                    )
                }
            }
        }

        item { HorizontalDivider() }
        item { SectionTitle("گزارش رویدادها (Audit)") }
        if (ui.audit.isEmpty()) {
            item { Text("هنوز رویدادی ثبت نشده.", style = MaterialTheme.typography.bodyMedium) }
        }
        items(ui.audit, key = { it.id }) { entry ->
            Card {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text("${entry.toolName ?: entry.action} · ${entry.resultStatus}", fontWeight = FontWeight.Medium)
                    Text(
                        "ریسک: ${entry.riskLevel} · تأیید: ${entry.approval}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(entry.argsSummary, style = MaterialTheme.typography.labelSmall)
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = vm::save) { Text(if (ui.saved) "ذخیره شد ✓" else "ذخیره") }
                OutlinedButton(onClick = vm::testConnectionWithForm, enabled = !ui.testing) {
                    Text(if (ui.testing) "در حال تست…" else "تست اتصال")
                }
            }
        }
        ui.testMessage?.let { msg ->
            item {
                Text(
                    msg,
                    color = if (ui.testOk) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FlowChips(items: List<String>, selected: String, onSelect: (String) -> Unit) {
    androidx.compose.foundation.layout.FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        items.forEach { model ->
            FilterChip(selected = model == selected, onClick = { onSelect(model) }, label = { Text(model) })
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
}
