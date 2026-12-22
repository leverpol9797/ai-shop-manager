package ir.shopmanager.agent.plugin

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.agent.registry.ToolKind
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PluginRegistryTest {

    /** In-memory [PluginStorage] so persistence can be tested without touching the disk. */
    private class MemoryPluginStorage(initial: String? = null) : PluginStorage {
        var stored: String? = initial
            private set
        var writes = 0
            private set

        override fun read(): String? = stored

        override fun write(text: String) {
            stored = text
            writes++
        }
    }

    private class FakeTool(override val name: String) : AgentTool {
        override val description = "ابزار آزمایشی افزونه"
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject { put("type", "object") }

        override suspend fun execute(args: JsonObject): ToolResult = ToolResult("ok")
    }

    /** Plugin whose install can register tools, fail with an error, or throw. */
    private class TestPlugin(
        override val manifest: PluginManifest,
        private val toolIds: List<String> = emptyList(),
        private val failInstall: Boolean = false,
        private val throwOnInstall: Boolean = false,
    ) : Plugin {
        var installs = 0
            private set
        var uninstalls = 0
            private set

        override suspend fun install(context: PluginContext): Outcome<Unit> {
            installs++
            toolIds.forEach { id -> context.registerTool(FakeTool(id), toolManifest(id, manifest.id)) }
            if (throwOnInstall) throw IllegalStateException("خطای آزمایشی")
            return if (failInstall) {
                Outcome.Err(AppError.Unknown("نصب آزمایشی شکست خورد."))
            } else {
                Outcome.Ok(Unit)
            }
        }

        override suspend fun uninstall(context: PluginContext) {
            uninstalls++
        }
    }

    private companion object {
        /** Nested [FakeTool]/[TestPlugin] helpers can only reach companion members. */
        fun toolManifest(id: String, source: String) = ToolManifest(
            id = id,
            titleFa = "ابزار $id",
            description = "ابزار آزمایشی",
            kind = ToolKind.Plugin,
            source = source,
            risk = RiskLevel.Low,
            inputSchema = buildJsonObject { put("type", "object") },
        )
    }

    private fun pluginManifest(
        id: String = "sample.plugin",
        name: String = "افزونهٔ نمونه",
        version: String = "1.0.0",
        description: String = "افزونهٔ آزمایشی برای تست",
        minAppVersion: Int = 1,
        permissions: List<String> = emptyList(),
        tools: List<String> = emptyList(),
    ) = PluginManifest(
        id = id,
        name = name,
        version = version,
        description = description,
        minAppVersion = minAppVersion,
        permissions = permissions,
        tools = tools,
    )

    private fun registry(
        tools: ToolRegistry = ToolRegistry(),
        storage: PluginStorage? = null,
        plugins: List<Plugin>,
        appVersion: Int = 1,
        allowedPermissions: Set<String> = PluginRegistry.DEFAULT_PERMISSIONS,
    ): PluginRegistry = PluginRegistry(
        host = PluginHost(tools, appVersion),
        storage = storage,
        plugins = plugins,
        allowedPermissions = allowedPermissions,
    )

    @Test
    fun `install validates the manifest and rejects an invalid id`() = runTest {
        val tools = ToolRegistry()
        val plugin = TestPlugin(pluginManifest(id = "Bad_ID"), toolIds = listOf("demo.tool"))
        val registry = registry(tools = tools, plugins = listOf(plugin))

        val result = registry.install("Bad_ID")

        assertTrue(result is Outcome.Err)
        val message = (result as Outcome.Err).error.messageFa
        assertTrue(message.contains("شناسهٔ افزونه"))
        assertNull(tools.get("demo.tool"))
        assertTrue(registry.installed().isEmpty())
        assertEquals(0, plugin.installs)
    }

    @Test
    fun `manifest validation flags bad fields`() {
        val errors = pluginManifest(id = "ok.plugin", version = "one", name = " ", description = "").validate()

        assertTrue(errors.any { it.contains("نسخه") })
        assertTrue(errors.any { it.contains("نام") })
        assertTrue(errors.any { it.contains("توضیح") })
        assertTrue(pluginManifest().validate().isEmpty())
    }

    @Test
    fun `rejects a plugin requiring a newer app version`() = runTest {
        val tools = ToolRegistry()
        val plugin = TestPlugin(pluginManifest(minAppVersion = 5), toolIds = listOf("demo.tool"))
        val registry = registry(tools = tools, plugins = listOf(plugin), appVersion = 3)

        val result = registry.install("sample.plugin")

        assertTrue(result is Outcome.Err)
        assertTrue((result as Outcome.Err).error.messageFa.contains("به‌روزرسانی"))
        assertNull(tools.get("demo.tool"))
        assertTrue(registry.installed().isEmpty())
    }

    @Test
    fun `rejects unknown permissions`() = runTest {
        val tools = ToolRegistry()
        val plugin = TestPlugin(
            pluginManifest(permissions = listOf("network.http", "cosmic.power")),
            toolIds = listOf("demo.tool"),
        )
        val registry = registry(tools = tools, plugins = listOf(plugin))

        val result = registry.install("sample.plugin")

        assertTrue(result is Outcome.Err)
        val message = (result as Outcome.Err).error.messageFa
        assertTrue(message.contains("مجوزهای ناشناخته"))
        assertTrue(message.contains("cosmic.power"))
        assertNull(tools.get("demo.tool"))
        assertTrue(registry.installed().isEmpty())
    }

    @Test
    fun `install registers its tools and uninstall removes them`() = runTest {
        val tools = ToolRegistry()
        val plugin = TestPlugin(pluginManifest(), toolIds = listOf("demo.one", "demo.two"))
        val registry = registry(tools = tools, plugins = listOf(plugin))

        val installed = registry.install("sample.plugin")

        assertTrue(installed is Outcome.Ok)
        assertNotNull(tools.get("demo.one"))
        assertNotNull(tools.get("demo.two"))
        assertEquals(listOf("sample.plugin"), registry.installed().map { it.manifest.id })
        assertTrue(registry.installed().single().enabled)

        registry.uninstall("sample.plugin")

        assertNull(tools.get("demo.one"))
        assertNull(tools.get("demo.two"))
        assertTrue(registry.installed().isEmpty())
        assertEquals(1, plugin.uninstalls)
    }

    @Test
    fun `failed install rolls back already-registered tools`() = runTest {
        val tools = ToolRegistry()
        val failing = TestPlugin(pluginManifest(), toolIds = listOf("demo.one", "demo.two"), failInstall = true)
        val throwing = TestPlugin(pluginManifest(id = "other.plugin"), toolIds = listOf("other.one"), throwOnInstall = true)
        val registry = registry(tools = tools, plugins = listOf(failing, throwing))

        assertTrue(registry.install("sample.plugin") is Outcome.Err)
        assertTrue(registry.install("other.plugin") is Outcome.Err)

        assertNull(tools.get("demo.one"))
        assertNull(tools.get("demo.two"))
        assertNull(tools.get("other.one"))
        assertTrue(tools.list().isEmpty())
        assertTrue(registry.installed().isEmpty())
    }

    @Test
    fun `enable disable toggles tool registration`() = runTest {
        val tools = ToolRegistry()
        val plugin = TestPlugin(pluginManifest(), toolIds = listOf("demo.one"))
        val registry = registry(tools = tools, plugins = listOf(plugin))
        registry.install("sample.plugin")

        registry.disable("sample.plugin")

        assertNull(tools.get("demo.one"))
        assertFalse(registry.installed().single().enabled)

        registry.enable("sample.plugin")

        assertNotNull(tools.get("demo.one"))
        assertTrue(registry.installed().single().enabled)
        assertEquals(2, plugin.installs)
    }

    @Test
    fun `state persists through storage`() = runTest {
        val storage = MemoryPluginStorage()
        val plugin = TestPlugin(pluginManifest(), toolIds = listOf("demo.one"))
        val firstTools = ToolRegistry()
        registry(tools = firstTools, storage = storage, plugins = listOf(plugin)).install("sample.plugin")
        assertTrue(storage.writes > 0)

        // A new process: fresh registry and tool registry, same storage and same compiled-in plugin.
        val secondTools = ToolRegistry()
        val recreated = registry(tools = secondTools, storage = storage, plugins = listOf(plugin))

        val persisted = recreated.installed().single()
        assertEquals("sample.plugin", persisted.manifest.id)
        assertTrue(persisted.enabled)
        assertTrue(persisted.installedAt > 0)
        assertNull(secondTools.get("demo.one"))

        recreated.restoreEnabled()

        assertNotNull(secondTools.get("demo.one"))
        assertEquals(2, plugin.installs)
    }

    @Test
    fun `double install is idempotent`() = runTest {
        val tools = ToolRegistry()
        val plugin = TestPlugin(pluginManifest(), toolIds = listOf("demo.one"))
        val registry = registry(tools = tools, plugins = listOf(plugin))

        assertTrue(registry.install("sample.plugin") is Outcome.Ok)
        val second = registry.install("sample.plugin")

        assertTrue(second is Outcome.Ok)
        assertEquals(1, plugin.installs)
        assertEquals(1, registry.installed().size)
        assertEquals(1, tools.list().size)
    }

    @Test
    fun `plugin cannot replace a tool owned by another source`() = runTest {
        val tools = ToolRegistry()
        tools.register(FakeTool("demo.one"), toolManifest("demo.one", source = "builtin"))
        val plugin = TestPlugin(pluginManifest(), toolIds = listOf("demo.one"))
        val registry = registry(tools = tools, plugins = listOf(plugin))

        assertTrue(registry.install("sample.plugin") is Outcome.Ok)

        assertEquals("builtin", tools.get("demo.one")?.manifest?.source)

        registry.uninstall("sample.plugin")

        // Uninstall only removes the plugin's own tools, never the builtin one.
        assertNotNull(tools.get("demo.one"))
    }

    @Test
    fun `file storage round trips and stays inside its directory`() {
        val dir = Files.createTempDirectory("plugin-storage").toFile()
        try {
            val storage = FilePluginStorage(dir)
            assertNull(storage.read())

            storage.write("""{"version":1,"plugins":{}}""")

            assertEquals("""{"version":1,"plugins":{}}""", storage.read())
            assertTrue(java.io.File(dir, "plugins.json").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `unreadable state starts empty instead of crashing`() = runTest {
        val storage = MemoryPluginStorage(initial = "{not json")
        val registry = registry(storage = storage, plugins = listOf(TestPlugin(pluginManifest())))

        assertTrue(registry.installed().isEmpty())
        assertTrue(registry.discovered().isNotEmpty())
    }
}

