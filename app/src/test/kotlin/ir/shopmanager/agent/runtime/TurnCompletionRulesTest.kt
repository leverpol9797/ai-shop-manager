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

    @Test
    fun `an empty turn gets a notice`() {
        assertEquals(
            TurnCompletionRules.EMPTY_TURN_NOTICE,
            TurnCompletionRules.emptyTurnNotice(hasVisibleText = false, hasToolCard = false, hasError = false),
        )
    }

    @Test
    fun `a turn with visible text gets no notice`() {
        assertNull(TurnCompletionRules.emptyTurnNotice(hasVisibleText = true, hasToolCard = false, hasError = false))
    }

    @Test
    fun `a tool-only turn says the model gave no final answer`() {
        // The webfetch bug: the tool ran, its result is on screen, but the model never
        // wrote an answer. That is a different message from a completely empty turn.
        assertEquals(
            TurnCompletionRules.TOOL_ONLY_TURN_NOTICE,
            TurnCompletionRules.emptyTurnNotice(hasVisibleText = false, hasToolCard = true, hasError = false),
        )
    }

    @Test
    fun `a turn with an error gets no notice`() {
        assertNull(TurnCompletionRules.emptyTurnNotice(hasVisibleText = false, hasToolCard = false, hasError = true))
    }


}
