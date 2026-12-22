package ir.shopmanager.feature.chat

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ir.shopmanager.AppContainer
import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.ui.MessageState

@Composable
fun ChatScreen(container: AppContainer, settings: ShopSettings) {
    val appContext = androidx.compose.ui.platform.LocalContext.current.applicationContext
    val vm: ChatViewModel = viewModel { ChatViewModel(container, appContext, settings) }
    // Settings may change while the chat stays in the back stack: refresh without recreating the VM.
    androidx.compose.runtime.LaunchedEffect(settings) { vm.onSettingsChanged(settings) }
    val ui by vm.ui.collectAsStateWithLifecycle()
    val selectedModel by vm.selectedModel.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var historyOpen by rememberSaveable { mutableStateOf(false) }
    var modelMenuOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()

    LaunchedEffect(ui.lines.size, ui.streaming) {
        val total = ui.lines.size + if (ui.streaming.isNotEmpty()) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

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
                if (ui.lines.isEmpty() && ui.streaming.isEmpty()) {
                    item {
                        Text(
                            "سلام! می‌توانم زمان را بگویم، محاسبه کنم، و بعد از اتصال فروشگاه محصول را جستجو یا موجودی SKU را استعلام کنم. تغییر موجودی فقط با تأیید تو انجام می‌شود.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                itemsIndexed(ui.lines) { _, line -> Bubble(line.text, line.kind) }
                if (ui.streaming.isNotEmpty()) item { Bubble(ui.streaming, ChatLine.Kind.Assistant, streaming = true) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("پیامت را بنویس…") },
                    maxLines = 4,
                )
                Spacer(Modifier.width(8.dp))
                if (ui.running) {
                    IconButton(onClick = vm::cancel) { Icon(Icons.Filled.Stop, contentDescription = "توقف") }
                } else {
                    IconButton(onClick = { vm.send(input); input = "" }, enabled = input.isNotBlank()) {
                        Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "ارسال")
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    TextButton(onClick = { modelMenuOpen = true }, enabled = !ui.running) {
                        Text(selectedModel, maxLines = 1)
                        Icon(
                            if (modelMenuOpen) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                            contentDescription = "انتخاب مدل",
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
                        if (ui.availableModels.isEmpty()) {
                            DropdownMenuItem(
                                text = { Text(ui.modelsError ?: "در تنظیمات «دریافت مدل‌ها» را بزن", maxLines = 2) },
                                onClick = { modelMenuOpen = false },
                                enabled = false,
                            )
                        }
                        ui.availableModels.forEach { model ->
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
                Text(
                    if (ui.modelsError != null && ui.availableModels.isEmpty()) "فهرست مدل‌ها در دسترس نیست"
                    else "${ui.availableModels.size} مدل · ${ui.activeToolCount} ابزار",
                    // host shown in the dropdown header, see below
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }

    if (historyOpen) {
        AlertDialog(
            onDismissRequest = { historyOpen = false },
            title = { Text("گفتگوها") },
            text = {
                if (ui.sessions.isEmpty()) {
                    Text("هنوز گفتگویی ذخیره نشده.")
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        itemsIndexed(ui.sessions) { _, s ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TextButton(
                                    onClick = { vm.openSession(s); historyOpen = false },
                                    modifier = Modifier.weight(1f),
                                ) { Text(s.title, maxLines = 1) }
                                IconButton(onClick = { vm.deleteSession(s) }) {
                                    Icon(Icons.Filled.Delete, contentDescription = "حذف")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { historyOpen = false }) { Text("بستن") } },
        )
    }

    ui.pendingApproval?.let { approval ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text("تأیید اجرای ابزار") },
            text = {
                Column {
                    Text("ابزار: ${approval.toolName}", fontWeight = FontWeight.Bold)
                    Text("سطح ریسک: ${riskLabel(approval.risk)}")
                    Spacer(Modifier.height(8.dp))
                    Text("پارامترها: ${approval.argsSummary}", style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = {
                Button(onClick = { vm.resolveApproval(ApprovalDecision.ApproveOnce) }) { Text("تأیید یک‌بار") }
            },
            dismissButton = {
                Row {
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

@Composable
private fun Bubble(text: String, kind: ChatLine.Kind, streaming: Boolean = false) {
    val alignment = if (kind == ChatLine.Kind.User) Alignment.End else Alignment.Start
    val bg = when (kind) {
        ChatLine.Kind.User -> MaterialTheme.colorScheme.primary
        ChatLine.Kind.Tool -> MaterialTheme.colorScheme.surfaceVariant
        ChatLine.Kind.Error -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.surface
    }
    val fg = when (kind) {
        ChatLine.Kind.User -> MaterialTheme.colorScheme.onPrimary
        else -> MaterialTheme.colorScheme.onSurface
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Card(colors = CardDefaults.cardColors(containerColor = bg), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(12.dp)) {
                if (kind == ChatLine.Kind.Tool) {
                    Text("ابزار", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                Text(
                    text = markdown(text, headingSize = MaterialTheme.typography.titleMedium.fontSize).let {
                        if (streaming) AnnotatedString(it.text + " ▌") else it
                    },
                    color = fg,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

/** Small, safe Markdown subset: ```code```, **bold**, `inline`, headings and bullets. No HTML. */
private fun markdown(text: String, headingSize: androidx.compose.ui.unit.TextUnit): AnnotatedString = buildAnnotatedString {
    val lines = text.split('\n')
    var inCode = false
    lines.forEachIndexed { index, raw ->
        if (raw.trimStart().startsWith("```")) {
            inCode = !inCode
        } else if (inCode) {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = androidx.compose.ui.graphics.Color(0x22000000))) {
                append(raw)
            }
        } else {
            var line = raw
            val heading = line.startsWith("#")
            line = line.trimStart('#').trim()
            val bullet = line.startsWith("- ") || line.startsWith("* ")
            if (bullet) line = "• " + line.drop(2)
            if (heading) withStyle(SpanStyle(fontWeight = FontWeight.Bold, fontSize = headingSize)) { appendInline(line) }
            else appendInline(line)
        }
        if (index != lines.lastIndex) append('\n')
    }
}

private fun androidx.compose.ui.text.AnnotatedString.Builder.appendInline(text: String) {
    var i = 0
    while (i < text.length) {
        when {
            text.startsWith("**", i) -> {
                val end = text.indexOf("**", i + 2)
                if (end < 0) { append(text.substring(i)); return }
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(text.substring(i + 2, end)) }
                i = end + 2
            }
            text[i] == '`' -> {
                val end = text.indexOf('`', i + 1)
                if (end < 0) { append(text.substring(i)); return }
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace)) { append(text.substring(i + 1, end)) }
                i = end + 1
            }
            else -> { append(text[i]); i++ }
        }
    }
}
