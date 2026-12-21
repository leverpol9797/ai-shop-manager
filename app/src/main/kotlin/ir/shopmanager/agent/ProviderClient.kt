package ir.shopmanager.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import ir.shopmanager.core.common.AppLogger
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn

/** Roles mirror the OpenAI Chat Completions wire format. */
enum class Role { System, User, Assistant, Tool }

data class ToolCall(val id: String, val name: String, val argumentsJson: String)

data class ChatMessage(
    val role: Role,
    val content: String = "",
    val toolCalls: List<ToolCall> = emptyList(),
    val toolCallId: String? = null,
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
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** One tiny non-streaming request to distinguish bad key, bad URL, bad model and quota errors. */
    suspend fun probe(baseUrl: String, apiKey: String, model: String): ProviderEvent = kotlinx.coroutines.withContext(Dispatchers.IO) {
        val url = baseUrl.trim().trimEnd('/') + "/chat/completions"
        if (!url.startsWith("https://")) return@withContext ProviderEvent.Failed("آدرس سرویس مدل باید https باشد.")
        if (apiKey.isBlank()) return@withContext ProviderEvent.Failed("کلید API خالی است.")
        logger?.i("Agent", "probe model=$model keyLen=${apiKey.length} keyPrefix=${apiKey.take(3)}")
        val payload = buildJsonObject {
            put("model", model)
            put("max_tokens", 8)
            putJsonArray("messages") { add(buildJsonObject { put("role", "user"); put("content", "سلام") }) }
        }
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
                    ProviderEvent.AssistantDone(ChatMessage(Role.Assistant, "اتصال سرویس مدل برقرار است."))
                } else {
                    logger?.e("Agent", "probe HTTP ${response.code}: ${body.take(300)}")
                    ProviderEvent.Failed(httpErrorMessage(response.code, body) + " (HTTP ${response.code})")
                }
            }
        } catch (e: IOException) {
            logger?.e("Agent", "probe I/O error", e)
            ProviderEvent.Failed("اتصال برقرار نشد: ${e.message ?: "خطای شبکه"}")
        }
    }

    fun chat(
        baseUrl: String,
        apiKey: String,
        model: String,
        messages: List<ChatMessage>,
        tools: List<ToolSpec>,
        temperature: Double = 0.3,
    ): Flow<ProviderEvent> = flow {
        val url = baseUrl.trim().trimEnd('/') + "/chat/completions"
        if (!url.startsWith("https://")) {
            emit(ProviderEvent.Failed("آدرس سرویس مدل باید https باشد."))
            return@flow
        }
        val payload = buildJsonObject {
            put("model", model)
            put("temperature", temperature)
            put("stream", true)
            putJsonArray("messages") { messages.forEach { add(it.toWire()) } }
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
        logger?.i("Agent", "chat model=$model tools=${tools.size} history=${messages.size}")
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("Accept", "text/event-stream")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val text = StringBuilder()
        val calls = LinkedHashMap<Int, MutableCall>()
        try {
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    val err = response.body?.string().orEmpty().take(400)
                    logger?.e("Agent", "provider HTTP ${response.code}: $err")
                    emit(ProviderEvent.Failed(httpErrorMessage(response.code, err)))
                    return@use
                }
                val source = response.body?.source() ?: run {
                    emit(ProviderEvent.Failed("پاسخ خالی از سرویس مدل."))
                    return@use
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
            }
            val finalCalls = calls.entries.sortedBy { it.key }.mapNotNull { (_, c) ->
                val name = c.name ?: return@mapNotNull null
                ToolCall(id = c.id ?: "call_${c.index}", name = name, argumentsJson = c.args.toString().ifBlank { "{}" })
            }
            emit(ProviderEvent.AssistantDone(ChatMessage(Role.Assistant, text.toString(), finalCalls)))
        } catch (e: IOException) {
            logger?.e("Agent", "provider I/O error", e)
            emit(ProviderEvent.Failed("اتصال به سرویس مدل برقرار نشد: ${e.message ?: "خطای شبکه"}"))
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

    private fun httpErrorMessage(code: Int, body: String): String = when (code) {
        401 -> "کلید API سرویس مدل نامعتبر است."
        403 -> "دسترسی سرویس مدل به این درخواست مجاز نیست."
        404 -> "مدل یا آدرس سرویس پیدا نشد. Base URL و نام مدل را بررسی کن."
        429 -> "محدودیت درخواست یا اعتبار حساب سرویس مدل."
        in 500..599 -> "خطای سرور سرویس مدل ($code)."
        else -> "خطای سرویس مدل ($code): ${body.take(160)}"
    }

    private class MutableCall(val index: Int) {
        var id: String? = null
        var name: String? = null
        val args = StringBuilder()
    }
}

private fun ChatMessage.toWire(): JsonObject = buildJsonObject {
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
        else -> put("content", content)
    }
}
