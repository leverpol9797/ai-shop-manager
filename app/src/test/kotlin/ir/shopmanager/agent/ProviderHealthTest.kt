package ir.shopmanager.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderHealthTest {

    /** A Persian string must be non-blank and contain at least one Persian/Arabic letter. */
    private fun assertPersian(text: String) {
        assertTrue("text should not be blank", text.isNotBlank())
        assertTrue(
            "expected Persian text, got: $text",
            text.any { it in '\u0600'..'\u06FF' },
        )
    }

    private val allStatuses: List<ProviderStatus> = listOf(
        ProviderStatus.Ok,
        ProviderStatus.KeyInvalid("کلید نامعتبر"),
        ProviderStatus.ModelMissing("مدل نیست"),
        ProviderStatus.Unreachable("دسترسی نیست"),
        ProviderStatus.RateLimited("محدودیت"),
        ProviderStatus.ServerError(503, "خطای سرور"),
    )

    @Test
    fun `401 with invalid_api_key body is KeyInvalid`() {
        val body = """{"error":{"message":"Incorrect API key provided","code":"invalid_api_key"}}"""
        assertTrue(ProviderDiagnostics.classify(401, body) is ProviderStatus.KeyInvalid)
    }

    @Test
    fun `401 with generic body is KeyInvalid`() {
        val body = """{"error":"unauthorized"}"""
        assertTrue(ProviderDiagnostics.classify(401, body) is ProviderStatus.KeyInvalid)
    }

    @Test
    fun `404 with model not found is ModelMissing`() {
        val body = """{"error":{"message":"The model gpt-x does not exist","code":"model_not_found"}}"""
        assertTrue(ProviderDiagnostics.classify(404, body) is ProviderStatus.ModelMissing)

        val plain = """{"error":{"message":"model not found"}}"""
        assertTrue(ProviderDiagnostics.classify(404, plain) is ProviderStatus.ModelMissing)
    }

    @Test
    fun `429 is RateLimited`() {
        assertTrue(ProviderDiagnostics.classify(429, "") is ProviderStatus.RateLimited)
    }

    @Test
    fun `503 is ServerError with the code`() {
        assertEquals(ProviderStatus.ServerError(503, "خطای سرور سرویس مدل (503)."), ProviderDiagnostics.classify(503, ""))
        val status = ProviderDiagnostics.classify(503, "upstream unavailable")
        assertTrue(status is ProviderStatus.ServerError)
        assertEquals(503, (status as ProviderStatus.ServerError).code)
    }

    @Test
    fun `200 is Ok`() {
        assertEquals(ProviderStatus.Ok, ProviderDiagnostics.classify(200, """{"choices":[]}"""))
    }

    @Test
    fun `advice for every status is non-empty Persian text`() {
        allStatuses.forEach { status ->
            val advice = ProviderDiagnostics.advice(status)
            assertPersian(advice)
        }
    }

    @Test
    fun `advice for KeyInvalid warns about short keys`() {
        val advice = ProviderDiagnostics.advice(ProviderStatus.KeyInvalid("کلید نامعتبر"))
        assertTrue(advice.contains("کلید API"))
        assertTrue(advice.contains("public"))
    }

    @Test
    fun `advice for ModelMissing points to the model list`() {
        assertTrue(ProviderDiagnostics.advice(ProviderStatus.ModelMissing("مدل نیست")).contains("نام مدل"))
    }

    @Test
    fun `advice for Unreachable points to base url and network`() {
        val advice = ProviderDiagnostics.advice(ProviderStatus.Unreachable("دسترسی نیست"))
        assertTrue(advice.contains("Base URL"))
        assertTrue(advice.contains("شبکه"))
    }

    @Test
    fun `sameEndpoint ignores trailing slash and spaces`() {
        val a = ProviderEndpoint("https://api.example.com/v1", "gpt-4o")
        val b = ProviderEndpoint("  https://api.example.com/v1/  ", " gpt-4o ")
        assertTrue(ProviderDiagnostics.sameEndpoint(a, b))
    }

    @Test
    fun `sameEndpoint is false for a different host or model`() {
        val base = ProviderEndpoint("https://api.example.com/v1", "gpt-4o")
        assertFalse(ProviderDiagnostics.sameEndpoint(base, base.copy(baseUrl = "https://other.example.com/v1")))
        assertFalse(ProviderDiagnostics.sameEndpoint(base, base.copy(model = "gpt-4o-mini")))
    }
}
