package ir.shopmanager.agent.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Pure-JVM tests for [TurnCompletionRules]: no Android, no Compose, no runtime. */
class TurnCompletionRulesTest {

    @Test
    fun `final text is appended when the stream stayed blank`() {
        assertEquals("پاسخ نهایی", TurnCompletionRules.missingFinalText(streamingText = "", finalText = "پاسخ نهایی"))
    }

    @Test
    fun `streamed text is not appended twice`() {
        assertNull(TurnCompletionRules.missingFinalText(streamingText = "پاسخ نهایی", finalText = "پاسخ نهایی"))
    }

    @Test
    fun `blank final text adds nothing`() {
        assertNull(TurnCompletionRules.missingFinalText(streamingText = "", finalText = "   "))
    }

    @Test
    fun `whitespace-only stream still counts as empty`() {
        assertEquals("پاسخ نهایی", TurnCompletionRules.missingFinalText(streamingText = "\n ", finalText = "پاسخ نهایی"))
    }

    @Test
    fun `final text is returned unchanged`() {
        assertEquals("  پاسخ\n", TurnCompletionRules.missingFinalText(streamingText = "", finalText = "  پاسخ\n"))
    }
}
