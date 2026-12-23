package ir.shopmanager.feature.systemsettings

import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.local.SystemLimitGroup
import ir.shopmanager.data.local.SystemLimitInput
import ir.shopmanager.data.local.SystemLimitSpec
import ir.shopmanager.data.local.SystemLimits
import ir.shopmanager.data.local.systemValue

/** One editable row of the system settings screen. */
data class SystemLimitRow(
    val spec: SystemLimitSpec,
    /** Raw text field content, as the user typed it (Persian digits allowed). */
    val text: String,
    /** Persian validation message, or null when [text] is a valid value. */
    val error: String? = null,
    /** True when [text] differs from the stored value (the row waits for «ذخیره»). */
    val dirty: Boolean = false,
)

/** Form state of the «تنظیمات سیستمی» screen: one row per limit plus the save feedback. */
data class SystemSettingsUi(
    val rows: List<SystemLimitRow> = emptyList(),
    val saved: Boolean = false,
) {
    /** Rows grouped for display, in [SystemLimitGroup] declaration order. */
    val groups: List<Pair<SystemLimitGroup, List<SystemLimitRow>>>
        get() = SystemLimitGroup.entries.mapNotNull { group ->
            rows.filter { it.spec.group == group }.takeIf { it.isNotEmpty() }?.let { group to it }
        }

    /** True when every row is valid and at least one row changed. */
    val canSave: Boolean get() = rows.any { it.dirty } && rows.none { it.error != null }
}

/**
 * Builds the initial rows from a settings snapshot, one per [SystemLimits.all] entry.
 *
 * Kept as a pure function so the mapping (stored value -> editable text) is unit-testable
 * without Android or DataStore.
 */
fun systemLimitRows(settings: ShopSettings): List<SystemLimitRow> =
    SystemLimits.all.map { spec ->
        SystemLimitRow(spec = spec, text = settings.systemValue(spec).toString())
    }

/**
 * Applies one text edit to the rows: the row's text changes and its error is re-validated
 * immediately. Rows are matched by spec id, so the order never matters.
 */
fun List<SystemLimitRow>.withEditedText(id: String, text: String): List<SystemLimitRow> = map { row ->
    if (row.spec.id != id) {
        row
    } else {
        val error = when (val parsed = row.spec.parse(text)) {
            is SystemLimitInput.Valid -> null
            is SystemLimitInput.Invalid -> parsed.messageFa
        }
        row.copy(text = text, error = error, dirty = true)
    }
}

/**
 * Marks [rows] clean against [settings] after a successful save, and refreshes their text from
 * the stored (clamped) value so what is shown is exactly what a consumer will read.
 */
fun List<SystemLimitRow>.reloadedFrom(settings: ShopSettings): List<SystemLimitRow> = map { row ->
    row.copy(text = settings.systemValue(row.spec).toString(), error = null, dirty = false)
}

/** Rows that parse to a valid value and differ from [settings], as (spec, value) pairs. */
fun List<SystemLimitRow>.pendingValues(settings: ShopSettings): List<Pair<SystemLimitSpec, Long>> =
    mapNotNull { row ->
        val parsed = row.spec.parse(row.text)
        if (parsed !is SystemLimitInput.Valid || parsed.value == settings.systemValue(row.spec)) return@mapNotNull null
        row.spec to parsed.value
    }
