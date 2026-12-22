package ir.shopmanager.agent.runtime

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.ApprovalDecision
import ir.shopmanager.agent.ApprovalGate
import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.PendingApproval
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.Role
import ir.shopmanager.agent.ToolResult
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * JVM tests for the local runtime's port contract: the messages produced by a turn come back as
 * [TurnUpdate.MessageProduced] (so the caller can persist them), and the caller's history is not
 * mutated behind its back. A [MockWebServer] stands in for the model service.
 */
class LocalHarnessRuntimeTest {

    private lateinit var server: MockWebServer

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private val gate = object : ApprovalGate {
        override suspend fun request(approval: PendingApproval): ApprovalDecision = ApprovalDecision.ApproveOnce
    }

    /** One tool that always succeeds, so the loop makes a second model call after it. */
    private class EchoTool : AgentTool {
        override val name = "demo.echo"
        override val description = "ابزار آزمایشی"
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
        }

        override suspend fun execute(args: JsonObject): ToolResult = ToolResult("نتیجهٔ ابزار")
    }

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    private fun sse(vararg chunks: String): MockResponse {
        val body = chunks.joinToString("\n\n", postfix = "\n\n") { "data: $it" } + "data: [DONE]\n\n"
        return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)
    }

    private fun request(history: MutableList<ChatMessage>, tools: List<AgentTool>) = TurnRequest(
        baseUrl = baseUrl(),
        apiKey = "sk_test",
        model = "test-model",
        history = history,
        systemPrompt = "دستیار",
        tools = tools,
    )

    @Test
    fun `assistant reply and tool messages are reported to the sink and history stays untouched`() = runTest {
        // First model call: a tool call. Second: the final answer.
        server.enqueue(
            sse(
                """{"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_1","function":{"name":"demo.echo","arguments":"{}"}}]}}]}""",
            ),
        )
        server.enqueue(sse("""{"choices":[{"delta":{"content":"تمام شد"}}]}"""))

        val history = mutableListOf(ChatMessage(Role.User, "سلام"))
        val updates = mutableListOf<TurnUpdate>()
        val runtime = LocalHarnessRuntime(gate = gate, audit = null)

        runtime.runTurn(request(history, listOf(EchoTool())), TurnSink { updates += it })

        // The caller's history is the single source persisted by the chat screen: the runtime
        // must not add, trim or reorder it.
        assertEquals(listOf(ChatMessage(Role.User, "سلام")), history)

        val produced = updates.filterIsInstance<TurnUpdate.MessageProduced>().map { it.message }
        assertEquals(listOf(Role.Assistant, Role.Tool, Role.Assistant), produced.map { it.role })
        assertEquals(listOf("call_1"), produced[0].toolCalls.map { it.id })
        assertEquals("call_1", produced[1].toolCallId)
        assertEquals("نتیجهٔ ابزار", produced[1].content)
        assertEquals("تمام شد", produced[2].content)

        // Tool cards still pair start with finish, and the turn completes with the streamed text.
        assertEquals(listOf("demo.echo"), updates.filterIsInstance<TurnUpdate.ToolStarted>().map { it.name })
        assertEquals(listOf("demo.echo"), updates.filterIsInstance<TurnUpdate.ToolFinished>().map { it.name })
        assertEquals("تمام شد", updates.filterIsInstance<TurnUpdate.Completed>().single().finalText)
    }

    @Test
    fun `a failed model call is reported without producing an assistant message`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))

        val history = mutableListOf<ChatMessage>(ChatMessage(Role.User, "سلام"))
        val updates = mutableListOf<TurnUpdate>()
        val runtime = LocalHarnessRuntime(gate = gate, audit = null)

        runtime.runTurn(request(history, emptyList()), TurnSink { updates += it })

        assertTrue(updates.any { it is TurnUpdate.Failed })
        assertTrue(updates.none { it is TurnUpdate.MessageProduced || it is TurnUpdate.Completed })
        assertEquals(listOf(ChatMessage(Role.User, "سلام")), history)
    }
}
