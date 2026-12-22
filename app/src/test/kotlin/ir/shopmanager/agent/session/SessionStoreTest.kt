package ir.shopmanager.agent.session

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.Role
import ir.shopmanager.agent.ToolCall
import ir.shopmanager.data.local.AgentDao
import ir.shopmanager.data.local.AgentMessageEntity
import ir.shopmanager.data.local.AgentSessionEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionStoreTest {

    /** In-memory stand-in for the Room DAO: auto-increment ids, insertion order, id-ordered reads. */
    private class FakeAgentDao : AgentDao {
        val sessionRows = mutableListOf<AgentSessionEntity>()
        val messageRows = mutableListOf<AgentMessageEntity>()
        private var nextId = 1L

        override suspend fun upsertSession(session: AgentSessionEntity) {
            sessionRows.removeAll { it.id == session.id }
            sessionRows += session
        }

        override fun sessions(): Flow<List<AgentSessionEntity>> =
            flowOf(sessionRows.sortedByDescending { it.updatedAt })

        override suspend fun deleteSession(id: String) {
            sessionRows.removeAll { it.id == id }
        }

        override suspend fun deleteMessages(id: String) {
            messageRows.removeAll { it.sessionId == id }
        }

        override suspend fun insertMessage(message: AgentMessageEntity): Long {
            val id = nextId++
            messageRows += message.copy(id = id)
            return id
        }

        override suspend fun messages(sessionId: String): List<AgentMessageEntity> =
            messageRows.filter { it.sessionId == sessionId }.sortedBy { it.id }
    }

    private val sessionId = "s-test"

    private fun store(dao: FakeAgentDao) = SessionStore(dao)

    private val history = listOf(
        ChatMessage(Role.User, "موجودی کتانی را ببین"),
        ChatMessage(
            role = Role.Assistant,
            content = "",
            toolCalls = listOf(
                ToolCall("call_1", "products.search", """{"query":"کتانی"}"""),
                ToolCall("call_2", "inventory.get_by_sku", """{"sku":"HN-1025"}"""),
            ),
        ),
        ChatMessage(Role.Tool, """{"found":3}""", toolCallId = "call_1"),
        ChatMessage(Role.Tool, """{"stock":12}""", toolCallId = "call_2"),
    )

    @Test
    fun `roundtrip keeps roles contents tool calls and tool call ids`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)

        history.forEach { store.saveMessage(sessionId, it) }
        val loaded = store.loadHistory(sessionId)

        assertEquals(history, loaded)
        val assistant = loaded[1]
        assertEquals(listOf("call_1", "call_2"), assistant.toolCalls.map { it.id })
        assertEquals(listOf("products.search", "inventory.get_by_sku"), assistant.toolCalls.map { it.name })
        assertEquals("""{"query":"کتانی"}""", assistant.toolCalls[0].argumentsJson)
        assertEquals(listOf("call_1", "call_2"), loaded.drop(2).map { it.toolCallId })
    }

    @Test
    fun `user and assistant without tool calls roundtrip with null tool fields`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)

        store.saveMessage(sessionId, ChatMessage(Role.User, "سلام"))
        store.saveMessage(sessionId, ChatMessage(Role.Assistant, "سلام، چطور کمک کنم؟"))

        val loaded = store.loadHistory(sessionId)

        assertEquals(listOf(Role.User, Role.Assistant), loaded.map { it.role })
        assertEquals("سلام، چطور کمک کنم؟", loaded[1].content)
        assertTrue(loaded[1].toolCalls.isEmpty())
        assertNull(loaded[1].toolCallId)
        assertNull(dao.messageRows[0].toolCallsJson)
    }

    @Test
    fun `loadHistory preserves insertion order by id`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)

        // Insert out of natural list order to prove reads follow the row id, not list position.
        store.saveMessage(sessionId, ChatMessage(Role.Tool, "result-2", toolCallId = "call_2"))
        store.saveMessage(sessionId, ChatMessage(Role.User, "first"))
        store.saveMessage(sessionId, ChatMessage(Role.Tool, "result-1", toolCallId = "call_1"))

        val loaded = store.loadHistory(sessionId)

        assertEquals(listOf("result-2", "first", "result-1"), loaded.map { it.content })
        assertEquals(listOf(Role.Tool, Role.User, Role.Tool), loaded.map { it.role })
    }

    @Test
    fun `trim keeps only the last N messages in order`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        (1..5).forEach { store.saveMessage(sessionId, ChatMessage(Role.User, "m$it")) }

        store.trim(sessionId, keepLast = 2)

        val loaded = store.loadHistory(sessionId)
        assertEquals(listOf("m4", "m5"), loaded.map { it.content })
        assertEquals(2, dao.messageRows.size)
    }

    @Test
    fun `trim keeps the assistant tool call together with its tool results`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        history.forEach { store.saveMessage(sessionId, it) }

        store.trim(sessionId, keepLast = 3)

        val loaded = store.loadHistory(sessionId)
        assertEquals(3, loaded.size)
        assertEquals(Role.Assistant, loaded.first().role)
        assertEquals(listOf("call_1", "call_2"), loaded.first().toolCalls.map { it.id })
        assertEquals(listOf("call_1", "call_2"), loaded.drop(1).map { it.toolCallId })
    }

    @Test
    fun `trim is a no-op when history is already within the limit`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        (1..3).forEach { store.saveMessage(sessionId, ChatMessage(Role.User, "m$it")) }
        val idsBefore = dao.messageRows.map { it.id }

        store.trim(sessionId, keepLast = 10)

        assertEquals(idsBefore, dao.messageRows.map { it.id })
    }

    @Test
    fun `delete removes the session header and all its messages`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        store.touchSession(sessionId, "گفتگو", "model-a")
        store.touchSession("s-other", "دیگری", "model-a")
        (1..3).forEach { store.saveMessage(sessionId, ChatMessage(Role.User, "m$it")) }
        store.saveMessage("s-other", ChatMessage(Role.User, "keep"))

        store.deleteSession(sessionId)

        assertTrue(store.loadHistory(sessionId).isEmpty())
        assertEquals(listOf("s-other"), dao.sessionRows.map { it.id })
        assertEquals(listOf("keep"), store.loadHistory("s-other").map { it.content })
    }

    @Test
    fun `touchSession creates once and then updates title without changing createdAt`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)

        store.touchSession(sessionId, "اولین", "model-a")
        val created = dao.sessionRows.single()
        store.touchSession(sessionId, "دومین", "model-b")

        val updated = dao.sessionRows.single()
        assertEquals("دومین", updated.title)
        assertEquals(created.createdAt, updated.createdAt)
        assertTrue(updated.updatedAt >= created.updatedAt)
    }

    @Test
    fun `renameSession changes the title but keeps createdAt and updatedAt`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        store.touchSession(sessionId, "قدیمی", "model-a")
        val before = dao.sessionRows.single()

        store.renameSession(sessionId, "  نام تازه  ")

        val after = dao.sessionRows.single()
        assertEquals("نام تازه", after.title)
        assertEquals(before.createdAt, after.createdAt)
        // Renaming is not activity: the drawer order must not change.
        assertEquals(before.updatedAt, after.updatedAt)
    }

    @Test
    fun `renameSession ignores blank titles, unknown sessions and no-ops`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        store.touchSession(sessionId, "نام", "model-a")
        val before = dao.sessionRows.single()

        store.renameSession(sessionId, "   ")
        store.renameSession("s-missing", "هرچی")
        store.renameSession(sessionId, "نام")

        assertEquals(listOf(before), dao.sessionRows)
    }

    @Test
    fun `error rows written by the chat UI are not replayed into model history`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        dao.insertMessage(AgentMessageEntity(sessionId = sessionId, role = "user", content = "hi", createdAt = 1))
        dao.insertMessage(AgentMessageEntity(sessionId = sessionId, role = "error", content = "شبکه قطع است", createdAt = 2))
        dao.insertMessage(AgentMessageEntity(sessionId = sessionId, role = "assistant", content = "ok", createdAt = 3))

        val loaded = store.loadHistory(sessionId)

        assertEquals(listOf(Role.User, Role.Assistant), loaded.map { it.role })
    }

    @Test
    fun `corrupt tool calls json degrades to an assistant message without calls`() = runTest {
        val dao = FakeAgentDao()
        val store = store(dao)
        dao.insertMessage(
            AgentMessageEntity(
                sessionId = sessionId,
                role = "assistant",
                content = "partial",
                toolCallsJson = "{not valid json",
                createdAt = 1,
            ),
        )

        val loaded = store.loadHistory(sessionId)

        assertEquals(1, loaded.size)
        assertEquals("partial", loaded.single().content)
        assertTrue(loaded.single().toolCalls.isEmpty())
    }
}
