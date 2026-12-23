package ir.shopmanager.agent.diagnostics

import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.core.common.LogLevel
import ir.shopmanager.data.local.AppLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory [AppLogReader]; the Room DAO is not available on the JVM. */
private class FakeLogReader(initial: List<AppLogEntry>) : AppLogReader {
    var entries = initial
    var cleared = false
    override fun recent(limit: Int): Flow<List<AppLogEntry>> = flowOf(entries.take(limit))
    override suspend fun clear() {
        cleared = true
        entries = emptyList()
    }
}

private fun entry(level: String, tag: String, message: String, at: Long = 1_700_000_000_000) =
    AppLogEntry(timestamp = at, level = level, tag = tag, message = message)

/**
 * The `logs.*` tools are how the agent diagnoses its own failures, so their filtering,
 * truncation and risk gating are pinned here without Android.
 */
class LogToolsTest {

    private val sample = listOf(
        entry("E", "Provider", "اتصال به سرویس مدل برقرار نشد"),
        entry("W", "MCP", "پاسخ سرور کند بود"),
        entry("I", "Chat", "turn start session=s1 tools=12"),
        entry("D", "Chat", "stream delta"),
    )

    private fun tool(name: String, reader: AppLogReader) =
        LogTools(reader).all().first { it.name == name }

    @Test
    fun `search matches message and tag case-insensitively`() = runBlocking {
        val reader = FakeLogReader(sample)
        val byMessage = tool("logs.search", reader).execute(args("query" to "اتصال"))
        assertTrue(byMessage.content.contains("Provider"))
        assertFalse(byMessage.content.contains("turn start"))

        val byTag = tool("logs.search", reader).execute(args("query" to "chat"))
        assertTrue(byTag.content.contains("turn start"))
        assertTrue(byTag.content.contains("stream delta"))
        assertFalse(byTag.content.contains("اتصال"))
    }

    @Test
    fun `search applies the level filter exactly`() = runBlocking {
        val result = tool("logs.search", FakeLogReader(sample)).execute(args("query" to "", "level" to "E"))
        // An empty query is rejected: a level-only search would otherwise scan blindly.
        assertTrue(result.isError)

        // «و» appears in both the error and the warning message, so only the level filter
        // can separate them.
        val unfiltered = tool("logs.search", FakeLogReader(sample)).execute(args("query" to "و"))
        assertTrue(unfiltered.content.contains("Provider"))
        assertTrue(unfiltered.content.contains("MCP"))

        val withQuery = tool("logs.search", FakeLogReader(sample)).execute(args("query" to "و", "level" to "E"))
        assertTrue(withQuery.content.contains("Provider"))
        assertFalse(withQuery.content.contains("MCP"))
    }

    @Test
    fun `errors tool keeps only warnings and errors`() = runBlocking {
        val result = tool("logs.errors", FakeLogReader(sample)).execute(JsonObject(emptyMap()))
        assertTrue(result.content.contains("Provider"))
        assertTrue(result.content.contains("MCP"))
        assertFalse(result.content.contains("turn start"))
    }

    @Test
    fun `recent honours the requested limit and defaults`() = runBlocking {
        val many = (1..30).map { entry("I", "Chat", "line $it", at = it.toLong()) }
        val limited = tool("logs.recent", FakeLogReader(many)).execute(args("limit" to "5"))
        assertEquals(5, limited.content.lines().size)

        val invalid = tool("logs.recent", FakeLogReader(many)).execute(args("limit" to "abc"))
        assertEquals(DEFAULT_LOG_ROWS, invalid.content.lines().size)
    }

    @Test
    fun `clear is medium risk and empties the table`() = runBlocking {
        val reader = FakeLogReader(sample)
        val clear = tool("logs.clear", reader)
        assertEquals(RiskLevel.Medium, clear.risk)
        val result: ToolResult = clear.execute(JsonObject(emptyMap()))
        assertFalse(result.isError)
        assertTrue(reader.cleared)
        assertTrue(reader.entries.isEmpty())
    }

    @Test
    fun `read tools are low risk`() {
        val reader = FakeLogReader(sample)
        val reads = LogTools(reader).all().filter { it.name != "logs.clear" }
        assertTrue(reads.isNotEmpty())
        assertTrue(reads.all { it.risk == RiskLevel.Low })
    }

    @Test
    fun `a failing dao is reported as a tool error, not thrown`() = runBlocking {
        val failing = object : AppLogReader {
            override fun recent(limit: Int): Flow<List<AppLogEntry>> = kotlinx.coroutines.flow.flow { error("disk I/O") }
            override suspend fun clear() = error("disk I/O")
        }
        val read = tool("logs.recent", failing).execute(JsonObject(emptyMap()))
        assertTrue(read.isError)
        assertTrue(read.content.contains("disk I/O"))

        val cleared = tool("logs.clear", failing).execute(JsonObject(emptyMap()))
        assertTrue(cleared.isError)
    }

    @Test
    fun `formatted output truncates very long messages`() {
        val long = "x".repeat(MAX_MESSAGE_CHARS + 50)
        val text = formatLogEntries(listOf(entry("E", "T", long)))
        assertTrue(text.contains("بریده شد"))
        assertTrue(text.length < long.length)
    }

    @Test
    fun `severity ordering treats unknown codes as debug`() {
        assertEquals(LogLevel.Error.ordinal, severity("e"))
        assertEquals(LogLevel.Warn.ordinal, severity("WARNING"))
        assertEquals(LogLevel.Info.ordinal, severity("I"))
        assertEquals(LogLevel.Debug.ordinal, severity("?"))
    }

    private fun args(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject {
        pairs.forEach { (key, value) -> put(key, value) }
    }
}
