package ir.shopmanager.feature.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.data.local.AgentSessionEntity
import kotlinx.datetime.toLocalDateTime

/** Longest input that still fits comfortably in the composer; the counter appears near it. */
const val COMPOSER_COUNTER_THRESHOLD = 2000
private const val COMPOSER_HARD_LIMIT = 8000

// ---------------------------------------------------------------------------------------------
// Transcript entries
// ---------------------------------------------------------------------------------------------

/** Renders one transcript entry. Tool calls become cards; everything else is a bubble. */
@Composable
fun ChatItemRow(item: ChatItem, onRetry: () -> Unit) {
    when (item) {
        is ChatItem.User -> MessageBubble(text = item.text, fromUser = true, copyable = true)
        is ChatItem.Assistant -> MessageBubble(text = item.text, fromUser = false, copyable = true)
        is ChatItem.ToolCall -> ToolCard(item)
        is ChatItem.Error -> ErrorRow(text = item.text, onRetry = onRetry)
        is ChatItem.Info -> Text(
            text = item.text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        )
    }
}

/** User/assistant bubble with a small copy action next to it. */
@Composable
fun MessageBubble(text: String, fromUser: Boolean, copyable: Boolean) {
    val context = LocalContext.current
    val alignment = if (fromUser) Alignment.End else Alignment.Start
    val bg = if (fromUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (fromUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Column(Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Card(colors = CardDefaults.cardColors(containerColor = bg), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    text = markdown(text, headingSize = MaterialTheme.typography.titleMedium.fontSize),
                    color = fg,
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        if (copyable) {
            TextButton(
                onClick = { copyToClipboard(context, if (fromUser) "پیام من" else "پیام دستیار", text) },
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
            ) {
                Icon(Icons.Filled.ContentCopy, contentDescription = null, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(4.dp))
                Text("کپی", style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Error bubble with «تلاش دوباره» to resend the last user message. */
@Composable
fun ErrorRow(text: String, onRetry: () -> Unit) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Warning,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onErrorContainer,
                )
                Spacer(Modifier.width(6.dp))
                Text("خطا", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onErrorContainer)
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = markdown(text, headingSize = MaterialTheme.typography.titleMedium.fontSize),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onRetry) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("تلاش دوباره")
                }
            }
        }
    }
}

/**
 * Live streaming bubble with a blinking cursor. Reasoning deltas arrive through the same
 * stream, so they are shown here in a muted style until the final assistant message lands.
 */
@Composable
fun StreamingBubble(text: String) {
    val transition = rememberInfiniteTransition(label = "cursor")
    val alpha by transition.animateFloat(
        initialValue = 1f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(tween(500), RepeatMode.Reverse),
        label = "cursorAlpha",
    )
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.Start) {
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
            shape = RoundedCornerShape(16.dp),
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    text = buildAnnotatedString {
                        append(markdown(text, headingSize = MaterialTheme.typography.titleMedium.fontSize))
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary.copy(alpha = alpha))) {
                            append(" ▌")
                        }
                    },
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Status row above the composer
// ---------------------------------------------------------------------------------------------

/**
 * Compact runtime summary above the composer: the model selector (active model),
 * the tool count and the connected MCP server count.
 */
@Composable
fun ChatStatusRow(
    toolCount: Int,
    mcpConnected: Int,
    modifier: Modifier = Modifier,
    modelSelector: @Composable () -> Unit,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusDot()
        modelSelector()
        StatusText("${toolCount.toPersianDigits()} ابزار")
        StatusText("${mcpConnected.toPersianDigits()} سرور MCP")
    }
}

@Composable
private fun StatusDot() {
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.primary) {
        Spacer(Modifier.size(6.dp))
    }
}

@Composable
private fun StatusText(text: String, maxLines: Int = 1, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = maxLines,
        modifier = modifier,
    )
}

// ---------------------------------------------------------------------------------------------
// Composer
// ---------------------------------------------------------------------------------------------

/**
 * Input row. While the agent runs the send action is replaced by a visible «توقف» button;
 * Enter (IME send) submits, and very long input shows a character counter.
 */
