package ir.shopmanager.feature.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.ShoppingBag
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** How many result lines are visible before «نمایش بیشتر» takes over. */
private const val MAX_VISIBLE_LINES = 10

/**
 * One tool call as a structured card: icon + tool name + status chip in the header,
 * and an expandable monospace body with the arguments and the (possibly long) result.
 */
@Composable
fun ToolCard(call: ChatItem.ToolCall, modifier: Modifier = Modifier) {
    var expanded by rememberSaveable(call.name, call.status) { mutableStateOf(false) }
    var showFullResult by rememberSaveable(call.name, call.status) { mutableStateOf(false) }

    val chip = statusChip(call.status)
    val result = call.resultText?.trimEnd().orEmpty()
    val resultLines = if (result.isEmpty()) emptyList() else result.lines()
    val hiddenLines = (resultLines.size - MAX_VISIBLE_LINES).coerceAtLeast(0)
    val shownResult = if (showFullResult || hiddenLines == 0) result else {
        resultLines.take(MAX_VISIBLE_LINES).joinToString("\n")
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
    ) {
        Column {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = toolIcon(call.name),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = call.name,
                    style = MaterialTheme.typography.labelLarge,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                StatusChip(label = chip.label, color = chip.color, running = call.status == ToolStatus.Running)
                Icon(
                    imageVector = if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore,
                    contentDescription = if (expanded) "بستن جزئیات" else "نمایش جزئیات",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            AnimatedVisibility(visible = expanded) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) {
                    if (call.argsSummary.isNotBlank()) {
                        SectionLabel("پارامترها")
                        MonospaceBlock(call.argsSummary, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (call.status != ToolStatus.Running) {
                        HorizontalDivider(Modifier.padding(vertical = 6.dp))
                        SectionLabel("نتیجه")
                        if (result.isEmpty()) {
                            Text("بدون خروجی", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        } else {
                            MonospaceBlock(
                                shownResult,
                                color = if (call.status == ToolStatus.Error) MaterialTheme.colorScheme.error
                                else MaterialTheme.colorScheme.onSurface,
                            )
                            if (hiddenLines > 0) {
                                TextButton(onClick = { showFullResult = !showFullResult }) {
                                    Text(if (showFullResult) "نمایش کمتر" else "نمایش بیشتر (${hiddenLines.toPersianCount()} خط دیگر)")
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 2.dp),
    )
}

/** Result/args body: monospace, wraps long lines and keeps LTR code readable inside the RTL UI. */
@Composable
fun MonospaceBlock(text: String, color: Color, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = MaterialTheme.colorScheme.surface,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            fontFamily = FontFamily.Monospace,
            color = color,
            modifier = Modifier.padding(8.dp),
        )
    }
}

@Composable
private fun StatusChip(label: String, color: Color, running: Boolean) {
    Surface(shape = RoundedCornerShape(50), color = color.copy(alpha = 0.14f)) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            if (running) {
                CircularProgressIndicator(
                    modifier = Modifier.size(10.dp),
                    strokeWidth = 1.5.dp,
                    color = color,
                )
                Spacer(Modifier.width(4.dp))
            }
            Text(label, style = MaterialTheme.typography.labelSmall, color = color)
        }
    }
}

private data class Chip(val label: String, val color: Color)

@Composable
private fun statusChip(status: ToolStatus): Chip = when (status) {
    ToolStatus.Running -> Chip("در حال اجرا", MaterialTheme.colorScheme.primary)
    ToolStatus.Ok -> Chip("موفق", Color(0xFF1B5E20))
    ToolStatus.Error -> Chip("خطا", MaterialTheme.colorScheme.error)
}

/** Groups tools by prefix so the header icon hints at the tool's domain. */
private fun toolIcon(name: String): ImageVector = when (name.substringBefore('.')) {
    "products", "orders", "inventory", "invoices" -> Icons.Filled.ShoppingBag
    "shell", "bash", "workspace", "terminal" -> Icons.Filled.Terminal
    "mcp" -> Icons.Filled.Build
    else -> Icons.Filled.Build
}

/** Persian digits for small counts shown inside labels. */
internal fun Int.toPersianCount(): String = toString().map { c ->
    if (c in '0'..'9') '۰' + (c - '0') else c
}.joinToString("")
