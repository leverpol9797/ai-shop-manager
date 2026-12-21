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

    fun clear() {
        viewModelScope.launch {
            container.database.logDao().clear()
            container.logger.i("Log", "log cleared by user")
        }
    }

    fun markCopied() {
        _ui.value = _ui.value.copy(copied = true)
    }

    /** Plain text export of the filtered view, ready to paste into a report. */
    fun exportText(): String {
        val u = _ui.value
        return filtered(u).joinToString("\n") { e ->
            val jalali = JalaliDate.fromInstant(Instant.fromEpochMilliseconds(e.timestamp))
            "$jalali ${e.level} ${e.tag}: ${e.message}"
        }
    }

    companion object {
        fun filtered(ui: LogsUi): List<AppLogEntry> {
            val q = ui.search.trim()
            return ui.entries.filter { e ->
                (ui.levelFilter == null || e.level == ui.levelFilter.code) &&
                    (q.isEmpty() || e.message.contains(q, ignoreCase = true) ||
                        e.tag.contains(q, ignoreCase = true))
            }
        }
    }
}
