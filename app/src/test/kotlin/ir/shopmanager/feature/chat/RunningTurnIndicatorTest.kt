package ir.shopmanager.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure-JVM tests of the running-state wording (no Compose): the composer of a conversation that
 * does not own the running turn must name the owning one, and the idle wording must stay as-is.
 */
class RunningTurnIndicatorTest {

    @Test
    fun `idle composer keeps the plain prompt`() {
        assertEquals("پیامت را بنویس…", RunningTurnIndicator.composerPlaceholderFa(running = false, runningInTitle = null))
        assertNull(RunningTurnIndicator.composerSupportFa(null))
        assertNull(RunningTurnIndicator.transcriptChipFa(null))
    }

    @Test
    fun `own running turn uses the generic running text`() {
        assertEquals("دستیار در حال اجراست…", RunningTurnIndicator.composerPlaceholderFa(running = true, runningInTitle = null))
        // No extra line: the visible transcript already shows the turn.
        assertNull(RunningTurnIndicator.composerSupportFa(null))
        assertNull(RunningTurnIndicator.transcriptChipFa(null))
    }

    @Test
    fun `a run of another conversation names it in composer and transcript`() {
        assertEquals(
            "در حال اجرا در گفتگوی «خرید کتانی»…",
            RunningTurnIndicator.composerPlaceholderFa(running = true, runningInTitle = "خرید کتانی"),
        )
        assertEquals(
            "نوبتِ گفتگوی دیگری در حال اجراست؛ فقط یک نوبت هم‌زمان ممکن است.",
            RunningTurnIndicator.composerSupportFa("خرید کتانی"),
        )
        assertEquals("در حال اجرا در گفتگوی «خرید کتانی»", RunningTurnIndicator.transcriptChipFa("خرید کتانی"))
    }

    @Test
    fun `the title wins over the generic running text even if running is stale`() {
        // The title is only set while a turn runs, but the wording must not depend on the flag.
        assertEquals(
            "در حال اجرا در گفتگوی «الف»…",
            RunningTurnIndicator.composerPlaceholderFa(running = false, runningInTitle = "الف"),
        )
    }
}
