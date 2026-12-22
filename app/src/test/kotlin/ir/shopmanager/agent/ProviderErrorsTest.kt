package ir.shopmanager.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure-JVM tests of the provider HTTP code -> Persian message mapping. */
class ProviderErrorsTest {

    @Test
    fun `400 names the request and the base url`() {
        val message = ProviderErrors.httpCodeMessageFa(400)
        assertTrue(message.contains("HTTP 400"))
        assertTrue(message.contains("Base URL"))
    }

    @Test
    fun `401 blames the api key`() {
        assertEquals("کلید API سرویس مدل نامعتبر است.", ProviderErrors.httpCodeMessageFa(401))
    }

    @Test
    fun `403 blames access`() {
        assertEquals("دسترسی سرویس مدل به این درخواست مجاز نیست.", ProviderErrors.httpCodeMessageFa(403))
    }

    @Test
    fun `404 names the address and the model`() {
        val message = ProviderErrors.httpCodeMessageFa(404)
        assertTrue(message.contains("HTTP 404"))
        assertTrue(message.contains("آدرس"))
        assertTrue(message.contains("مدل"))
    }

    @Test
    fun `408 and 504 are timeouts`() {
        assertTrue(ProviderErrors.httpCodeMessageFa(408).contains("HTTP 408"))
        assertTrue(ProviderErrors.httpCodeMessageFa(504).contains("HTTP 504"))
        assertTrue(ProviderErrors.httpCodeMessageFa(504).contains("پاسخ نداد"))
    }

    @Test
    fun `429 is rate limit or quota`() {
        assertEquals("محدودیت درخواست یا اعتبار حساب سرویس مدل.", ProviderErrors.httpCodeMessageFa(429))
    }

    @Test
    fun `every 5xx code is a server error carrying the code`() {
        for (code in listOf(500, 502, 503, 599)) {
            val message = ProviderErrors.httpCodeMessageFa(code)
            assertTrue(message.contains("($code)"))
            assertTrue(message.contains("سرور"))
        }
    }

    @Test
    fun `unknown code falls back to a generic message`() {
        assertEquals("خطای سرویس مدل (999).", ProviderErrors.httpCodeMessageFa(999))
    }

    @Test
    fun `network message has a default and keeps a non-secret detail`() {
        assertTrue(ProviderErrors.networkMessageFa().contains("شبکه"))
        assertTrue(ProviderErrors.networkMessageFa("Connection refused").contains("Connection refused"))
    }

    @Test
    fun `http code is extracted from provider messages`() {
        assertEquals(404, ProviderErrors.httpCodeFromMessage("OpenAI HTTP 404: {\"error\":\"not found\"}"))
        assertEquals(429, ProviderErrors.httpCodeFromMessage("probe HTTP 429"))
        assertEquals(500, ProviderErrors.httpCodeFromMessage("http 500 something"))
    }

    @Test
    fun `no code is extracted when the message has none or an invalid one`() {
        assertNull(ProviderErrors.httpCodeFromMessage("اتصال برقرار نشد"))
        assertNull(ProviderErrors.httpCodeFromMessage("HTTP abc"))
        assertNull(ProviderErrors.httpCodeFromMessage("HTTP 999"))
        assertNull(ProviderErrors.httpCodeFromMessage(""))
    }

    @Test
    fun `provider failure refines an http error with the embedded status`() {
        val known = mapOf("PROVIDER_HTTP_ERROR" to "سرویس مدل درخواست را نپذیرفت.")
        val message = ProviderErrors.providerFailureFa(
            "PROVIDER_HTTP_ERROR",
            "OpenAI HTTP 404: {\"error\":{\"message\":\"model not found\"}}",
            known,
        )!!
        assertTrue(message.contains("HTTP 404"))
        assertTrue(message.contains("آدرس"))
    }

    @Test
    fun `provider failure falls back to the runtime map when no status is embedded`() {
        val known = mapOf("PROVIDER_HTTP_ERROR" to "سرویس مدل درخواست را نپذیرفت.")
        assertEquals(
            "سرویس مدل درخواست را نپذیرفت.",
            ProviderErrors.providerFailureFa("PROVIDER_HTTP_ERROR", "request rejected", known),
        )
    }

    @Test
    fun `provider failure keeps the runtime text for non-http codes`() {
        val known = mapOf("PROVIDER_AUTH_FAILED" to "کلید API سرویس مدل نامعتبر است.")
        assertEquals(
            "کلید API سرویس مدل نامعتبر است.",
            ProviderErrors.providerFailureFa("PROVIDER_AUTH_FAILED", "OpenAI HTTP 404", known),
        )
        assertNull(ProviderErrors.providerFailureFa("UNKNOWN_CODE", "x", known))
    }

    @Test
    fun `log message drops the provider body after the status`() {
        val body = """OpenAI HTTP 404: {"error":{"message":"model not found","key":"sk-live-abc"}}"""
        val sanitized = ProviderErrors.sanitizedForLog(body)
        assertTrue(sanitized.contains("HTTP 404"))
        assertTrue(!sanitized.contains("model not found"))
        assertTrue(!sanitized.contains("sk-live-abc"))
        assertEquals("OpenAI HTTP 404", sanitized)
    }

    @Test
    fun `log message without a status is only truncated`() {
        assertEquals("اتصال برقرار نشد", ProviderErrors.sanitizedForLog("اتصال برقرار نشد"))
        assertEquals(200, ProviderErrors.sanitizedForLog("x".repeat(500)).length)
    }

    @Test
    fun `messages never echo a key`() {
        val key = "sk-live-abcdef123456"
        val messages = listOf(400, 401, 403, 404, 429, 500, 503).map { ProviderErrors.httpCodeMessageFa(it) } +
            ProviderErrors.networkMessageFa()
        messages.forEach { assertTrue(!it.contains(key) && !it.contains("Bearer")) }
    }
}
