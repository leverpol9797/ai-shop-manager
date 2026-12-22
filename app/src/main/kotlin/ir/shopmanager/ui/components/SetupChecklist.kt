package ir.shopmanager.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import ir.shopmanager.feature.dashboard.SetupState

/**
 * One row of the setup checklist: a check icon when done, an empty circle while pending,
 * with a short Persian hint under the title.
 */
data class SetupItem(
    val title: String,
    val hint: String,
    val done: Boolean,
)

/** Builds the checklist rows from [setup]; order matches the guide: store, model, MCP, terminal. */
fun setupItems(setup: SetupState): List<SetupItem> = listOf(
    SetupItem(
        title = "اتصال فروشگاه ووکامرس",
        hint = "آدرس فروشگاه و کلیدهای Consumer Key/Secret را در تنظیمات وارد کن.",
        done = setup.storeConfigured,
    ),
    SetupItem(
        title = "سرویس مدل (کلید API)",
        hint = "کلید API سرویس مدل را ثبت کن تا دستیار بتواند پاسخ دهد.",
        done = setup.providerConfigured,
    ),
    SetupItem(
        title = "سرور MCP (اختیاری)",
        hint = "برای ابزارهای بیشتر، یک سرور MCP اضافه کن؛ بدون آن هم اپ کار می‌کند.",
        done = setup.mcpConfigured,
    ),
    SetupItem(
        title = "ابزار ترمینال (اختیاری)",
        hint = "اجرای دستورهای مجاز در فضای کاری خصوصی؛ هر اجرا تأیید می‌خواهد.",
        done = setup.terminalEnabled,
    ),
)

/**
 * Card shown on the dashboard while required setup is incomplete (store + model key).
 * The optional MCP/terminal rows stay visible with a pending circle, but do not keep
 * the card on screen once the required parts are done.
 *
 * It only reports state and asks the host to navigate to settings through
 * [onOpenSettings]; it never writes settings itself.
 */
@Composable
fun SetupChecklist(
    setup: SetupState,
    onOpenSettings: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    if (setup.requiredComplete) return
    val items = setupItems(setup)
    val doneCount = items.count { it.done }

    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("راه‌اندازی اولیه", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "چند قدم تا آماده‌شدن کامل اپ باقی مانده است.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    "$doneCount از ${items.size}",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                )
            }
            items.forEach { item -> SetupRow(item) }
            Button(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth()) {
                Text("رفتن به تنظیمات")
            }
        }
    }
}

@Composable
private fun SetupRow(item: SetupItem) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
        Icon(
            imageVector = if (item.done) Icons.Filled.CheckCircle else Icons.Outlined.Circle,
            contentDescription = if (item.done) "انجام شد" else "در انتظار",
            tint = if (item.done) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
        Column(Modifier.weight(1f).padding(start = 10.dp)) {
            Text(
                item.title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = if (item.done) FontWeight.Medium else FontWeight.Normal,
                color = if (item.done) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                item.hint,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
