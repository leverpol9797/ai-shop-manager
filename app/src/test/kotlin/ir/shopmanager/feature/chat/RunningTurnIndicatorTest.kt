package ir.shopmanager.feature.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pure-JVM tests of the running-state wording (no Compose): the composer of the visible
 * conversation shows the running state only for its own turn.
 */
class RunningTurnIndicatorTest {

    @Test
    fun `idle composer keeps the plain prompt`() {
        assertEquals("پیامت را بنویس…", RunningTurnIndicator.composerPlaceholderFa(running = false))
        assertNull(RunningTurnIndicator.composerSupportFa(false))
    }

    @Test
    fun `own running turn uses the running text`() {
        assertEquals("دستیار در حال اجراست…", RunningTurnIndicator.composerPlaceholderFa(running = true))
        assertEquals(
            "پاسخ این گفتگو در حال آماده‌شدن است؛ گفتگوهای دیگر در پس‌زمینه ادامه دارند.",
            RunningTurnIndicator.composerSupportFa(true),
        )
    }
}
