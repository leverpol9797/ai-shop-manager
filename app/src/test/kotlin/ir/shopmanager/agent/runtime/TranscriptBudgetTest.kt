package ir.shopmanager.agent.runtime

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.MessageAttachment
import ir.shopmanager.agent.Role
import ir.shopmanager.agent.ToolCall
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptBudgetTest {

    private fun text(role: Role, content: String) = ChatMessage(role, content)

    private fun attachment(name: String) = MessageAttachment("text/plain", "x".toByteArray(), name)

    @Test
    fun `short history is untouched`() {
        val messages = listOf(
            text(Role.User, "سلام"),
            text(Role.Assistant, "درود"),
            text(Role.User, "قیمت؟"),
        )

        val result = TranscriptBudget.trim(messages)

        assertFalse(result.trimmed)
        assertEquals(0, result.droppedCount)
        assertEquals("user: سلام\n\nassistant: درود\n\nuser: قیمت؟", result.text)
    }

    @Test
    fun `empty history stays empty`() {
        val result = TranscriptBudget.trim(emptyList())

        assertEquals("", result.text)
        assertEquals(0, result.droppedCount)
    }

    @Test
    fun `long history is trimmed from the oldest side`() {
        val messages = (1..20).map { text(Role.User, "پیام $it " + "x".repeat(100)) }

        val result = TranscriptBudget.trim(messages, maxChars = 500)

        assertTrue(result.trimmed)
        assertTrue(result.droppedCount > 0)
        assertTrue(result.text.length <= 500)
        // The newest messages survive, the oldest ones are gone.
        assertTrue(result.text.contains("پیام 20"))
        assertFalse(result.text.contains("پیام 1 "))
    }

    @Test
    fun `newest message is always kept even over budget`() {
        val messages = (1..5).map { text(Role.User, "m$it " + "x".repeat(100)) } +
            text(Role.User, "آخرین پیام")

        val result = TranscriptBudget.trim(messages, maxChars = 10)

        assertTrue(result.trimmed)
        assertTrue(result.text.endsWith("user: آخرین پیام"))
        assertEquals(5, result.droppedCount)
    }

    @Test
    fun `single oversized message is kept without a notice`() {
        val result = TranscriptBudget.trim(listOf(text(Role.User, "x".repeat(5_000))), maxChars = 100)

        // It is the newest message: nothing to drop, so no trim notice either.
        assertFalse(result.trimmed)
        assertTrue(result.text.endsWith("x".repeat(5_000)))
    }

    @Test
    fun `notice is appended once when trimmed`() {
        val messages = (1..10).map { text(Role.User, "m$it " + "x".repeat(80)) }

        val result = TranscriptBudget.trim(messages, maxChars = 200)

        assertTrue(result.trimmed)
        assertEquals(1, Regex(Regex.escape(TranscriptBudget.TRIM_NOTICE_FA)).findAll(result.text).count())
        assertTrue(result.text.startsWith(TranscriptBudget.TRIM_NOTICE_FA))
    }

    @Test
    fun `no notice when everything fits`() {
        val result = TranscriptBudget.trim(listOf(text(Role.User, "کوتاه")), maxChars = 1_000)

        assertFalse(result.text.contains(TranscriptBudget.TRIM_NOTICE_FA))
    }

    @Test
    fun `kept messages keep their attachment note`() {
        val messages = listOf(
            text(Role.User, "قدیمی " + "x".repeat(500)),
            ChatMessage(Role.User, "جدید", attachments = listOf(attachment("invoice.txt"))),
        )

        val result = TranscriptBudget.trim(messages, maxChars = 120)

        assertTrue(result.trimmed)
        assertTrue(result.text.contains("user: جدید [پیوست: invoice.txt]"))
    }

    @Test
    fun `assistant tool calls are rendered in the kept line`() {
        val messages = listOf(
            text(Role.User, "قدیمی " + "x".repeat(500)),
            ChatMessage(Role.Assistant, "", toolCalls = listOf(ToolCall("c1", "products.search", """{"query":"کتاب"}"""))),
        )

        val result = TranscriptBudget.trim(messages, maxChars = 200)

        assertTrue(result.text.contains("assistant:  [tool products.search {\"query\":\"کتاب\"}]"))
    }
}
