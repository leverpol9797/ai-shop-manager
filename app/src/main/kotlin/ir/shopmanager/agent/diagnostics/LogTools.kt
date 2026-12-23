package ir.shopmanager.agent.diagnostics

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.LogLevel
import ir.shopmanager.data.local.AppLogEntry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Read-only (plus one gated clear) tools over the in-app log table.
 *
 * They exist so the agent can diagnose its own failures instead of guessing: the app already
 * writes every log line (already redacted by [ir.shopmanager.core.common.AppLogger]) to Room.
 * The DAO is passed as a small port ([AppLogReader]) so the tools stay JVM-testable.
 */
class LogTools(private val logs: AppLogReader) {
    fun all(): List<AgentTool> = listOf(SearchLogsTool(), RecentLogsTool(), ErrorLogsTool(), ClearLogsTool())

    private inner class SearchLogsTool : AgentTool {
        override val name = "logs.search"
        override val description =
            "جستجوی متن در لاگ‌های داخلی اپ (حساس به بزرگی حروف نیست) با فیلتر اختیاری سطح، تگ و تعداد. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("query") { put("type", "string"); put("description", "عبارت جستجو در پیام یا تگ لاگ") }
                putJsonObject("level") {
                    put("type", "string")
                    put("description", "فیلتر سطح: D، I، W یا E (اختیاری، پیش‌فرض همه)")
                }
                putJsonObject("tag") { put("type", "string"); put("description", "فیلتر تگ لاگ (اختیاری)") }
                putJsonObject("limit") { put("type", "number"); put("description", "حداکثر تعداد سطر (پیش‌فرض ۲۰، حداکثر ۱۰۰)") }
            }
            putJsonArray("required") { add(JsonPrimitive("query")) }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val query = args["query"]?.jsonPrimitive?.content?.trim().orEmpty()
            if (query.isEmpty()) return ToolResult("پارامتر query لازم است.", true)
            val level = parseLevel(args["level"]?.jsonPrimitive?.content)
            val tag = args["tag"]?.jsonPrimitive?.content?.trim()?.takeIf { it.isNotEmpty() }
            val limit = parseLimit(args["limit"]?.jsonPrimitive?.content)
            return readLogs(limit) { entries ->
                filterLogs(entries, LogQuery(query = query, level = level, tag = tag)).take(limit)
            }
        }
    }

    private inner class RecentLogsTool : AgentTool {
        override val name = "logs.recent"
        override val description = "آخرین سطرهای لاگ داخلی اپ، از جدید به قدیم، با فیلتر اختیاری حداقل سطح (D/I/W/E). فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("limit") { put("type", "number"); put("description", "حداکثر تعداد سطر (پیش‌فرض ۲۰، حداکثر ۱۰۰)") }
                putJsonObject("minLevel") { put("type", "string"); put("description", "حداقل سطح: D، I، W یا E (اختیاری)") }
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val limit = parseLimit(args["limit"]?.jsonPrimitive?.content)
            val minLevel = parseLevel(args["minLevel"]?.jsonPrimitive?.content)
            return readLogs(limit) { entries ->
                val filtered = if (minLevel == null) entries else entries.filter { severity(it.level) >= minLevel.ordinal }
                filtered.take(limit)
            }
        }
    }

    private inner class ErrorLogsTool : AgentTool {
        override val name = "logs.errors"
        override val description = "فقط سطرهای خطا و هشدار (E و W) از لاگ داخلی اپ، برای عیب‌یابی سریع. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("limit") { put("type", "number"); put("description", "حداکثر تعداد سطر (پیش‌فرض ۲۰، حداکثر ۱۰۰)") }
            }
        }

        override suspend fun execute(args: JsonObject): ToolResult {
            val limit = parseLimit(args["limit"]?.jsonPrimitive?.content)
            return readLogs(limit) { entries -> entries.filter { severity(it.level) >= LogLevel.Warn.ordinal }.take(limit) }
        }
    }

    private inner class ClearLogsTool : AgentTool {
        override val name = "logs.clear"
        override val description = "پاک‌کردن تمام لاگ‌های داخلی اپ. این کار برگشت‌پذیر نیست و نیاز به تأیید کاربر دارد."
        override val risk = RiskLevel.Medium
        override val parameters = buildJsonObject { put("type", "object"); putJsonObject("properties") {} }

        override suspend fun execute(args: JsonObject): ToolResult = try {
            logs.clear()
            ToolResult("لاگ‌های داخلی اپ پاک شد.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ToolResult("پاک‌کردن لاگ‌ها با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}", true)
        }
    }

    /** Reads up to [limit] rows through the flow-based DAO, then applies [transform]. */
    private suspend fun readLogs(limit: Int, transform: (List<AppLogEntry>) -> List<AppLogEntry>): ToolResult = try {
        // The DAO page size is independent of the tool limit: filters run after loading, so a
        // search for a rare word still sees a wider window than its own result limit.
        val entries = logs.recent(DAO_PAGE_SIZE).first()
        ToolResult(formatLogEntries(transform(entries)))
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        ToolResult("خواندن لاگ‌ها با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}", true)
    }

    private companion object {
        /** Rows loaded before filtering; the log page itself loads 2000. */
        const val DAO_PAGE_SIZE = 500
    }
}

