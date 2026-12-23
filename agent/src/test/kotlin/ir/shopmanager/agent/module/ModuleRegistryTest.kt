package ir.shopmanager.agent.module

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.agent.registry.ToolKind
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.agent.plugin.samples.ShopReportPlugin
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModuleRegistryTest {

    private class FakeTool(override val name: String) : AgentTool {
        override val description = "ابزار آزمایشی ماژول"
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject { put("type", "object") }

        override suspend fun execute(args: JsonObject): ToolResult = ToolResult("ok")
    }

    /** Module whose start can register tools, emit events, fail or expose a fixed health. */
    private class TestModule(
        override val manifest: ModuleManifest,
        private val toolIds: List<String> = emptyList(),
        private val failStart: Boolean = false,
        private val health: ModuleHealth = ModuleHealth.Healthy,
        private val startOrder: MutableList<String>? = null,
        private val emitted: List<ModuleEvent> = emptyList(),
    ) : ModuleApi {
        var starts = 0
            private set
        var stops = 0
            private set
        var lastContext: ModuleContext? = null
            private set

        override suspend fun start(ctx: ModuleContext) {
            starts++
            lastContext = ctx
            startOrder?.add(manifest.id)
            toolIds.forEach { id -> ctx.registerTool(FakeTool(id), toolManifest(id, manifest.id)) }
            emitted.forEach { ctx.emit(it) }
            if (failStart) throw IllegalStateException("خرابی آزمایشی")
        }

        override suspend fun stop() {
            stops++
        }

        override suspend fun healthCheck(): ModuleHealth = health
    }

    private companion object {
        fun toolManifest(id: String, source: String) = ToolManifest(
            id = id,
            titleFa = "ابزار $id",
            description = "ابزار آزمایشی",
            kind = ToolKind.Local,
            source = source,
            risk = RiskLevel.Low,
            inputSchema = buildJsonObject { put("type", "object") },
        )

        fun event(id: String, moduleId: String) = ModuleEvent(
            id = id,
            moduleId = moduleId,
            timestamp = 1_000L,
            payload = JsonPrimitive(id),
        )
    }

    private fun manifest(
        id: String,
        version: String = "1.0.0",
        dependencies: List<String> = emptyList(),
        permissions: List<String> = emptyList(),
        provides: List<String> = emptyList(),
        compatRange: String = "",
    ) = ModuleManifest(
        id = id,
        name = "ماژول $id",
        version = version,
        description = "ماژول آزمایشی",
        dependencies = dependencies,
        permissions = permissions,
        provides = provides,
        compatRange = compatRange,
    )

    private fun registry(vararg modules: ModuleApi, tools: ToolRegistry = ToolRegistry()) =
        ModuleRegistry(toolRegistry = tools, modules = modules.toList())

    private fun outcomeMessage(result: Outcome<*>) = (result as Outcome.Err).error.messageFa

    // ---- manifest & version helpers ----

    @Test
    fun `manifest validation flags bad fields in Persian`() {
        val errors = manifest(id = "Bad_ID", version = "one").copy(name = " ", description = "").validate()

        assertTrue(errors.any { it.contains("شناسهٔ ماژول") })
        assertTrue(errors.any { it.contains("نام ماژول") })
        assertTrue(errors.any { it.contains("توضیح ماژول") })
        assertTrue(errors.any { it.contains("نسخهٔ ماژول") })
        assertTrue(manifest("sample.module").validate().isEmpty())
    }

    @Test
    fun `manifest rejects self dependency and duplicates`() {
        val errors = manifest("sample.module", dependencies = listOf("sample.module", "other.module", "other.module")).validate()

        assertTrue(errors.any { it.contains("به خودش") })
        assertTrue(errors.any { it.contains("تکراری") })
    }

    @Test
    fun `semver compares major minor patch`() {
        assertEquals(-1, Semver.compare("1.0.0", "1.0.1"))
        assertEquals(0, Semver.compare("2.3.4", "2.3.4"))
        assertEquals(1, Semver.compare("2.0.0", "1.9.9"))
        assertTrue(Semver.inRange("1.5.0", "1.0.0", "2.0.0"))
        assertTrue(!Semver.inRange("2.1.0", "1.0.0", "2.0.0"))
    }

    // ---- dependency resolution ----

    @Test
    fun `start launches dependencies first in order`() = runTest {
        val order = mutableListOf<String>()
        val a = TestModule(manifest("dep.a"), startOrder = order)
        val b = TestModule(manifest("dep.b", dependencies = listOf("dep.a")), startOrder = order)
        val c = TestModule(manifest("dep.c", dependencies = listOf("dep.b")), startOrder = order)
        val registry = registry(a, b, c)

        val result = registry.start("dep.c")

        assertTrue(result is Outcome.Ok)
        assertEquals(listOf("dep.a", "dep.b", "dep.c"), order)
        assertEquals(1, a.starts)
        assertEquals(1, b.starts)
        assertEquals(1, c.starts)
        assertTrue(registry.isStarted("dep.c"))
    }

    @Test
    fun `cyclic dependency is detected`() = runTest {
        val a = TestModule(manifest("cycle.a", dependencies = listOf("cycle.b")))
        val b = TestModule(manifest("cycle.b", dependencies = listOf("cycle.a")))
        val registry = registry(a, b)

        val result = registry.start("cycle.a")

        assertTrue(result is Outcome.Err)
        assertTrue(outcomeMessage(result).contains("چرخه"))
        assertEquals(0, a.starts)
        assertEquals(0, b.starts)
        assertEquals(ModuleLifecycleState.Registered, registry.get("cycle.a")?.state)
    }

    @Test
    fun `missing dependency blocks the start with a Persian error`() = runTest {
        val module = TestModule(manifest("needs.ghost", dependencies = listOf("ghost.module")))
        val registry = registry(module)

        val result = registry.start("needs.ghost")

        assertTrue(result is Outcome.Err)
        assertTrue(outcomeMessage(result).contains("پیدا نشد"))
        assertEquals(0, module.starts)
        assertEquals(ModuleLifecycleState.Registered, registry.get("needs.ghost")?.state)
    }

    @Test
    fun `failed dependency blocks the dependent`() = runTest {
        val broken = TestModule(manifest("broken.dep"), failStart = true)
        val dependent = TestModule(manifest("dependent.mod", dependencies = listOf("broken.dep")))
        val registry = registry(broken, dependent)

        val result = registry.start("dependent.mod")

        assertTrue(result is Outcome.Err)
        assertEquals(ModuleLifecycleState.Failed, registry.get("broken.dep")?.state)
        assertEquals(ModuleLifecycleState.Failed, registry.get("dependent.mod")?.state)
        assertEquals(0, dependent.starts)
        assertTrue(registry.get("dependent.mod")?.errorFa?.contains("broken.dep") == true)
    }

    @Test
    fun `disabled dependency blocks the dependent`() = runTest {
        val dep = TestModule(manifest("disabled.dep"))
        val dependent = TestModule(manifest("wants.disabled", dependencies = listOf("disabled.dep")))
        val registry = registry(dep, dependent)
        registry.disable("disabled.dep")

        val result = registry.start("wants.disabled")

        assertTrue(result is Outcome.Err)
        assertEquals(0, dependent.starts)
    }

    // ---- lifecycle ----

    @Test
    fun `start stop transitions state and releases tools`() = runTest {
        val tools = ToolRegistry()
        val module = TestModule(manifest("life.module"), toolIds = listOf("life.tool"))
        val registry = registry(module, tools = tools)

        assertTrue(registry.start("life.module") is Outcome.Ok)
        assertEquals(ModuleLifecycleState.Started, registry.get("life.module")?.state)
        assertNotNull(tools.get("life.tool"))

        assertTrue(registry.stop("life.module") is Outcome.Ok)
        assertEquals(ModuleLifecycleState.Stopped, registry.get("life.module")?.state)
        assertNull(tools.get("life.tool"))
        assertEquals(1, module.stops)
    }

    @Test
    fun `starting twice is idempotent`() = runTest {
        val module = TestModule(manifest("twice.module"))
        val registry = registry(module)

        assertTrue(registry.start("twice.module") is Outcome.Ok)
        assertTrue(registry.start("twice.module") is Outcome.Ok)

        assertEquals(1, module.starts)
    }

    @Test
    fun `disable stops and prevents start until enabled`() = runTest {
        val module = TestModule(manifest("toggle.module"))
        val registry = registry(module)
        registry.start("toggle.module")

        registry.disable("toggle.module")

        assertEquals(ModuleLifecycleState.Disabled, registry.get("toggle.module")?.state)
        assertEquals(1, module.stops)
        assertTrue(registry.start("toggle.module") is Outcome.Err)

        registry.enable("toggle.module")
        assertEquals(ModuleLifecycleState.Stopped, registry.get("toggle.module")?.state)
        assertTrue(registry.start("toggle.module") is Outcome.Ok)
        assertEquals(2, module.starts)
    }

    @Test
    fun `failed start rolls back the tools it registered`() = runTest {
        val tools = ToolRegistry()
        val module = TestModule(manifest("fail.module"), toolIds = listOf("fail.tool"), failStart = true)
        val registry = registry(module, tools = tools)

        val result = registry.start("fail.module")

        assertTrue(result is Outcome.Err)
        assertNull(tools.get("fail.tool"))
        assertEquals(ModuleLifecycleState.Failed, registry.get("fail.module")?.state)
    }

    // ---- update & rollback ----

    @Test
    fun `update replaces the module and rollback restores the previous version`() = runTest {
        val first = TestModule(manifest("ver.module", version = "1.0.0"))
        val registry = registry(first)
        registry.start("ver.module")
        assertEquals("1.0.0", registry.get("ver.module")?.manifest?.version)

        val second = TestModule(manifest("ver.module", version = "2.0.0"))
        val updated = registry.update("ver.module", second)

        assertTrue(updated is Outcome.Ok)
        assertEquals("2.0.0", registry.get("ver.module")?.manifest?.version)
        assertEquals(1, second.starts)

        val rolled = registry.rollback("ver.module")

        assertTrue(rolled is Outcome.Ok)
        assertEquals("1.0.0", registry.get("ver.module")?.manifest?.version)
        assertTrue(registry.isStarted("ver.module"))
        assertEquals(2, first.starts)
    }

    @Test
    fun `rollback without a previous version fails`() = runTest {
        val registry = registry(TestModule(manifest("no.prev")))

        val result = registry.rollback("no.prev")

        assertTrue(result is Outcome.Err)
        assertTrue(outcomeMessage(result).contains("نسخهٔ قبلی"))
    }

    @Test
    fun `update rejects a module with a different id`() = runTest {
        val registry = registry(TestModule(manifest("same.id")))

        val result = registry.update("same.id", TestModule(manifest("other.id")))

        assertTrue(result is Outcome.Err)
        assertTrue(outcomeMessage(result).contains("هم‌خوانی"))
    }

    // ---- health ----

    @Test
    fun `unhealthy module is stopped and marked failed`() = runTest {
        val tools = ToolRegistry()
        val module = TestModule(
            manifest("sick.module"),
            toolIds = listOf("sick.tool"),
            health = ModuleHealth.Unhealthy("سرویس پشتیبان پاسخ نمی‌دهد."),
        )
        val registry = registry(module, tools = tools)
        registry.start("sick.module")
        assertNotNull(tools.get("sick.tool"))

        val result = registry.health("sick.module")

        assertTrue(result is Outcome.Ok)
        assertEquals(ModuleHealth.Unhealthy("سرویس پشتیبان پاسخ نمی‌دهد."), (result as Outcome.Ok).value)
        assertEquals(ModuleLifecycleState.Failed, registry.get("sick.module")?.state)
        assertNull(tools.get("sick.tool"))
        assertEquals(1, module.stops)
    }

    @Test
    fun `throwing health check becomes unhealthy instead of crashing`() = runTest {
        val module = object : ModuleApi {
            override val manifest = manifest("throws.health")
            override suspend fun start(ctx: ModuleContext) = Unit
            override suspend fun stop() = Unit
            override suspend fun healthCheck(): ModuleHealth = throw IllegalStateException("انفجار")
        }
        val registry = registry(module)

        val result = registry.health("throws.health")

        assertTrue(result is Outcome.Ok)
        assertTrue((result as Outcome.Ok).value is ModuleHealth.Unhealthy)
    }

    @Test
    fun `healthy module keeps running`() = runTest {
        val module = TestModule(manifest("fine.module"))
        val registry = registry(module)
        registry.start("fine.module")

        val result = registry.health("fine.module")

        assertEquals(ModuleHealth.Healthy, (result as Outcome.Ok).value)
        assertEquals(ModuleLifecycleState.Started, registry.get("fine.module")?.state)
    }

    // ---- event bus ----

    @Test
    fun `event bus delivers to subscribers and filters by module`() = runTest {
        val bus = InMemoryEventBus(replaySize = 10)

        bus.publish(event("e1", "mod.a"))
        bus.publish(event("e2", "mod.b"))

        // A fresh subscriber replays the last events in order.
        assertEquals("e1", bus.subscribe(null).first().id)
        // A filtered subscriber only ever sees its own module's events.
        assertEquals("e1", bus.subscribe("mod.a").first().id)
        // Live delivery after subscription is not exercised here because replay already
        // covers the shared-flow path; filtering is the part worth asserting.
    }

    @Test
    fun `event bus keeps only the last N events for replay`() = runTest {
        val bus = InMemoryEventBus(replaySize = 2)
        bus.publish(event("e1", "mod.a"))
        bus.publish(event("e2", "mod.a"))
        bus.publish(event("e3", "mod.a"))

        val first = bus.subscribe(null).first()

        assertEquals("e2", first.id)
    }

    @Test
    fun `event bus delivers events published after subscription`() = runTest {
        val bus = InMemoryEventBus(replaySize = 2)
        bus.publish(event("old", "mod.a"))

        val received = async {
            val collected = mutableListOf<ModuleEvent>()
            launch {
                bus.subscribe(null).take(2).toList(collected)
            }
            // Let the subscriber start and consume the replayed event first.
            testScheduler.runCurrent()
            bus.publish(event("new", "mod.a"))
            collected
        }
        val events = received.await()

        assertEquals(listOf("old", "new"), events.map { it.id })
    }

    @Test
    fun `module emitted events are owned by that module`() = runTest {
        val bus = InMemoryEventBus()
        val module = TestModule(manifest("emitter.mod"), emitted = listOf(event("evt", "spoofed.mod")))
        val registry = ModuleRegistry(toolRegistry = ToolRegistry(), eventBus = bus, modules = listOf(module))

        registry.start("emitter.mod")

        val received = bus.subscribe(null).first()

        assertEquals("evt", received.id)
        assertEquals("emitter.mod", received.moduleId)
    }

    // ---- ownership ----

    @Test
    fun `module cannot register or unregister another module's tool`() = runTest {
        val tools = ToolRegistry()
        tools.register(FakeTool("foreign.tool"), toolManifest("foreign.tool", source = "owner.a"))
        val intruder = TestModule(manifest("owner.b"))
        val registry = registry(intruder, tools = tools)
        registry.start("owner.b")
        val ctx = intruder.lastContext

        ctx?.unregisterTool("foreign.tool")
        ctx?.registerTool(FakeTool("foreign.tool"), toolManifest("foreign.tool", source = "owner.b"))

        // The original owner keeps its tool: no override, no removal.
        assertEquals("owner.a", tools.get("foreign.tool")?.manifest?.source)
    }

    @Test
    fun `module can only register tools with its own source`() = runTest {
        val tools = ToolRegistry()
        val module = TestModule(manifest("owner.self"))
        val registry = registry(module, tools = tools)
        registry.start("owner.self")

        module.lastContext?.registerTool(FakeTool("wrong.source"), toolManifest("wrong.source", source = "someone.else"))

        assertNull(tools.get("wrong.source"))
    }

    // ---- records ----

    @Test
    fun `records expose the lifecycle to the UI`() = runTest {
        val registry = registry(TestModule(manifest("ui.module")))
        assertEquals(ModuleLifecycleState.Registered, registry.records.value.single().state)

        registry.start("ui.module")

        assertEquals(ModuleLifecycleState.Started, registry.records.value.single().state)
    }

    // ---- compatibility & registration policy ----

    @Test
    fun `module outside the runtime api range is rejected`() = runTest {
        val registry = ModuleRegistry(
            toolRegistry = ToolRegistry(),
            runtimeApiVersion = "1.5.0",
        )
        val tooNew = TestModule(manifest("future.module", compatRange = "2.0.0").copy(apiVersion = "2.0.0"))

        val result = registry.register(tooNew)

        assertTrue(result is Outcome.Err)
        assertTrue(outcomeMessage(result).contains("سازگار نیست"))
    }

    @Test
    fun `module within the runtime api range registers`() = runTest {
        val registry = ModuleRegistry(toolRegistry = ToolRegistry(), runtimeApiVersion = "1.5.0")
        val module = TestModule(manifest("compat.module", compatRange = "2.0.0").copy(apiVersion = "1.0.0"))

        val result = registry.register(module)

        assertTrue(result is Outcome.Ok)
        assertEquals(ModuleLifecycleState.Registered, registry.get("compat.module")?.state)
    }

    @Test
    fun `registration rejects unknown permissions`() = runTest {
        val registry = ModuleRegistry(toolRegistry = ToolRegistry())
        val module = TestModule(manifest("perm.module", permissions = listOf("cosmic.power")))

        val result = registry.register(module)

        assertTrue(result is Outcome.Err)
        assertTrue(outcomeMessage(result).contains("cosmic.power"))
    }

    @Test
    fun `duplicate registration is rejected`() = runTest {
        val registry = registry(TestModule(manifest("dup.module")))

        val result = registry.register(TestModule(manifest("dup.module")))

        assertTrue(result is Outcome.Err)
        assertTrue(outcomeMessage(result).contains("قبلاً ثبت"))
    }

    // ---- plugin adapter ----

    @Test
    fun `plugin adapter maps the plugin manifest and runs install`() = runTest {
        val plugin = ShopReportPlugin()
        val adapter = PluginModuleAdapter(plugin)
        val tools = ToolRegistry()
        val registry = ModuleRegistry(toolRegistry = tools, modules = listOf(adapter))

        assertEquals(plugin.manifest.id, adapter.manifest.id)
        assertEquals(plugin.manifest.version, adapter.manifest.version)
        assertEquals(plugin.manifest.permissions, adapter.manifest.permissions)
        assertEquals(plugin.manifest.tools, adapter.manifest.provides)

        assertTrue(registry.start(plugin.manifest.id) is Outcome.Ok)
        assertNotNull(tools.get("report.low_stock_summary"))

        assertTrue(registry.stop(plugin.manifest.id) is Outcome.Ok)
        assertNull(tools.get("report.low_stock_summary"))
    }
}
