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

/**
 * Relay routing and key failover on the real request paths: with a relay URL the provider host
 * is replaced but the path and the Authorization header stay; 401/403/429 retries the next key.
 */
class ProviderRelayTest {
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

    private fun relayUrl(): String = server.url("/").toString().trimEnd('/')

    private fun streamDone(): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: [DONE]\n\n")

    @Test
    fun `relay replaces the host but keeps the chat path and provider key`() = runTest {
        server.enqueue(streamDone())

        client().chat(
            baseUrl = "https://api.example.invalid/v1",
            apiKeys = listOf("sk_provider"),
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
            relayUrl = relayUrl(),
        ).toList()

        val request = server.takeRequest()
        assertEquals("/chat/completions", request.path)
        assertEquals("Bearer sk_provider", request.getHeader("Authorization"))
    }

    @Test
    fun `relay path prefix is kept when the relay url has one`() = runTest {
        server.enqueue(streamDone())

        client().chat(
            baseUrl = "https://api.example.invalid/v1",
            apiKeys = listOf("sk_provider"),
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
            relayUrl = relayUrl() + "/openai/v1",
        ).toList()

        assertEquals("/openai/v1/chat/completions", server.takeRequest().path)
    }

    @Test
    fun `blank relay keeps the provider base url`() = runTest {
        server.enqueue(streamDone())

        client().chat(
            baseUrl = relayUrl() + "/v1",
            apiKeys = listOf("sk_provider"),
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
            relayUrl = "   ",
        ).toList()

        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }

    @Test
    fun `a disabled relay in settings falls back to the provider host`() = runTest {
        server.enqueue(streamDone())

        // The switch is off: the stored URL survives in settings, but the effective relay is blank.
        val storedRelay = "https://relay.example.invalid"
        client().chat(
            baseUrl = relayUrl() + "/v1",
            apiKeys = listOf("sk_provider"),
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
            relayUrl = ir.shopmanager.data.local.effectiveRelayUrl(storedRelay, enabled = false),
        ).toList()

        assertEquals("/v1/chat/completions", server.takeRequest().path)
    }

    @Test
    fun `listModels goes through the relay too`() = runTest {
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"m1"}]}"""))

        val result = client().listModels("https://api.example.invalid/v1", listOf("sk_a"), relayUrl())

        assertTrue(result is Outcome.Ok)
        val request = server.takeRequest()
        assertEquals("/models", request.path)
        assertEquals("Bearer sk_a", request.getHeader("Authorization"))
    }

    @Test
    fun `probe goes through the relay too`() = runTest {
        server.enqueue(MockResponse().setBody("""{"choices":[]}"""))

        client().probe("https://api.example.invalid/v1", listOf("sk_a"), "test-model", relayUrl())

        assertEquals("/chat/completions", server.takeRequest().path)
    }

    @Test
    fun `chat retries the next key on 401`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(streamDone())

        val events = client().chat(
            baseUrl = relayUrl(),
            apiKeys = listOf("sk_bad", "sk_good"),
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
        ).toList()

        assertEquals("Bearer sk_bad", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer sk_good", server.takeRequest().getHeader("Authorization"))
        assertTrue(events.any { it is ProviderEvent.AssistantDone })
    }

    @Test
    fun `chat reports the last failure when every key is rejected`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        server.enqueue(MockResponse().setResponseCode(429))

        val events = client().chat(
            baseUrl = relayUrl(),
            apiKeys = listOf("sk_a", "sk_b"),
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
        ).toList()

        val failure = events.filterIsInstance<ProviderEvent.Failed>().single()
        assertEquals(ProviderErrors.httpCodeMessageFa(429), failure.messageFa)
        // Both keys were tried before giving up.
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `chat does not retry on a server error`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500))

        client().chat(
            baseUrl = relayUrl(),
            apiKeys = listOf("sk_a", "sk_b"),
            model = "test-model",
            messages = listOf(ChatMessage(Role.User, "سلام")),
            tools = emptyList(),
        ).toList()

        assertEquals(1, server.requestCount)
    }

    @Test
    fun `listModels falls over to the next key`() = runTest {
        server.enqueue(MockResponse().setResponseCode(403))
        server.enqueue(MockResponse().setBody("""{"data":[{"id":"m1"}]}"""))

        val result = client().listModels(relayUrl(), listOf("sk_a", "sk_b"))

        assertTrue(result is Outcome.Ok)
        assertEquals("Bearer sk_a", server.takeRequest().getHeader("Authorization"))
        assertEquals("Bearer sk_b", server.takeRequest().getHeader("Authorization"))
    }
}
