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
}
