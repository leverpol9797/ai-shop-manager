package ir.shopmanager.data.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM tests for the runtime-limit catalogue: the defaults must equal the old hard-coded
 * constants, every spec must map onto exactly one [ShopSettings] field, and input parsing must
 * accept Persian digits while rejecting out-of-range values.
 */
class SystemLimitsTest {

    @Test
    fun `defaults equal the constants that were hard-coded before the screen`() {
        val expected = mapOf(
            SystemLimits.CONTEXT_MAX_CHARS to 60_000L,
            SystemLimits.TRANSCRIPT_MAX_CHARS to 60_000L,
            SystemLimits.AGENT_MAX_STEPS to 6L,
            SystemLimits.LOOP_MAX_IDENTICAL_CALLS to 3L,
            SystemLimits.LOOP_MAX_TOTAL_CALLS to 40L,
            SystemLimits.RETRY_MAX_ATTEMPTS to 3L,
            SystemLimits.RETRY_INITIAL_DELAY_MS to 800L,
            SystemLimits.RETRY_MAX_DELAY_MS to 8_000L,
            SystemLimits.SHELL_TIMEOUT_MS to 15_000L,
            SystemLimits.SHELL_MAX_OUTPUT_BYTES to 32_768L,
            SystemLimits.WORKSPACE_MAX_READ_BYTES to 64L * 1024,
            SystemLimits.WORKSPACE_MAX_WRITE_BYTES to 128L * 1024,
            SystemLimits.WORKSPACE_MAX_OVERWRITE_BYTES to 256L * 1024,
            SystemLimits.WORKSPACE_MAX_ENTRIES to 200L,
            SystemLimits.MEMORY_MAX_BYTES to 256L * 1024,
            SystemLimits.DEV_SEARCH_MAX_FILES to 2_000L,
            SystemLimits.DEV_SEARCH_MAX_BYTES to 1024L * 1024,
            SystemLimits.DEV_PATCH_MAX_BYTES to 1024L * 1024,
            SystemLimits.HTTP_FETCH_MAX_BYTES to 65_536L,
            SystemLimits.MCP_MAX_PAGES to 20L,
            SystemLimits.MCP_MAX_SSE_LINES to 20_000L,
            SystemLimits.PROVIDER_TEXT_ATTACHMENT_CHARS to 20_000L,
            SystemLimits.KMP_INPUT_TEXT_CHARS to 20_000L,
            SystemLimits.CHAT_ATTACHMENT_TEXT_CHARS to 20_000L,
            SystemLimits.ATTACHMENT_MAX_IMAGE_MB to 20L,
        )

        assertEquals(expected.size, SystemLimits.all.size)
        SystemLimits.all.forEach { spec ->
            assertEquals(spec.id, expected.getValue(spec), spec.default)
        }
    }

    @Test
    fun `ids are unique and every spec maps to a settings field round-trip`() {
        assertEquals(SystemLimits.all.size, SystemLimits.all.map { it.id }.toSet().size)
        val base = ShopSettings()
        SystemLimits.all.forEach { spec ->
            assertEquals(spec.default, base.systemValue(spec))
            val changed = spec.coerce(spec.default + 1)
            val edited = base.withSystemValue(spec, changed)
            assertEquals(changed, edited.systemValue(spec))
            // Editing one limit must not touch another.
            SystemLimits.all.filter { it != spec }.forEach { other ->
                assertEquals(base.systemValue(other), edited.systemValue(other))
            }
        }
    }

    @Test
    fun `withSystemValue clamps out-of-range input instead of storing it`() {
        val spec = SystemLimits.AGENT_MAX_STEPS

        val tooBig = ShopSettings().withSystemValue(spec, 10_000)
        val negative = ShopSettings().withSystemValue(spec, -5)

        assertEquals(spec.max, tooBig.systemValue(spec))
        assertEquals(spec.min, negative.systemValue(spec))
    }

    @Test
    fun `parse accepts ascii and persian digits with separators`() {
        val spec = SystemLimits.CONTEXT_MAX_CHARS

        assertEquals(SystemLimitInput.Valid(60_000), spec.parse("60000"))
        assertEquals(SystemLimitInput.Valid(60_000), spec.parse("۶۰۰۰۰"))
        assertEquals(SystemLimitInput.Valid(60_000), spec.parse("60,000"))
        assertEquals(SystemLimitInput.Valid(60_000), spec.parse(" ۶۰٬۰۰۰ "))
    }

    @Test
    fun `parse rejects empty, non-numeric and out-of-range input`() {
        val spec = SystemLimits.AGENT_MAX_STEPS

        assertTrue(spec.parse("") is SystemLimitInput.Invalid)
        assertTrue(spec.parse("abc") is SystemLimitInput.Invalid)
        assertTrue(spec.parse("6x") is SystemLimitInput.Invalid)
        assertTrue(spec.parse("0") is SystemLimitInput.Invalid)
        assertTrue(spec.parse("999") is SystemLimitInput.Invalid)
        assertEquals(SystemLimitInput.Valid(spec.min), spec.parse("1"))
        assertEquals(SystemLimitInput.Valid(spec.max), spec.parse("50"))
    }

    @Test
    fun `parse error messages are persian and mention the bound`() {
        val spec = SystemLimits.AGENT_MAX_STEPS

        val low = spec.parse("0") as SystemLimitInput.Invalid
        val high = spec.parse("999") as SystemLimitInput.Invalid

        assertTrue(low.messageFa.contains("۱"))
        assertTrue(high.messageFa.contains("۵۰"))
        assertTrue(Regex("[\u0600-\u06FF]").containsMatchIn(high.messageFa))
    }

    @Test
    fun `byId finds every spec and returns null for unknown ids`() {
        SystemLimits.all.forEach { assertEquals(it, SystemLimits.byId(it.id)) }
        assertNull(SystemLimits.byId("no_such_limit"))
        assertNotNull(SystemLimits.byId(SystemLimits.MEMORY_MAX_BYTES.id))
    }

    @Test
    fun `image attachment cap defaults to 20 MB and parses megabytes`() {
        val spec = SystemLimits.ATTACHMENT_MAX_IMAGE_MB

        assertEquals(SystemLimitGroup.Attachments, spec.group)
        assertEquals(20L, spec.default)
        assertEquals(1L, spec.min)
        assertEquals(100L, spec.max)
        assertEquals(SystemLimitInput.Valid(20), spec.parse("۲۰"))
        assertEquals(SystemLimitInput.Valid(100), spec.parse("100"))
        assertTrue(spec.parse("0") is SystemLimitInput.Invalid)
        assertTrue(spec.parse("101") is SystemLimitInput.Invalid)
        val persian = Regex("[\u0600-\u06FF]")
        assertTrue(persian.containsMatchIn(spec.labelFa))
        assertTrue(persian.containsMatchIn(spec.hintFa))
    }

    @Test
    fun `image attachment cap is clamped on write`() {
        val spec = SystemLimits.ATTACHMENT_MAX_IMAGE_MB
        val settings = ShopSettings()

        assertEquals(spec.max, settings.withSystemValue(spec, Long.MAX_VALUE).systemValue(spec))
        assertEquals(spec.min, settings.withSystemValue(spec, -1).systemValue(spec))
    }

    @Test
    fun `catalogue spans every group`() {
        SystemLimitGroup.entries.forEach { group ->
            assertTrue("group ${group.name} has no limits", SystemLimits.all.any { it.group == group })
        }
    }
}
