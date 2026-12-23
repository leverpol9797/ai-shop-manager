package ir.shopmanager.agent.diagnostics

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.core.common.LogLevel
import ir.shopmanager.data.local.AppLogEntry
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** In-memory [AppLogReader]: stands in for the Room DAO so the tools run on the JVM. */
class FakeLogReader(entries: List<AppLogEntry> = emptyList()) : AppLogReader {
    private val rows = entries.toMutableList()
    var cleared = false
        private set

    override fun recent(limit: Int): Flow<List<AppLogEntry>> = flowOf(rows.sortedByDescending { it.timestamp }.take(limit))

    override suspend fun clear() {
        rows.clear()
        cleared = true
    }
}

class LogToolsTest {

    private val emptyArgs = JsonObject(emptyMap())

    private fun entry(
        id: Long = 1,
        timestamp: Long = 1_735_000_000_000,
        level: String = "I",
        tag: String = "Chat",
        message: String = "turn started",
    ) = AppLogEntry(id = id, timestamp = timestamp, level = level, tag = tag, message = message)

    /** Three rows, newest first by timestamp, one per distinct level. */
    private val sample = listOf(
        entry(id = 1, timestamp = 3_000, level = "D", tag = "ProviderClient", message = "request prepared"),
        entry(id = 2, timestamp = 2_000, level = "W", tag = "Chat", message = "retry after timeout"),
        entry(id = 3, timestamp = 1_000, level = "E", tag = "ToolRegistry", message = "execute failed: timeout"),
    )

    private fun tools(reader: AppLogReader): Map<String, AgentTool> = LogTools(reader).all().associateBy { it.name }

    private fun args(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject {
        pairs.forEach { (key, value) -> put(key, value) }
    }

    @Test
    fun `log tools expose the expected names and risk levels`() {
        val all = LogTools(FakeLogReader()).all()
        assertEquals(setOf("logs.search", "logs.recent", "logs.errors", "logs.clear"), all.map { it.name }.toSet())
        assertEquals(RiskLevel.Medium, all.first { it.name == "logs.clear" }.risk)
        assertTrue(all.filter { it.name != "logs.clear" }.all { it.risk == RiskLevel.Low })
    }

    @Test
    fun `search filters by query in message or tag case-insensitively`() {
        // The DAO returns newest first; the filter must keep that order.
        val entries = (sample + entry(id = 4, timestamp = 500, level = "I", tag = "Woo", message = "Timeout on PRODUCTS"))
            .sortedByDescending { it.timestamp }
        val byMessage = filterLogs(entries, LogQuery("timeout"))
        val byTag = filterLogs(entries, LogQuery("provider"))

        assertEquals(listOf(2L, 3L, 4L), byMessage.map { it.id })
        assertEquals(listOf(1L), byTag.map { it.id })
    }

    @Test
    fun `search filters by exact level and by tag substring`() {
        assertEquals(listOf(2L), filterLogs(sample, LogQuery("", level = LogLevel.Warn)).map { it.id })
        assertEquals(listOf(1L), filterLogs(sample, LogQuery("", tag = "provider")).map { it.id })
        assertEquals(listOf(3L), filterLogs(sample, LogQuery("failed", level = LogLevel.Error)).map { it.id })
    }

    @Test
    fun `search tool honours the limit and reports the parsed filters`() = runTest {
        val reader = FakeLogReader(sample)
        val tool = tools(reader).getValue("logs.search")

        val limited = tool.execute(args("query" to "timeout", "limit" to "1"))
        assertEquals(1, limited.content.lineSequence().count { it.startsWith("- ") })
        assertTrue(limited.content.contains("retry after timeout"))

        val none = tool.execute(args("query" to "nothing-matches"))
        assertFalse(none.isError)
        assertEquals("سطر لاگی با این فیلتر پیدا نشد.", none.content)
    }

    @Test
    fun `search rejects a blank query`() = runTest {
        val result = tools(FakeLogReader(sample)).getValue("logs.search").execute(args("query" to "  "))

        assertTrue(result.isError)
        assertTrue(result.content.contains("query"))
    }

    @Test
    fun `recent honours min level and default limit`() = runTest {
        val tool = tools(FakeLogReader(sample)).getValue("logs.recent")

        val all = tool.execute(emptyArgs)
        assertEquals(3, all.content.lineSequence().count { it.startsWith("- ") })

        val warningsUp = tool.execute(args("minLevel" to "W"))
        val ids = warningsUp.content.lineSequence().filter { it.startsWith("- ") }.toList()
        assertEquals(2, ids.size)
        assertTrue(ids.any { it.contains("| W |") })
        assertTrue(ids.any { it.contains("| E |") })
    }

    @Test
    fun `errors returns only warn and error rows`() = runTest {
        val content = tools(FakeLogReader(sample)).getValue("logs.errors").execute(emptyArgs).content

        assertFalse(content.contains("| D |"))
        assertFalse(content.contains("| I |"))
        assertTrue(content.contains("| W |"))
        assertTrue(content.contains("| E |"))
    }

    @Test
    fun `clear empties the table through the DAO`() = runTest {
        val reader = FakeLogReader(sample)
        val result = tools(reader).getValue("logs.clear").execute(emptyArgs)

        assertFalse(result.isError)
        assertTrue(reader.cleared)
        assertEquals("سطر لاگی با این فیلتر پیدا نشد.", tools(reader).getValue("logs.recent").execute(emptyArgs).content)
    }

    @Test
    fun `long messages are truncated and whitespace collapsed`() {
        val long = entry(message = "line one\n" + "x".repeat(MAX_MESSAGE_CHARS * 2))
        val text = formatLogEntries(listOf(long))

        assertTrue(text.contains("[بریده شد]"))
        assertFalse(text.contains("\n" + "x"))
        assertTrue(truncate("a\n\n b") == "a b")
    }

    @Test
    fun `limit parsing clamps to the allowed range`() {
        assertEquals(DEFAULT_LOG_ROWS, parseLimit(null))
        assertEquals(DEFAULT_LOG_ROWS, parseLimit("not-a-number"))
        assertEquals(1, parseLimit("0"))
        assertEquals(MAX_LOG_ROWS, parseLimit("9999"))
        assertEquals(7, parseLimit("7"))
    }

    @Test
    fun `level parsing accepts codes names and blanks`() {
        assertEquals(null, parseLevel(null))
        assertEquals(null, parseLevel(" "))
        assertEquals(LogLevel.Error, parseLevel("e"))
        assertEquals(LogLevel.Warn, parseLevel("WARN"))
        assertEquals(LogLevel.Info, parseLevel("Info"))
        assertEquals(LogLevel.Debug, parseLevel("D"))
    }
}
