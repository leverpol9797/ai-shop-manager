package ir.shopmanager.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.Outcome
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** Roles mirror the OpenAI Chat Completions wire format. */
enum class Role { System, User, Assistant, Tool }

data class ToolCall(val id: String, val name: String, val argumentsJson: String)

/**
 * One file attached to a user message (an image or a text file).
 *
 * [bytes] is a [ByteArray], so the generated data-class equality (reference identity) would be a
 * trap: [equals]/[hashCode] compare the bytes by content instead. They are never included in logs
 * or in [toString] output.
 */
class MessageAttachment(
    val mimeType: String,
    val bytes: ByteArray,
    val fileName: String = "",
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is MessageAttachment) return false
        return mimeType == other.mimeType &&
            fileName == other.fileName &&
            bytes.contentEquals(other.bytes)
    }

    override fun hashCode(): Int {
        var result = mimeType.hashCode()
        result = 31 * result + fileName.hashCode()
        result = 31 * result + bytes.contentHashCode()
        return result
    }

    /** Never prints the bytes, only their size. */
    override fun toString(): String =
        "MessageAttachment(mimeType=$mimeType, fileName=$fileName, byteCount=${bytes.size})"
}

data class ChatMessage(
    val role: Role,
    val content: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
    /** Files sent with a user message; only [Role.User] messages put them on the wire. */
    val attachments: List<MessageAttachment> = emptyList(),
)

sealed interface ProviderEvent {
    data class TextDelta(val text: String) : ProviderEvent
    data class AssistantDone(val message: ChatMessage) : ProviderEvent
    data class Failed(val messageFa: String) : ProviderEvent
}

/** Tool definition in OpenAI function format plus our own metadata. */
data class ToolSpec(
    val name: String,
    val description: String,
    val parameters: JsonObject,
)

/**
 * Cursor over the API keys of one provider profile, used for failover inside a request.
 *
 * The index is plain in-memory state: it lives only for the process lifetime (normally one
 * instance per request) and is never persisted. [onFailure] advances to the next key only for
 * auth, quota and rate-limit failures (401/403/429); any other status keeps the current key and
 * returns false, so the caller stops retrying. Log with [positionLabel], which contains the
 * index but never key material.
 */
class KeyRotator(private val keys: List<String>) {
    private var index = 0

    val size: Int get() = keys.size

    /** Zero-based position of [current]; exposed for tests and labels. */
    val position: Int get() = index

    /** The key to use now, or null when the list is empty. */
    fun current(): String? = keys.getOrNull(index)

    /**
     * Reports a failed attempt with [statusCode]. Returns true when the caller should retry with
     * the next key: only 401/403/429 advance the cursor, and only while another key is left.
     */
    fun onFailure(statusCode: Int?): Boolean {
        if (statusCode == null || statusCode !in RETRYABLE_STATUS) return false
        if (index + 1 >= keys.size) return false
        index++
        return true
    }

    /** Goes back to the first key, e.g. when a request starts over. */
    fun reset() {
        index = 0
    }

    /** Log-safe label such as `key index 2/3`; never contains key material. */
    fun positionLabel(): String = "key index ${index + 1}/$size"

    companion object {
        /** Statuses meaning "this key is bad or out of quota", so another key may work. */
        val RETRYABLE_STATUS: Set<Int> = setOf(401, 403, 429)
    }
}

/**
 * Minimal OpenAI-compatible Chat Completions client with SSE streaming and tool calls.
 * Base URL is user-configurable; the key is passed per call from the Keystore.
 */
