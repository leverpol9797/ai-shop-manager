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
 * [attachments] holds attachment metadata only; the bytes live in the attachment store.
 */
data class StoredMessage(
    val id: Long = 0,
    val sessionId: String,
    val role: String,
    val content: String,
    val toolCalls: List<ToolCallRecord> = emptyList(),
    val toolCallId: String? = null,
    val createdAt: Long,
    val attachments: List<StoredAttachment> = emptyList(),
)

/**
 * Metadata of one attachment of a stored message, as persisted in `AgentMessageEntity.attachmentsJson`.
 *
 * [id] is the sha-256 of the attachment bytes (first 32 hex chars), so identical files share an id.
 * [localPath] points at the stored file when the caller's path resolver knew the id, else it is empty.
 */
@Serializable
data class StoredAttachment(
    val id: String,
    val fileName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val localPath: String,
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
