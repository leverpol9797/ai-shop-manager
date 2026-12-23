package ir.shopmanager.feature.chat

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.ui.MessageState

@Composable
fun ChatScreen(container: AppContainer, settings: ShopSettings) {
    val appContext = LocalContext.current.applicationContext
    val vm: ChatViewModel = viewModel { ChatViewModel(container, appContext, settings) }
    // Settings may change while the chat stays in the back stack: refresh without recreating the VM.
    LaunchedEffect(settings) { vm.onSettingsChanged(settings) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val selectedModel by vm.selectedModel.collectAsStateWithLifecycle()
    val pendingAttachments by vm.pendingAttachments.collectAsStateWithLifecycle()
    // The model dropdown only offers the active profile's selected models; an empty selection
    // means "all models", so the full list is shown unchanged.
    val profiles by container.providerProfileRepository.profiles.collectAsStateWithLifecycle(emptyList())
    val activeProfileId = profiles.firstOrNull { it.isActive }?.id
    val selectedModels by (activeProfileId?.let { container.settingsRepository.selectedModels(it) }
        ?: flowOf(emptyList())).collectAsStateWithLifecycle(emptyList())
    val shownModels = if (selectedModels.isEmpty()) ui.availableModels else ui.availableModels.filter { it in selectedModels }
    // "عکس" opens the gallery/document provider filtered to images; "فایل" accepts any file.
    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) vm.addAttachment(uri)
    }
    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) vm.addAttachment(uri)
    }
    var input by rememberSaveable { mutableStateOf("") }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var modelMenuOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    // Auto-scroll only when the user is already near the bottom, so scrolling up is never fought.
    val nearBottom by remember(listState) {
        derivedStateOf {
            val info = listState.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull() ?: return@derivedStateOf true
            last.index >= info.totalItemsCount - 2
        }
    }
    // Only the conversation that owns the turn shows progress: a run elsewhere must not paint
    // a spinner into this transcript (it is indicated in the composer instead).
    val thinking = ui.running && ui.runningSessionTitle == null && ui.streaming.isEmpty()
    val totalItems = ui.items.size + (if (ui.streaming.isNotEmpty()) 1 else 0) + (if (thinking) 1 else 0)
    LaunchedEffect(totalItems, ui.streaming.length) {
        if (nearBottom && totalItems > 0) listState.scrollToItem(totalItems - 1)
    }

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        Column(Modifier.fillMaxSize().imePadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = { historyOpen = true }) { Icon(Icons.Filled.History, contentDescription = "تاریخچه") }
                IconButton(onClick = vm::newSession) { Icon(Icons.Filled.Add, contentDescription = "گفتگوی جدید") }
                Text(
                    "دستیار",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f),
                )
            }

            if (!settings.agentEnabled) {
                MessageState("دستیار غیرفعال است", "آن را از تنظیمات روشن کن. فروشگاه و استعلام موجودی مستقل از دستیار کار می‌کنند.")
            } else if (ui.notConfigured) {
                MessageState("کلید سرویس مدل ثبت نشده", "در تنظیمات، Base URL، نام مدل و کلید API را وارد کن.")
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (ui.items.isEmpty() && ui.streaming.isEmpty() && !ui.running) {
                        item {
                            Text(
                                "سلام! می‌توانم زمان را بگویم، محاسبه کنم، و بعد از اتصال فروشگاه محصول را جستجو یا موجودی SKU را استعلام کنم. تغییر موجودی فقط با تأیید تو انجام می‌شود.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    // A run of another conversation: compact indicator instead of its transcript.
                    if (ui.items.isEmpty() && ui.runningSessionTitle != null) {
                        item {
                            Text(
                                RunningTurnIndicator.transcriptChipFa(ui.runningSessionTitle).orEmpty(),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    itemsIndexed(ui.items) { _, item ->
                        // MessageBubble lives in ChatComponents; attachment previews are stacked
                        // right under the user bubble from here so this file stays the only owner.
                        Column {
                            ChatItemRow(item, onRetry = vm::retry)
                            if (item is ChatItem.User) {
                                AttachmentBubble(items = item.attachments, modifier = Modifier.padding(top = 4.dp))
                            }
                        }
                    }
                    if (thinking) {
                        item {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    "در حال پردازش…",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                    if (ui.streaming.isNotEmpty()) item { StreamingBubble(ui.streaming) }
                }

                ChatStatusRow(
                    toolCount = ui.activeToolCount,
                    mcpConnected = ui.mcpConnectedCount,
                    modifier = Modifier.padding(horizontal = 12.dp),
                    modelSelector = {
                        Box {
                            TextButton(onClick = { modelMenuOpen = true }, enabled = !ui.running) {
                                Text(selectedModel, maxLines = 1, style = MaterialTheme.typography.labelSmall)
                                Icon(
                                    if (modelMenuOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                                    contentDescription = "انتخاب مدل",
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                            DropdownMenu(expanded = modelMenuOpen, onDismissRequest = { modelMenuOpen = false }) {
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "منبع: ${ui.modelsHost ?: "نامشخص"}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    onClick = {},
                                    enabled = false,
                                )
                                DropdownMenuItem(
                                    text = { Text("به‌روزرسانی فهرست مدل‌ها") },
                                    onClick = { vm.fetchModels() },
                                    leadingIcon = { Icon(Icons.Filled.Refresh, contentDescription = null) },
                                )
                                if (shownModels.isEmpty()) {
                                    DropdownMenuItem(
                                        text = { Text(ui.modelsError ?: "در تنظیمات «دریافت مدل‌ها» را بزن", maxLines = 2) },
                                        onClick = { modelMenuOpen = false },
                                        enabled = false,
                                    )
                                }
                                shownModels.forEach { model ->
                                    DropdownMenuItem(
                                        text = { Text(model) },
                                        onClick = { vm.selectModel(model); modelMenuOpen = false },
                                        trailingIcon = if (model == selectedModel) {
                                            { Text("✓", color = MaterialTheme.colorScheme.primary) }
                                        } else null,
                                    )
                                }
                            }
                        }
                    },
                )
                AttachmentPickerBar(
                    onPickImage = { imagePicker.launch("image/*") },
                    onPickFile = { filePicker.launch(arrayOf("*/*")) },
                    enabled = !ui.running,
                )
                AttachmentChips(items = pendingAttachments, onRemove = vm::removeAttachment)
                ImageVisionHint(items = pendingAttachments)
                ChatComposer(
                    value = input,
                    onValueChange = { input = it },
                    running = ui.running,
                    onSend = { vm.send(input); input = "" },
                    onStop = vm::cancel,
                    runningInTitle = ui.runningSessionTitle,
                )
            }
        }
    }

    if (historyOpen) {
        // The drawer's «کپی گفتگو» copies what is on screen, including a partial streamed reply.
        val transcript = ui.items + if (ui.streaming.isNotBlank()) listOf(ChatItem.Assistant(ui.streaming)) else emptyList()
        SessionDrawerDialog(
            sessions = ui.sessions.map { ui.summaryOf(it) },
            activeSessionId = ui.sessionId,
            transcript = transcript,
            onOpen = { vm.openSession(it); historyOpen = false },
            onDelete = vm::deleteSession,
            onRename = vm::renameSession,
            onDismiss = { historyOpen = false },
        )
    }

    ui.pendingApproval?.let { approval ->
        AlertDialog(
            onDismissRequest = {},
            // The dialog belongs to the running turn, which may be a conversation the user
            // switched away from: its title says so instead of implying it is the visible one.
            title = {
                Text(
                    ui.runningSessionTitle?.let { "تأیید اجرای ابزار در «$it»" } ?: "تأیید اجرای ابزار",
                )
            },
            text = {
                Column {
                    Text("ابزار: ${approval.toolName}", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text("پارامترها: ${approval.argsSummary}", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(4.dp))
                    // The grant key is a full argument hash; showing it would not help the user.
                    Text(
                        "سطح ریسک: ${riskLabel(approval.risk)} • «تأیید در این جلسه» فقط برای پارامترهای یکسان (اثر انگشت یکسان درخواست) اعمال می‌شود، نه برای ابزار مشابه با پارامترهای دیگر.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            },
            confirmButton = {
                Button(onClick = { vm.resolveApproval(ApprovalDecision.ApproveOnce) }) { Text("تأیید یک‌بار") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { vm.cancelAllApprovals() }) { Text("لغو همه") }
                    TextButton(onClick = { vm.resolveApproval(ApprovalDecision.Deny) }) { Text("رد") }
                    if (approval.risk != RiskLevel.Critical) {
                        TextButton(onClick = { vm.resolveApproval(ApprovalDecision.ApproveForSession) }) { Text("تأیید در این جلسه") }
                    }
                }
            },
        )
    }
}

private fun riskLabel(risk: RiskLevel): String = when (risk) {
    RiskLevel.Low -> "پایین"
    RiskLevel.Medium -> "متوسط"
    RiskLevel.High -> "بالا"
    RiskLevel.Critical -> "بحرانی"
}