class OpenAiCompatibleClient(
    private val logger: AppLogger? = null,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build(),
    /** Per-file cap for inline text attachments; the app passes the configured limit. */
    private val maxTextAttachmentChars: Int = MAX_TEXT_ATTACHMENT_CHARS,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /**
     * Single-key form, kept for existing callers; delegates to the list overload. A non-blank
     * [relayUrl] replaces the provider host, like the list overload.
     */
    suspend fun listModels(baseUrl: String, apiKey: String, relayUrl: String = ""): Outcome<List<String>> =
        listModels(baseUrl, listOf(apiKey), relayUrl)

    /**
     * Fetches the model list from an OpenAI-compatible `{base}/models` endpoint.
     * Both http and https are accepted; http is meant for local relays on the same network.
     *
     * With several [apiKeys] a 401/403/429 response retries the request once per remaining key
     * (see [KeyRotator]); the last error is returned when every key failed. A non-blank
     * [relayUrl] replaces the provider host with the relay (see [endpointFor]).
     */
    suspend fun listModels(
        baseUrl: String,
        apiKeys: List<String>,
        relayUrl: String = "",
    ): Outcome<List<String>> = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val endpoint = endpointFor(baseUrl, relayUrl, "models") ?: return@withContext Outcome.Err(AppError.InvalidUrl())
        logger?.i("Agent", "list models from ${endpoint.host}")
        val rotator = KeyRotator(apiKeys)
        while (true) {
            val apiKey = rotator.current() ?: return@withContext Outcome.Err(AppError.Unauthorized("کلید API تنظیم نشده است."))
            val request = Request.Builder()
                .url(endpoint)
                .header("Authorization", "Bearer $apiKey")
                .get()
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        logger?.e("Agent", "models HTTP ${response.code} (${rotator.positionLabel()})")
                        if (!rotator.onFailure(response.code)) {
                            return@withContext Outcome.Err(httpError(response.code))
                        }
                    } else {
                        val data = runCatching { json.parseToJsonElement(body).jsonObject["data"]?.jsonArray }.getOrNull()
                            ?: return@withContext Outcome.Err(AppError.Parse())
                        val names = data.mapNotNull { it.jsonObject["id"]?.jsonPrimitive?.contentOrNull }.distinct().sorted()
                        return@withContext if (names.isEmpty()) Outcome.Err(AppError.NotFound("فهرست مدل‌ها خالی بود.")) else Outcome.Ok(names)
                    }
                }
            } catch (e: IOException) {
                logger?.e("Agent", "models I/O error", e)
                return@withContext Outcome.Err(AppError.Network())
            }
        }
        @Suppress("UNREACHABLE_CODE")
        Outcome.Err(AppError.Unknown())
    }

    /**
     * Single-key form, kept for existing callers; delegates to the list overload. A non-blank
     * [relayUrl] replaces the provider host, like the list overload.
     */
    suspend fun probe(baseUrl: String, apiKey: String, model: String, relayUrl: String = ""): ProviderEvent =
        probe(baseUrl, listOf(apiKey), model, relayUrl)

    /**
     * One tiny non-streaming request to distinguish bad key, bad URL, bad model and quota errors.
     *
     * With several [apiKeys] a 401/403/429 response is retried with the next key (see
     * [KeyRotator]); the failure of the last key is reported. A non-blank [relayUrl] replaces
     * the provider host with the relay (see [endpointFor]).
     */
    suspend fun probe(
        baseUrl: String,
        apiKeys: List<String>,
        model: String,
        relayUrl: String = "",
    ): ProviderEvent = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val url = endpointFor(baseUrl, relayUrl, "chat/completions")?.toString()
            ?: return@withContext ProviderEvent.Failed("آدرس سرویس مدل معتبر نیست.")
        if (apiKeys.all { it.isBlank() }) return@withContext ProviderEvent.Failed("کلید API خالی است.")
        logger?.i("Agent", "probe model=$model keys=${apiKeys.size}")
        val payload = buildJsonObject {
            put("model", model)
            put("max_tokens", 8)
            putJsonArray("messages") { add(buildJsonObject { put("role", "user"); put("content", "سلام") }) }
        }
        val rotator = KeyRotator(apiKeys)
        while (true) {
            val apiKey = rotator.current() ?: return@withContext ProviderEvent.Failed("کلید API خالی است.")
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $apiKey")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    val body = response.body?.string().orEmpty()
                    if (response.isSuccessful) {
                        logger?.i("Agent", "probe ok")
                        return@withContext ProviderEvent.AssistantDone(ChatMessage(Role.Assistant, "اتصال سرویس مدل برقرار است."))
                    }
                    logger?.e("Agent", "probe HTTP ${response.code} (${rotator.positionLabel()})")
                    if (!rotator.onFailure(response.code)) {
                        return@withContext ProviderEvent.Failed(httpErrorMessage(response.code, body) + " (HTTP ${response.code})")
                    }
                }
            } catch (e: IOException) {
                logger?.e("Agent", "probe I/O error", e)
                return@withContext ProviderEvent.Failed(ProviderErrors.networkMessageFa(e.message))
            }
        }
        @Suppress("UNREACHABLE_CODE")
        ProviderEvent.Failed("کلید API سرویس مدل نامعتبر است.")
    }

    /**
     * Single-key form, kept for existing callers; delegates to the list overload. A non-blank
     * [relayUrl] replaces the provider host, like the list overload.
     */
    fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        temperature: Double = 0.3,
        relayUrl: String = "",
    ): Flow<ProviderEvent> = chat(baseUrl, listOf(apiKey), model, messages, tools, temperature, relayUrl)

    /**
     * Streams one chat completion. With several [apiKeys] a 401/403/429 response is retried
     * with the next key before anything was emitted (see [KeyRotator]); once text or tool calls
     * have been streamed a retry would duplicate them, so the failure is reported instead.
     * A non-blank [relayUrl] replaces the provider host with the relay (see [endpointFor]).
     */
    fun chat(
        baseUrl: String,
        apiKeys: List<String>,
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        temperature: Double = 0.3,
        relayUrl: String = "",
    ): Flow<ProviderEvent> = flow {
        val url = endpointFor(baseUrl, relayUrl, "chat/completions")?.toString() ?: run {
            emit(ProviderEvent.Failed("آدرس سرویس مدل معتبر نیست."))
            return@flow
        }
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", temperature)
            put("stream", true)
            putJsonArray("messages") { messages.forEach { add(it.toWire(maxTextAttachmentChars)) } }
            if (tools.isNotEmpty()) {
                putJsonArray("tools") {
                    tools.forEach { t ->
                        add(buildJsonObject {
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", t.name)
                                put("description", t.description)
                                put("parameters", t.parameters)
                            }
                        })
                    }
                }
                put("tool_choice", "auto")
            }
        }
        logger?.i("Agent", "chat model=$model tools=${tools.size} history=${messages.size} keys=${apiKeys.size}")
        val rotator = KeyRotator(apiKeys)

        val text = StringBuilder()
        val calls = LinkedHashMap<Int, MutableCall>()
        while (true) {
            val apiKey = rotator.current() ?: run {
                emit(ProviderEvent.Failed("کلید API سرویس مدل نامعتبر است."))
                return@flow
            }
            val request = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $apiKey")
                .header("Accept", "text/event-stream")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            try {
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        val err = response.body?.string().orEmpty().take(400)
                        logger?.e("Agent", "provider HTTP ${response.code} (${rotator.positionLabel()})")
                        val canRetry = text.isEmpty() && calls.isEmpty() && rotator.onFailure(response.code)
                        if (!canRetry) {
                            emit(ProviderEvent.Failed(httpErrorMessage(response.code, err)))
                            return@flow
                        }
                        return@use
                    }
                    val source = response.body?.source() ?: run {
                        emit(ProviderEvent.Failed("پاسخ خالی از سرویس مدل."))
                        return@flow
                    }
                    while (!source.exhausted()) {
                        val line = source.readUtf8Line() ?: break
                        if (!line.startsWith("data:")) continue
                        val data = line.removePrefix("data:").trim()
                        if (data == "[DONE]") break
                        val chunk = runCatching { json.parseToJsonElement(data).jsonObject }.getOrNull() ?: continue
                        val choice = chunk["choices"]?.let { c -> (c as? JsonArray)?.firstOrNull()?.jsonObject } ?: continue
                        val delta = choice["delta"]?.jsonObject ?: continue
                        delta["content"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotEmpty() }?.let {
                            text.append(it)
                            emit(ProviderEvent.TextDelta(it))
                        }
                        delta["tool_calls"]?.let { tc -> (tc as? JsonArray)?.forEach { parseToolCallDelta(it.jsonObject, calls) } }
                    }
                    val finalCalls = calls.entries.sortedBy { it.key }.mapNotNull { (_, c) ->
                        val name = c.name ?: return@mapNotNull null
                        ToolCall(id = c.id ?: "call_${c.index}", name = name, argumentsJson = c.args.toString().ifBlank { "{}" })
                    }
                    emit(ProviderEvent.AssistantDone(ChatMessage(Role.Assistant, text.toString(), finalCalls)))
                    return@flow
                }
            } catch (e: IOException) {
                logger?.e("Agent", "provider I/O error", e)
                emit(ProviderEvent.Failed(ProviderErrors.networkMessageFa(e.message)))
                return@flow
            }
        }
    }.flowOn(Dispatchers.IO)

    private fun parseToolCallDelta(node: JsonObject, calls: MutableMap<Int, MutableCall>) {
        val index = node["index"]?.jsonPrimitive?.intOrNull ?: calls.size
        val call = calls.getOrPut(index) { MutableCall(index) }
        node["id"]?.jsonPrimitive?.contentOrNull?.let { call.id = it }
        val fn = node["function"]?.jsonObject
        fn?.get("name")?.jsonPrimitive?.contentOrNull?.let { call.name = it }
        fn?.get("arguments")?.jsonPrimitive?.contentOrNull?.let { call.args.append(it) }
    }

    /**
     * Joins base URL and path; accepts http/https, normalizes a missing scheme to https.
     *
     * When [relayUrl] is non-blank the relay is used as the host instead of [baseUrl]: a relay
     * is an OpenAI-compatible forwarder (like a Cloudflare or Vercel relay), so the request path
     * (`chat/completions`, `models`) and the `Authorization: Bearer <provider key>` header stay
     * exactly the same and only the target host changes. The relay URL goes through the same
     * validation as the provider URL (trimmed, http/https, a missing scheme becomes https).
     */
    private fun endpointFor(baseUrl: String, relayUrl: String, path: String): okhttp3.HttpUrl? =
        endpoint(relayUrl.ifBlank { baseUrl }, path)

    /** Parses one base URL and appends [path], keeping any path the user configured (e.g. /v1). */
    private fun endpoint(baseUrl: String, path: String): okhttp3.HttpUrl? {
        val raw = baseUrl.trim().trimEnd('/')
        if (raw.isEmpty()) return null
        val withScheme = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else "https://$raw"
        val base = withScheme.toHttpUrlOrNull() ?: return null
        if (base.scheme == "http") logger?.w("Agent", "plain http endpoint for model service: ${base.host}")
        return base.newBuilder().addPathSegments(path).build()
    }

    /** Typed error for the model list; the text comes from the shared [ProviderErrors] table. */
    private fun httpError(code: Int): AppError {
        val message = ProviderErrors.httpCodeMessageFa(code)
        return when (code) {
            401 -> AppError.Unauthorized(message)
            403 -> AppError.Forbidden(message)
            404 -> AppError.NotFound(message)
            429 -> AppError.RateLimited(message)
            else -> AppError.Server(code, message)
        }
    }

    /**
     * User-facing failure text. Only the status code is mapped; [body] is never echoed, so a
     * provider response can not leak into the chat or the log.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun httpErrorMessage(code: Int, body: String): String =
        ProviderErrors.httpCodeMessageFa(code)

    private class MutableCall(val index: Int) {
        var id: String? = null
        var name: String? = null
        val args = StringBuilder()
    }
}

private fun ChatMessage.toWire(maxTextAttachmentChars: Int): JsonObject = buildJsonObject {
    put("role", role.name.lowercase())
    when (role) {
        Role.Tool -> {
            put("content", content)
            put("tool_call_id", toolCallId ?: "")
        }
        Role.Assistant -> {
            if (content.isNotEmpty()) put("content", content) else put("content", JsonPrimitive(""))
            if (toolCalls.isNotEmpty()) {
                putJsonArray("tool_calls") {
                    toolCalls.forEach { c ->
                        add(buildJsonObject {
                            put("id", c.id)
                            put("type", "function")
                            putJsonObject("function") {
                                put("name", c.name)
                                put("arguments", c.argumentsJson)
                            }
                        })
                    }
                }
            }
        }
        // Only user messages carry files; the OpenAI wire format wants content parts for them.
        Role.User -> {
            if (attachments.isEmpty()) {
                put("content", content)
            } else {
                putJsonArray("content") { addUserContentParts(content, attachments, maxTextAttachmentChars) }
            }
        }
        Role.System -> put("content", content)
    }
}

/** Image mimes the OpenAI-compatible wire format accepts as `image_url` parts. */
private val IMAGE_ATTACHMENT_MIMES = setOf("image/png", "image/jpeg", "image/webp", "image/gif")

