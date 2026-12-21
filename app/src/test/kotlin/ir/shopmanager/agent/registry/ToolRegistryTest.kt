package ir.shopmanager.agent.registry

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolRegistryTest {

    /** Counts executions so tests can prove the body ran (or never ran). */
    private class FakeTool(
        override val name: String,
        private val result: ToolResult = ToolResult("ok"),
        private val body: (suspend (JsonObject) -> ToolResult)? = null,
    ) : AgentTool {
        var executions = 0
            private set

        override val description = "ابزار آزمایشی"
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            executions++
            return body?.invoke(args) ?: result
        }
    }

    private fun manifest(
        id: String,
        source: String = "test",
        maxOutputBytes: Int = 32_768,
        timeoutMs: Long = 15_000,
    ) = ToolManifest(
        id = id,
        titleFa = "ابزار $id",
        description = "ابزار آزمایشی",
        kind = ToolKind.Local,
        source = source,
        risk = RiskLevel.Low,
        inputSchema = buildJsonObject { put("type", "object") },
        timeoutMs = timeoutMs,
        maxOutputBytes = maxOutputBytes,
    )

    private val emptyArgs = JsonObject(emptyMap())

    @Test
    fun `register get list and unregister`() {
        val registry = ToolRegistry()
        val tool = FakeTool("demo")
        registry.register(tool, manifest("demo"))

        assertEquals(listOf("demo"), registry.list().map { it.manifest.id })
        assertSame(tool, registry.get("demo")?.tool)

        registry.unregister("demo")

        assertNull(registry.get("demo"))
        assertTrue(registry.list().isEmpty())
    }

    @Test
    fun `execute applies the before hook block and the tool is not executed`() = runTest {
        val tool = FakeTool("demo")
        val blocker = ToolHook { event ->
            if (event is ToolHookEvent.BeforeTool) HookDecision.Block("اجازهٔ اجرا در این نشست داده نشده است.") else HookDecision.Continue
        }
        val registry = ToolRegistry(hooks = HookChain(listOf(blocker)))
        registry.register(tool, manifest("demo"))

        val result = registry.execute("demo", emptyArgs)

        assertTrue(result.isError)
        assertEquals("اجازهٔ اجرا در این نشست داده نشده است.", result.content)
        assertEquals(0, tool.executions)
    }

    @Test
    fun `hook timeout is fail-closed`() = runTest {
        val tool = FakeTool("demo")
        val slowHook = ToolHook {
            delay(60_000)
            HookDecision.Continue
        }
        val registry = ToolRegistry(hooks = HookChain(listOf(slowHook), perHookTimeoutMs = 1_000))
        registry.register(tool, manifest("demo"))

        val result = registry.execute("demo", emptyArgs)

        assertTrue(result.isError)
        assertTrue(result.content.contains("قلاب"))
        assertEquals(0, tool.executions)
    }

    @Test
    fun `after hook replace result replaces the tool result`() = runTest {
        val tool = FakeTool("demo", result = ToolResult("نتیجه اصلی"))
        val replacer = ToolHook { event ->
            if (event is ToolHookEvent.AfterTool) HookDecision.ReplaceResult(ToolResult("نتیجه جایگزین")) else HookDecision.Continue
        }
        val registry = ToolRegistry(hooks = HookChain(listOf(replacer)))
        registry.register(tool, manifest("demo"))

        val result = registry.execute("demo", emptyArgs)

        assertFalse(result.isError)
        assertEquals("نتیجه جایگزین", result.content)
        assertEquals(1, tool.executions)
    }

    @Test
    fun `output is truncated to maxOutputBytes with a marker`() = runTest {
        val long = "ب".repeat(500) // 2 bytes per code point in UTF-8 for this letter
        val tool = FakeTool("demo", result = ToolResult(long))
        val registry = ToolRegistry()
        registry.register(tool, manifest("demo", maxOutputBytes = 100))

        val result = registry.execute("demo", emptyArgs)

        assertFalse(result.isError)
        assertTrue(result.content.toByteArray(Charsets.UTF_8).size <= 100)
        assertTrue(result.content.contains("کوتاه شد"))
        assertTrue(result.content.startsWith("ب"))
    }

    @Test
    fun `tool timeout returns an error result`() = runTest {
        val tool = FakeTool("demo", body = {
            delay(60_000)
            ToolResult("دیر آمده")
        })
        val registry = ToolRegistry()
        registry.register(tool, manifest("demo", timeoutMs = 1_000))

        val result = registry.execute("demo", emptyArgs)

        assertTrue(result.isError)
        assertTrue(result.content.contains("زمان اجرای ابزار"))
        assertEquals(1, tool.executions)
    }

    @Test
    fun `duplicate registration replaces the tool`() {
        val first = FakeTool("demo")
        val second = FakeTool("demo")
        val registry = ToolRegistry()
        registry.register(first, manifest("demo", source = "owner"))

        registry.register(second, manifest("demo", source = "owner", maxOutputBytes = 64))

        assertEquals(1, registry.list().size)
        assertSame(second, registry.get("demo")?.tool)
        assertEquals(64, registry.get("demo")?.manifest?.maxOutputBytes)
        assertNotNull(registry.get("demo"))
    }
}
