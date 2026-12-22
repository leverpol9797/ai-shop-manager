package ir.shopmanager.agent.plugin

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.agent.plugin.samples.ShopReportPlugin
import ir.shopmanager.agent.plugin.samples.SkillHelperPlugin
import ir.shopmanager.agent.registry.ToolKind
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginDiscoveryTest {

    /** In-memory [PluginStorage] so a "restart" can share the same persisted state. */
    private class MemoryPluginStorage(initial: String? = null) : PluginStorage {
        var stored: String? = initial
            private set

        override fun read(): String? = stored

        override fun write(text: String) {
            stored = text
        }
    }

    /** A tool owned by another source, used to prove ownership is not silently replaced. */
    private class FakeTool(override val name: String) : AgentTool {
        override val description = "ابزار آزمایشی"
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject { put("type", "object") }

        override suspend fun execute(args: JsonObject): ToolResult = ToolResult("ok")
    }

    private val emptyArgs = JsonObject(emptyMap())

    private fun registry(
        tools: ToolRegistry = ToolRegistry(),
        storage: PluginStorage? = null,
        plugins: List<Plugin> = listOf(ShopReportPlugin(), SkillHelperPlugin()),
    ): PluginRegistry = PluginRegistry(
        host = PluginHost(tools, appVersion = 1),
        storage = storage,
        plugins = plugins,
    )

    private fun toolManifest(id: String, source: String) = ToolManifest(
        id = id,
        titleFa = "ابزار $id",
        description = "ابزار آزمایشی",
        kind = ToolKind.Local,
        source = source,
        risk = RiskLevel.Low,
        inputSchema = buildJsonObject { put("type", "object") },
    )

    @Test
    fun `registerAll registers both sample plugins and returns 2`() {
        val registry = registry()
        val discovery = PluginDiscovery(registry, listOf(ShopReportPlugin(), SkillHelperPlugin()))

        assertEquals(2, discovery.registerAll())
        assertEquals(listOf("shop.report", "skill.helper"), registry.discovered().map { it.id })
    }

    @Test
    fun `discoveredIds lists ids sorted`() {
        val registry = registry()
        // Deliberately unsorted input: discovery must not depend on the order plugins are passed.
        val discovery = PluginDiscovery(registry, listOf(SkillHelperPlugin(), ShopReportPlugin()))
        discovery.registerAll()

        assertEquals(listOf("shop.report", "skill.helper"), discovery.discoveredIds())
    }

    @Test
    fun `install and enable persist and restore re-registers tools after restart`() = runTest {
        val storage = MemoryPluginStorage()
        val firstTools = ToolRegistry()
        val first = registry(tools = firstTools, storage = storage)
        val firstDiscovery = PluginDiscovery(first, listOf(ShopReportPlugin(), SkillHelperPlugin()))
        firstDiscovery.registerAll()

        assertTrue(first.install("shop.report") is Outcome.Ok)
        first.disable("shop.report")
        first.enable("shop.report")
        assertNotNull(firstTools.get("report.low_stock_summary"))

        // A new process: fresh registries, same persisted storage and compiled-in plugins.
        val secondTools = ToolRegistry()
        val second = registry(tools = secondTools, storage = storage)
        val secondDiscovery = PluginDiscovery(second, listOf(ShopReportPlugin(), SkillHelperPlugin()))
        secondDiscovery.registerAll()
        assertEquals(1, secondDiscovery.restore())

        val restored = secondTools.get("report.low_stock_summary")
        assertNotNull(restored)
        assertEquals("shop.report", restored?.manifest?.source)
        assertTrue(second.installed().single().enabled)
    }

    @Test
    fun `a plugin cannot register a tool name already owned by another source`() = runTest {
        val tools = ToolRegistry()
        tools.register(FakeTool("report.low_stock_summary"), toolManifest("report.low_stock_summary", source = "builtin"))
        val registry = registry(tools = tools)

        assertTrue(registry.install("shop.report") is Outcome.Ok)

        // The host rejects the conflicting id: the builtin owner keeps it.
        assertEquals("builtin", tools.get("report.low_stock_summary")?.manifest?.source)

        registry.uninstall("shop.report")

        // Uninstall only removes the plugin's own tools, never the builtin one.
        assertNotNull(tools.get("report.low_stock_summary"))
    }

    @Test
    fun `sample plugin manifests validate with zero errors`() {
        val shop = ShopReportPlugin().manifest
        val skill = SkillHelperPlugin().manifest

        assertEquals(emptyList<String>(), shop.validate())
        assertEquals(emptyList<String>(), skill.validate())
        assertEquals("shop.report", shop.id)
        assertEquals("گزارش فروشگاه", shop.name)
        assertEquals(listOf("tools.register"), shop.permissions)
        assertEquals(listOf("report.low_stock_summary"), shop.tools)
        assertEquals("skill.helper", skill.id)
        assertEquals("کمک‌مهارت‌ها", skill.name)
        assertEquals(listOf("skills.quick_list"), skill.tools)
    }

    @Test
    fun `shop report tool is low risk and returns a Persian string`() = runTest {
        val tools = ToolRegistry()
        val registry = registry(tools = tools)
        registry.install("shop.report")

        val registered = tools.get("report.low_stock_summary")
        assertNotNull(registered)
        assertEquals(RiskLevel.Low, registered?.manifest?.risk)

        val result = tools.execute("report.low_stock_summary", emptyArgs)

        assertTrue(!result.isError)
        assertTrue(result.content.contains("گزارش"))
        assertTrue(result.content.any { it in '\u0600'..'\u06FF' })
    }
}
