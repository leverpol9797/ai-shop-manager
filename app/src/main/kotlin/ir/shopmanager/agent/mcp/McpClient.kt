package ir.shopmanager.agent.mcp

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.ResponseBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Minimal MCP client speaking JSON-RPC 2.0 over Streamable HTTP (POST only).
 *
 * Each request is one HTTP POST; the server answers either with a plain JSON body or an
 * SSE stream (`text/event-stream`) from which the response matching our request id is taken.
 * The `Mcp-Session-Id` header returned by the server is captured and resent on every later
 * request, and `MCP-Protocol-Version` is sent once initialization has completed.
 *
 * The client is meant to be used sequentially per server (as the agent loop does): the
 * session fields are volatile and the request id counter is atomic, but two overlapping
 * `initialize` calls would still open two sessions.
 */
class McpClient(
    baseUrl: String,
    private val headers: () -> Map<String, String>,
    private val httpClient: OkHttpClient = defaultClient(),
    private val logger: AppLogger? = null,
    private val maxPages: Int = MAX_PAGES,
    private val maxSseLines: Int = MAX_SSE_LINES,
) : ir.shopmanager.data.local.McpConnection {
    private val endpoint: String = normalizeBaseUrl(baseUrl)
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val nextId = AtomicLong(1)
    private val activeCalls: MutableSet<Call> = CopyOnWriteArraySet()

    @Volatile
    private var sessionId: String? = null

    @Volatile
    private var protocolVersion: String = PROTOCOL_VERSION

    @Volatile
    private var initialized: Boolean = false

    @Volatile
    private var closed: Boolean = false

    /** Performs the MCP handshake: `initialize`, then the `notifications/initialized` notification. */
    override suspend fun initialize(): Outcome<ir.shopmanager.data.local.McpServerSummary> {
        val params = buildJsonObject {
            put("protocolVersion", PROTOCOL_VERSION)
            putJsonObject("capabilities") {}
            putJsonObject("clientInfo") {
                put("name", CLIENT_NAME)
                put("version", CLIENT_VERSION)
            }
        }
        val result = when (val r = rpc("initialize", params)) {
            is Outcome.Err -> return r
            is Outcome.Ok -> r.value as? JsonObject
                ?: return Outcome.Err(AppError.Parse("پاسخ initialize سرور MCP قابل خواندن نبود."))
        }
        val serverVersion = result["protocolVersion"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: PROTOCOL_VERSION
        if (serverVersion != PROTOCOL_VERSION) {
            logger?.w("MCP", "server speaks protocol $serverVersion, client sent $PROTOCOL_VERSION")
        }
        protocolVersion = serverVersion
        initialized = true
        val serverInfo = result["serverInfo"] as? JsonObject
        val info = McpServerInfo(
            name = serverInfo?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty(),
            version = serverInfo?.get("version")?.jsonPrimitive?.contentOrNull.orEmpty(),
            protocolVersion = serverVersion,
        )
        return when (val n = notify("notifications/initialized")) {
            is Outcome.Err -> n
            is Outcome.Ok -> Outcome.Ok(
                ir.shopmanager.data.local.McpServerSummary(info.name, info.version, info.protocolVersion),
            )
        }
    }

    /** Names of the listed tools, for the data layer's connection contract. */
    override suspend fun toolNames(): List<String> = when (val listed = listTools()) {
        is Outcome.Ok -> listed.value.map { it.name }
        is Outcome.Err -> emptyList()
    }

    /** Lists every tool, following `nextCursor` pagination up to a bounded number of pages. */
    suspend fun listTools(): Outcome<List<McpToolInfo>> {
        val tools = mutableListOf<McpToolInfo>()
        var cursor: String? = null
        var pages = 0
        while (true) {
            val params = cursor?.let { c -> buildJsonObject { put("cursor", c) } }
            val result = when (val r = rpc("tools/list", params)) {
                is Outcome.Err -> return r
                is Outcome.Ok -> r.value as? JsonObject
                    ?: return Outcome.Err(AppError.Parse("فهرست ابزارهای MCP قابل خواندن نبود."))
            }
            (result["tools"] as? JsonArray)?.forEach { element -> toToolInfo(element)?.let(tools::add) }
            cursor = result["nextCursor"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            pages++
            if (cursor == null) break
            if (pages >= maxPages) {
                logger?.w("MCP", "tools/list stopped after $maxPages pages")
                break
            }
        }
        return Outcome.Ok(tools)
    }

    /** Calls one tool; text content blocks are joined with newlines for the model. */
    suspend fun callTool(name: String, arguments: JsonObject): Outcome<McpCallResult> {
        if (name.isBlank()) return Outcome.Err(AppError.Unknown("نام ابزار MCP خالی است."))
        val params = buildJsonObject {
            put("name", name)
            put("arguments", arguments)
        }
        val result = when (val r = rpc("tools/call", params)) {
            is Outcome.Err -> return r
            is Outcome.Ok -> r.value as? JsonObject
                ?: return Outcome.Err(AppError.Parse("پاسخ ابزار MCP قابل خواندن نبود."))
        }
        val isError = result["isError"]?.jsonPrimitive?.booleanOrNull ?: false
        val text = (result["content"] as? JsonArray)
            ?.mapNotNull { block -> contentText(block) }
            ?.filter { it.isNotEmpty() }
            ?.joinToString("\n")
            .orEmpty()
        val structured = result["structuredContent"]?.takeIf { it !is JsonNull }
        val contentText = text.ifBlank {
            when {
                structured != null -> structured.toString()
                isError -> "ابزار MCP خطا برگرداند."
                else -> "ابزار MCP پاسخی متنی نداد."
            }
        }
        return Outcome.Ok(McpCallResult(contentText = contentText, isError = isError, structured = structured))
    }

    suspend fun ping(): Outcome<Unit> = when (val r = rpc("ping")) {
        is Outcome.Err -> r
        is Outcome.Ok -> Outcome.Ok(Unit)
    }

    /** Marks the client closed and cancels in-flight calls. Safe to call more than once. */
    override fun close() {
        closed = true
        val calls = activeCalls.toList()
        activeCalls.clear()
        calls.forEach { call -> runCatching { call.cancel() } }
    }

    // ---- transport ----

    private suspend fun rpc(method: String, params: JsonObject? = null): Outcome<JsonElement> {
        val id = nextId.getAndIncrement()
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("id", id)
            put("method", method)
            if (params != null) put("params", params)
        }
        return when (val r = exchange(payload, expectId = id)) {
            is Outcome.Err -> r
            is Outcome.Ok -> {
                val message = r.value ?: return Outcome.Err(AppError.Parse("پاسخ سرور MCP خالی بود."))
                val error = message["error"] as? JsonObject
                if (error != null) Outcome.Err(rpcError(error)) else Outcome.Ok(message["result"] ?: JsonNull)
            }
        }
    }

    private suspend fun notify(method: String, params: JsonObject? = null): Outcome<Unit> {
        val payload = buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", method)
            if (params != null) put("params", params)
        }
        return when (val r = exchange(payload, expectId = null)) {
            is Outcome.Err -> r
            is Outcome.Ok -> Outcome.Ok(Unit)
        }
    }

    /**
     * Sends one JSON-RPC message and, when [expectId] is set, waits for the response with that id.
     * Returns the matching response message, or null for notifications (HTTP 202 is a success).
     */
    private suspend fun exchange(payload: JsonObject, expectId: Long?): Outcome<JsonObject?> = withContext(Dispatchers.IO) {
        if (closed) return@withContext Outcome.Err(AppError.Unknown(CLOSED_MESSAGE))
        val url = endpoint.toHttpUrlOrNull()
            ?: return@withContext Outcome.Err(AppError.InvalidUrl(INVALID_URL_MESSAGE))
        val extraHeaders = runCatching { headers() }.getOrDefault(emptyMap())
        val builder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .header("Accept", ACCEPT)
        extraHeaders.forEach { (key, value) -> if (key.isNotBlank()) builder.header(key, value) }
        sessionId?.let { builder.header(SESSION_HEADER, it) }
        if (initialized) builder.header(PROTOCOL_HEADER, protocolVersion)
        val call = httpClient.newCall(builder.build())
        activeCalls.add(call)
        try {
            call.execute().use { response ->
                response.header(SESSION_HEADER)?.takeIf { it.isNotBlank() }?.let { sessionId = it }
                logger?.d("MCP", "POST ${url.host}${url.encodedPath} -> ${response.code}")
                when {
                    !response.isSuccessful -> {
                        logger?.w("MCP", "HTTP ${response.code} from ${url.host}")
                        Outcome.Err(httpError(response.code))
                    }
                    expectId == null -> {
                        // Notifications: 202 Accepted (or any 2xx) means the server took it.
                        response.body?.string()
                        Outcome.Ok(null)
                    }
                    response.code == 202 -> Outcome.Err(AppError.Parse("سرور MCP درخواست را پذیرفت ولی پاسخی نفرستاد."))
                    else -> {
                        val message = readResponse(response, expectId)
                        if (message == null) Outcome.Err(AppError.Parse()) else Outcome.Ok(message)
                    }
                }
            }
        } catch (e: SocketTimeoutException) {
            logger?.w("MCP", "timeout on ${url.host}")
            Outcome.Err(AppError.Timeout("پاسخ سرور MCP بیش از حد طول کشید."))
        } catch (e: UnknownHostException) {
            logger?.w("MCP", "unknown host ${url.host}")
            Outcome.Err(AppError.Network("آدرس سرور MCP پیدا نشد."))
        } catch (e: IOException) {
            if (closed) {
                Outcome.Err(AppError.Unknown(CLOSED_MESSAGE))
            } else {
                logger?.e("MCP", "I/O error on ${url.host}", e)
                Outcome.Err(AppError.Network("اتصال به سرور MCP برقرار نشد."))
            }
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            logger?.e("MCP", "unexpected error", e)
            Outcome.Err(AppError.Unknown("خطای نامنتظره در ارتباط با سرور MCP."))
        } finally {
            activeCalls.remove(call)
        }
    }

    /** Reads a JSON or SSE body and returns the response message matching [expectId]. */
    private fun readResponse(response: Response, expectId: Long): JsonObject? {
        val body = response.body ?: return null
        val contentType = response.header("Content-Type").orEmpty()
        return if (contentType.contains("text/event-stream", ignoreCase = true)) {
            readSse(body, expectId)
        } else {
            val text = body.string()
            val element = runCatching { json.parseToJsonElement(text) }.getOrNull() ?: return null
            findResponse(element, expectId)
        }
    }

    /** Reads SSE events (one or more `data:` lines each) until the matching response arrives. */
    private fun readSse(body: ResponseBody, expectId: Long): JsonObject? {
        val source = body.source()
        val data = StringBuilder()
        var lines = 0
        while (lines < maxSseLines) {
            val line = source.readUtf8Line() ?: break
            lines++
            when {
                line.startsWith("data:") -> {
                    if (data.isNotEmpty()) data.append('\n')
                    data.append(line.removePrefix("data:").removePrefix(" "))
                }
                line.isEmpty() -> {
                    if (data.isNotEmpty()) {
                        val found = parseSseData(data.toString(), expectId)
                        data.setLength(0)
                        if (found != null) return found
                    }
                }
                // event:, id:, retry: and comment lines carry nothing we need.
            }
        }
        return if (data.isNotEmpty()) parseSseData(data.toString(), expectId) else null
    }

    private fun parseSseData(raw: String, expectId: Long): JsonObject? {
        val element = runCatching { json.parseToJsonElement(raw) }.getOrNull() ?: return null
        return findResponse(element, expectId)
    }

    private fun findResponse(element: JsonElement, expectId: Long): JsonObject? {
        val messages = when (element) {
            is JsonArray -> element.mapNotNull { it as? JsonObject }
            is JsonObject -> listOf(element)
            else -> emptyList()
        }
        return messages.firstOrNull { matchesId(it, expectId) }
    }

    /** True for a JSON-RPC response (result/error, no method) whose id is ours. */
    private fun matchesId(message: JsonObject, expectId: Long): Boolean {
        if (message.containsKey("method")) return false
        val idElement = message["id"]
        if (idElement == null || idElement is JsonNull) {
            return message.containsKey("result") || message.containsKey("error")
        }
        return (idElement as? JsonPrimitive)?.contentOrNull == expectId.toString()
    }

    // ---- mapping ----

    private fun toToolInfo(element: JsonElement): McpToolInfo? {
        val obj = element as? JsonObject ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val schema = (obj["inputSchema"] as? JsonObject)
            ?: (obj["schema"] as? JsonObject)
            ?: buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            }
        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: (obj["annotations"] as? JsonObject)?.get("title")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        return McpToolInfo(
            name = name,
            title = title,
            description = obj["description"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() },
            inputSchema = schema,
        )
    }

    /** Flattens one MCP content block into text the model can read. */
    private fun contentText(block: JsonElement): String? {
        val obj = block as? JsonObject ?: return block.toString().takeIf { it.isNotBlank() }
        return when (obj["type"]?.jsonPrimitive?.contentOrNull) {
            "text" -> obj["text"]?.jsonPrimitive?.contentOrNull
            "image" -> "[تصویر: ${obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "نامشخص"}]"
            "audio" -> "[صدا: ${obj["mimeType"]?.jsonPrimitive?.contentOrNull ?: "نامشخص"}]"
            "resource" -> resourceText(obj["resource"] as? JsonObject)
            "resource_link" -> "[منبع: ${obj["uri"]?.jsonPrimitive?.contentOrNull.orEmpty()}]"
            else -> obj["text"]?.jsonPrimitive?.contentOrNull
        }
    }

    private fun resourceText(resource: JsonObject?): String? {
        if (resource == null) return null
        resource["text"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }?.let { return it }
        val uri = resource["uri"]?.jsonPrimitive?.contentOrNull ?: return null
        return "[منبع: $uri]"
    }

    private fun httpError(code: Int): AppError = when (code) {
        401 -> AppError.Unauthorized("کلید یا مجوز سرور MCP نامعتبر است.")
        403 -> AppError.Forbidden("دسترسی سرور MCP به این درخواست مجاز نیست.")
        404 -> AppError.NotFound("آدرس یا نشست سرور MCP پیدا نشد. آدرس و اتصال را بررسی کن.")
        429 -> AppError.RateLimited("سرور MCP درخواست‌ها را محدود کرده؛ کمی بعد دوباره امتحان کن.")
        in 500..599 -> AppError.Server(code, "خطای سرور MCP ($code).")
        else -> AppError.Server(code, "پاسخ نامنتظره از سرور MCP ($code).")
    }

    /** JSON-RPC error object to a typed, Persian error. */
    private fun rpcError(error: JsonObject): AppError {
        val code = error["code"]?.jsonPrimitive?.longOrNull
        val message = error["message"]?.jsonPrimitive?.contentOrNull.orEmpty()
        val detail = if (message.isBlank()) "" else " ($message)"
        return when (code) {
            -32700L, -32600L -> AppError.Parse("درخواست MCP نامعتبر بود$detail.")
            -32601L -> AppError.NotFound("متد MCP درخواست‌شده روی سرور پشتیبانی نمی‌شود$detail.")
            -32602L -> AppError.Parse("پارامترهای درخواست MCP معتبر نیست$detail.")
            -32603L -> AppError.Server(500, "خطای داخلی سرور MCP$detail.")
            else -> AppError.Unknown("خطای MCP (کد ${code ?: "?"})$detail.")
        }
    }

    companion object {
        const val PROTOCOL_VERSION = "2025-06-18"
        const val CLIENT_NAME = "shopmanager"
        const val CLIENT_VERSION = "0.1.0"

        private const val SESSION_HEADER = "Mcp-Session-Id"
        private const val PROTOCOL_HEADER = "MCP-Protocol-Version"
        private const val ACCEPT = "application/json, text/event-stream"
        /** Defaults of the constructor limits; the app passes the configured values. */
        const val MAX_PAGES = 20
        const val MAX_SSE_LINES = 20_000
        private const val CLOSED_MESSAGE = "اتصال MCP بسته شده است."
        private const val INVALID_URL_MESSAGE = "آدرس سرور MCP معتبر نیست. آدرس کامل با https لازم است."
        private val JSON_MEDIA_TYPE: MediaType = "application/json".toMediaType()

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .callTimeout(180, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
}

/** Accepts a bare host, adds https like the rest of the app, and trims trailing slashes. */
private fun normalizeBaseUrl(raw: String): String {
    val trimmed = raw.trim().trimEnd('/')
    if (trimmed.isEmpty()) return trimmed
    return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
}
