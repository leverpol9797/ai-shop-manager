package ir.shopmanager.agent

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * One provider connection target: the base URL of the OpenAI-compatible API and the model id.
 * The base URL may be written with or without a trailing slash; [ProviderDiagnostics.sameEndpoint]
 * normalizes that before comparing.
 */
data class ProviderEndpoint(
    val baseUrl: String,
    val model: String,
)

/**
 * Health-check result of a provider endpoint.
 * Every failure carries a Persian message that can be shown to the user directly.
 */
sealed interface ProviderStatus {
    /** The provider answered successfully. */
    object Ok : ProviderStatus

    /** The API key is missing, truncated or rejected. */
    data class KeyInvalid(val textFa: String) : ProviderStatus

    /** The model id is unknown to the provider. */
    data class ModelMissing(val textFa: String) : ProviderStatus

    /** The host could not be reached (DNS, TLS, timeout, no network). */
    data class Unreachable(val textFa: String) : ProviderStatus

    /** Rate limit or account quota. */
    data class RateLimited(val textFa: String) : ProviderStatus

    /** The provider returned a server-side error. */
    data class ServerError(val code: Int, val textFa: String) : ProviderStatus
}

/**
 * Turns raw provider responses into [ProviderStatus] and Persian next-step advice.
 * Pure functions only, so it is safe to unit test on the JVM.
 */
object ProviderDiagnostics {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    private const val KEY_INVALID_CODE = "invalid_api_key"
    private const val MODEL_MISSING_CODE = "model_not_found"

    /**
     * Classifies one HTTP response. The body is parsed as an OpenAI-style error object when
     * possible; plain text bodies are searched as-is. Body hints win over the bare status code
     * so a 404 that actually says "invalid key" is not reported as a missing model.
     */
    fun classify(httpCode: Int, body: String): ProviderStatus {
        if (httpCode in 200..299) return ProviderStatus.Ok

        val signal = errorSignal(body)
        val code = signal.code?.lowercase().orEmpty()
        val message = signal.message.orEmpty().lowercase()

        if (code == KEY_INVALID_CODE || message.contains("incorrect api key") || message.contains("invalid api key")) {
            return ProviderStatus.KeyInvalid("کلید API سرویس مدل نامعتبر است.")
        }
        if (code == MODEL_MISSING_CODE ||
            (message.contains("model") && (message.contains("not found") || message.contains("does not exist")))
        ) {
            return ProviderStatus.ModelMissing("مدل انتخاب‌شده در سرویس مدل موجود نیست.")
        }
        return when {
            httpCode <= 0 -> ProviderStatus.Unreachable("سرویس مدل در دسترس نیست.")
            httpCode == 401 || httpCode == 403 ->
                ProviderStatus.KeyInvalid("کلید API سرویس مدل نامعتبر یا بدون دسترسی است.")
            httpCode == 404 -> ProviderStatus.ModelMissing("مدل یا مسیر سرویس مدل پیدا نشد.")
            httpCode == 429 -> ProviderStatus.RateLimited("محدودیت درخواست یا پایان اعتبار حساب سرویس مدل.")
            httpCode in 500..599 -> ProviderStatus.ServerError(httpCode, "خطای سرور سرویس مدل ($httpCode).")
            else -> ProviderStatus.ServerError(httpCode, "پاسخ نامنتظره سرویس مدل ($httpCode).")
        }
    }

    /** The exact next step the user should take for a status, in Persian. */
    fun advice(status: ProviderStatus): String = when (status) {
        ProviderStatus.Ok ->
            "اتصال سالم است؛ می‌توانی کار را ادامه دهی."
        is ProviderStatus.KeyInvalid ->
            "کلید API را کامل کپی کن؛ کلیدهای کوتاه مثل public ناقص‌اند"
        is ProviderStatus.ModelMissing ->
            "نام مدل را از فهرست مدل‌های سرویس انتخاب کن"
        is ProviderStatus.Unreachable ->
            "Base URL و شبکه را بررسی کن"
        is ProviderStatus.RateLimited ->
            "کمی بعد دوباره تلاش کن؛ سهمیه و اعتبار حساب سرویس مدل را هم بررسی کن"
        is ProviderStatus.ServerError ->
            "چند دقیقه بعد دوباره تلاش کن؛ اگر خطای سرور (${status.code}) ادامه داشت وضعیت سرویس مدل را بررسی کن"
    }

    /**
     * True when both endpoints point to the same provider and model.
     * Surrounding spaces and trailing slashes in the base URL are ignored.
     */
    fun sameEndpoint(a: ProviderEndpoint, b: ProviderEndpoint): Boolean =
        normalizeBaseUrl(a.baseUrl) == normalizeBaseUrl(b.baseUrl) && a.model.trim() == b.model.trim()

    private fun normalizeBaseUrl(raw: String): String = raw.trim().trimEnd('/')

    private data class ErrorSignal(val code: String?, val message: String?)

    /**
     * Extracts code/message from an OpenAI-style error body:
     * `{"error":{"message":"...","code":"invalid_api_key"}}`, `{"error":"..."}` or `{"message":"..."}`.
     * Falls back to the raw text so plain-text bodies still match the message heuristics.
     */
    private fun errorSignal(body: String): ErrorSignal {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ErrorSignal(null, null)
        val root = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
        val obj = root as? JsonObject ?: return ErrorSignal(null, trimmed)
        val error = obj["error"]
        val message = when (error) {
            is JsonObject -> error.string("message")
            is JsonPrimitive -> error.contentOrNull
            else -> null
        } ?: obj.string("message")
        val code = (error as? JsonObject)?.string("code") ?: obj.string("code")
        return ErrorSignal(code, message ?: trimmed)
    }

    private fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
}
