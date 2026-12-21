package ir.shopmanager.feature.chat

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.text.font.FontWeight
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
    val vm: ChatViewModel = viewModel(key = "chat-${settings.storeUrl}-${settings.providerModel}") {
        ChatViewModel(container, settings)
    }
    val ui by vm.ui.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    val listState = rememberLazyListState()

    LaunchedEffect(ui.lines.size, ui.streaming) {
        val total = ui.lines.size + if (ui.streaming.isNotEmpty()) 1 else 0
        if (total > 0) listState.animateScrollToItem(total - 1)
    }

    Column(Modifier.fillMaxSize().imePadding()) {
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
                            "سلام! می‌توانم محصول را جستجو کنم، موجودی SKU را بپرسم یا سفارش‌های اخیر را خلاصه کنم. تغییر موجودی فقط با تأیید تو انجام می‌شود.",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                itemsIndexed(ui.lines) { _, line -> Bubble(line.text, line.kind) }
                if (ui.streaming.isNotEmpty()) item { Bubble(ui.streaming, ChatLine.Kind.Assistant, streaming = true) }
            }
            Row(
                Modifier.fillMaxWidth().padding(12.dp),
                verticalAlignment = Alignment.Bottom,
            ) {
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
                    IconButton(
                        onClick = { vm.send(input); input = "" },
                        enabled = input.isNotBlank(),
                    ) { Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "ارسال") }
                }
            }
        }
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
                        TextButton(onClick = { vm.resolveApproval(ApprovalDecision.ApproveForSession) }) { Text("تأیید این ابزار در این جلسه") }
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
        Card(
            colors = CardDefaults.cardColors(containerColor = bg),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                if (kind == ChatLine.Kind.Tool) {
                    Text("ابزار", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                }
                Text(text + if (streaming) " ▌" else "", color = fg, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}