@Composable
fun ChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    running: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val tooLong = value.length > COMPOSER_HARD_LIMIT
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
        OutlinedTextField(
            value = value,
            onValueChange = { if (it.length <= COMPOSER_HARD_LIMIT) onValueChange(it) },
            modifier = Modifier.weight(1f),
            placeholder = { Text(if (running) "دستیار در حال اجراست…" else "پیامت را بنویس…") },
            maxLines = 5,
            enabled = !running,
            isError = tooLong,
            supportingText = if (value.length > COMPOSER_COUNTER_THRESHOLD) {
                { Text("${value.length.toPersianCount()} / ${COMPOSER_HARD_LIMIT.toPersianCount()}") }
            } else {
                null
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { if (!running && value.isNotBlank()) onSend() }),
        )
        Spacer(Modifier.width(8.dp))
        if (running) {
            Button(onClick = onStop) {
                Icon(Icons.Filled.Stop, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text("توقف")
            }
        } else {
            FilledTonalIconButton(onClick = onSend, enabled = value.isNotBlank()) {
                // The filled (non-mirrored) send icon keeps pointing the same way in forced RTL.
                Icon(Icons.Filled.Send, contentDescription = "ارسال")
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Session drawer
// ---------------------------------------------------------------------------------------------

/**
 * Past sessions with message count and relative time. Deletion asks for confirmation;
 * [pendingDelete] is the row the user tapped, cleared by «انصراف».
 */
@Composable
fun SessionDrawerDialog(
    sessions: List<SessionSummary>,
    onOpen: (AgentSessionEntity) -> Unit,
    onDelete: (AgentSessionEntity) -> Unit,
    onDismiss: () -> Unit,
) {
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("گفتگوها") },
        text = {
            if (sessions.isEmpty()) {
                Text("هنوز گفتگویی ذخیره نشده.")
            } else {
                LazyColumn(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    items(sessions, key = { it.session.id }) { row ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(
                                Modifier
                                    .weight(1f)
                                    .padding(vertical = 6.dp),
                            ) {
                                TextButton(onClick = { onOpen(row.session) }, contentPadding = androidx.compose.foundation.layout.PaddingValues(0.dp)) {
                                    Text(row.session.title, maxLines = 1, style = MaterialTheme.typography.labelLarge)
                                }
                                Text(
                                    listOfNotNull(
                                        row.messageCount?.let { "${it.toPersianCount()} پیام" },
                                        relativeTimeFa(row.session.updatedAt),
                                    ).joinToString(" · "),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(onClick = { pendingDelete = row.session.id }) {
                                Icon(Icons.Filled.Delete, contentDescription = "حذف")
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("بستن") } },
    )

    val toDelete = sessions.firstOrNull { it.session.id == pendingDelete }
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("حذف گفتگو") },
            text = { Text("«${toDelete.session.title}» و همه پیام‌هایش حذف می‌شود. این کار قابل بازگشت نیست.") },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    onDelete(toDelete.session)
                }) { Text("حذف کن") }
            },
            dismissButton = { TextButton(onClick = { pendingDelete = null }) { Text("انصراف") } },
        )
    }
}

// ---------------------------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------------------------

private fun copyToClipboard(context: Context, label: String, text: String) {
    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
}

/** «همین الان»، «۵ دقیقه پیش»، «۲ ساعت پیش»، «۳ روز پیش» or a short date for older entries. */
fun relativeTimeFa(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    val diff = (now - timestamp).coerceAtLeast(0)
    val minutes = diff / 60_000
    val hours = diff / 3_600_000
    val days = diff / 86_400_000
    return when {
        minutes < 1 -> "همین الان"
        minutes < 60 -> "${minutes.toInt().toPersianCount()} دقیقه پیش"
        hours < 24 -> "${hours.toInt().toPersianCount()} ساعت پیش"
        days < 30 -> "${days.toInt().toPersianCount()} روز پیش"
        else -> {
            val date = kotlinx.datetime.Instant.fromEpochMilliseconds(timestamp)
                .toLocalDateTime(kotlinx.datetime.TimeZone.currentSystemDefault()).date
            val jalali = ir.shopmanager.core.common.JalaliDate.fromGregorian(date.year, date.monthNumber, date.dayOfMonth)
            "${jalali.year.toPersianDigits()}/${jalali.month.toPersianDigits()}/${jalali.day.toPersianDigits()}"
        }
    }
}

/** Small, safe Markdown subset: ```code```, **bold**, `inline`, headings and bullets. No HTML. */
fun markdown(text: String, headingSize: androidx.compose.ui.unit.TextUnit): AnnotatedString = buildAnnotatedString {
    val lines = text.split('\n')
    var inCode = false
    lines.forEachIndexed { index, raw ->
        if (raw.trimStart().startsWith("```")) {
            inCode = !inCode
        } else if (inCode) {
            withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = Color(0x22000000))) {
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

private fun AnnotatedString.Builder.appendInline(text: String) {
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
