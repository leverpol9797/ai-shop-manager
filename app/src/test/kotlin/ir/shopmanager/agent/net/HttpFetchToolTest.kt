package ir.shopmanager.agent.net

import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class HttpFetchToolTest {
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

    private fun urlArgs(url: String): JsonObject = buildJsonObject { put("url", url) }

    private fun tool(
        maxBytes: Int = 65_536,
        allowPrivateHosts: Boolean = true,
    ) = HttpFetchTool(
        client = OkHttpClient(),
        logger = null,
        maxBytes = maxBytes,
        allowPrivateHosts = allowPrivateHosts,
    )

    @Test
    fun `fetch returns body and status line for 200`() = runTest {
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/html; charset=utf-8")
                .setBody("<html>سلام دنیا</html>"),
        )

        val result = tool().execute(urlArgs(server.url("/page").toString()))

        assertFalse(result.isError)
        assertTrue(result.content.startsWith("HTTP 200"))
        assertTrue(result.content.contains("text/html; charset=utf-8"))
        assertTrue(result.content.contains("<html>سلام دنیا</html>"))

        val request = server.takeRequest()
        assertEquals("GET", request.method)
        assertEquals("ShopManager/0.1 (Android)", request.getHeader("User-Agent"))
        assertEquals("text/html,application/json,text/plain", request.getHeader("Accept"))
    }

    @Test
    fun `non-2xx maps to isError`() = runTest {
        server.enqueue(MockResponse().setResponseCode(500).setBody("boom"))

        val result = tool().execute(urlArgs(server.url("/fail").toString()))

        assertTrue(result.isError)
        assertTrue(result.content.contains("500"))
    }

    @Test
    fun `body is truncated to maxBytes with a marker`() = runTest {
        val body = "0123456789" + "ABCDEFGHIJ"
        server.enqueue(MockResponse().setBody(body))

        val result = tool(maxBytes = 10).execute(urlArgs(server.url("/big").toString()))

        assertFalse(result.isError)
        assertTrue(result.content.contains("0123456789"))
        assertFalse(result.content.contains("ABCDEFGHIJ"))
        assertTrue(result.content.contains("بریده شد"))
    }

    @Test
    fun `private or loopback host is rejected when allowPrivateHosts is false`() = runTest {
        server.enqueue(MockResponse().setBody("should never be served"))
        val localhostUrl = "http://localhost:${server.port}/secret"

        val result = tool(allowPrivateHosts = false).execute(urlArgs(localhostUrl))

        assertTrue(result.isError)
        assertTrue(result.content.contains("localhost"))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `loopback is allowed when allowPrivateHosts is true`() = runTest {
        server.enqueue(MockResponse().setBody("ok from mock server"))

        val result = tool(allowPrivateHosts = true).execute(urlArgs(server.url("/local").toString()))

        assertFalse(result.isError)
        assertTrue(result.content.contains("ok from mock server"))
        assertEquals(1, server.requestCount)
    }
}

class JsonToolTest {
    private val tool = JsonTool()

    private fun args(json: String, path: String): JsonObject = buildJsonObject {
        put("json", json)
        put("path", path)
    }

    @Test
    fun `json query navigates nested objects and arrays`() = runTest {
        val document = """{"shop":{"products":[{"name":"کتانی","price":450000},{"name":"کلاه","price":120000}]}}"""

        val second = tool.execute(args(document, "shop.products[1].name"))
        assertFalse(second.isError)
        assertTrue(second.content.contains("کلاه"))

        val price = tool.execute(args(document, "shop.products[0].price"))
        assertFalse(price.isError)
        assertTrue(price.content.contains("450000"))

        val array = tool.execute(args(document, "shop.products"))
        assertFalse(array.isError)
        assertTrue(array.content.contains("کتانی"))
        assertTrue(array.content.contains("کلاه"))
    }

    @Test
    fun `json query invalid JSON returns isError`() = runTest {
        val result = tool.execute(args("{not valid json", "a.b"))

        assertTrue(result.isError)
        assertTrue(result.content.contains("JSON"))
    }

    @Test
    fun `json query missing path returns isError`() = runTest {
        val document = """{"a":{"b":[1,2]}}"""

        val missingField = tool.execute(args(document, "a.zzz"))
        assertTrue(missingField.isError)
        assertTrue(missingField.content.contains("a.zzz"))

        val outOfRange = tool.execute(args(document, "a.b[5]"))
        assertTrue(outOfRange.isError)

        val throughScalar = tool.execute(args(document, "a.b[0].c"))
        assertTrue(throughScalar.isError)
    }
}
