package ir.shopmanager.agent.self

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfToolsTest {

    private val env = AppEnvironment(
        appVersion = "0.1.0",
        packageName = "ir.shopmanager",
        deviceModel = "Pixel 7",
        androidVersion = 34,
        locale = "fa-IR",
        storeConfigured = true,
        providerConfigured = false,
        mcpServerCount = 2,
        terminalEnabled = true,
        toolNames = listOf(
            "products.search",
            "orders.recent",
            "terminal.exec",
            "workspace.read",
            "web.fetch",
            "json.query",
            "mcp_1__x",
        ),
    )

    private fun tools(environment: AppEnvironment = env): Map<String, AgentTool> =
        SelfTools { environment }.all().associateBy { it.name }

    @Test
    fun `describeFa contains version device and capability words`() {
        val report = describeFa(env)

        assertTrue(report.contains("0.1.0"))
        assertTrue(report.contains("Pixel 7"))
        assertTrue(report.contains("fa-IR"))
        assertTrue(report.contains("فروشگاه"))
        assertTrue(report.contains("ترمینال"))
        assertTrue(report.contains("MCP"))
    }

    @Test
    fun `describeFa marks unconfigured capabilities as missing`() {
        val report = describeFa(env.copy(storeConfigured = false, providerConfigured = false))

        assertTrue(report.contains("تنظیم نشده"))
    }

    @Test
    fun `environment tool returns the report`() = runTest {
        val result = tools().getValue("self.environment").execute(JsonObject(emptyMap()))

        assertFalse(result.isError)
        assertEquals(describeFa(env), result.content)
    }

    @Test
    fun `capabilities maps tool name prefixes to Persian checklist lines`() = runTest {
        val result = tools().getValue("self.capabilities").execute(JsonObject(emptyMap()))

        assertFalse(result.isError)
        val text = result.content
        assertTrue(text.contains("[✓] فروشگاه"))
        assertTrue(text.contains("[✓] سفارش"))
        assertTrue(text.contains("[✓] ترمینال"))
        assertTrue(text.contains("[✓] فایل"))
        assertTrue(text.contains("[✓] وب"))
        assertTrue(text.contains("[✓] JSON"))
        assertTrue(text.contains("[✓] MCP"))
    }

    @Test
    fun `capabilities marks absent families with a cross`() = runTest {
        val onlyTerminal = env.copy(toolNames = listOf("terminal.exec"))
        val result = tools(onlyTerminal).getValue("self.capabilities").execute(JsonObject(emptyMap()))

        assertTrue(result.content.contains("[✓] ترمینال"))
        assertTrue(result.content.contains("[✗] فروشگاه"))
        assertTrue(result.content.contains("[✗] وب"))
    }

    @Test
    fun `familyOf recognizes mcp namespaces and unknown tools`() {
        assertEquals(ToolFamily.Mcp, familyOf("mcp_1__x"))
        assertEquals(ToolFamily.Mcp, familyOf("shop-server__get_product"))
        assertEquals(ToolFamily.Terminal, familyOf("terminal.exec"))
        assertEquals(ToolFamily.Store, familyOf("products.search"))
        assertEquals(null, familyOf("general.calculate"))
    }

    @Test
    fun `both self tools are low risk and take no parameters`() {
        val all = tools()

        assertEquals(setOf("self.environment", "self.capabilities"), all.keys)
        all.values.forEach { tool ->
            assertEquals(RiskLevel.Low, tool.risk)
            assertEquals("""{"type":"object","properties":{}}""", tool.parameters.toString())
        }
    }
}
