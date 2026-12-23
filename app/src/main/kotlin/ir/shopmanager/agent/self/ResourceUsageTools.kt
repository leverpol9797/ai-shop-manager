package ir.shopmanager.agent.self

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.toPersianDigits
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * Snapshot of the device resources the app can see **without root**.
 *
 * Android exposes process/device memory through `ActivityManager.MemoryInfo` and storage
 * through `StatFs`; there is no CPU-per-process or per-app RAM figure for a normal app.
 * The platform layer builds this snapshot, so the tool below stays JVM-testable.
 */
data class ResourceUsage(
    /** Device RAM currently available to new processes, in bytes. */
    val availableMemoryBytes: Long,
    /** Total device RAM, in bytes (0 when the platform could not report it). */
    val totalMemoryBytes: Long = 0,
    /** Heap the app's own process may grow to, in bytes. */
    val appHeapLimitBytes: Long = 0,
    /** Heap actually in use by the app, in bytes. */
    val appHeapUsedBytes: Long = 0,
    /** Free bytes on the app's data partition. */
    val freeDiskBytes: Long = 0,
    /** Total bytes of the app's data partition. */
    val totalDiskBytes: Long = 0,
    /** True when the system reports low memory pressure. */
    val lowMemory: Boolean = false,
)

/**
 * Formats bytes as a Persian-readable size with one decimal (for example «۱٫۵ گیگابایت»).
 *
 * Binary units are used because Android reports memory that way; the dot is the Persian
 * decimal separator the rest of the UI uses.
 */
fun formatBytesFa(bytes: Long): String {
    if (bytes <= 0) return "نامشخص"
    val units = listOf("بایت" to 1L, "کیلوبایت" to 1024L, "مگابایت" to 1024L * 1024, "گیگابایت" to 1024L * 1024 * 1024)
    val (label, divisor) = units.lastOrNull { bytes >= it.second } ?: units.first()
    if (divisor == 1L) return "${bytes.toPersianDigits()} $label"
    val tenths = bytes * 10 / divisor
    val whole = tenths / 10
    val fraction = tenths % 10
    val number = if (fraction == 0L) whole.toPersianDigits() else "${whole.toPersianDigits()}٫${fraction.toPersianDigits()}"
    return "$number $label"
}

/** Persian summary of a [ResourceUsage] snapshot. */
fun describeUsageFa(usage: ResourceUsage): String = buildString {
    appendLine("منابع دستگاه (آنچه بدون روت قابل مشاهده است):")
    val total = usage.totalMemoryBytes
    if (total > 0) {
        val used = total - usage.availableMemoryBytes
        appendLine("- حافظهٔ کل: ${formatBytesFa(total)} · آزاد: ${formatBytesFa(usage.availableMemoryBytes)} · مصرف‌شده: ${formatBytesFa(used)}")
    } else {
        appendLine("- حافظهٔ آزاد: ${formatBytesFa(usage.availableMemoryBytes)}")
    }
    if (usage.appHeapLimitBytes > 0) {
        appendLine("- هپ اپ: ${formatBytesFa(usage.appHeapUsedBytes)} از ${formatBytesFa(usage.appHeapLimitBytes)}")
    }
    if (usage.totalDiskBytes > 0) {
        appendLine("- فضای ذخیره‌سازی: ${formatBytesFa(usage.freeDiskBytes)} آزاد از ${formatBytesFa(usage.totalDiskBytes)}")
    }
    append("- فشار حافظه: ${if (usage.lowMemory) "سیستم کم‌حافظه اعلام کرده" else "عادی"}")
}

/**
 * `system.resource_usage`: read-only memory and storage figures.
 *
 * It is honest about its limits: it never claims CPU or per-app RAM it cannot read on
 * Android without root, and it is Low risk because it only reads numbers.
 */
class ResourceUsageTools(private val usageProvider: () -> ResourceUsage) {

    fun all(): List<AgentTool> = listOf(ResourceUsageTool())

    private inner class ResourceUsageTool : AgentTool {
        override val name = "system.resource_usage"
        override val description =
            "مصرف منابع دستگاه را نشان می‌دهد: حافظهٔ آزاد/کل، هپ اپ، فضای ذخیره‌سازی و فشار حافظه. " +
                "بدون روت، CPU و رم هر فرآیند در اندروید قابل خواندن نیست و این ابزار چیزی از خود نمی‌سازد. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = buildJsonObject {
            put("type", "object")
            put("properties", buildJsonObject { })
        }

        override suspend fun execute(args: JsonObject): ToolResult = try {
            ToolResult(describeUsageFa(usageProvider()))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("خواندن منابع دستگاه با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}", true)
        }
    }
}
