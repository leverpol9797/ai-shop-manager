package ir.shopmanager.agent.loop

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.Role

/** Result of one [ContextBudget.trim] pass. */
data class TrimResult(
    val messages: List<ChatMessage>,
    /** How many messages were removed from the history. */
    val droppedCount: Int,
    /**
     * Persian, user-visible info about the trim; null when nothing was dropped.
     * It is returned separately on purpose: the caller shows it in the UI instead of
     * injecting a synthetic message into the model history.
     */
    val notice: String?,
)

/**
 * Keeps the model history inside a character budget.
 *
 * Rules:
 * - the newest messages are always kept (at least [keepRecent] messages, budget permitting),
 * - an assistant message with tool calls is kept or dropped together with the tool
 *   results that follow it, so a tool-call chain is never split,
 * - tool messages without a matching assistant call are dropped,
 * - the system prompt is not part of the history (it is passed separately), so it is never touched.
 *
 * Size is estimated from message content plus tool-call names and arguments.
 *
 * [maxChars] defaults to the old constant; the app passes the user's configured limit from
 * [ir.shopmanager.data.local.ShopSettings.contextMaxChars].
 */
class ContextBudget(
    private val maxChars: Int = DEFAULT_MAX_CHARS,
    private val keepRecent: Int = 12,
) {
    fun trim(history: List<ChatMessage>): TrimResult {
        if (history.isEmpty()) return TrimResult(emptyList(), 0, null)
        if (history.sumOf(::estimateSize) <= maxChars) return TrimResult(history, 0, null)

        val groups = group(history)
        val protectedMessages = keepRecent.coerceIn(1, history.size)
        var start = groups.size
        var keptSize = 0
        var keptMessages = 0

        // Walk from the newest group to the oldest. The newest group and the protected
        // recent window are kept even if they alone exceed the budget; everything older
        // is kept only while it still fits.
        while (start > 0) {
            val group = groups[start - 1]
            val fits = keptSize + group.size <= maxChars
            val required = keptMessages < protectedMessages || start == groups.size
            if (!fits && !required) break
            start--
            keptSize += group.size
            keptMessages += group.messages.size
        }

        val kept = groups.drop(start).flatMap { it.messages }
        val cleaned = dropOrphanTools(kept)
        val dropped = history.size - cleaned.size
        val notice = if (dropped > 0) "$dropped پیام قدیمی حذف شد" else null
        return TrimResult(cleaned, dropped, notice)
    }

    private fun estimateSize(message: ChatMessage): Int {
        var size = message.content.length
        for (call in message.toolCalls) size += call.name.length + call.argumentsJson.length
        message.toolCallId?.let { size += it.length }
        return size
    }

    /** One assistant message plus every tool result that immediately follows it. */
    private class Group(val messages: List<ChatMessage>, val size: Int)

    private fun group(history: List<ChatMessage>): List<Group> {
        val groups = mutableListOf<Group>()
        var index = 0
        while (index < history.size) {
            val first = history[index]
            val messages = mutableListOf(first)
            var next = index + 1
            if (first.role == Role.Assistant && first.toolCalls.isNotEmpty()) {
                while (next < history.size && history[next].role == Role.Tool) {
                    messages += history[next]
                    next++
                }
            }
            groups += Group(messages, messages.sumOf(::estimateSize))
            index = next
        }
        return groups
    }

    /**
     * Removes tool messages that no longer have a preceding assistant tool call.
     * Tool responses are matched by id, or in order when the id is missing.
     */
    private fun dropOrphanTools(messages: List<ChatMessage>): List<ChatMessage> {
        val result = ArrayList<ChatMessage>(messages.size)
        val pending = ArrayDeque<String>()
        for (message in messages) {
            when (message.role) {
                Role.Assistant -> {
                    result += message
                    for (call in message.toolCalls) pending.addLast(call.id)
                }
                Role.Tool -> {
                    val id = message.toolCallId
                    val match = when {
                        id == null -> if (pending.isEmpty()) -1 else 0
                        pending.firstOrNull() == id -> 0
                        else -> pending.indexOf(id)
                    }
                    if (match >= 0) {
                        pending.removeAt(match)
                        result += message
                    }
                }
                else -> result += message
            }
        }
        return result
    }

    companion object {
        /** Default character budget, kept equal to [SystemLimits.CONTEXT_MAX_CHARS]'s default. */
        const val DEFAULT_MAX_CHARS = 60_000
    }
}
