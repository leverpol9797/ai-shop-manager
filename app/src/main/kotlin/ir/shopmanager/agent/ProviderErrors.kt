package ir.shopmanager.agent

/**
 * Single pure-JVM source of truth for provider error text shown to the user and written to logs.
 *
 * Messages never contain the API key, the Authorization header or the provider response body:
 * callers pass only a status code, or a message from which just the status number is extracted.
 */
object ProviderErrors {

    /** One Persian message per HTTP status the model service can answer with. */
    fun httpCodeMessageFa(code: Int): String = when (code) {
        400 -> "درخواست سرویس مدل پذیرفته نشد (HTTP 400)؛ Base URL و پارامترها را بررسی کنید."
        401 -> "کلید API سرویس مدل نامعتبر است."
        403 -> "دسترسی سرویس مدل به این درخواست مجاز نیست."
        404 -> "سرویس مدل در آدرس تنظیم‌شده پیدا نشد (HTTP 404)؛ آدرس یا نام مدل را بررسی کنید."
        408, 504 -> "سرویس مدل به‌موقع پاسخ نداد (HTTP $code)؛ دوباره تلاش کنید."
        429 -> "محدودیت درخواست یا اعتبار حساب سرویس مدل."
        in 500..599 -> "خطای سرور سرویس مدل ($code)؛ کمی بعد دوباره تلاش کنید."
        else -> "خطای سرویس مدل ($code)."
    }

    /** Persian message for a failed network call; [detail] must be a non-secret description. */
    fun networkMessageFa(detail: String? = null): String =
        if (detail.isNullOrBlank()) "اتصال به سرویس مدل برقرار نشد؛ شبکه و آدرس را بررسی کنید."
        else "اتصال به سرویس مدل برقرار نشد: $detail"

    /**
     * Extracts the HTTP status from a provider error text such as
     * `OpenAI HTTP 404: {...}` or `probe HTTP 429`. Returns null when none is present.
     * Only the number is ever used; the surrounding text (which may contain a body) is dropped.
     */
    fun httpCodeFromMessage(message: String): Int? =
        HTTP_STATUS.find(message)?.groupValues?.getOrNull(1)?.toIntOrNull()?.takeIf { it in 100..599 }

    /**
     * Message safe for logs: when it carries an HTTP status, everything after the status
     * (the provider response body) is dropped; otherwise it is truncated to [MAX_LOG_CHARS].
     */
    fun sanitizedForLog(message: String): String {
        val match = HTTP_STATUS.find(message)
        if (match != null) {
            val prefix = message.substring(0, match.range.first).trim().trimEnd(':').trim()
            val status = "HTTP ${match.groupValues[1]}"
            return if (prefix.isEmpty()) status else "$prefix $status"
        }
        return message.take(MAX_LOG_CHARS)
    }

    /**
     * Persian text for a runtime turn error: [knownMessages] is the runtime's code map.
     * HTTP-level provider failures are refined with the status embedded in [message]
     * (404 -> address/model hint, 429 -> quota, 5xx -> server) instead of a generic line.
     * Returns null when the code is unknown, so the caller can use its own fallback.
     */
    fun providerFailureFa(code: String, message: String, knownMessages: Map<String, String>): String? {
        if (code in HTTP_REFINABLE_CODES) {
            httpCodeFromMessage(message)?.let { return httpCodeMessageFa(it) }
        }
        return knownMessages[code]
    }

    /**
     * Wire codes of the runtime's HTTP failures (stable strings from the pinned runtime's
     * `RuntimeErrorCode`); only these can be refined with a status code.
     */
    private val HTTP_REFINABLE_CODES = setOf("PROVIDER_HTTP_ERROR", "PROVIDER_SERVER_ERROR")

    private const val MAX_LOG_CHARS = 200

    private val HTTP_STATUS = Regex("""HTTP\s+(\d{3})""", RegexOption.IGNORE_CASE)
}
