package ir.shopmanager.agent.session

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.MessageAttachment
import ir.shopmanager.agent.Role
import ir.shopmanager.agent.ToolCall
import ir.shopmanager.data.local.AgentDao
import ir.shopmanager.data.local.AgentMessageEntity
import ir.shopmanager.data.local.AgentSessionEntity
import java.security.MessageDigest
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

/**
 * Durable session history for the agent harness.
 *
 * Every message is stored as-is, including assistant tool calls and the tool results that answer
 * them, so a conversation can be resumed after the app is closed without losing context. The Room
 * tables are the single source of truth; this class only maps between the wire-level
 * [ChatMessage] model and [AgentMessageEntity] rows.
 *
 * Messages are appended with auto-generated ids and read back ordered by id, which keeps the
 * assistant tool-call message ahead of its tool results.
 *
 * Attachments are persisted as metadata only (see [StoredAttachment]): the bytes stay in the
 * attachment store on disk, and [attachmentPath] maps an attachment id to its file path so the
 * stored metadata can carry a usable [StoredAttachment.localPath].
 */
class SessionStore(
    private val agentDao: AgentDao,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val attachmentPath: (String) -> String? = { null },
) {
    private val toolCallsSerializer = ListSerializer(ToolCallRecord.serializer())
    private val attachmentsSerializer = ListSerializer(StoredAttachment.serializer())

    /**
     * Appends one message to the session history.
     *
     * Assistant messages keep their tool calls encoded in `toolCallsJson`; tool messages keep the
     * id of the call they answer in `toolCallId`; attachment metadata is encoded in
     * `attachmentsJson` (bytes are never written to Room).
     */
    suspend fun saveMessage(sessionId: String, message: ChatMessage) {
        agentDao.insertMessage(
            AgentMessageEntity(
                sessionId = sessionId,
                role = message.role.storageRole(),
                content = message.content,
                toolCallsJson = encodeToolCalls(message.toolCalls),
                toolCallId = message.toolCallId,
                createdAt = System.currentTimeMillis(),
                attachmentsJson = encodeAttachments(message.attachments),
            ),
        )
    }

    /**
     * Rebuilds the history in the shape the model needs: assistant messages carry their tool
     * calls again and tool messages carry their `toolCallId`.
     *
     * Rows that are not model context (the UI-only "error" rows written by the chat screen, or
     * unknown roles from older versions) are skipped instead of failing the whole resume.
     *
     * Attachments are deliberately not rehydrated here: [ChatMessage.attachments] is always empty
     * on reload, because resending old file bytes would blow the context budget and the provider
     * request size. Use [loadStoredAttachments] to show chips for attachments of old messages.
     */
    suspend fun loadHistory(sessionId: String): List<ChatMessage> =
        agentDao.messages(sessionId).mapNotNull { it.toChatMessage() }

    /**
     * Attachment metadata of every stored message of [sessionId], keyed by message row id, so the
     * chat screen can show attachment chips when an old session is reopened. Rows without
     * attachments are omitted; corrupt JSON degrades to an empty list.
     */
    suspend fun loadStoredAttachments(sessionId: String): Map<Long, List<StoredAttachment>> {
        val map = LinkedHashMap<Long, List<StoredAttachment>>()
        for (row in agentDao.messages(sessionId)) {
            val attachments = decodeAttachments(row.attachmentsJson)
            if (attachments.isNotEmpty()) map[row.id] = attachments
        }
        return map
    }

    /**
     * Creates or updates the session header.
     *
     * [model] is accepted so callers can report the model active for the session. The current
     * [AgentSessionEntity] schema has no model column, so it is not persisted yet; keeping it in
     * the signature avoids a breaking change once the column is added.
     */
    suspend fun touchSession(sessionId: String, title: String, model: String) {
        val existing = agentDao.sessions().first().firstOrNull { it.id == sessionId }
        val now = System.currentTimeMillis()
        agentDao.upsertSession(
            AgentSessionEntity(
                id = sessionId,
                title = title.ifBlank { existing?.title ?: sessionId },
                createdAt = existing?.createdAt ?: now,
                updatedAt = now,
            ),
        )
    }

    /**
     * Renames a stored session, keeping its activity timestamp.
     *
     * Unlike [touchSession] this must not bump `updatedAt`: the drawer is ordered by activity,
     * and a rename is not activity. A blank title, an unknown session or an unchanged title is
     * a no-op.
     */
    suspend fun renameSession(sessionId: String, title: String) {
        val trimmed = title.trim()
        if (trimmed.isEmpty()) return
        val existing = agentDao.sessions().first().firstOrNull { it.id == sessionId } ?: return
        if (trimmed == existing.title) return
        agentDao.upsertSession(existing.copy(title = trimmed))
    }

    /** Deletes the messages first, then the header, so a crash cannot leave orphaned rows behind. */
    suspend fun deleteSession(sessionId: String) {
        agentDao.deleteMessages(sessionId)
        agentDao.deleteSession(sessionId)
    }

    /** Session headers, newest activity first (ordering comes from the DAO query). */
    fun sessions(): Flow<List<AgentSessionEntity>> = agentDao.sessions()

    /**
     * Keeps only the newest [keepLast] messages to bound the context sent to the model.
     *
     * [AgentDao] has no per-row delete, so the kept window is re-inserted after clearing the
     * session. Ids change, but their relative order is preserved. Do not run this concurrently
     * with writes to the same session.
     */
    suspend fun trim(sessionId: String, keepLast: Int = 200) {
        require(keepLast >= 0) { "keepLast must be >= 0" }
        val all = agentDao.messages(sessionId)
        if (all.size <= keepLast) return
        val kept = all.takeLast(keepLast)
        agentDao.deleteMessages(sessionId)
        kept.forEach { message -> agentDao.insertMessage(message.copy(id = 0)) }
    }

    private fun encodeToolCalls(calls: List<ToolCall>): String? {
        if (calls.isEmpty()) return null
        val records = calls.map { ToolCallRecord(it.id, it.name, it.argumentsJson) }
        return json.encodeToString(toolCallsSerializer, records)
    }

    private fun decodeToolCalls(raw: String?): List<ToolCall> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(toolCallsSerializer, raw)
                .map { ToolCall(it.id, it.name, it.argumentsJson) }
        }.getOrDefault(emptyList())
    }

    /**
     * Converts the in-memory attachments to their stored metadata.
     *
     * [MessageAttachment] carries bytes only, so the id is the sha-256 of those bytes (first 32
     * hex chars) and [attachmentPath] supplies the on-disk path when it knows the id.
     */
    private fun encodeAttachments(attachments: List<MessageAttachment>): String? {
        if (attachments.isEmpty()) return null
        val records = attachments.map { attachment ->
            val id = sha256Hex(attachment.bytes).take(32)
            StoredAttachment(
                id = id,
                fileName = attachment.fileName,
                mimeType = attachment.mimeType,
                sizeBytes = attachment.bytes.size.toLong(),
                localPath = attachmentPath(id).orEmpty(),
            )
        }
        return json.encodeToString(attachmentsSerializer, records)
    }

    private fun decodeAttachments(raw: String?): List<StoredAttachment> {
        if (raw.isNullOrBlank()) return emptyList()
        return runCatching {
            json.decodeFromString(attachmentsSerializer, raw)
        }.getOrDefault(emptyList())
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }

    private fun AgentMessageEntity.toChatMessage(): ChatMessage? = when (role) {
        ROLE_USER -> ChatMessage(Role.User, content)
        ROLE_ASSISTANT -> ChatMessage(
            role = Role.Assistant,
            content = content,
            toolCalls = decodeToolCalls(toolCallsJson),
        )
        ROLE_TOOL -> ChatMessage(Role.Tool, content, toolCallId = toolCallId)
        ROLE_SYSTEM -> ChatMessage(Role.System, content)
        // "error" rows and unknown roles are UI feedback, not model context.
        else -> null
    }

    private fun Role.storageRole(): String = when (this) {
        Role.User -> ROLE_USER
        Role.Assistant -> ROLE_ASSISTANT
        Role.Tool -> ROLE_TOOL
        // The system prompt is rebuilt on every turn, but persisting it keeps the mapping lossless.
        Role.System -> ROLE_SYSTEM
    }

    private companion object {
        const val ROLE_USER = "user"
        const val ROLE_ASSISTANT = "assistant"
        const val ROLE_TOOL = "tool"
        const val ROLE_SYSTEM = "system"
    }
}