/** File mimes that are sent inline as extra text parts (they are plain UTF-8 documents). */
private val TEXT_ATTACHMENT_MIMES = setOf(
    "text/plain",
    "application/json",
    "text/markdown",
    "text/csv",
    "application/xml",
)

/**
 * Default per-file cap for inline text attachments; anything longer is truncated with a notice.
 * The app passes [ir.shopmanager.data.local.ShopSettings.providerTextAttachmentChars] instead.
 */
const val MAX_TEXT_ATTACHMENT_CHARS = 20_000

/**
 * Builds the `content` array of a user message: the message text first, then one part per
 * attachment. Images become `image_url` data URLs, text files become extra text parts and
 * anything else is replaced with a short notice. Attachment bytes never reach the logs.
 */
private fun JsonArrayBuilder.addUserContentParts(
    text: String,
    attachments: List<MessageAttachment>,
    maxTextAttachmentChars: Int,
) {
    add(buildJsonObject {
        put("type", "text")
        put("text", text)
    })
    for (attachment in attachments) {
        val mime = attachment.mimeType.lowercase()
        when (mime) {
            in IMAGE_ATTACHMENT_MIMES -> add(buildJsonObject {
                put("type", "image_url")
                putJsonObject("image_url") {
                    put("url", "data:$mime;base64,${Base64.getEncoder().encodeToString(attachment.bytes)}")
                }
            })
            in TEXT_ATTACHMENT_MIMES -> add(buildJsonObject {
                put("type", "text")
                put("text", attachment.asTextPart(maxTextAttachmentChars))
            })
            else -> add(buildJsonObject {
                put("type", "text")
                put(
                    "text",
                    "پیوست «${attachment.displayName}» با نوع ${attachment.mimeType} برای این مدل پشتیبانی نمی‌شود و ارسال نشد.",
                )
            })
        }
    }
}

/** The file header plus UTF-8 content, capped at [maxChars] characters. */
private fun MessageAttachment.asTextPart(maxChars: Int): String {
    val decoded = bytes.toString(Charsets.UTF_8)
    val body = if (decoded.length > maxChars) {
        decoded.take(maxChars) +
            "\n\n… متن کوتاه شد: فقط $maxChars نویسهٔ اول ارسال شد."
    } else {
        decoded
    }
    return "\n\n--- فایل: $displayName ---\n$body"
}

/** File name for the user-facing header; a generic Persian label when the picker gave none. */
private val MessageAttachment.displayName: String
    get() = fileName.ifBlank { "پیوست" }
