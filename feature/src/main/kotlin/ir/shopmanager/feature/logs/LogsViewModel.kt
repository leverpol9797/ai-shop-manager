package ir.shopmanager.feature.logs

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.JalaliDate
import ir.shopmanager.core.common.LogLevel
import ir.shopmanager.data.local.AppLogEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.datetime.Instant

data class LogsUi(
    val entries: List<AppLogEntry> = emptyList(),
    val levelFilter: LogLevel? = null,
    val search: String = "",
    val days: Int = 0,
    val copied: Boolean = false,
)

class LogsViewModel(private val container: AppContainer) : ViewModel() {
    private val _ui = MutableStateFlow(LogsUi())
    val ui: StateFlow<LogsUi> = _ui.asStateFlow()

    init {
        viewModelScope.launch {
            container.database.logDao().recent(2000).collect { entries ->
                _ui.value = _ui.value.copy(entries = entries)
            }
        }
    }

    fun setLevel(level: LogLevel?) {
        _ui.value = _ui.value.copy(levelFilter = level)
    }

    fun setSearch(text: String) {
        _ui.value = _ui.value.copy(search = text, copied = false)
    }

    /** 0 means no time limit; otherwise only the last [days] days are shown. */
    fun setDays(days: Int) {
        _ui.value = _ui.value.copy(days = days)
    }

    fun clear() {
        viewModelScope.launch {
            container.database.logDao().clear()
            container.logger.i("Log", "log cleared by user")
        }
    }

    fun markCopied() {
        _ui.value = _ui.value.copy(copied = true)
    }

    /** Entries matching the current level, search and date filters. */
    fun filtered(now: Long = System.currentTimeMillis()): List<AppLogEntry> {
        val u = _ui.value
        return LogFilters.apply(u.entries, u.levelFilter, u.search, u.days, now)
    }

    /** Plain text export of the filtered view, ready to paste into a report. */
    fun exportText(): String = LogFilters.exportText(filtered())

    /** Export with the support-report header, used by the share action. */
    fun shareText(): String = LogFilters.shareText(filtered())
}

/**
 * Pure log filtering/formatting shared by the Log page and its unit tests.
 * Keeping it free of Android and Compose types makes it runnable on the JVM.
 */
object LogFilters {
    const val DAY_MILLIS: Long = 86_400_000L
    const val SHARE_HEADER: String = "گزارش لاگ مدیر فروشگاه"

    /**
     * Filters [entries] by [level] (null = all), [search] (message or tag,
     * case-insensitive) and [days] (0 = all, otherwise timestamp >= now - days).
     * An entry exactly on the window boundary is kept.
     */
    fun apply(
        entries: List<AppLogEntry>,
        level: LogLevel?,
        search: String,
        days: Int,
        now: Long,
    ): List<AppLogEntry> {
        val query = search.trim()
        val cutoff = if (days <= 0) Long.MIN_VALUE else now - days.toLong() * DAY_MILLIS
        return entries.filter { entry ->
            (level == null || entry.level == level.code) &&
                entry.timestamp >= cutoff &&
                (query.isEmpty() ||
                    entry.message.contains(query, ignoreCase = true) ||
                    entry.tag.contains(query, ignoreCase = true))
        }
    }

    fun formatTimestamp(timestamp: Long): String =
        JalaliDate.fromInstant(Instant.fromEpochMilliseconds(timestamp)).toString()

    /** One log line: `1405/9/30 D Shop: message`. */
    fun formatLine(entry: AppLogEntry): String =
        "${formatTimestamp(entry.timestamp)} ${entry.level} ${entry.tag}: ${entry.message}"

    fun exportText(entries: List<AppLogEntry>): String =
        entries.joinToString("\n", transform = ::formatLine)

    fun shareText(entries: List<AppLogEntry>): String =
        "$SHARE_HEADER\n${exportText(entries)}"
}
