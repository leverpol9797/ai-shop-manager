package ir.shopmanager.feature.chat

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.data.local.AgentSessionEntity
import kotlinx.datetime.Instant
import kotlinx.datetime.TimeZone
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

/**
 * User/assistant bubble. Long-pressing the bubble copies the raw text; the small «کپی» button
 * stays for discoverability (the user reported copy as missing).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageBubble(text: String, fromUser: Boolean, copyable: Boolean) {
    val clipboard = LocalClipboardManager.current
    var copied by rememberSaveable(text) { mutableStateOf(false) }
    val alignment = if (fromUser) Alignment.End else Alignment.Start
    val bg = if (fromUser) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface
    val fg = if (fromUser) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    val copy = {
        clipboard.setText(AnnotatedString(text))
        copied = true
    }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = alignment) {
        Card(
            colors = CardDefaults.cardColors(containerColor = bg),
            shape = RoundedCornerShape(16.dp),
            modifier = if (copyable) {
                Modifier.combinedClickable(onClick = {}, onLongClick = copy, onLongClickLabel = "کپی متن")
            } else {
                Modifier
            },
        ) {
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
                onClick = copy,
                contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 8.dp),
            ) {
                Icon(
                    if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                    contentDescription = null,
                    modifier = Modifier.size(14.dp),
                )
                Spacer(Modifier.width(4.dp))
                Text(if (copied) "کپی شد ✓" else "کپی", style = MaterialTheme.typography.labelSmall)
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
 *
 * [runningInTitle] names the conversation that owns a run started elsewhere: the composer of
 * every conversation stays locked (the runtime admits one turn at a time) but says why, so the
 * user does not think this conversation is the one working.
 */
