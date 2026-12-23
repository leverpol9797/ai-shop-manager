package ir.shopmanager.agent.diagnostics

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.plugin.InstalledPlugin
import ir.shopmanager.agent.plugin.PluginManifest
import ir.shopmanager.agent.registry.RegisteredTool
import ir.shopmanager.agent.registry.ToolKind
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.agent.self.AppEnvironment
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SystemToolsTest {

    private val emptyArgs = JsonObject(emptyMap())

    private fun manifest(id: String, source: String, kind: ToolKind = ToolKind.Local) = ToolManifest(
        id = id,
        titleFa = id,
        description = "ابزار آزمایشی",
        kind = kind,
        source = source,
        risk = RiskLevel.Low,
        inputSchema = JsonObject(emptyMap()),
    )

    private fun registered(id: String, source: String, kind: ToolKind = ToolKind.Local): RegisteredTool {
        val tool = object : AgentTool {
            override val name = id
            override val description = "ابزار آزمایشی"
            override val risk = RiskLevel.Low
            override val parameters = JsonObject(emptyMap())
            override suspend fun execute(args: JsonObject) = ir.shopmanager.agent.ToolResult("ok")
        }
        return RegisteredTool(tool, manifest(id, source, kind))
    }

    private val env = AppEnvironment(
        appVersion = "0.1.0",
        packageName = "ir.shopmanager",
        deviceModel = "Pixel 7",
        androidVersion = 34,
        locale = "fa-IR",
        storeConfigured = true,
        providerConfigured = true,
        mcpServerCount = 2,
        terminalEnabled = false,
        toolNames = listOf("products.search", "logs.recent", "system.status"),
        runtimeEngine = "kmp",
        // A real endpoint is not a secret, but the API key must never appear in any report.
        providerBaseUrl = "https://api.openai.com/v1",
        modelName = "gpt-4o",
    )

    private val registry = listOf(
        registered("shop.report", "shop-report"),
        registered("helper.echo", "skill-helper", ToolKind.Plugin),
        registered("mcp_1__ping", "mcp_1", ToolKind.Mcp),
    )

    private val plugins = listOf(
        InstalledPlugin(PluginManifest("shop-report", "گزارش فروشگاه", "1.0.0", "گزارش"), enabled = true, installedAt = 1),
        InstalledPlugin(PluginManifest("skill-helper", "کمک‌مهارت", "0.2.0", "مهارت"), enabled = false, installedAt = 2),
    )

    private fun tools(): Map<String, AgentTool> = SystemTools(
        tools = { registry },
        plugins = { plugins },
        environment = { env },
    ).all().associateBy { it.name }

    @Test
    fun `system tools are read-only and low risk`() {
        val all = tools().values
        assertEquals(setOf("system.status", "system.capabilities", "system.modules", "system.version"), all.map { it.name }.toSet())
        assertTrue(all.all { it.risk == RiskLevel.Low })
    }

    @Test
    fun `status reports counts and contains no secrets`() = runTest {
        val content = tools().getValue("system.status").execute(emptyArgs).content

        assertTrue(content.contains("ابزارهای ثبت‌شده: 3"))
        assertTrue(content.contains("افزونه‌های نصب‌شده: 2"))
        assertTrue(content.contains("فعال: 1"))
        assertTrue(content.contains("0.1.0"))
        assertNoSecrets(content)
    }

    @Test
    fun `capabilities reports configured flags`() = runTest {
        val content = tools().getValue("system.capabilities").execute(emptyArgs).content

        assertTrue(content.contains("فروشگاه: بله"))
        assertTrue(content.contains("ارائه‌دهندهٔ مدل: بله"))
        assertTrue(content.contains("ترمینال: خیر"))
        assertTrue(content.contains("سرورهای MCP: 2"))
        assertNoSecrets(content)
    }

    @Test
    fun `modules lists plugins with state and per-source tool counts`() = runTest {
        val content = tools().getValue("system.modules").execute(emptyArgs).content

        assertTrue(content.contains("گزارش فروشگاه (shop-report)"))
        assertTrue(content.contains("وضعیت: فعال"))
        assertTrue(content.contains("کمک‌مهارت (skill-helper)"))
        assertTrue(content.contains("وضعیت: غیرفعال"))
        assertTrue(content.contains("ابزارها: 1"))
        assertTrue(content.contains("Plugin: 1"))
        assertTrue(content.contains("Mcp: 1"))
        assertNoSecrets(content)
    }

    @Test
    fun `version reports app package device android and engine`() = runTest {
        val content = tools().getValue("system.version").execute(emptyArgs).content

        assertTrue(content.contains("0.1.0"))
        assertTrue(content.contains("ir.shopmanager"))
        assertTrue(content.contains("Pixel 7"))
        assertTrue(content.contains("اندروید: 34"))
        assertTrue(content.contains("KMP Agent Runtime"))
        assertNoSecrets(content)
    }

    @Test
    fun `missing environment is reported instead of crashing`() = runTest {
        val tool = SystemTools().all().first { it.name == "system.version" }
        val result = tool.execute(emptyArgs)

        assertFalse(result.isError)
        assertTrue(result.content.contains("در دسترس نیست"))
    }

    /** No report may ever contain a credential: only names, counts and the endpoint are shown. */
    private fun assertNoSecrets(text: String) {
        listOf("sk-", "ck_", "cs_", "Bearer ", "apiKey", "api_key", "Authorization", "password").forEach { marker ->
            assertFalse("report leaked $marker: $text", text.contains(marker, ignoreCase = true))
        }
    }
}
