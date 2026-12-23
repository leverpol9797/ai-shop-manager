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
            "shell",
            "read",
            "webfetch",
            "json.query",
            "mcp_1__x",
        ),
        runtimeEngine = "kmp",
        providerBaseUrl = "https://api.openai.com/v1",
        modelName = "gpt-4o",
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
    fun `describeFa reports the runtime engine and provider endpoint`() {
        val report = describeFa(env)

        assertTrue(report.contains("موتور اجرا: KMP Agent Runtime"))
        assertTrue(report.contains("https://api.openai.com/v1"))
    }

    @Test
    fun `describeFa shows the local harness engine and unknown engines verbatim`() {
        assertTrue(describeFa(env.copy(runtimeEngine = "local")).contains("موتور اجرا: Harness محلی"))
        assertTrue(describeFa(env.copy(runtimeEngine = "future-engine")).contains("موتور اجرا: future-engine"))
        assertTrue(describeFa(env.copy(runtimeEngine = "")).contains("موتور اجرا: نامشخص"))
    }

    @Test
    fun `provider endpoint adds https for a bare host and marks an empty one unknown`() {
        assertEquals("https://example.com/v1", providerEndpointFa(" example.com/v1 "))
        assertEquals("http://127.0.0.1:8080/v1", providerEndpointFa("http://127.0.0.1:8080/v1"))
        // Empty means "not supplied by the caller", not "the user configured nothing".
        assertEquals("نامشخص", providerEndpointFa("   "))
    }

    @Test
    fun `describeFa reports the selected model name`() {
        val report = describeFa(env)

        assertTrue(report.contains("- مدل: gpt-4o"))
    }

    @Test
    fun `describeFa marks an empty model name unknown and trims a padded one`() {
        assertTrue(describeFa(env.copy(modelName = "")).contains("- مدل: «نامشخص»"))
        assertTrue(describeFa(env.copy(modelName = "   ")).contains("- مدل: «نامشخص»"))
        assertTrue(describeFa(env.copy(modelName = " gpt-4o ")).contains("- مدل: gpt-4o"))
    }

    @Test
    fun `model name formatting never invents a key and keeps the exact name`() {
        assertEquals("gpt-4o", modelNameFa("gpt-4o"))
        assertEquals("«نامشخص»", modelNameFa(""))
        // A name with a slash (a gateway route) is shown as-is, not mangled.
        assertEquals("openai/gpt-4o-mini", modelNameFa("openai/gpt-4o-mini"))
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
        val onlyTerminal = env.copy(toolNames = listOf("shell"))
        val result = tools(onlyTerminal).getValue("self.capabilities").execute(JsonObject(emptyMap()))

        assertTrue(result.content.contains("[✓] ترمینال"))
        assertTrue(result.content.contains("[✗] فروشگاه"))
        assertTrue(result.content.contains("[✗] وب"))
    }

    @Test
    fun `familyOf recognizes mcp namespaces and unknown tools`() {
        assertEquals(ToolFamily.Mcp, familyOf("mcp_1__x"))
        assertEquals(ToolFamily.Mcp, familyOf("shop-server__get_product"))
        assertEquals(ToolFamily.Terminal, familyOf("shell"))
        assertEquals(ToolFamily.Store, familyOf("products.search"))
        assertEquals(ToolFamily.General, familyOf("general.calculate"))
        assertEquals(null, familyOf("demo.high_risk_action"))
    }

    @Test
    fun `familyOf maps developer file memory skill general and audit prefixes`() {
        // dev.* (workspace patches) and project.* (build/test) are developer work, not plain files.
        // The OpenCode-style names map exactly; the unchanged tools keep their old prefixes.
        assertEquals(ToolFamily.Developer, familyOf("glob"))
        assertEquals(ToolFamily.Developer, familyOf("grep"))
        assertEquals(ToolFamily.Developer, familyOf("dev.read"))
        assertEquals(ToolFamily.Developer, familyOf("dev.apply_patch"))
        assertEquals(ToolFamily.Developer, familyOf("project.build"))
        assertEquals(ToolFamily.Developer, familyOf("project.test"))
        assertEquals(ToolFamily.Files, familyOf("read"))
        assertEquals(ToolFamily.Files, familyOf("write"))
        assertEquals(ToolFamily.Files, familyOf("workspace.list"))
        assertEquals(ToolFamily.Files, familyOf("file.read"))
        assertEquals(ToolFamily.Memory, familyOf("memory.save"))
        assertEquals(ToolFamily.Memory, familyOf("memory.read"))
        assertEquals(ToolFamily.Skills, familyOf("skill.list"))
        assertEquals(ToolFamily.Skills, familyOf("skill.load"))
        assertEquals(ToolFamily.General, familyOf("general.current_time"))
        assertEquals(ToolFamily.Audit, familyOf("audit.recent"))
        assertEquals(null, familyOf("demo.high_risk_action"))
    }

    @Test
    fun `capabilities reports developer and memory families truthfully`() = runTest {
        val developer = env.copy(
            toolNames = listOf("glob", "project.build", "memory.save", "skill.load", "general.calculate", "audit.recent"),
        )
        val text = tools(developer).getValue("self.capabilities").execute(JsonObject(emptyMap())).content

        assertTrue(text.contains("[✓] توسعه"))
        assertTrue(text.contains("[✓] حافظه"))
        assertTrue(text.contains("[✓] مهارت"))
        assertTrue(text.contains("[✓] عمومی"))
        assertTrue(text.contains("[✓] گزارش رویدادها"))
        // The developer family is no longer silently folded into files.
        assertTrue(text.contains("[✗] فایل"))
        assertTrue(text.contains("[✗] ترمینال"))
        // One family line per tool: the checklist counts them.
        assertTrue(text.contains("[✓] توسعه (2 ابزار)"))
    }

    @Test
    fun `terminalAvailable follows the real tool list not the setting`() {
        assertTrue(terminalAvailable(listOf("shell", "read")))
        assertFalse(terminalAvailable(listOf("glob", "read", "self.capabilities")))
        assertFalse(terminalAvailable(emptyList()))
        // The report then shows the derived value, so it agrees with the tools.
        val noTerminal = env.copy(terminalEnabled = terminalAvailable(listOf("glob")))
        assertTrue(describeFa(noTerminal).contains("ترمینال: غیرفعال"))
    }

    @Test
    fun `tools lists the exact sorted names with a count`() = runTest {
        val environment = env.copy(toolNames = listOf("webfetch", "orders.recent", "products.search", "self.tools"))
        val result = tools(environment).getValue("self.tools").execute(JsonObject(emptyMap()))

        assertFalse(result.isError)
        val lines = result.content.lines()
        assertTrue(lines.contains("- orders.recent"))
        assertTrue(lines.contains("- products.search"))
        assertTrue(lines.contains("- self.tools"))
        assertTrue(lines.contains("- webfetch"))
        // Sorted, one per line, no duplicates: the order in the snapshot must not leak through.
        val names = lines.filter { it.startsWith("- ") && !it.startsWith("- تعداد") }.map { it.removePrefix("- ") }
        assertEquals(names.sorted(), names)
        assertEquals(listOf("orders.recent", "products.search", "self.tools", "webfetch"), names)
        assertTrue(result.content.trimEnd().endsWith("- تعداد: 4"))
    }

    @Test
    fun `tools deduplicates repeated names before counting`() = runTest {
        val environment = env.copy(toolNames = listOf("shell", "shell", "read"))
        val text = tools(environment).getValue("self.tools").execute(JsonObject(emptyMap())).content

        assertEquals(1, text.lines().count { it == "- shell" })
        assertTrue(text.trimEnd().endsWith("- تعداد: 2"))
    }

    @Test
    fun `tools includes itself when the snapshot lists it`() = runTest {
        val environment = env.copy(toolNames = listOf("self.environment", "self.capabilities", "self.tools"))
        val text = tools(environment).getValue("self.tools").execute(JsonObject(emptyMap())).content

        assertTrue(text.contains("- self.tools"))
        assertTrue(text.trimEnd().endsWith("- تعداد: 3"))
    }

    @Test
    fun `tools reports an empty list with a Persian message`() = runTest {
        val text = tools(env.copy(toolNames = emptyList())).getValue("self.tools").execute(JsonObject(emptyMap())).content

        assertEquals("هیچ ابزاری در اختیار ندارم.", text)
    }

    @Test
    fun `all self tools are low risk and take no parameters`() {
        val all = tools()

        assertEquals(setOf("self.environment", "self.capabilities", "self.tools"), all.keys)
        all.values.forEach { tool ->
            assertEquals(RiskLevel.Low, tool.risk)
            assertEquals("""{"type":"object","properties":{}}""", tool.parameters.toString())
        }
    }
}
