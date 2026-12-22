package ir.shopmanager.feature.extensions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.agent.plugin.InstalledPlugin
import ir.shopmanager.agent.plugin.PluginManifest
import ir.shopmanager.agent.plugin.PluginRegistry
import ir.shopmanager.agent.skill.SkillCatalog
import ir.shopmanager.agent.skill.SkillMeta
import ir.shopmanager.core.common.Outcome
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Instructions of one skill, shown in a dialog on the extensions screen. */
data class SkillInstructions(
    val id: String,
    val name: String,
    val text: String,
)

/**
 * Everything the extensions screen renders.
 *
 * [busy] holds the ids (plugin or skill) whose action is running right now, so
 * each card can show its own spinner and disable its own buttons.
 * [builtinSkillIds] marks the skills shipped with the app, which cannot be deleted.
 */
data class ExtensionsUi(
    val plugins: List<InstalledPlugin> = emptyList(),
    val available: List<PluginManifest> = emptyList(),
    val skills: List<SkillMeta> = emptyList(),
    val builtinSkillIds: Set<String> = emptySet(),
    val busy: Set<String> = emptySet(),
    val message: String? = null,
    val messageIsError: Boolean = false,
    val skillDialog: SkillInstructions? = null,
    val loaded: Boolean = false,
)

/**
 * State for the extension (plugin + skill) management screen.
 *
 * Plugins come from the compiled-in registry ([PluginRegistry]) and skills from
 * the persisted catalog ([SkillCatalog]); nothing here downloads code. Mutations
 * that return an [Outcome] map an [Outcome.Err] to its Persian `messageFa`; the
 * registry's enable/disable/uninstall only return [Unit].
 */
class ExtensionsViewModel(
    private val registry: PluginRegistry,
    private val skills: SkillCatalog,
) : ViewModel() {

    private val _ui = MutableStateFlow(ExtensionsUi())
    val ui: StateFlow<ExtensionsUi> = _ui.asStateFlow()

    init {
        refresh()
    }

    /** Re-reads installed plugins, discoverable plugins and the skill catalog. */
    fun refresh() {
        val installed = registry.installed()
        val installedIds = installed.map { it.manifest.id }.toSet()
        _ui.value = _ui.value.copy(
            plugins = installed,
            available = registry.discovered().filterNot { it.id in installedIds },
            skills = skills.all(),
            builtinSkillIds = SkillCatalog.BUILTINS.map { it.meta.id }.toSet(),
            loaded = true,
        )
    }

    // ---- plugin actions ----

    /** Installs [id]; the registry validates the manifest, app version and permissions. */
    fun install(id: String) = runAction(id) { registry.install(id).toResult("افزونه نصب شد.") }

    fun uninstall(id: String) = runAction(id) {
        registry.uninstall(id)
        // uninstall() cannot report failure, so confirm by reading the state back.
        if (registry.installed().any { it.manifest.id == id }) {
            ActionResult("حذف افزونه انجام نشد؛ جزئیات در لاگ ثبت شده است.", isError = true)
        } else {
            ActionResult("افزونه حذف شد.")
        }
    }

    fun enable(id: String) = runAction(id) {
        registry.enable(id)
        confirmEnabled(id, expected = true)
    }

    fun disable(id: String) = runAction(id) {
        registry.disable(id)
        confirmEnabled(id, expected = false)
    }

    /** enable/disable return Unit; the persisted state says whether it actually changed. */
    private fun confirmEnabled(id: String, expected: Boolean): ActionResult {
        val actual = registry.installed().firstOrNull { it.manifest.id == id }?.enabled
        return if (actual == expected) {
            ActionResult(if (expected) "افزونه فعال شد." else "افزونه غیرفعال شد.")
        } else {
            ActionResult("وضعیت افزونه تغییر نکرد؛ جزئیات در لاگ ثبت شده است.", isError = true)
        }
    }

    // ---- skill actions ----

    /** Loads the instructions of [id] into [ExtensionsUi.skillDialog]. */
    fun loadSkill(id: String) {
        if (id in _ui.value.busy) return
        val skill = skills.get(id)
        if (skill == null) {
            _ui.value = _ui.value.copy(
                message = "مهارتی با شناسهٔ «$id» پیدا نشد.",
                messageIsError = true,
            )
            return
        }
        _ui.value = _ui.value.copy(
            skillDialog = SkillInstructions(skill.meta.id, skill.meta.name, skill.instructions),
            message = null,
        )
    }

    /** Deletes a custom skill; built-ins are rejected by the catalog with a Persian message. */
    fun deleteSkill(id: String) = runAction(id) {
        skills.remove(id).toResult("مهارت حذف شد.")
    }

    fun dismissSkillDialog() {
        _ui.value = _ui.value.copy(skillDialog = null)
    }

    // ---- shared ----

    fun dismissMessage() {
        _ui.value = _ui.value.copy(message = null)
    }

    /**
     * Runs one registry/catalog mutation for [id]: marks it busy, records the
     * outcome message and reloads the lists afterwards. The reload also covers
     * operations that report nothing (enable/disable/uninstall) and partial
     * effects of a failed install.
     */
    private fun runAction(id: String, block: suspend () -> ActionResult) {
        if (id in _ui.value.busy) return
        _ui.value = _ui.value.copy(busy = _ui.value.busy + id, message = null)
        viewModelScope.launch {
            // Registry and catalog persist JSON state, so keep that work off the main thread.
            val result = withContext(Dispatchers.IO) { block() }
            _ui.value = _ui.value.copy(
                busy = _ui.value.busy - id,
                message = result.message,
                messageIsError = result.isError,
            )
            refresh()
        }
    }

    /** Message for the snackbar plus whether it represents a failure. */
    private data class ActionResult(val message: String, val isError: Boolean = false)

    private fun Outcome<Unit>.toResult(successMessage: String): ActionResult = when (this) {
        is Outcome.Ok -> ActionResult(successMessage)
        is Outcome.Err -> ActionResult(error.messageFa, isError = true)
    }
}
