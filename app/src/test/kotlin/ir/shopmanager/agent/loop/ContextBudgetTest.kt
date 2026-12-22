package ir.shopmanager.agent.loop

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.Role
import ir.shopmanager.agent.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ContextBudgetTest {

    private fun text(role: Role, content: String) = ChatMessage(role, content)

    private fun assistantCall(id: String, name: String = "products.search", args: String = """{"query":"a"}""") =
        ChatMessage(Role.Assistant, "", toolCalls = listOf(ToolCall(id, name, args)))

    private fun toolResult(id: String, content: String) = ChatMessage(Role.Tool, content, toolCallId = id)

    /** A tool message is an orphan when no earlier kept assistant message declared its call id. */
    private fun orphans(messages: List<ChatMessage>): List<ChatMessage> {
        val pending = mutableSetOf<String>()
        val orphan = mutableListOf<ChatMessage>()
        for (message in messages) {
            when (message.role) {
                Role.Assistant -> message.toolCalls.forEach { pending += it.id }
                Role.Tool -> {
                    val id = message.toolCallId
                    if (id == null || !pending.remove(id)) orphan += message
                }
                else -> Unit
            }
        }
        return orphan
    }

    @Test
    fun `small history is returned unchanged`() {
        val history = listOf(
            text(Role.User, "سلام"),
            assistantCall("c1"),
            toolResult("c1", "نتیجه"),
            text(Role.User, "ممنون"),
        )
        val budget = ContextBudget(maxChars = 10_000, keepRecent = 2)

        val result = budget.trim(history)

        assertEquals(history, result.messages)
        assertEquals(0, result.droppedCount)
        assertNull(result.notice)
    }

    @Test
    fun `empty history stays empty`() {
        val result = ContextBudget().trim(emptyList())

        assertTrue(result.messages.isEmpty())
        assertEquals(0, result.droppedCount)
        assertNull(result.notice)
    }

    @Test
    fun `large history is trimmed to the budget`() {
        val history = (1..20).map { text(Role.User, "پیام $it " + "x".repeat(100)) }
        val budget = ContextBudget(maxChars = 500, keepRecent = 1)

        val result = budget.trim(history)

        assertTrue(result.messages.size < history.size)
        assertTrue(result.messages.sumOf { it.content.length } <= 500)
        assertEquals(history.size - result.messages.size, result.droppedCount)
        assertTrue(result.notice != null && result.notice!!.contains("پیام قدیمی حذف شد"))
    }

    @Test
    fun `newest message is always kept`() {
        val history = (1..10).map { text(Role.User, "m$it " + "x".repeat(50)) } +
            text(Role.User, "آخرین پیام")
        val budget = ContextBudget(maxChars = 60, keepRecent = 1)

        val result = budget.trim(history)

        assertEquals("آخرین پیام", result.messages.last().content)
    }

    @Test
    fun `newest oversized message is kept even over budget`() {
        val history = listOf(text(Role.User, "x".repeat(5_000)))
        val budget = ContextBudget(maxChars = 100, keepRecent = 1)

        val result = budget.trim(history)

        assertEquals(1, result.messages.size)
        assertEquals(0, result.droppedCount)
    }

    @Test
    fun `recent window is kept even when the budget is tight`() {
        val history = (1..10).map { text(Role.User, "m$it " + "x".repeat(20)) }
        val budget = ContextBudget(maxChars = 10, keepRecent = 3)

        val result = budget.trim(history)

        assertTrue(result.messages.size >= 3)
        assertEquals(history.takeLast(3), result.messages.takeLast(3))
    }

    @Test
    fun `tool message after a dropped assistant call is dropped too`() {
        val history = listOf(
            text(Role.User, "قدیمی " + "x".repeat(200)),
            assistantCall("c1", args = """{"query":"""" + "y".repeat(200) + """"}"""),
            toolResult("c1", "z".repeat(200)),
            text(Role.User, "جدید"),
        )
        val budget = ContextBudget(maxChars = 100, keepRecent = 1)

        val result = budget.trim(history)

        assertEquals(listOf(text(Role.User, "جدید")), result.messages)
        assertTrue(orphans(result.messages).isEmpty())
    }

    @Test
    fun `tool message stays with its kept assistant call`() {
        val history = listOf(
            text(Role.User, "قدیمی " + "x".repeat(500)),
            text(Role.User, "سوال"),
            assistantCall("c2"),
            toolResult("c2", "پاسخ ابزار"),
        )
        val budget = ContextBudget(maxChars = 200, keepRecent = 2)

        val result = budget.trim(history)

        val keptIds = result.messages.filter { it.role == Role.Assistant }.flatMap { it.toolCalls }.map { it.id }
        val toolIds = result.messages.filter { it.role == Role.Tool }.mapNotNull { it.toolCallId }
        assertEquals(listOf("c2"), keptIds)
        assertEquals(listOf("c2"), toolIds)
        assertTrue(orphans(result.messages).isEmpty())
    }

    @Test
    fun `orphan tool message without an assistant call is dropped`() {
        val history = listOf(
            text(Role.User, "x".repeat(500)),
            toolResult("missing", "نتیجه بی‌صاحب"),
            text(Role.User, "جدید"),
        )
        val budget = ContextBudget(maxChars = 50, keepRecent = 3)

        val result = budget.trim(history)

        assertTrue(result.messages.none { it.role == Role.Tool })
        assertTrue(orphans(result.messages).isEmpty())
    }

    @Test
    fun `no orphan tool messages remain after trimming a long chain`() {
        val history = mutableListOf<ChatMessage>()
        repeat(8) { i ->
            history += text(Role.User, "دور $i " + "x".repeat(80))
            history += assistantCall("c$i", args = """{"i":$i,"pad":"""" + "p".repeat(80) + """"}""")
            history += toolResult("c$i", "r$i " + "r".repeat(80))
        }
        history += text(Role.User, "پایان")
        val budget = ContextBudget(maxChars = 400, keepRecent = 2)

        val result = budget.trim(history)

        assertTrue(orphans(result.messages).isEmpty())
        assertNotNull(result.notice)
    }

    @Test
    fun `tool call arguments count toward the estimated size`() {
        val small = assistantCall("c1", args = "{}")
        val large = assistantCall("c1", args = """{"query":"""" + "q".repeat(400) + """"}""")
        val budget = ContextBudget(maxChars = 150, keepRecent = 1)

        // A tiny call fits the budget; the same call with long arguments does not.
        assertEquals(1, budget.trim(listOf(small)).messages.size)
        assertEquals(0, budget.trim(listOf(small)).droppedCount)

        val largeResult = budget.trim(listOf(text(Role.User, "old"), large, text(Role.User, "new")))
        assertTrue(largeResult.messages.none { it.toolCalls.isNotEmpty() })
        assertEquals(2, largeResult.droppedCount)
    }
}
