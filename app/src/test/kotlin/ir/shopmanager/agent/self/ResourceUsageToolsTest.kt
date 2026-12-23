package ir.shopmanager.agent.self

import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The resource tool reports only what it was given, and fails softly. */
class ResourceUsageToolsTest {

    private val sample = ResourceUsage(
        availableMemoryBytes = 2L * 1024 * 1024 * 1024,
        totalMemoryBytes = 8L * 1024 * 1024 * 1024,
        appHeapLimitBytes = 512L * 1024 * 1024,
        appHeapUsedBytes = 128L * 1024 * 1024,
        freeDiskBytes = 4L * 1024 * 1024 * 1024,
        totalDiskBytes = 64L * 1024 * 1024 * 1024,
    )

    private fun tool(provider: () -> ResourceUsage) = ResourceUsageTools(provider).all().single()

    @Test
    fun `bytes are formatted with Persian digits and a decimal separator`() {
        assertEquals("۵۱۲ بایت", formatBytesFa(512))
        assertEquals("۱ کیلوبایت", formatBytesFa(1024))
        assertEquals("۱٫۵ مگابایت", formatBytesFa(1024L * 1024 * 3 / 2))
        assertEquals("۲ گیگابایت", formatBytesFa(2L * 1024 * 1024 * 1024))
        assertEquals("نامشخص", formatBytesFa(0))
    }

    @Test
    fun `the summary reports memory, heap, storage and pressure`() {
        val text = describeUsageFa(sample)
        assertTrue(text.contains("۸ گیگابایت"))
        assertTrue(text.contains("۲ گیگابایت"))
        assertTrue(text.contains("۵۱۲ مگابایت"))
        assertTrue(text.contains("۱۲۸ مگابایت"))
        assertTrue(text.contains("۶۴ گیگابایت"))
        assertTrue(text.contains("عادی"))
    }

    @Test
    fun `low memory pressure is stated plainly`() {
        assertTrue(describeUsageFa(sample.copy(lowMemory = true)).contains("کم‌حافظه"))
    }

    @Test
    fun `missing totals are not invented`() {
        val text = describeUsageFa(ResourceUsage(availableMemoryBytes = 1024L * 1024))
        assertTrue(text.contains("۱ مگابایت"))
        assertFalse(text.contains("کل:"))
        assertFalse(text.contains("هپ اپ"))
        assertFalse(text.contains("ذخیره‌سازی"))
    }

    @Test
    fun `the tool is low risk and read-only`() {
        val t = tool { sample }
        assertEquals("system.resource_usage", t.name)
        assertEquals(RiskLevel.Low, t.risk)
        assertEquals(setOf("type", "properties"), (t.parameters as JsonObject).keys)
    }

    @Test
    fun `executing returns the provider snapshot`() = runBlocking {
        val result: ToolResult = tool { sample }.execute(JsonObject(emptyMap()))
        assertFalse(result.isError)
        assertTrue(result.content.contains("۸ گیگابایت"))
    }

    @Test
    fun `a failing provider becomes a tool error`() = runBlocking {
        val result = tool { error("statfs failed") }.execute(JsonObject(emptyMap()))
        assertTrue(result.isError)
        assertTrue(result.content.contains("statfs failed"))
    }
}
