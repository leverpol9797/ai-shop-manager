package ir.shopmanager.agent

import cc.noharry.agent.spi.ToolCallContext
import ir.shopmanager.agent.runtime.ShopToolProvider
import ir.shopmanager.data.local.AuditDao
import ir.shopmanager.data.local.AuditEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * JVM tests for the shared audit recorder: rows are written once per executed call on both
 * engines, failures are recorded too, and the stored summary is truncated and redacted.
 */
class AuditRecorderTest {

    /** One recorded row, as the fake lambda saw it. */
    private data class Row(val tool: String, val risk: RiskLevel?, val approval: String, val summary: String, val status: String)

    private class FakeRecorder {
        val rows = mutableListOf<Row>()
        val recorder = AuditRecorder { tool, risk, approval, summary, status ->
            rows += Row(tool, risk, approval, summary, status)
        }
    }

    private class FakeTool(
        override val name: String,
        override val risk: RiskLevel = RiskLevel.Low,
        private val result: ToolResult = ToolResult("ok"),
        private val body: (suspend (JsonObject) -> ToolResult)? = null,
    ) : AgentTool {
        override val description = "ابزار آزمایشی"
        override val parameters: JsonObject = buildJsonObject { put("type", "object") }
        override suspend fun execute(args: JsonObject): ToolResult = body?.invoke(args) ?: result
    }

    private fun context() = ToolCallContext(sessionId = "s-test", runId = "run-1", requestId = "turn-1")

    // --- summarizeToolArgs -----------------------------------------------------------------

    @Test
    fun `summary lists key value pairs and an empty object explicitly`() {
        val args = buildJsonObject {
            put("expression", "2*3")
            put("note", "x".repeat(200))
        }

        val summary = summarizeToolArgs(args)

        assertTrue(summary.contains("expression=2*3"))
        assertTrue(summary.contains("note="))
        // Values are capped so a big payload never lands in the audit table.
        assertTrue(summary.length < 120)
        assertEquals("بدون پارامتر", summarizeToolArgs(JsonObject(emptyMap())))
    }

    // --- ShopToolProvider -------------------------------------------------------------------

    @Test
    fun `a successful KMP tool call records exactly one ok row with risk and summary`() = runTest {
        val fake = FakeRecorder()
        val provider = ShopToolProvider(listOf(FakeTool("general.calculate", RiskLevel.Low)), recorder = fake.recorder)

        val result = provider.callTool("general.calculate", """{"expression":"1+1"}""", context())

        assertTrue(result.success)
        val row = fake.rows.single()
        assertEquals("general.calculate", row.tool)
        assertEquals(RiskLevel.Low, row.risk)
        assertEquals("runtime", row.approval)
        assertEquals("ok", row.status)
        assertTrue(row.summary.contains("expression=1+1"))
    }

    @Test
    fun `a tool reporting an error records one error row`() = runTest {
        val fake = FakeRecorder()
        val provider = ShopToolProvider(
            listOf(FakeTool("demo", result = ToolResult("پارامتر لازم است.", isError = true))),
            recorder = fake.recorder,
        )

        val result = provider.callTool("demo", "{}", context())

        assertFalse(result.success)
        assertEquals("error", fake.rows.single().status)
    }

    @Test
    fun `a thrown exception records one error row`() = runTest {
        val fake = FakeRecorder()
        val provider = ShopToolProvider(
            listOf(FakeTool("demo") { throw IllegalStateException("boom") }),
            recorder = fake.recorder,
        )

        val result = provider.callTool("demo", "{}", context())

        assertFalse(result.success)
        assertEquals("error", fake.rows.single().status)
    }

    @Test
    fun `invalid JSON arguments record one error row`() = runTest {
        val fake = FakeRecorder()
        val provider = ShopToolProvider(listOf(FakeTool("demo")), recorder = fake.recorder)

        provider.callTool("demo", "not-json", context())

        val row = fake.rows.single()
        assertEquals("error", row.status)
        assertEquals("demo", row.tool)
    }

    @Test
    fun `an unknown tool records nothing because nothing executed`() = runTest {
        val fake = FakeRecorder()
        val provider = ShopToolProvider(emptyList(), recorder = fake.recorder)

        provider.callTool("missing", "{}", context())

        assertTrue(fake.rows.isEmpty())
    }

    @Test
    fun `a throwing recorder never fails the tool call`() = runTest {
        val provider = ShopToolProvider(
            listOf(FakeTool("demo")),
            recorder = AuditRecorder { _, _, _, _, _ -> throw IllegalStateException("audit down") },
        )

        val result = provider.callTool("demo", "{}", context())

        assertTrue(result.success)
    }

    @Test
    fun `a provider without a recorder still works`() = runTest {
        val provider = ShopToolProvider(listOf(FakeTool("demo")))

        assertTrue(provider.callTool("demo", "{}", context()).success)
    }

    // --- DaoAuditRecorder -------------------------------------------------------------------

    /** In-memory stand-in for the Room DAO: keeps inserted rows, nothing else. */
    private class FakeAuditDao : AuditDao {
        val rows = mutableListOf<AuditEntry>()

        override suspend fun insert(entry: AuditEntry) {
            rows += entry
        }

        override fun recent(limit: Int): Flow<List<AuditEntry>> = flowOf(rows)

        override suspend fun prune(before: Long) {
            rows.removeAll { it.timestamp < before }
        }
    }

    /** DAO whose insert fails, standing in for a locked or broken database. */
    private class FailingAuditDao : AuditDao {
        override suspend fun insert(entry: AuditEntry) {
            throw IllegalStateException("database locked")
        }

        override fun recent(limit: Int): Flow<List<AuditEntry>> = flowOf(emptyList())

        override suspend fun prune(before: Long) = Unit
    }

    @Test
    fun `DAO recorder maps every field and redacts secrets in the summary`() = runTest {
        val dao = FakeAuditDao()
        val recorder = DaoAuditRecorder(dao)

        recorder.record(
            toolName = "demo",
            risk = RiskLevel.High,
            approval = "approved_once",
            argsSummary = """api_key=super-secret""",
            status = "ok",
        )

        val row = dao.rows.single()
        assertEquals("agent", row.actor)
        assertEquals("tool.execute", row.action)
        assertEquals("demo", row.toolName)
        assertEquals("High", row.riskLevel)
        assertEquals("approved_once", row.approval)
        assertEquals("ok", row.resultStatus)
        assertFalse(row.argsSummary.contains("super-secret"))
    }

    @Test
    fun `DAO recorder never throws when the insert fails or no DAO is wired`() = runTest {
        DaoAuditRecorder(FailingAuditDao()).record("demo", RiskLevel.Low, "auto", "x=1", "ok")
        DaoAuditRecorder(null).record("demo", RiskLevel.Low, "auto", "x=1", "ok")
    }
}
