@file:OptIn(cc.noharry.agent.spi.ExperimentalAgentRuntimeApi::class)

package ir.shopmanager.agent.runtime

import cc.noharry.agent.InputPart
import cc.noharry.agent.spi.ToolCallContext
import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import java.io.File
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** JVM tests for the KMP runtime adapter. No Android and no network are involved. */
class KmpAgentRuntimeTest {

    /** Minimal app tool: echoes its arguments or throws, so the adapter's mapping is observable. */
    private class FakeTool(
        override val name: String,
        override val description: String = "ابزار آزمایشی",
        private val result: ToolResult = ToolResult("ok"),
        private val body: (suspend (JsonObject) -> ToolResult)? = null,
    ) : AgentTool {
        var executions = 0
            private set

        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") { put("type", "string") }
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            executions++
            return body?.invoke(args) ?: result
        }
    }

    private fun context() = ToolCallContext(sessionId = "s-test", runId = "run-1", requestId = "turn-1")

    // --- ShopToolProvider -------------------------------------------------------------------

    @Test
    fun `listTools maps name description and schema from the app tool`() = runTest {
        val tool = FakeTool("products.search", description = "جستجوی محصولات")
        val provider = ShopToolProvider(listOf(tool, FakeTool("orders.recent")))

        val descriptors = provider.listTools()

        assertEquals(listOf("products.search", "orders.recent"), descriptors.map { it.name })
        assertEquals("جستجوی محصولات", descriptors.first().description)
        val schema = Json.parseToJsonElement(descriptors.first().inputSchemaJson).jsonObject
        assertEquals("object", schema["type"]?.jsonPrimitive?.content)
        assertTrue(schema["properties"]!!.jsonObject.containsKey("query"))
        assertEquals("shop", provider.providerId)
    }

    @Test
    fun `callTool success wraps the content and passes parsed arguments`() = runTest {
        val seen = mutableListOf<JsonObject>()
        val tool = FakeTool("demo") { args ->
            seen += args
            ToolResult("نتیجه: ${args["query"]?.jsonPrimitive?.content}")
        }
        val provider = ShopToolProvider(listOf(tool))

        val result = provider.callTool("demo", """{"query":"کتاب"}""", context())

        assertTrue(result.success)
        assertEquals("نتیجه: کتاب", Json.parseToJsonElement(result.resultJson).jsonObject["content"]?.jsonPrimitive?.content)
        assertEquals("کتاب", seen.single()["query"]?.jsonPrimitive?.content)
    }

    @Test
    fun `callTool maps an isError result to an unsuccessful call`() = runTest {
        val provider = ShopToolProvider(listOf(FakeTool("demo", result = ToolResult("پارامتر لازم است.", isError = true))))

        val result = provider.callTool("demo", "{}", context())

        assertFalse(result.success)
        assertEquals("پارامتر لازم است.", Json.parseToJsonElement(result.resultJson).jsonObject["content"]?.jsonPrimitive?.content)
    }

    @Test
    fun `callTool returns an error result for invalid JSON arguments without throwing`() = runTest {
        val tool = FakeTool("demo")
        val provider = ShopToolProvider(listOf(tool))

        val result = provider.callTool("demo", "not-json", context())

        assertFalse(result.success)
        assertTrue(Json.parseToJsonElement(result.resultJson).jsonObject["content"]!!.jsonPrimitive.content.contains("معتبر نیست"))
        assertEquals(0, tool.executions)
    }

    @Test
    fun `callTool maps a thrown exception to an unsuccessful result without throwing`() = runTest {
        val provider = ShopToolProvider(listOf(FakeTool("demo") { throw IllegalStateException("boom") }))

        val result = provider.callTool("demo", "{}", context())

        assertFalse(result.success)
        assertTrue(Json.parseToJsonElement(result.resultJson).jsonObject["content"]!!.jsonPrimitive.content.contains("boom"))
    }

    @Test
    fun `callTool rejects an unknown tool with a Persian message`() = runTest {
        val result = ShopToolProvider(emptyList()).callTool("missing", "{}", context())

        assertFalse(result.success)
        assertTrue(Json.parseToJsonElement(result.resultJson).jsonObject["content"]!!.jsonPrimitive.content.contains("ابزار ناشناخته"))
    }

    // --- KmpAgentRuntime --------------------------------------------------------------------

    @Test
    fun `engineId is the KMP runtime id`() {
        val dir = File(System.getProperty("java.io.tmpdir"), "kmp-agent-runtime-test-${System.nanoTime()}")
        try {
            val runtime = KmpAgentRuntime(dir, { "test-key" }, "https://example.invalid/v1", "test-model")
            assertEquals("kmp-agent-runtime", runtime.engineId)
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- subagent capability ----------------------------------------------------------------

    /**
     * The provider exposes exactly the five subagent tools. This is the contract the runtime's
     * ToolDispatcher registers in the model's tool list, so a rename in the pinned runtime shows
     * up here before the model silently loses a tool.
     */
    @Test
    fun `subagent tool provider exposes the five lifecycle tools`() = runTest {
        val host = NoopSubagentHost()
        val provider = cc.noharry.agent.kit.subagent.SubagentToolProvider(host, maxDepthOverride = 1, maxConcurrentOverride = 2)

        val names = provider.listTools().map { it.name }

        assertEquals(
            listOf("spawn_subagent", "await_subagent", "steer_subagent", "close_subagent", "list_subagents"),
            names,
        )
        assertEquals("subagent", provider.providerId)
    }

    /**
     * With the app's conservative settings a child cannot spawn a grandchild: the provider checks
     * the depth of the calling session and refuses a spawn from a session one level deep.
     */
    @Test
    fun `subagent depth 1 blocks a grandchild spawn`() = runTest {
        val provider = cc.noharry.agent.kit.subagent.SubagentToolProvider(NoopSubagentHost(), maxDepthOverride = 1)
        val parentCtx = context()
        val childCtx = ToolCallContext(sessionId = "s-test:sub-1", runId = "run-2", requestId = "turn-2")

        // The parent may spawn (the fake host accepts), but the child may not spawn again.
        val fromChild = provider.callTool("spawn_subagent", """{"prompt":"nested"}""", childCtx)

        assertFalse(fromChild.success)
        assertTrue(fromChild.resultJson.contains("MAX_SUBAGENT_DEPTH_EXCEEDED"))
        // Sanity: the same call from the parent is not blocked by depth.
        assertTrue(provider.callTool("spawn_subagent", """{"prompt":"ok"}""", parentCtx).success)
    }

    /**
     * Minimal host for the subagent tools. It records nothing: the tests above only exercise the
     * provider's own name list and depth guard, which run before any host call.
     */
    private class NoopSubagentHost : cc.noharry.agent.session.SubagentHost {
        override suspend fun spawnSubagent(
            parentSessionId: cc.noharry.agent.session.SessionId,
            callId: String,
            prompt: String,
            label: String?,
            options: cc.noharry.agent.TurnOptions,
            binding: cc.noharry.agent.session.TurnExecutionBinding?,
            parentTurnId: cc.noharry.agent.session.TurnId?,
            bindingFactory: (suspend (cc.noharry.agent.session.SessionId, cc.noharry.agent.session.TurnId?, cc.noharry.agent.session.SessionId, cc.noharry.agent.session.TurnId) -> cc.noharry.agent.session.TurnExecutionBinding?)?,
        ): cc.noharry.agent.session.SubagentSpawnOutcome =
            cc.noharry.agent.session.SubagentSpawnOutcome(
                cc.noharry.agent.session.SessionId("${parentSessionId.value}:sub-1"),
                "sub-1",
            )

        override suspend fun awaitSubagent(
            parentSessionId: cc.noharry.agent.session.SessionId,
            childSessionId: cc.noharry.agent.session.SessionId,
        ): cc.noharry.agent.session.SubagentWaitOutcome? = null

        // The spawn limit check counts active children before spawning.
        override suspend fun listSubagents(
            parentSessionId: cc.noharry.agent.session.SessionId,
        ): List<cc.noharry.agent.session.SubagentInfo> = emptyList()
    }

    /**
     * A child subagent turn has no user who could answer an approval, so its policy is
     * fail-closed: only the exact read-only tools it was given pass, everything else is denied.
     */
    @Test
    fun `child subagent policy allows only the tools it was given`() = runTest {
        val allowed = setOf("products.search", "orders.recent")

        assertEquals(
            cc.noharry.agent.session.ToolPolicyDecision.Allow,
            KmpAgentRuntime.childPolicyDecision("products.search", allowed),
        )
        val denied = KmpAgentRuntime.childPolicyDecision("products.update", allowed)
        assertTrue(denied is cc.noharry.agent.session.ToolPolicyDecision.Deny)
        assertEquals("SUBAGENT_READ_ONLY", (denied as cc.noharry.agent.session.ToolPolicyDecision.Deny).code)
        // Nothing is allowed when the child got no tools at all.
        assertTrue(
            KmpAgentRuntime.childPolicyDecision("products.search", emptySet())
                is cc.noharry.agent.session.ToolPolicyDecision.Deny,
        )
    }

    @Test
    fun `shutdown is idempotent and safe before the runtime is created`() = runTest {
        val dir = File(System.getProperty("java.io.tmpdir"), "kmp-agent-runtime-test-${System.nanoTime()}")
        try {
            val runtime = KmpAgentRuntime(dir, { "test-key" }, "https://example.invalid/v1", "test-model")

            runtime.shutdown()
            runtime.shutdown()
            runtime.close()

            assertFalse(dir.exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    // --- image attachment mapping -----------------------------------------------------------

    private fun runtime(dir: File) = KmpAgentRuntime(dir, { "test-key" }, "https://example.invalid/v1", "test-model")

    private fun withRuntime(block: (KmpAgentRuntime) -> Unit) {
        val dir = File(System.getProperty("java.io.tmpdir"), "kmp-agent-runtime-test-${System.nanoTime()}")
        try {
            block(runtime(dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun `png attachment becomes an image part with the same bytes`() = withRuntime { runtime ->
        val bytes = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 1, 2, 3)
        val part = runtime.run { ir.shopmanager.agent.MessageAttachment("image/png", bytes, "a.png").toInputPart() }

        assertTrue(part is InputPart.Image)
        part as InputPart.Image
        assertEquals("image/png", part.mimeType)
        assertTrue(bytes.contentEquals(part.bytes))
    }

    @Test
    fun `mime is canonicalized before it becomes an image part`() = withRuntime { runtime ->
        val bytes = byteArrayOf(1, 2, 3)
        val upper = runtime.run { ir.shopmanager.agent.MessageAttachment("IMAGE/PNG; charset=binary", bytes).toInputPart() }
        val jpg = runtime.run { ir.shopmanager.agent.MessageAttachment("image/jpg", bytes).toInputPart() }

        assertEquals("image/png", (upper as InputPart.Image).mimeType)
        assertEquals("image/jpeg", (jpg as InputPart.Image).mimeType)
    }

    @Test
    fun `unsupported image mime is rejected instead of being sent`() = withRuntime { runtime ->
        val gif = runtime.run { ir.shopmanager.agent.MessageAttachment("image/gif", byteArrayOf(1, 2, 3)).toInputPart() }

        assertNull(gif)
        assertTrue(
            AttachmentInputRules.imageRejectionMessage("image/gif", 3)!!.contains("پشتیبانی نمی‌شود"),
        )
    }

    @Test
    fun `empty or oversized image is rejected`() = withRuntime { runtime ->
        val empty = runtime.run { ir.shopmanager.agent.MessageAttachment("image/png", ByteArray(0)).toInputPart() }
        val oversized = runtime.run {
            ir.shopmanager.agent.MessageAttachment("image/png", ByteArray(AttachmentInputRules.MAX_MODEL_IMAGE_BYTES + 1)).toInputPart()
        }

        assertNull(empty)
        assertNull(oversized)
    }

    @Test
    fun `text attachment becomes a text part with a file header`() = withRuntime { runtime ->
        val part = runtime.run { ir.shopmanager.agent.MessageAttachment("text/plain", "سلام".toByteArray(), "notes.txt").toInputPart() }

        assertTrue(part is InputPart.Text)
        part as InputPart.Text
        assertTrue(part.text.contains("notes.txt"))
        assertTrue(part.text.contains("سلام"))
    }
}
