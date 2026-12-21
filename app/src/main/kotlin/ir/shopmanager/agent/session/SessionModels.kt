package ir.shopmanager.agent.session

import kotlinx.serialization.Serializable

/**
 * One tool call requested by the assistant, kept exactly as the provider produced it.
 *
 * [argumentsJson] stays a raw string instead of a parsed object: this preserves malformed or
 * partially streamed arguments verbatim, which matters for replaying and auditing a session.
 */
@Serializable
data class ToolCallRecord(
    val id: String,
    val name: String,
    val argumentsJson: String,
)

/**
 * Persisted form of one chat message.
 *
 * Assistant messages may carry [toolCalls]; tool results carry the [toolCallId] of the call they
 * answer. Keeping both is what lets a conversation be resumed with full fidelity.
 */
data class StoredMessage(
    val id: Long = 0,
    val sessionId: String,
    val role: String,
    val content: String,
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val toolCallId: String? = null,
    val createdAt: Long,
)

/** Lightweight session header for session lists and history screens. */
data class StoredSession(
    val id: String,
    val title: String,
    val model: String,
    val createdAt: Long,
    val updatedAt: Long,
    val messageCount: Int,
)
