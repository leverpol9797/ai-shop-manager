package ir.shopmanager.agent.runtime

import cc.noharry.agent.transport.HttpRequest
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

/**
 * A pooled keep-alive connection the peer already closed must not fail the turn: OkHttp retries
 * the request once on a fresh connection. This is the common failure with a local relay, where
 * the first turn works and the next one fails instantly until the user taps retry.
 */
class RetryingHttpTransportTest {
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

    private fun post(body: String = """{"model":"m"}""") = HttpRequest(
        method = "POST",
        url = server.url("/v1/chat/completions").toString(),
        headers = mapOf("Content-Type" to "application/json"),
        body = body.encodeToByteArray(),
    )

    @Test
    fun `a stale pooled connection is retried on a fresh one`() = runTest {
        val transport = RetryingHttpTransport()
        // First call succeeds and keeps the connection in the pool.
        server.enqueue(MockResponse().setBody("first"))
        assertEquals("first", transport.execute(post()).body.decodeToString())
        // The peer closes that pooled connection after reading the next request.
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.DISCONNECT_AFTER_REQUEST))
        server.enqueue(MockResponse().setBody("second"))

        val response = transport.execute(post())

        assertEquals(200, response.statusCode)
        assertEquals("second", response.body.decodeToString())
    }

    @Test
    fun `a successful response is not retried`() = runTest {
        server.enqueue(MockResponse().setBody("first"))
        server.enqueue(MockResponse().setBody("second"))

        val response = RetryingHttpTransport().execute(post())

        assertEquals("first", response.body.decodeToString())
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `an error status is returned to the caller, not retried`() = runTest {
        server.enqueue(MockResponse().setResponseCode(429).setBody("slow down"))
        server.enqueue(MockResponse().setBody("should not be used"))

        val response = RetryingHttpTransport().execute(post())

        assertEquals(429, response.statusCode)
        assertEquals(1, server.requestCount)
    }
}
