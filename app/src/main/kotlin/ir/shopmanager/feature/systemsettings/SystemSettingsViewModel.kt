package ir.shopmanager.feature.systemsettings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.toPersianDigits
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.local.SystemLimitSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * State for the «تنظیمات سیستمی» screen.
 *
 * Saving is explicit (a «ذخیره» button), unlike the profile toggles on the main settings screen:
 * these are many numeric fields and a half-typed number (e.g. `6` on the way to `60000`) must not
 * become the live budget of a running agent. [resetAll] restores every limit to its default.
 */
class SystemSettingsViewModel(
    private val container: AppContainer,
    initial: ShopSettings,
) : ViewModel() {
    private var stored: ShopSettings = initial
    private val _ui = MutableStateFlow(SystemSettingsUi(rows = systemLimitRows(initial)))
    val ui: StateFlow<SystemSettingsUi> = _ui.asStateFlow()

    /** Applies a text edit from one field; the row is re-validated immediately. */
    fun edit(spec: SystemLimitSpec, text: String) {
        _ui.value = _ui.value.copy(rows = _ui.value.rows.withEditedText(spec.id, text), saved = false)
    }

    /** Restores one field to its default without saving; the user still presses «ذخیره». */
    fun reset(spec: SystemLimitSpec) {
        edit(spec, spec.default.toString())
    }

    /** Restores every field to its default without saving. */
    fun resetAll() {
        _ui.value = _ui.value.copy(
            rows = _ui.value.rows.map { row -> row.copy(text = row.spec.default.toString(), error = null, dirty = true) },
            saved = false,
        )
    }

    /** Persists every valid changed row. Invalid rows are never written. */
    fun save() {
        val rows = _ui.value.rows
        if (rows.any { it.error != null }) return
        val pending = rows.pendingValues(stored)
        viewModelScope.launch {
            val repo = container.settingsRepository
            pending.forEach { (spec, value) -> repo.setSystemLimit(spec, value) }
            // Re-read the clamped stored values so the fields show exactly what consumers see.
            stored = repo.settings.first()
            _ui.value = _ui.value.copy(rows = _ui.value.rows.reloadedFrom(stored), saved = true)
            container.logger.i("SystemSettings", "saved ${pending.size} limits")
        }
    }

    /** Persists the defaults for every limit (a real DataStore reset, not only the fields). */
    fun resetAndSave() {
        viewModelScope.launch {
            container.settingsRepository.resetSystemLimits()
            stored = container.settingsRepository.settings.first()
            _ui.value = _ui.value.copy(rows = systemLimitRows(stored), saved = true)
            container.logger.i("SystemSettings", "all limits reset to defaults")
        }
    }
}

/** Formats a spec's default for the «بازگردانی به پیش‌فرض» hint text. */
fun SystemLimitSpec.defaultTextFa(): String = default.toPersianDigits()

