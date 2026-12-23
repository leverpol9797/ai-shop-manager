package ir.shopmanager.agent

import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ProviderClientTest {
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

    private fun client() = OpenAiCompatibleClient()

    private fun baseUrl(): String = server.url("/").toString().trimEnd('/')

    @Test
    fun `streams text deltas and assembles a tool call split across chunks`() = runTest {
        val body = listOf(
            """data: {"choices":[{"delta":{"content":"سلام"}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"id":"call_abc","function":{"name":"products.search","arguments":"{\"query\":"}}]}}]}""",
            """data: {"choices":[{"delta":{"tool_calls":[{"index":0,"function":{"arguments":"\"کتانی\"}"}}]}}]}""",
            "data: [DONE]",
        ).joinToString("\n\n", postfix = "\n\n")
        server.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body))

        val events = client().chat(
            baseUrl = baseUrl(),
            apiKey = "sk_test",
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "موجودی کتانی چقدر است؟")),
            tools = emptyList(),
        ).toList()

        val deltas = events.filterIsInstance<ProviderEvent.TextDelta>()
        assertEquals(listOf("سلام"), deltas.map { it.text })

        val done = events.filterIsInstance<ProviderEvent.AssistantDone>().single()
        assertEquals("سلام", done.message.content)
        val call = done.message.toolCalls.single()
        assertEquals("call_abc", call.id)
        assertEquals("products.search", call.name)
        assertEquals("""{"query":"کتانی"}""", call.argumentsJson)
    }

    @Test
    fun `maps HTTP 401 to the Persian unauthorized failure`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401).setBody("""{"error":"unauthorized"}"""))

        val events = client().chat(
            baseUrl = baseUrl(),
            apiKey = "bad-key",
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
        ).toList()

        val failure = events.filterIsInstance<ProviderEvent.Failed>().single()
        assertEquals("کلید API سرویس مدل نامعتبر است.", failure.messageFa)
    }

    @Test
    fun `probe succeeds on 200 and fails on 404`() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[{"message":{"role":"assistant","content":"سلام"}}]}"""))
        val ok = client().probe(baseUrl(), "sk_test", "test-model")
        assertTrue(ok is ProviderEvent.AssistantDone)

        server.enqueue(MockResponse().setResponseCode(404))
        val failed = client().probe(baseUrl(), "sk_test", "test-model")
        assertTrue(failed is ProviderEvent.Failed)
        val message = (failed as ProviderEvent.Failed).messageFa
        assertTrue(message.contains("پیدا نشد"))
        assertTrue(message.contains("HTTP 404"))
    }

    @Test
    fun `listModels parses the data array and sorts the names`() = runTest {
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"model-b"},{"id":"model-a"}]}"""))

        val result = client().listModels(baseUrl(), "sk_test")

        assertTrue(result is Outcome.Ok)
        assertEquals(listOf("model-a", "model-b"), (result as Outcome.Ok).value)
    }

    @Test
    fun `accepts loopback base url and posts to v1 chat completions`() = runTest {
        server.enqueue(
            MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: [DONE]\n\n"),
        )

        client().chat(
            baseUrl = "http://localhost:${server.port}/v1",
            apiKey = "sk_test",
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
        ).toList()

        val request = server.takeRequest()
        assertEquals("/v1/chat/completions", request.path)
        assertEquals("Bearer sk_test", request.getHeader("Authorization"))
        assertEquals("text/event-stream", request.getHeader("Accept"))
    }
}
