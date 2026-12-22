package ir.shopmanager.agent

import ir.shopmanager.agent.registry.ToolKind
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.data.local.AuditEntry
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolsTest {

    private val emptyArgs = JsonObject(emptyMap())

    private fun entry(
        id: Long = 1,
        timestamp: Long = 1_735_000_000_000,
        actor: String = "agent",
        action: String = "tool.execute",
        toolName: String? = "general.calculate",
        riskLevel: String = "Low",
        approval: String = "auto",
        argsSummary: String = "expression=1+1",
        resultStatus: String = "ok",
    ) = AuditEntry(
        id = id,
        timestamp = timestamp,
        actor = actor,
        action = action,
        toolName = toolName,
        riskLevel = riskLevel,
        approval = approval,
        argsSummary = argsSummary,
        resultStatus = resultStatus,
    )

    private fun auditTool(reader: suspend () -> List<AuditEntry>): AgentTool =
        GeneralTools(auditReader = reader).all().first { it.name == "audit.recent" }

    @Test
    fun `formatAuditEntries reports an empty audit table explicitly`() {
        assertEquals("هنوز رویدادی ثبت نشده است.", formatAuditEntries(emptyList()))
    }

    @Test
    fun `formatAuditEntries renders one line per row with tool status and metadata`() {
        val text = formatAuditEntries(listOf(entry()))

        assertTrue(text.startsWith("- "))
        assertTrue(text.contains("general.calculate"))
        assertTrue(text.contains("ok"))
        assertTrue(text.contains("ریسک: Low"))
        assertTrue(text.contains("تأیید: auto"))
        assertTrue(text.contains("expression=1+1"))
    }

    @Test
    fun `formatAuditEntries falls back to the action when a row has no tool name`() {
        val text = formatAuditEntries(listOf(entry(toolName = null, action = "profile.change", argsSummary = "consumer -> developer")))

        assertTrue(text.contains("profile.change"))
        assertTrue(text.contains("consumer -> developer"))
    }

    @Test
    fun `audit tool reads the rows from the provided reader`() = runTest {
        val result = auditTool { listOf(entry()) }.execute(emptyArgs)

        assertFalse(result.isError)
        assertTrue(result.content.contains("general.calculate"))
    }

    @Test
    fun `audit tool turns an empty table into a clear non-error answer`() = runTest {
        val result = auditTool { emptyList() }.execute(emptyArgs)

        assertFalse(result.isError)
        assertEquals("هنوز رویدادی ثبت نشده است.", result.content)
    }

    @Test
    fun `audit tool reports a failing reader as an error with the cause`() = runTest {
        val result = auditTool { throw IllegalStateException("دیتابیس قفل است") }.execute(emptyArgs)

        assertTrue(result.isError)
        assertTrue(result.content.contains("خواندن گزارش رویدادها با خطا متوقف شد"))
        assertTrue(result.content.contains("دیتابیس قفل است"))
    }

    @Test
    fun `audit placeholder does not claim an error when no reader is wired`() = runTest {
        val placeholder = GeneralTools().all().first { it.name == "audit.recent" }
        val result = placeholder.execute(emptyArgs)

        assertFalse(result.isError)
        assertTrue(result.content.contains("لاگ"))
    }

    /** Minimal registry tool: counts executions and echoes a fixed result. */
    private class FakeTool(override val name: String) : AgentTool {
        var executions = 0
            private set
        override val description = "ابزار آزمایشی افزونه"
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject { put("type", "object") }
        override suspend fun execute(args: JsonObject): ToolResult {
            executions++
            return ToolResult("اجرا شد: $name")
        }
    }

    private fun manifest(id: String, source: String = "shop.report") = ToolManifest(
        id = id,
        titleFa = "ابزار $id",
        description = "توضیح مانیفست $id",
        kind = ToolKind.Plugin,
        source = source,
        risk = RiskLevel.Low,
        inputSchema = buildJsonObject { put("type", "object") },
    )

    @Test
    fun `registered agent tool exposes the manifest and executes through the registry`() = runTest {
        val registry = ToolRegistry()
        val tool = FakeTool("report.low_stock_summary")
        registry.register(tool, manifest(tool.name))

        val adapted = RegisteredAgentTool(registry, registry.get(tool.name)!!)
        val result = adapted.execute(emptyArgs)

        assertEquals("report.low_stock_summary", adapted.name)
        assertEquals(RiskLevel.Low, adapted.risk)
        assertEquals("توضیح مانیفست report.low_stock_summary", adapted.description)
        assertFalse(result.isError)
        assertEquals("اجرا شد: report.low_stock_summary", result.content)
        assertEquals(1, tool.executions)
    }

    @Test
    fun `registered agent tool reports an unknown manifest id instead of throwing`() = runTest {
        val registry = ToolRegistry()
        val tool = FakeTool("temporary.tool")
        registry.register(tool, manifest(tool.name))
        val adapted = RegisteredAgentTool(registry, registry.get(tool.name)!!)
        registry.unregister(tool.name)

        val result = adapted.execute(emptyArgs)

        assertTrue(result.isError)
        assertTrue(result.content.contains("ابزار ناشناخته"))
    }
}
