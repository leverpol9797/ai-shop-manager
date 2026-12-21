package ir.shopmanager.agent.mcp

import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class McpClientTest {
    private lateinit var server: MockWebServer
    private val json = Json { ignoreUnknownKeys = true }

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    private fun client(headers: Map<String, String> = emptyMap()) =
        McpClient(baseUrl = server.url("/mcp").toString(), headers = { headers })

    private fun jsonResponse(body: String, code: Int = 200, sessionId: String? = null) = MockResponse()
        .setResponseCode(code)
        .setHeader("Content-Type", "application/json")
        .apply { sessionId?.let { setHeader("Mcp-Session-Id", it) } }
        .setBody(body)

    private fun initializeResponse(id: Long = 1, protocolVersion: String = "2025-06-18") =
        """{"jsonrpc":"2.0","id":$id,"result":{"protocolVersion":"$protocolVersion","capabilities":{"tools":{}},"serverInfo":{"name":"demo-server","version":"1.2.3"}}}"""

    private suspend fun initializedClient(c: McpClient): McpClient {
        server.enqueue(jsonResponse(initializeResponse(), sessionId = "sess-123"))
        server.enqueue(MockResponse().setResponseCode(202))
        val result = c.initialize()
        assertTrue(result is Outcome.Ok)
        return c
    }

    @Test
    fun `initialize handshake sends session id back on next request`() = runTest {
        val c = initializedClient(client(headers = mapOf("Authorization" to "Bearer test-token")))
        server.enqueue(jsonResponse("""{"jsonrpc":"2.0","id":2,"result":{"tools":[]}}"""))

        val tools = c.listTools()
        assertTrue(tools is Outcome.Ok)
        assertTrue((tools as Outcome.Ok).value.isEmpty())

        val initRequest = server.takeRequest()
        assertEquals("POST", initRequest.method)
        assertEquals("/mcp", initRequest.path)
        assertEquals("Bearer test-token", initRequest.getHeader("Authorization"))
        assertEquals("application/json, text/event-stream", initRequest.getHeader("Accept"))
        assertNull(initRequest.getHeader("Mcp-Session-Id"))
        val initBody = json.parseToJsonElement(initRequest.body.readUtf8()).jsonObject
        assertEquals("initialize", initBody["method"]?.jsonPrimitive?.content)
        val params = initBody["params"]!!.jsonObject
        assertEquals("2025-06-18", params["protocolVersion"]?.jsonPrimitive?.content)
        assertEquals("shopmanager", params["clientInfo"]!!.jsonObject["name"]?.jsonPrimitive?.content)

        // The notification sent right after initialize is a 202 with no body.
        val notification = server.takeRequest()
        assertEquals("notifications/initialized", json.parseToJsonElement(notification.body.readUtf8()).jsonObject["method"]?.jsonPrimitive?.content)

        // The session id from the server is echoed on the next request.
        val listRequest = server.takeRequest()
        assertEquals("sess-123", listRequest.getHeader("Mcp-Session-Id"))
        assertEquals("2025-06-18", listRequest.getHeader("MCP-Protocol-Version"))
    }

    @Test
    fun `initialize parses server info and negotiates protocol version`() = runTest {
        server.enqueue(jsonResponse(initializeResponse(protocolVersion = "2025-03-26")))
        server.enqueue(MockResponse().setResponseCode(202))
        val result = client().initialize()
        assertTrue(result is Outcome.Ok)
        val info = (result as Outcome.Ok).value
        assertEquals("demo-server", info.name)
        assertEquals("1.2.3", info.version)
        assertEquals("2025-03-26", info.protocolVersion)
    }

    @Test
    fun `tools list parses entries and follows cursor pagination`() = runTest {
        val c = initializedClient(client())
        server.enqueue(
            jsonResponse(
                """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"echo","title":"Echo","description":"Echoes text","inputSchema":{"type":"object","properties":{"text":{"type":"string"}}}}],"nextCursor":"page-2"}}""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """{"jsonrpc":"2.0","id":3,"result":{"tools":[{"name":"add","inputSchema":{"type":"object","properties":{}}}]}}""",
            ),
        )

        val result = c.listTools()
        assertTrue(result is Outcome.Ok)
        val tools = (result as Outcome.Ok).value
        assertEquals(listOf("echo", "add"), tools.map { it.name })
        assertEquals("Echo", tools[0].title)
        assertEquals("Echoes text", tools[0].description)
        assertEquals("string", tools[0].inputSchema["properties"]!!.jsonObject["text"]!!.jsonObject["type"]?.jsonPrimitive?.content)

        server.takeRequest() // initialize
        server.takeRequest() // notifications/initialized
        server.takeRequest() // first page
        val secondPage = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("page-2", secondPage["params"]!!.jsonObject["cursor"]?.jsonPrimitive?.content)
    }

    @Test
    fun `agent tools are namespaced and always medium risk`() = runTest {
        val c = initializedClient(client())
        server.enqueue(
            jsonResponse(
                """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"echo","description":"Echoes text","inputSchema":{"type":"object","properties":{}}}]}}""",
            ),
        )

        val loaded = McpAgentTools(c, serverId = "demo").load()
        assertTrue(loaded is Outcome.Ok)
        val tool = (loaded as Outcome.Ok).value.single()
        assertEquals("demo__echo", tool.name)
        assertEquals(RiskLevel.Medium, tool.risk)
        assertTrue(tool.description.contains("MCP"))
        assertTrue(tool.description.contains("untrusted"))
        assertEquals("object", tool.parameters["type"]?.jsonPrimitive?.content)
    }

    @Test
    fun `tools call returns text content and maps isError`() = runTest {
        val c = initializedClient(client())
        server.enqueue(
            jsonResponse(
                """{"jsonrpc":"2.0","id":2,"result":{"content":[{"type":"text","text":"نمونه خروجی"},{"type":"text","text":"خط دوم"}],"isError":false}}""",
            ),
        )
        server.enqueue(
            jsonResponse(
                """{"jsonrpc":"2.0","id":3,"result":{"content":[{"type":"text","text":"ابزار شکست خورد"}],"isError":true,"structuredContent":{"code":"E_TOOL"}}}""",
            ),
        )

        val ok = c.callTool("echo", buildJsonObject { put("text", "سلام") })
        assertTrue(ok is Outcome.Ok)
        val okResult = (ok as Outcome.Ok).value
        assertEquals("نمونه خروجی\nخط دوم", okResult.contentText)
        assertFalse(okResult.isError)

        val failed = c.callTool("echo", JsonObject(emptyMap()))
        assertTrue(failed is Outcome.Ok)
        val failedResult = (failed as Outcome.Ok).value
        assertEquals("ابزار شکست خورد", failedResult.contentText)
        assertTrue(failedResult.isError)
        assertEquals("E_TOOL", failedResult.structured?.jsonObject?.get("code")?.jsonPrimitive?.content)

        server.takeRequest() // initialize
        server.takeRequest() // notifications/initialized
        val call = json.parseToJsonElement(server.takeRequest().body.readUtf8()).jsonObject
        assertEquals("tools/call", call["method"]?.jsonPrimitive?.content)
        assertEquals("echo", call["params"]!!.jsonObject["name"]?.jsonPrimitive?.content)
        assertEquals("سلام", call["params"]!!.jsonObject["arguments"]!!.jsonObject["text"]?.jsonPrimitive?.content)
    }

    @Test
    fun `parses SSE responses until the matching id arrives`() = runTest {
        val c = initializedClient(client())
        server.enqueue(
            MockResponse()
                .setHeader("Content-Type", "text/event-stream")
                .setBody(
                    "event: message\n" +
                        "data: {\"jsonrpc\":\"2.0\",\"method\":\"notifications/message\",\"params\":{\"level\":\"info\"}}\n" +
                        "\n" +
                        "data: {\"jsonrpc\":\"2.0\",\"id\":99,\"result\":{\"tools\":[]}}\n" +
                        "\n" +
                        "data: {\"jsonrpc\":\"2.0\",\"id\":2,\"result\":{\"tools\":[{\"name\":\"sse_tool\",\"inputSchema\":{\"type\":\"object\"}}]}}\n" +
                        "\n",
                ),
        )

        val result = c.listTools()
        assertTrue(result is Outcome.Ok)
        assertEquals("sse_tool", (result as Outcome.Ok).value.single().name)
    }

    @Test
    fun `JSON-RPC error maps to Persian error message`() = runTest {
        val c = initializedClient(client())
        server.enqueue(
            jsonResponse("""{"jsonrpc":"2.0","id":2,"error":{"code":-32602,"message":"Invalid params"}}"""),
        )

        val result = c.callTool("echo", JsonObject(emptyMap()))
        assertTrue(result is Outcome.Err)
        val error = (result as Outcome.Err).error
        assertTrue(error is AppError.Parse)
        assertTrue(error.messageFa.contains("پارامتر"))
        assertTrue(error.messageFa.contains("Invalid params"))
    }

    @Test
    fun `401 maps to unauthorized`() = runTest {
        server.enqueue(MockResponse().setResponseCode(401))
        val result = client().initialize()
        assertTrue(result is Outcome.Err)
        assertTrue((result as Outcome.Err).error is AppError.Unauthorized)
    }

    @Test
    fun `ping succeeds on empty result`() = runTest {
        val c = initializedClient(client())
        server.enqueue(jsonResponse("""{"jsonrpc":"2.0","id":2,"result":{}}"""))
        val result = c.ping()
        assertTrue(result is Outcome.Ok)
    }
}
