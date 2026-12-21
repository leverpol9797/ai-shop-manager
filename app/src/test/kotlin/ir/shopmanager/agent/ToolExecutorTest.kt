package ir.shopmanager.agent

import ir.shopmanager.data.local.AuditDao
import ir.shopmanager.data.local.AuditEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolExecutorTest {

    /** Minimal tool that counts its executions so tests can prove the body never ran. */
    private class FakeTool(
        override val name: String,
        override val risk: RiskLevel,
        private val result: ToolResult = ToolResult("ok"),
    ) : AgentTool {
        var executions = 0
            private set

        override val description = "ابزار آزمایشی"
        override val parameters: JsonObject = JsonObject(emptyMap())

        override suspend fun execute(args: JsonObject): ToolResult {
            executions++
            return result
        }
    }

    /** Gate that records every request and replays queued decisions, then a default. */
    private class RecordingGate(
        decisions: List<ApprovalDecision> = emptyList(),
        var defaultDecision: ApprovalDecision = ApprovalDecision.ApproveOnce,
    ) : ApprovalGate {
        private val queued: MutableList<ApprovalDecision> = decisions.toMutableList()
        val requests = mutableListOf<PendingApproval>()

        override suspend fun request(approval: PendingApproval): ApprovalDecision {
            requests += approval
            return if (queued.isEmpty()) defaultDecision else queued.removeAt(0)
        }
    }

    /** In-memory stand-in for the Room DAO: keeps inserted rows, nothing else. */
    private class FakeAuditDao : AuditDao {
        val rows = mutableListOf<AuditEntry>()

        override suspend fun insert(entry: AuditEntry) {
            rows += entry
        }

        override fun recent(limit: Int): Flow<List<AuditEntry>> = flowOf(emptyList())

        override suspend fun prune(before: Long) {
            rows.removeAll { it.timestamp < before }
        }
    }

    private fun call(name: String, args: String) = ToolCall(id = "call_1", name = name, argumentsJson = args)

    @Test
    fun `low risk tool runs without asking the gate`() = runTest {
        val tool = FakeTool("general.calculate", RiskLevel.Low)
        val gate = RecordingGate()
        val executor = ToolExecutor(mapOf(tool.name to tool), gate, audit = null)

        val result = executor.execute(call(tool.name, """{"expression":"1+1"}"""))

        assertFalse(result.isError)
        assertEquals(1, tool.executions)
        assertTrue(gate.requests.isEmpty())
    }

    @Test
    fun `high risk tool asks once and runs after approval`() = runTest {
        val tool = FakeTool("demo.high_risk_action", RiskLevel.High)
        val gate = RecordingGate(defaultDecision = ApprovalDecision.ApproveOnce)
        val executor = ToolExecutor(mapOf(tool.name to tool), gate, audit = null)

        val result = executor.execute(call(tool.name, """{"note":"فقط آزمایش"}"""))

        assertFalse(result.isError)
        assertEquals(1, gate.requests.size)
        assertEquals(tool.name, gate.requests.single().toolName)
        assertEquals(RiskLevel.High, gate.requests.single().risk)
        assertEquals(1, tool.executions)
    }

    @Test
    fun `denied approval returns an error and never runs the tool`() = runTest {
        val tool = FakeTool("demo.high_risk_action", RiskLevel.High)
        val gate = RecordingGate(defaultDecision = ApprovalDecision.Deny)
        val executor = ToolExecutor(mapOf(tool.name to tool), gate, audit = null)

        val result = executor.execute(call(tool.name, """{"note":"x"}"""))

        assertTrue(result.isError)
        assertEquals(0, tool.executions)
        assertTrue(result.content.contains("رد کرد"))
        assertEquals(1, gate.requests.size)
    }

    @Test
    fun `approve for session skips the gate for identical arguments only`() = runTest {
        val tool = FakeTool("demo.high_risk_action", RiskLevel.High)
        val gate = RecordingGate(
            decisions = listOf(ApprovalDecision.ApproveForSession),
            defaultDecision = ApprovalDecision.ApproveOnce,
        )
        val executor = ToolExecutor(mapOf(tool.name to tool), gate, audit = null)

        executor.execute(call(tool.name, """{"note":"a"}"""))
        executor.execute(call(tool.name, """{"note":"a"}"""))
        assertEquals(1, gate.requests.size)
        assertEquals(2, tool.executions)

        executor.execute(call(tool.name, """{"note":"b"}"""))
        assertEquals(2, gate.requests.size)
        assertEquals(3, tool.executions)
    }

    @Test
    fun `unknown tool returns an error result`() = runTest {
        val gate = RecordingGate()
        val executor = ToolExecutor(emptyMap(), gate, audit = null)

        val result = executor.execute(call("missing.tool", "{}"))

        assertTrue(result.isError)
        assertTrue(result.content.contains("ابزار ناشناخته"))
        assertTrue(gate.requests.isEmpty())
    }

    @Test
    fun `writes one audit row per executed tool`() = runTest {
        val tool = FakeTool("general.calculate", RiskLevel.Low)
        val audit = FakeAuditDao()
        val executor = ToolExecutor(mapOf(tool.name to tool), RecordingGate(), audit, actor = "tester")

        executor.execute(call(tool.name, """{"expression":"2*3"}"""))

        val row = audit.rows.single()
        assertEquals("tester", row.actor)
        assertEquals("tool.execute", row.action)
        assertEquals(tool.name, row.toolName)
        assertEquals("Low", row.riskLevel)
        assertEquals("auto", row.approval)
        assertEquals("ok", row.resultStatus)
        assertTrue(row.argsSummary.contains("expression="))
        assertTrue(row.argsSummary.contains("2*3"))
    }

    @Test
    fun `pending approval hash is stable for identical args and changes with args`() = runTest {
        val tool = FakeTool("demo.high_risk_action", RiskLevel.High)
        val gate = RecordingGate(defaultDecision = ApprovalDecision.ApproveOnce)
        val executor = ToolExecutor(mapOf(tool.name to tool), gate, audit = null)

        executor.execute(call(tool.name, """{"note":"a"}"""))
        executor.execute(call(tool.name, """{"note":"a"}"""))
        executor.execute(call(tool.name, """{"note":"b"}"""))

        assertEquals(3, gate.requests.size)
        val first = gate.requests[0]
        val second = gate.requests[1]
        val third = gate.requests[2]
        assertEquals(first.argsHash, second.argsHash)
        assertNotEquals(second.argsHash, third.argsHash)
        assertEquals(64, first.argsHash.length)
    }
}
