package ir.shopmanager.agent.session

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.Role
import ir.shopmanager.agent.ToolCall
import ir.shopmanager.data.local.AgentDao
import ir.shopmanager.data.local.AgentMessageEntity
import ir.shopmanager.data.local.AgentSessionEntity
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
 */
class SessionStore(
    private val agentDao: AgentDao,
    private val json: Json = Json { ignoreUnknownKeys = true },
) {
    private val toolCallsSerializer = ListSerializer(ToolCallRecord.serializer())

    /**
     * Appends one message to the session history.
     *
     * Assistant messages keep their tool calls encoded in `toolCallsJson`; tool messages keep the
     * id of the call they answer in `toolCallId`.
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
            ),
        )
    }

    /**
     * Rebuilds the history in the shape the model needs: assistant messages carry their tool
     * calls again and tool messages carry their `toolCallId`.
     *
     * Rows that are not model context (the UI-only "error" rows written by the chat screen, or
     * unknown roles from older versions) are skipped instead of failing the whole resume.
     */
    suspend fun loadHistory(sessionId: String): List<ChatMessage> =
        agentDao.messages(sessionId).mapNotNull { it.toChatMessage() }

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
