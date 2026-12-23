package ir.shopmanager.feature.logs

import ir.shopmanager.core.common.LogLevel
import ir.shopmanager.data.local.AppLogEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogFiltersTest {

    private val now = 1_700_000_000_000L
    private val day = LogFilters.DAY_MILLIS

    private fun entry(id: Long, ageDays: Int, level: String, tag: String, message: String) =
        AppLogEntry(id = id, timestamp = now - ageDays * day, level = level, tag = tag, message = message)

    private val entries = listOf(
        entry(1, 0, "I", "Shop", "order created"),
        entry(2, 0, "E", "Woo", "network timeout"),
        entry(3, 5, "I", "Agent", "tool call finished"),
        entry(4, 10, "W", "Shop", "low stock for SKU"),
        entry(5, 40, "E", "Sync", "AUTH failed"),
    )

    private fun ids(filtered: List<AppLogEntry>) = filtered.map { it.id }

    @Test
    fun `level filter keeps only matching entries`() {
        assertEquals(listOf(2L, 5L), ids(LogFilters.apply(entries, LogLevel.Error, "", 0, now)))
        assertEquals(listOf(1L, 3L), ids(LogFilters.apply(entries, LogLevel.Info, "", 0, now)))
        assertEquals(listOf(4L), ids(LogFilters.apply(entries, LogLevel.Warn, "", 0, now)))
        assertEquals(emptyList<Long>(), ids(LogFilters.apply(entries, LogLevel.Debug, "", 0, now)))
    }

    @Test
    fun `null level means all levels`() {
        assertEquals(ids(entries), ids(LogFilters.apply(entries, null, "", 0, now)))
    }

    @Test
    fun `search matches message case-insensitively`() {
        assertEquals(listOf(2L), ids(LogFilters.apply(entries, null, "TIMEOUT", 0, now)))
        assertEquals(listOf(2L), ids(LogFilters.apply(entries, null, "network", 0, now)))
    }

    @Test
    fun `search matches tag case-insensitively`() {
        assertEquals(listOf(5L), ids(LogFilters.apply(entries, null, "sync", 0, now)))
        assertEquals(listOf(1L, 4L), ids(LogFilters.apply(entries, null, "SHOP", 0, now)))
    }

    @Test
    fun `search is trimmed`() {
        assertEquals(listOf(2L), ids(LogFilters.apply(entries, null, "  timeout  ", 0, now)))
    }

    @Test
    fun `empty search returns all entries`() {
        assertEquals(entries, LogFilters.apply(entries, null, "", 0, now))
        assertEquals(entries, LogFilters.apply(entries, null, "   ", 0, now))
    }

    @Test
    fun `days window keeps the exact boundary and drops older entries`() {
        val boundary = entry(10, 7, "I", "Shop", "exactly seven days old")
        val justOlder = entry(11, 7, "I", "Shop", "one millisecond too old")
            .copy(timestamp = now - 7 * day - 1)
        val recent = entry(12, 1, "I", "Shop", "recent")
        val input = listOf(boundary, justOlder, recent)

        assertEquals(listOf(10L, 12L), ids(LogFilters.apply(input, null, "", 7, now)))
    }

    @Test
    fun `days zero means no time limit`() {
        assertEquals(entries, LogFilters.apply(entries, null, "", 0, now))
    }

    @Test
    fun `combination of level search and days`() {
        assertEquals(listOf(3L), ids(LogFilters.apply(entries, LogLevel.Info, "tool", 7, now)))
        assertEquals(emptyList<Long>(), ids(LogFilters.apply(entries, LogLevel.Info, "tool", 1, now)))
        assertEquals(emptyList<Long>(), ids(LogFilters.apply(entries, LogLevel.Error, "tool", 7, now)))
        assertEquals(listOf(5L), ids(LogFilters.apply(entries, LogLevel.Error, "auth", 90, now)))
    }

    @Test
    fun `share text starts with the report header`() {
        val text = LogFilters.shareText(listOf(entries.first()))
        assertTrue(text.startsWith(LogFilters.SHARE_HEADER))
        assertTrue(text.contains("Shop: order created"))
    }
}
