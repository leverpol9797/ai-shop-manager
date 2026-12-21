package ir.shopmanager.feature.mcp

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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.data.local.McpServerEntity
import ir.shopmanager.data.local.McpServerRepository
import ir.shopmanager.ui.MessageState

/**
 * MCP server management: add/edit/delete/enable, test the connection and list tools.
 * Secrets are only typed here and go to the Keystore; the list never shows them.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun McpServersScreen(container: AppContainer) {
    val vm: McpServersViewModel = viewModel { McpServersViewModel(container) }
    val ui by vm.ui.collectAsStateWithLifecycle()

    Scaffold(
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { vm.openDialog() },
                icon = { Icon(Icons.Filled.Add, contentDescription = null) },
                text = { Text("افزودن سرور") },
            )
        },
    ) { padding ->
        if (!ui.loaded) {
            MessageState(
                title = "در حال بارگذاری…",
                modifier = Modifier.padding(padding),
            )
        } else if (ui.servers.isEmpty()) {
            MessageState(
                title = "هنوز سرور MCP ثبت نشده",
                detail = "سرور MCP یک سرویس خارجی است که ابزارهایش (مثل جستجوی محصول یا ارسال پیام) به دستیار اضافه می‌شود؛ با دکمه «افزودن سرور» یکی اضافه کن.",
                modifier = Modifier.padding(padding),
            )
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(ui.servers, key = { it.id }) { server ->
                    McpServerCard(
                        server = server,
                        progress = ui.progress,
                        onToggle = { enabled -> vm.setEnabled(server, enabled) },
                        onEdit = { vm.openDialog(server) },
                        onDelete = { vm.confirmDelete(server) },
                        onTest = { vm.testConnection(server) },
                        onLoadTools = { vm.loadTools(server) },
                    )
                }
            }
        }
    }

    if (ui.dialogOpen) {
        McpServerDialog(
            server = ui.dialog,
            headerStored = ui.dialog?.let(vm::hasStoredHeader) ?: false,
            error = ui.addError,
            onDismiss = vm::closeDialog,
            onSave = vm::save,
        )
    }

    ui.deleteTarget?.let { target ->
        AlertDialog(
            onDismissRequest = vm::cancelDelete,
            title = { Text("حذف سرور") },
            text = {
                Text("سرور «${target.name}» و کلید هدر ذخیره‌شده‌اش حذف شود؟ این کار قابل بازگشت نیست.")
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
private fun McpServerCard(
    server: McpServerEntity,
    progress: McpProgress,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    onTest: () -> Unit,
    onLoadTools: () -> Unit,
) {
    val active = progress.serverId == server.id && progress.busy
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(server.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        McpServersViewModel.hostOf(server.url),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = server.enabled, onCheckedChange = onToggle)
            }
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    statusLabel(server.lastStatus),
                    style = MaterialTheme.typography.labelSmall,
                    color = when (server.lastStatus) {
                        McpServerRepository.STATUS_OK -> MaterialTheme.colorScheme.primary
                        McpServerRepository.STATUS_ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
                server.lastToolCount?.let { count ->
                    Text("$count ابزار", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                if (server.headerName != null) {
                    Text(
                        "هدر: ${server.headerName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = onTest, enabled = !progress.busy) { Text("تست اتصال") }
                OutlinedButton(onClick = onLoadTools, enabled = !progress.busy) { Text("دریافت ابزارها") }
                if (active) CircularProgressIndicator(Modifier.width(22.dp).height(22.dp), strokeWidth = 2.dp)
            }
            if (progress.serverId == server.id && progress.message != null) {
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
private fun McpServerDialog(
    server: McpServerEntity?,
    headerStored: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onSave: (name: String, url: String, headerName: String, headerValue: String?, clearHeader: Boolean) -> Unit,
) {
    val editing = server != null
    var name by rememberSaveable(server?.id) { mutableStateOf(server?.name.orEmpty()) }
    var url by rememberSaveable(server?.id) { mutableStateOf(server?.url.orEmpty()) }
    var headerName by rememberSaveable(server?.id) { mutableStateOf(server?.headerName.orEmpty()) }
    var headerValue by rememberSaveable(server?.id) { mutableStateOf("") }
    var clearHeader by rememberSaveable(server?.id) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (editing) "ویرایش سرور MCP" else "افزودن سرور MCP") },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("نام سرور") },
                    placeholder = { Text("مثلاً فروشگاه وردپرس") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("آدرس سرور (MCP endpoint)") },
                    placeholder = { Text("https://example.com/mcp") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = headerName,
                    onValueChange = { headerName = it },
                    label = { Text("نام هدر (اختیاری)") },
                    placeholder = { Text("Authorization") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = headerValue,
                    onValueChange = { headerValue = it; clearHeader = false },
                    label = { Text(if (editing && headerStored) "مقدار هدر (ذخیره شده است)" else "مقدار هدر") },
                    supportingText = {
                        Text("فقط در Keystore ذخیره می‌شود و در دیتابیس نمایش داده نمی‌شود.")
                    },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (editing && headerStored) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = clearHeader, onCheckedChange = { clearHeader = it })
                        Spacer(Modifier.width(8.dp))
                        Text("حذف هدر ذخیره‌شده", style = MaterialTheme.typography.labelSmall)
                    }
                }
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    onSave(name, url, headerName, headerValue.ifBlank { null }, clearHeader)
                },
            ) { Text("ذخیره") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("انصراف") }
        },
    )
}

private fun statusLabel(status: String?): String = when (status) {
    McpServerRepository.STATUS_OK -> "آخرین وضعیت: متصل"
    McpServerRepository.STATUS_ERROR -> "آخرین وضعیت: خطا"
    else -> "آخرین وضعیت: تست نشده"
}