/**
 * Minimal DAO port the log tools depend on. The Room `AppLogDao` satisfies the same shape; a
 * fake in-memory implementation is used by the JVM tests.
 */
interface AppLogReader {
    fun recent(limit: Int = 1000): kotlinx.coroutines.flow.Flow<List<AppLogEntry>>
    suspend fun clear()
}

/** Filter criteria of `logs.search`; every field except [query] is optional. */
data class LogQuery(
    val query: String,
    val level: LogLevel? = null,
    val tag: String? = null,
)

/** Severity order of a stored level code; unknown codes count as Debug so they are never hidden. */
fun severity(code: String): Int = when (code.trim().uppercase()) {
    "E", "ERROR" -> LogLevel.Error.ordinal
    "W", "WARN", "WARNING" -> LogLevel.Warn.ordinal
    "I", "INFO" -> LogLevel.Info.ordinal
    else -> LogLevel.Debug.ordinal
}

/** Parses a user-supplied level (code or full name); null/blank means "no filter". */
fun parseLevel(raw: String?): LogLevel? = when (raw?.trim()?.uppercase()) {
    null, "" -> null
    "D", "DEBUG" -> LogLevel.Debug
    "I", "INFO" -> LogLevel.Info
    "W", "WARN", "WARNING" -> LogLevel.Warn
    "E", "ERROR" -> LogLevel.Error
    else -> null
}

/** Clamps the requested row count into 1..100; a missing or invalid value defaults to 20. */
fun parseLimit(raw: String?): Int = raw?.trim()?.toIntOrNull()?.coerceIn(1, MAX_LOG_ROWS) ?: DEFAULT_LOG_ROWS

const val DEFAULT_LOG_ROWS = 20
const val MAX_LOG_ROWS = 100

/** Longest message kept per line; the rest is cut with a marker so one huge row cannot flood the model. */
const val MAX_MESSAGE_CHARS = 400

/** Longest log message shown by a tool; the rest is cut so a stack trace cannot flood the output. */
const val MAX_MESSAGE_CHARS = 500

/**
 * Applies a [LogQuery] to [entries], keeping their order (newest first as the DAO returned them).
 *
 * [query] matches message or tag case-insensitively, [level] is an exact level match and
 * [tag] is a case-insensitive substring of the tag, so `Provider` finds `ProviderClient`.
 */
fun filterLogs(entries: List<AppLogEntry>, query: LogQuery): List<AppLogEntry> {
    val text = query.query.trim()
    val tag = query.tag?.trim()?.takeIf { it.isNotEmpty() }
    return entries.filter { entry ->
        (query.level == null || severity(entry.level) == query.level.ordinal) &&
            (tag == null || entry.tag.contains(tag, ignoreCase = true)) &&
            (text.isEmpty() || entry.message.contains(text, ignoreCase = true) || entry.tag.contains(text, ignoreCase = true))
    }
}

/**
 * Compact Persian report of log rows: Jalali timestamp, level code, tag and a truncated message.
 *
 * Messages were already redacted when written (AppLogger.redact), and they are truncated again
 * here so a stack trace cannot blow the tool output budget.
 */
fun formatLogEntries(entries: List<AppLogEntry>): String {
    if (entries.isEmpty()) return "سطر لاگی با این فیلتر پیدا نشد."
    return entries.joinToString("\n") { entry ->
        val date = ir.shopmanager.core.common.JalaliDate.fromInstant(kotlinx.datetime.Instant.fromEpochMilliseconds(entry.timestamp))
        "- $date | ${entry.level} | ${entry.tag} | ${truncate(entry.message)}"
    }
}

/** Collapses whitespace and cuts [text] to [max] characters with a Persian marker. */
fun truncate(text: String, max: Int = MAX_MESSAGE_CHARS): String {
    val flat = text.replace(Regex("\\s+"), " ").trim()
    return if (flat.length <= max) flat else flat.take(max) + "… [بریده شد]"
}
