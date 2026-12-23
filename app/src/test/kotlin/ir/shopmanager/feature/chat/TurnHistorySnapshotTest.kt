package ir.shopmanager.feature.chat

import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.Role
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests of the turn/session ownership rule (no Compose, no Android): a running turn
 * forks its model history and only mirrors into the UI while it owns the visible conversation.
 */
class TurnHistorySnapshotTest {

    private fun message(role: Role, text: String) = ChatMessage(role, text)

    // ---------------------------------------------------------------------------------------
    // fork
    // ---------------------------------------------------------------------------------------

    @Test
    fun `fork is an independent mutable copy with the same content and order`() {
        val original = listOf(
            message(Role.User, "سلام"),
            message(Role.Assistant, "درود"),
        )

        val forked = TurnHistorySnapshot.fork(original)

        assertNotSame(original, forked)
        assertEquals(original, forked)
        forked += message(Role.User, "ادامه")
        assertEquals(2, original.size)
        assertEquals(3, forked.size)
    }

    @Test
    fun `fork of an empty history is an empty mutable list`() {
        val forked = TurnHistorySnapshot.fork(emptyList())

        assertTrue(forked.isEmpty())
        forked += message(Role.User, "اولین پیام")
        assertEquals(1, forked.size)
    }

    @Test
    fun `fork keeps the message objects themselves`() {
        val message = message(Role.User, "متن")
        val forked = TurnHistorySnapshot.fork(listOf(message))

        // A shallow copy is enough: the turn only appends and removes entries, never mutates one.
        assertTrue(forked.single() === message)
    }

    // ---------------------------------------------------------------------------------------
    // ownsVisibleSession
    // ---------------------------------------------------------------------------------------

    @Test
    fun `a turn owns the visible session only when both ids are equal`() {
        assertTrue(TurnHistorySnapshot.ownsVisibleSession("s-1", "s-1"))
    }

    @Test
    fun `a turn does not own another visible session`() {
        assertFalse(TurnHistorySnapshot.ownsVisibleSession("s-2", "s-1"))
    }

    @Test
    fun `ids are compared exactly, not by prefix or blankness`() {
        assertFalse(TurnHistorySnapshot.ownsVisibleSession("s-1", "s-10"))
        assertFalse(TurnHistorySnapshot.ownsVisibleSession("", "s-1"))
        // Two blank ids are equal: the initial UI has no session yet and neither would a turn.
        assertTrue(TurnHistorySnapshot.ownsVisibleSession("", ""))
    }
}
