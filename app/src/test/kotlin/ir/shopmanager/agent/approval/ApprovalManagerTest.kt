package ir.shopmanager.agent.approval

import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.PendingApproval
import ir.shopmanager.agent.RiskLevel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ApprovalManagerTest {

    private fun request(name: String = "shell", hash: String = "h1") =
        PendingApproval(name, "command=ls", RiskLevel.High, hash)

    @Test
    fun `single request surfaces to the ui and resolves once`() = runTest {
        val manager = ApprovalManager()
        val waiter = async { manager.request(request()) }
        runCurrent()
        assertEquals("shell", manager.current.value?.toolName)
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, waiter.await())
        assertNull(manager.current.value)
    }

    @Test
    fun `second request waits in the queue and is shown after the first`() = runTest {
        val manager = ApprovalManager()
        val first = async { manager.request(request(hash = "h1")) }
        runCurrent()
        val second = async { manager.request(request(hash = "h2")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals("h2", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, first.await())
        assertEquals(ApprovalDecision.Deny, second.await())
    }

    @Test
    fun `approve for session skips the dialog for identical arguments only`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val first = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveForSession, first.await())

        val same = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals(ApprovalDecision.ApproveForSession, same.await())

        val different = async { manager.request(request(hash = "h9")) }
        runCurrent()
        assertEquals("h9", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, different.await())
    }

    @Test
    fun `cancel all denies every waiter`() = runTest {
        val manager = ApprovalManager()
        val first = async { manager.request(request(hash = "h1")) }
        runCurrent()
        val second = async { manager.request(request(hash = "h2")) }
        runCurrent()
        manager.cancelAll("stop")
        runCurrent()
        assertEquals(ApprovalDecision.Deny, first.await())
        assertEquals(ApprovalDecision.Deny, second.await())
        assertNull(manager.current.value)
    }

    @Test
    fun `request does not deadlock while pending`() = runTest {
        val manager = ApprovalManager()
        // Regression for awaiting inside mutex.withLock: the resolver needs the same lock.
        val waiter = async { withTimeout(5_000) { manager.request(request()) } }
        runCurrent()
        assertEquals("shell", manager.current.value?.toolName)
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, waiter.await())
        assertNull(manager.current.value)
    }

    @Test
    fun `history keeps the decision of each request`() = runTest {
        val manager = ApprovalManager()
        val job = launch { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        job.join()
        val record = manager.history.value.single()
        assertEquals(ApprovalDecision.Deny, record.decision)
        assertEquals("h1", record.request.argsHash)
    }

    @Test
    fun `clearing session grants asks again`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val first = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        first.await()
        manager.clearSessionGrants()

        val again = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, again.await())
    }

    @Test
    fun `a grant of the previous conversation does not auto approve after clearing`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        // "Approve for session" in conversation A.
        val granted = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        granted.await()

        // The user switches to conversation B: the grant is dropped, so the same tool and
        // arguments ask again instead of being approved silently.
        manager.clearSessionGrants()
        val second = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, second.await())
    }

    @Test
    fun `a grant approved in session A is not reused in session B`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val granted = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        granted.await()

        // Switching to B drops A's grant even without an explicit clear.
        manager.startSession("s-B")
        val second = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, second.await())
    }

    @Test
    fun `a grant of B is never consulted for a request of A`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-B")
        val granted = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        granted.await()

        // A turn of A asks while B is active: it is queued (A keeps running in the background)
        // but B's grant is not consulted for it, and B (which has no pending dialog) stays the
        // visible one.
        val inA = async { manager.request(request(hash = "h1"), sessionId = "s-A") }
        runCurrent()
        assertNull(manager.current.value)
        assertTrue(manager.isPending("s-A"))

        // Opening A shows its own dialog; the decision is applied there.
        manager.startSession("s-A")
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, inA.await())
    }

    @Test
    fun `two conversations each keep their own pending dialog`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val inA = async { manager.request(request(hash = "h1")) }
        runCurrent()
        val inB = async { manager.request(request(hash = "h2"), sessionId = "s-B") }
        runCurrent()
        // Only A's dialog is visible while A is open; B waits without blocking A.
        assertEquals("h1", manager.current.value?.argsHash)
        assertTrue(manager.isPending("s-B"))

        manager.startSession("s-B")
        assertEquals("h2", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, inB.await())

        // Back in A its own dialog is still there and resolves independently.
        manager.startSession("s-A")
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, inA.await())
    }

    @Test
    fun `cancelling one conversation leaves the other pending`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val inA = async { manager.request(request(hash = "h1")) }
        runCurrent()
        val inB = async { manager.request(request(hash = "h2"), sessionId = "s-B") }
        runCurrent()

        manager.cancelAll("stop A", sessionId = "s-A")
        runCurrent()
        assertEquals(ApprovalDecision.Deny, inA.await())
        assertNull(manager.current.value)
        assertTrue(manager.isPending("s-B"))

        manager.startSession("s-B")
        assertEquals("h2", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, inB.await())
    }

    @Test
    fun `deleting a session clears its grants`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val granted = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        granted.await()

        manager.endSession("s-A")
        manager.startSession("s-A")
        val second = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, second.await())
    }

    @Test
    fun `approve once does not survive to the next turn`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val first = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, first.await())

        // Next turn in the same session: the same call asks again.
        val second = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, second.await())
    }

    @Test
    fun `a decision after a switch does not reach the old dialog`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val pending = async { manager.request(request(hash = "h1")) }
        runCurrent()
        // The user switches to B while A's dialog is still open: A's dialog is no longer shown,
        // so there is nothing to decide and the late decision is dropped.
        manager.startSession("s-B")
        assertNull(manager.current.value)
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        assertTrue(pending.isActive)

        // B has no grant for the same tool and arguments: it asks again.
        val inB = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, inB.await())

        // Back in A the original dialog is still pending and resolves on its own.
        manager.startSession("s-A")
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, pending.await())
    }

    @Test
    fun `requests of two sessions never share one waiter`() = runTest {
        val manager = ApprovalManager()
        manager.startSession("s-A")
        val inA = async { manager.request(request(hash = "h1")) }
        runCurrent()
        // Same arguments from another conversation: it must not join A's waiter.
        val inB = async { manager.request(request(hash = "h1"), sessionId = "s-B") }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveOnce)
        runCurrent()
        assertEquals(ApprovalDecision.ApproveOnce, inA.await())
        assertTrue(inB.isActive)

        manager.startSession("s-B")
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, inB.await())
    }

    @Test
    fun `without a bound session nothing is remembered`() = runTest {
        val manager = ApprovalManager()
        val first = async { manager.request(request(hash = "h1")) }
        runCurrent()
        manager.resolve(ApprovalDecision.ApproveForSession)
        runCurrent()
        first.await()

        val second = async { manager.request(request(hash = "h1")) }
        runCurrent()
        assertEquals("h1", manager.current.value?.argsHash)
        manager.resolve(ApprovalDecision.Deny)
        runCurrent()
        assertEquals(ApprovalDecision.Deny, second.await())
    }
}
