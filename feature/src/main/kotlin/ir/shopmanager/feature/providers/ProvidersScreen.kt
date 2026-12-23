package ir.shopmanager.feature.providers

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.data.local.ProviderProfileEntity
import ir.shopmanager.data.local.ProviderProfileRepository
import ir.shopmanager.ui.MessageState

/**
 * Provider profile management: saved endpoints/models with one active profile,
 * add/edit/delete/activate and a model-list test per profile.
 * Keys are only typed here and go to the Keystore; the list never shows them in full.
 */
@Composable
fun ProvidersScreen(container: AppContainer) {
    // The screen is Persian-only: force RTL like the chat and settings screens.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        ProvidersContent(container)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProvidersContent(container: AppContainer) {
    val vm: ProvidersViewModel = viewModel { ProvidersViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { vm.openDialog() },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("افزودن پروفایل") },
            )
        },
    ) { padding ->
        if (!ui.loaded) {
            MessageState(
                title = "در حال بارگذاری…",
                modifier = Modifier.padding(padding),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxWidth().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    RelayCard(
                        relayUrl = ui.relayUrl,
                        draft = ui.relayDraft,
                        message = ui.relayMessage,
                        onDraftChange = vm::updateRelayDraft,
                        onSave = vm::saveRelay,
                    )
                }
                ui.message?.let { message ->
                    item {
                        Text(
                            message,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                }
                if (ui.profiles.isEmpty()) {
                    item {
                        MessageState(
                            title = "هنوز پروفایلی ثبت نشده",
                            detail = "یک پروفایل، آدرس سرویس مدل (Base URL) و نام مدل را نگه می‌دارد؛ کلید API در Keystore ذخیره می‌شود. با دکمه «افزودن پروفایل» شروع کن.",
                            modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                        )
                    }
                }
                items(ui.profiles, key = { it.id }) { profile ->
                    ProviderCard(
                        profile = profile,
                        progress = ui.progress,
                        hasKey = vm.hasStoredKey(profile),
                        onActivate = { vm.activate(profile) },
                        onEdit = { vm.openDialog(profile) },
                        onDelete = { vm.confirmDelete(profile) },
                        onTest = { vm.test(profile) },
                    )
                }
            }
        }
    }

    if (ui.dialogOpen) {
        ProviderDialog(
            profile = ui.dialog,
            keyStored = ui.dialog?.let(vm::hasStoredKey) ?: false,
            error = ui.dialogError,
            keys = ui.dialogKeys,
            keyInputOpen = ui.dialogKeyInputOpen,
            keyBusy = ui.dialogKeyBusy,
            keyMessage = ui.dialogKeyMessage,
            keyError = ui.dialogKeyError,
            models = ui.models,
            modelsLoading = ui.modelsLoading,
            modelsError = ui.modelsError,
            modelsMessage = ui.modelsMessage,
            modelPickerOpen = ui.modelPickerOpen,
            modelQuery = ui.modelQuery,
            modelSelection = ui.modelSelection,
            modelDraft = ui.modelDraft,
            onDismiss = vm::closeDialog,
            onSave = vm::save,
            onOpenKeyInput = vm::openKeyInput,
            onCloseKeyInput = vm::closeKeyInput,
            onAddKey = vm::addKey,
            onRemoveKey = vm::removeKey,
            onFetchModels = { baseUrl, typedKey -> vm.fetchModels(baseUrl, typedKey) },
            onOpenModelPicker = vm::openModelPicker,
            onDismissModelPicker = vm::closeModelPicker,
            onModelQueryChange = vm::updateModelQuery,
            onModelChecked = vm::setModelChecked,
            onSelectAllModels = vm::selectAllModels,
            onClearModels = vm::clearModels,
            onSaveModels = vm::saveModelSelection,
            relayEnabled = ui.dialogRelayEnabled,
            relayAvailable = ui.relayUrl.isNotBlank(),
            onRelayEnabledChange = vm::setDialogRelayEnabled,
        )
    }

    ui.deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = vm::cancelDelete,
            title = { Text("حذف پروفایل") },
            text = {
                Text("پروفایل «${target.name}» و کلید API ذخیره‌شده‌اش حذف شود؟ این کار قابل بازگشت نیست.")
            },
            confirmButton = {
                TextButton(onClick = { vm.delete(target) }) { Text("حذف", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = {
                TextButton(onClick = vm::cancelDelete) { Text("انصراف") }
            },
        )
    }
}

@Composable
private fun ProviderCard(
    profile: ProviderProfileEntity,
    progress: ProviderProgress,
    hasKey: Boolean,
    onActivate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
) {
    val testing = progress.profileId == profile.id && progress.busy
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(profile.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        ProvidersViewModel.hostOf(profile.baseUrl),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (profile.isActive) {
                    AssistChip(onClick = {}, label = { Text("فعال") })
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "مدل: ${profile.model}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    statusLabel(profile.lastStatus),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (profile.lastStatus) {
                        ProviderProfileRepository.STATUS_OK -> MaterialTheme.colorScheme.primary
                        ProviderProfileRepository.STATUS_ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                if (!hasKey) {
                    Text(
                        "بدون کلید",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onActivate, enabled = !profile.isActive) {
                    Text(if (profile.isActive) "فعال است" else "فعال‌سازی")
                }
                OutlinedButton(onClick = onTest, enabled = !testing) { Text("تست") }
                if (testing) CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
            }
            if (progress.profileId == profile.id && progress.message != null) {
                Text(
                    progress.message,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (progress.ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                IconButton(onClick = onEdit) { Icon(Icons.Filled.Edit, contentDescription = "ویرایش") }
                IconButton(onClick = onDelete) {
                    Icon(Icons.Filled.Delete, contentDescription = "حذف", tint = MaterialTheme.colorScheme.error)
                }
            }
        }
    }
}

@Composable
private fun ProviderDialog(
    profile: ProviderProfileEntity?,
    keyStored: Boolean,
    error: String?,
    keys: List<MaskedKey>,
    keyInputOpen: Boolean,
    keyBusy: Boolean,
    keyMessage: String?,
    keyError: Boolean,
    models: List<String>,
    modelsLoading: Boolean,
    modelsError: String?,
    modelsMessage: String?,
    modelPickerOpen: Boolean,
    modelQuery: String,
    modelSelection: Set<String>,
    modelDraft: Set<String>,
    onDismiss: () -> Unit,
    onSave: (name: String, baseUrl: String, model: String, apiKey: String) -> Unit,
    onOpenKeyInput: () -> Unit,
    onCloseKeyInput: () -> Unit,
    onAddKey: (String) -> Unit,
    onRemoveKey: (Int) -> Unit,
    onFetchModels: (baseUrl: String, typedKey: String) -> Unit,
    onOpenModelPicker: () -> Unit,
    onDismissModelPicker: () -> Unit,
    onModelQueryChange: (String) -> Unit,
    onModelChecked: (String, Boolean) -> Unit,
    onSelectAllModels: () -> Unit,
    onClearModels: () -> Unit,
    onSaveModels: () -> Unit,
    relayEnabled: Boolean,
    relayAvailable: Boolean,
    onRelayEnabledChange: (Boolean) -> Unit,
) {
    val editing = profile != null
    var name by rememberSaveable(profile?.id) { mutableStateOf(profile?.name.orEmpty()) }
    var baseUrl by rememberSaveable(profile?.id) { mutableStateOf(profile?.baseUrl.orEmpty()) }
    var model by rememberSaveable(profile?.id) { mutableStateOf(profile?.model.orEmpty()) }
    var apiKey by rememberSaveable(profile?.id) { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing) "ویرایش پروفایل" else "افزودن پروفایل") },
        text = {
            Column(
                Modifier
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("نام پروفایل") },
                    placeholder = { Text("مثلاً OpenAI اصلی") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("آدرس سرویس (Base URL)") },
                    placeholder = { Text("https://api.openai.com/v1") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("نام مدل") },
                    placeholder = { Text("gpt-4o-mini") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text(if (editing && keyStored) "کلید API (ذخیره شده است)" else "کلید API") },
                    supportingText = { Text("فقط در Keystore ذخیره می‌شود و در دیتابیس نمایش داده نمی‌شود.") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                // Per profile, not global: this profile can use the relay while another does not.
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Switch(
                        checked = relayEnabled && relayAvailable,
                        onCheckedChange = onRelayEnabledChange,
                        enabled = relayAvailable,
                    )
                    Text("استفاده از رله برای این پروفایل", style = MaterialTheme.typography.bodyMedium)
                }
                if (!relayAvailable) {
                    Text(
                        "برای فعال کردن، اول آدرس رله را در بالای همین صفحه ذخیره کن.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                ProviderKeysSection(
                    keys = keys,
                    inputOpen = keyInputOpen,
                    busy = keyBusy,
                    message = keyMessage,
                    isError = keyError,
                    onOpenInput = onOpenKeyInput,
                    onCloseInput = onCloseKeyInput,
                    onAddKey = onAddKey,
                    onRemoveKey = onRemoveKey,
                )
                Spacer(Modifier.height(12.dp))
                HorizontalDivider()
                Spacer(Modifier.height(8.dp))
                ProviderModelPicker(
                    models = models,
                    loading = modelsLoading,
                    error = modelsError,
                    message = modelsMessage,
                    pickerOpen = modelPickerOpen,
                    query = modelQuery,
                    selection = modelSelection,
                    draft = modelDraft,
                    hasSavedProfile = (profile?.id ?: 0) > 0,
                    onFetch = { onFetchModels(baseUrl, apiKey) },
                    onOpenPicker = onOpenModelPicker,
                    onDismissPicker = onDismissModelPicker,
                    onQueryChange = onModelQueryChange,
                    onCheckedChange = onModelChecked,
                    onSelectAll = onSelectAllModels,
                    onClearAll = onClearModels,
                    onSave = onSaveModels,
                )
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(name, baseUrl, model, apiKey) }) { Text("ذخیره") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("انصراف") }
        },
    )
}

private fun statusLabel(status: String?): String = when (status) {
    ProviderProfileRepository.STATUS_OK -> "آخرین وضعیت: متصل"
    ProviderProfileRepository.STATUS_ERROR -> "آخرین وضعیت: خطا"
    else -> "آخرین وضعیت: تست نشده"
}
