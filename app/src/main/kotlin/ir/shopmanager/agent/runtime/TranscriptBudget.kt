package ir.shopmanager.agent.runtime

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.Role

/**
 * Character budget for the flattened transcript the KMP adapter re-sends when a runtime session
 * is created.
 *
 * [KmpAgentRuntime] seeds a brand-new runtime session with the earlier conversation as plain
 * text, because the pinned runtime has no public history-import API. Without a cap a long
 * conversation could exceed the provider window before the runtime's own compaction ever runs:
 * [ir.shopmanager.agent.loop.ContextBudget] is applied by [LocalHarnessRuntime] only. The runtime
 * keeps its own durable history, so trimming here only decides what the first turn of a new
 * session sees; it never deletes stored messages.
 *
 * The newest messages are kept (the newest one always, even over budget, so the trigger message
 * can never be lost), older ones are dropped from the oldest side, and a short Persian notice
 * marks the cut. Pure Kotlin, no Android types, so it is unit-testable on the JVM.
 */
object TranscriptBudget {

    /**
     * Default cap in characters, the same order of magnitude as
     * [ir.shopmanager.agent.loop.ContextBudget]. The app passes the configured
     * [ir.shopmanager.data.local.ShopSettings.transcriptMaxChars] to [trim] instead.
     */
    const val MAX_CHARS: Int = 60_000

    /** Persian marker put before the kept part when older messages were dropped. */
    const val TRIM_NOTICE_FA: String = "… بخش قدیمی‌تر گفتگو به دلیل طول کوتاه شد."

    private const val SEPARATOR = "\n\n"

    /**
     * One trimmed transcript.
     *
     * [text] is ready to send: the kept lines joined like the old unbudgeted transcript, with
     * [TRIM_NOTICE_FA] as the first line when something was dropped.
     */
    data class Result(
        val text: String,
        /** Messages removed from the oldest side. */
        val droppedCount: Int,
    ) {
        /** True when the budget cut the history and [text] carries the notice. */
        val trimmed: Boolean get() = droppedCount > 0
    }

    /**
     * Renders [messages] as a transcript that fits [maxChars].
     *
     * A short history is returned untouched (the exact text the adapter produced before the
     * budget existed). For a long one the newest messages are kept while they fit; the newest
     * message is kept even when it alone exceeds the budget, mirroring
     * [ir.shopmanager.agent.loop.ContextBudget], because the newest message is the trigger of
     * the turn and dropping it would lose the message the turn is about.
     */
    fun trim(messages: List<ChatMessage>, maxChars: Int = MAX_CHARS): Result {
        val lines = messages.map { it.asTranscriptLine() }
        if (lines.isEmpty()) return Result("", 0)
        val total = lines.sumOf { it.length } + SEPARATOR.length * (lines.size - 1)
        if (total <= maxChars) return Result(lines.joinToString(SEPARATOR), 0)

        // The notice is part of the sent text, so its length is reserved before keeping lines.
        val notice = TRIM_NOTICE_FA + SEPARATOR
        val budget = (maxChars - notice.length).coerceAtLeast(0)
        var kept = 0
        var size = 0
        for (index in lines.indices.reversed()) {
            val addition = lines[index].length + if (kept == 0) 0 else SEPARATOR.length
            if (kept > 0 && size + addition > budget) break
            kept++
            size += addition
        }
        return Result(notice + lines.takeLast(kept).joinToString(SEPARATOR), lines.size - kept)
    }
}

/** One history message as the plain transcript line the runtime receives as text. */
internal fun ChatMessage.asTranscriptLine(): String = when (role) {
    Role.User -> "user: $content${attachmentNote()}"
    Role.Assistant -> buildString {
        append("assistant: $content")
        if (toolCalls.isNotEmpty()) {
            append(toolCalls.joinToString(prefix = " ", separator = " ") { "[tool ${it.name} ${it.argumentsJson}]" })
        }
    }
    Role.Tool -> "tool result: $content"
    Role.System -> "system: $content"
}

/** Older attachments stay flattened: only their names are kept in the transcript. */
internal fun ChatMessage.attachmentNote(): String =
    if (attachments.isEmpty()) "" else attachments.joinToString(prefix = " [پیوست: ", postfix = "]", separator = "، ") { it.fileName.ifBlank { it.mimeType } }