@Composable
fun ChatComposer(
    value: String,
    onValueChange: (String) -> Unit,
    running: Boolean,
    onSend: () -> Unit,
    onStop: () -> Unit,
    modifier: Modifier = Modifier,
    runningInTitle: String? = null,
) {
    val tooLong = value.length > COMPOSER_HARD_LIMIT
    Row(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.Bottom) {
        OutlinedTextField(
            value = value,
            onValueChange = { if (it.length <= COMPOSER_HARD_LIMIT) onValueChange(it) },
            modifier = Modifier.weight(1f),
            placeholder = { Text(RunningTurnIndicator.composerPlaceholderFa(running, runningInTitle)) },
            maxLines = 5,
            enabled = !running,
            isError = tooLong,
            supportingText = when {
                RunningTurnIndicator.composerSupportFa(runningInTitle) != null -> {
                    { Text(RunningTurnIndicator.composerSupportFa(runningInTitle).orEmpty()) }
                }
                value.length > COMPOSER_COUNTER_THRESHOLD -> {
                    { Text("${value.length.toPersianCount()} / ${COMPOSER_HARD_LIMIT.toPersianCount()}") }
                }
                else -> null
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
 * Past sessions with title, message count and relative time; the active session is highlighted.
 * Tapping a row opens it, long-pressing it offers rename, and the delete icon asks for
 * confirmation first ([pendingDelete] is the row the user tapped, cleared by «انصراف»).
 * «کپی گفتگو» copies the visible transcript of the active session as plain text.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SessionDrawerDialog(
    sessions: List<SessionSummary>,
    activeSessionId: String,
    transcript: List<ChatItem>,
    onOpen: (AgentSessionEntity) -> Unit,
    onDelete: (AgentSessionEntity) -> Unit,
    onRename: (AgentSessionEntity, String) -> Unit,
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var pendingDelete by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingRename by rememberSaveable { mutableStateOf<String?>(null) }
    var copied by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("گفتگوها") },
        text = {
            Column {
                if (sessions.isEmpty()) {
                    Text("هنوز گفتگویی ندارید.")
                } else {
                    // Bounded height: the actions row below must stay reachable with many sessions.
                    LazyColumn(
                        modifier = Modifier.heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        items(sessions, key = { it.session.id }) { row ->
                            SessionRow(
                                row = row,
                                active = row.session.id == activeSessionId,
                                onOpen = { onOpen(row.session) },
                                onDelete = { pendingDelete = row.session.id },
                                onRename = { pendingRename = row.session.id },
                            )
                            HorizontalDivider()
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(
                        onClick = {
                            clipboard.setText(AnnotatedString(transcriptToText(transcript)))
                            copied = true
                        },
                        enabled = transcript.isNotEmpty(),
                    ) {
                        Icon(
                            if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(if (copied) "کپی شد ✓" else "کپی گفتگو")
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

    val toRename = sessions.firstOrNull { it.session.id == pendingRename }
    if (toRename != null) {
        var name by rememberSaveable(toRename.session.id) { mutableStateOf(toRename.session.title) }
        AlertDialog(
            onDismissRequest = { pendingRename = null },
            title = { Text("تغییر نام گفتگو") },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    label = { Text("نام") },
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingRename = null
                        onRename(toRename.session, name)
                    },
                    enabled = name.isNotBlank(),
                ) { Text("ذخیره") }
            },
            dismissButton = { TextButton(onClick = { pendingRename = null }) { Text("انصراف") } },
        )
    }
}

/** One session row: title (opens), relative time and count, active marker, rename/delete. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    row: SessionSummary,
    active: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) colors.primaryContainer else Color.Transparent)
            .combinedClickable(
                onClick = onOpen,
                onLongClick = onRename,
                onLongClickLabel = "تغییر نام",
            )
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                row.session.title,
                maxLines = 1,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (active) FontWeight.Bold else null,
                color = if (active) colors.onPrimaryContainer else colors.onSurface,
            )
            Text(
                listOfNotNull(
                    relativeTimeFa(row.session.updatedAt),
                    row.messageCount?.let { "${it.toPersianCount()} پیام" },
                ).joinToString(" · "),
                style = MaterialTheme.typography.labelSmall,
                color = if (active) colors.onPrimaryContainer else colors.onSurfaceVariant,
            )
        }
        if (active) {
            Text(
                "فعال",
                style = MaterialTheme.typography.labelSmall,
                color = colors.primary,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
        }
        IconButton(onClick = onRename) {
            Icon(Icons.Filled.Edit, contentDescription = "تغییر نام", modifier = Modifier.size(18.dp))
        }
        IconButton(onClick = onDelete) {
            Icon(Icons.Filled.Delete, contentDescription = "حذف", modifier = Modifier.size(18.dp))
        }
    }
}

// ---------------------------------------------------------------------------------------------
// Helpers
// ---------------------------------------------------------------------------------------------

/**
 * Plain-text transcript of the visible conversation for «کپی گفتگو».
 *
 * Only what the user can read in the chat is copied: user and assistant text, tool cards as
 * one summary line (never their raw arguments, which can carry secrets), errors and notices.
 * Attachments are reduced to a file-name line; empty entries are skipped.
 */
fun transcriptToText(items: List<ChatItem>): String = items.mapNotNull { item ->
    when (item) {
        is ChatItem.User -> {
            val files = item.attachments.map { "پیوست: ${it.fileName}" }
            (listOf("کاربر: ${item.text}") + files).joinToString("\n").takeIf { item.text.isNotBlank() || files.isNotEmpty() }
        }
        is ChatItem.Assistant -> "دستیار: ${item.text}".takeIf { item.text.isNotBlank() }
        is ChatItem.ToolCall -> "ابزار ${item.name}: " +
            when (item.status) {
                ToolStatus.Running -> "در حال اجرا"
                ToolStatus.Ok -> "موفق"
                ToolStatus.Error -> "خطا"
            }
        is ChatItem.Error -> "خطا: ${item.text}"
        is ChatItem.Info -> item.text.takeIf { it.isNotBlank() }
    }
}.joinToString("\n\n")

/**
 * «همین الان»، «۵ دقیقه پیش»، «۲ ساعت پیش»، «۳ روز پیش» or a short Jalali date for older entries.
 * [now] and [zone] are parameters so the formatting stays pure and unit-testable.
 */
fun relativeTimeFa(
    timestamp: Long,
    now: Long = System.currentTimeMillis(),
    zone: TimeZone = TimeZone.currentSystemDefault(),
): String {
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
            val date = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(zone).date
            val jalali = JalaliDate.fromGregorian(date.year, date.monthNumber, date.dayOfMonth)
            // No thousands separator inside a date: toPersianDigits() would render 1403 as «۱,۴۰۳».
            listOf(jalali.year, jalali.month, jalali.day).joinToString("/") { it.toPersianCount() }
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
