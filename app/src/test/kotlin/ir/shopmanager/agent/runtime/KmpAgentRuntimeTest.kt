package ir.shopmanager.agent.runtime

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
}
