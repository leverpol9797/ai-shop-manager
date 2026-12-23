package ir.shopmanager.feature.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.agent.OpenAiCompatibleClient
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.local.ProviderProfileEntity
import ir.shopmanager.data.local.ProviderProfileRepository
import ir.shopmanager.data.local.SettingsRepository
import ir.shopmanager.data.local.effectiveRelayUrl
import ir.shopmanager.data.local.relaySwitchAllowed
import ir.shopmanager.data.secure.SecretStore
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Per-profile button state: a running test plus its Persian message. */
data class ProviderProgress(
    val profileId: Long? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val ok: Boolean = false,
)

/**
 * One saved key as the dialog shows it: [index] points into the ViewModel's private raw list
 * (needed to delete it), [masked] is the only form that reaches the UI.
 */
data class MaskedKey(val index: Int, val masked: String)

data class ProvidersUi(
    val profiles: List<ProviderProfileEntity> = emptyList(),
    val loaded: Boolean = false,
    val dialog: ProviderProfileEntity? = null,
    val dialogOpen: Boolean = false,
    val deleteTarget: ProviderProfileEntity? = null,
    val dialogError: String? = null,
    val progress: ProviderProgress = ProviderProgress(),
    val message: String? = null,
    // --- relay ---
    val relayUrl: String = "",
    /** Whether the saved relay is used; the URL is kept while this is false. */
    val relayEnabled: Boolean = true,
    val relayDraft: String = "",
    val relayMessage: String? = null,
    // --- keys of the open dialog ---
    val dialogKeys: List<MaskedKey> = emptyList(),
    val dialogKeyInputOpen: Boolean = false,
    val dialogKeyBusy: Boolean = false,
    val dialogKeyMessage: String? = null,
    val dialogKeyError: Boolean = false,
    // --- relay of the open dialog (per profile) ---
    /** Whether the profile being edited routes through the relay. */
    val dialogRelayEnabled: Boolean = true,
    // --- model picker of the open dialog ---
    val models: List<String> = emptyList(),
    val modelsLoading: Boolean = false,
    val modelsError: String? = null,
    val modelsMessage: String? = null,
    val modelPickerOpen: Boolean = false,
    val modelQuery: String = "",
    /** Saved selection of the profile (from SettingsRepository, or kept for an unsaved one). */
    val modelSelection: Set<String> = emptySet(),
    /** Live edits inside the modal; «انصراف» drops them, «ذخیره» copies them into [modelSelection]. */
    val modelDraft: Set<String> = emptySet(),
)

/**
 * State for the provider profiles screen. API keys never enter [ProvidersUi]:
 * the dialog's password field goes straight from the composable into the [SecretStore]
 * through [ProviderProfileRepository], and the saved-key list carries masked entries only.
 */
class ProvidersViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val repository: ProviderProfileRepository = container.providerProfileRepository
    private val secretStore: SecretStore = container.secretStore
    private val settings: SettingsRepository = container.settingsRepository

    private val _ui = MutableStateFlow(ProvidersUi())
    val ui: StateFlow<ProvidersUi> = _ui.asStateFlow()

    private var actionJob: Job? = null
    private var modelsJob: Job? = null
    private var selectedModelsJob: Job? = null

    /** Raw keys of the open dialog; never copied into [ProvidersUi]. */
    private var rawDialogKeys: List<String> = emptyList()

    /** Keys typed for a profile that does not exist yet; persisted right after it is created. */
    private var pendingKeys: List<String> = emptyList()

    /** True while the user edits the relay field, so settings emissions do not overwrite typing. */
    private var relayDirty = false

    init {
        viewModelScope.launch {
            repository.profiles.collect { profiles ->
                _ui.value = _ui.value.copy(profiles = profiles, loaded = true)
            }
        }
        viewModelScope.launch {
            settings.settings.collect { s ->
                _ui.value = _ui.value.copy(
                    relayUrl = s.relayUrl,
                    relayEnabled = s.relayEnabled,
                    relayDraft = if (relayDirty) _ui.value.relayDraft else s.relayUrl,
                )
            }
        }
    }

    // ---- relay ----

    fun updateRelayDraft(text: String) {
        relayDirty = true
        _ui.value = _ui.value.copy(relayDraft = text, relayMessage = null)
    }

    /** Persists the relay address; an empty field clears it and with it turns the relay off. */
    fun saveRelay() {
        val url = _ui.value.relayDraft.trim()
        viewModelScope.launch {
            settings.setRelay(url)
            relayDirty = false
            _ui.value = _ui.value.copy(
                relayUrl = url,
                relayDraft = url,
                relayMessage = if (url.isEmpty()) "رله خاموش شد؛ درخواست‌ها مستقیم ارسال می‌شوند." else "آدرس رله ذخیره شد.",
            )
        }
    }

    /**
     * Turns the relay on or off without changing its address. Switching on is refused while no
     * address is saved (the switch is disabled in the UI too), so the flag never promises a
     * route that does not exist.
     */
    fun setRelayEnabled(enabled: Boolean) {
        if (enabled && !relaySwitchAllowed(_ui.value.relayUrl)) {
            _ui.value = _ui.value.copy(relayMessage = "اول آدرس رله را ذخیره کن.")
            return
        }
        viewModelScope.launch {
            settings.setRelayEnabled(enabled)
            _ui.value = _ui.value.copy(
                relayEnabled = enabled,
                relayMessage = if (enabled) "رله روشن شد؛ درخواست‌ها از رله عبور می‌کنند." else "رله خاموش شد؛ آدرس حفظ شد و درخواست‌ها مستقیم ارسال می‌شوند.",
            )
        }
    }

    // ---- dialog ----

    /** Opens the add dialog ([profile] null) or the edit dialog for [profile]. */
    fun openDialog(profile: ProviderProfileEntity? = null) {
        actionJob?.cancel()
        modelsJob?.cancel()
        selectedModelsJob?.cancel()
        rawDialogKeys = emptyList()
        pendingKeys = emptyList()
        _ui.value = _ui.value.copy(
            dialog = profile,
            dialogOpen = true,
            dialogError = null,
            dialogKeys = emptyList(),
            dialogKeyInputOpen = false,
            dialogKeyBusy = false,
            dialogKeyMessage = null,
            dialogKeyError = false,
            models = emptyList(),
            modelsLoading = false,
            modelsError = null,
            modelsMessage = null,
            modelPickerOpen = false,
            modelQuery = "",
            modelSelection = emptySet(),
            modelDraft = emptySet(),
            dialogRelayEnabled = true,
        )
        if (profile != null) {
            actionJob = viewModelScope.launch { refreshKeys(profile.id) }
            viewModelScope.launch {
                val enabled = settings.profileRelayEnabled(profile.id)
                _ui.value = _ui.value.copy(dialogRelayEnabled = enabled)
            }
            selectedModelsJob = viewModelScope.launch {
                settings.selectedModels(profile.id).collect { models ->
                    _ui.value = _ui.value.copy(modelSelection = models.toSet())
                }
            }
        }
    }

    fun closeDialog() {
        actionJob?.cancel()
        modelsJob?.cancel()
        selectedModelsJob?.cancel()
        rawDialogKeys = emptyList()
        pendingKeys = emptyList()
        _ui.value = _ui.value.copy(
            dialogOpen = false,
            dialog = null,
            dialogError = null,
            dialogKeys = emptyList(),
            dialogKeyInputOpen = false,
            dialogKeyBusy = false,
            dialogKeyMessage = null,
            dialogKeyError = false,
            models = emptyList(),
            modelsLoading = false,
            modelsError = null,
            modelsMessage = null,
            modelPickerOpen = false,
            modelQuery = "",
            modelSelection = emptySet(),
            modelDraft = emptySet(),
        )
    }

    /** Whether a key is already stored for [profile]; only used to label the password field. */
    fun hasStoredKey(profile: ProviderProfileEntity): Boolean =
        secretStore.contains(ProviderProfileRepository.keyOf(profile.id))

    /**
     * Creates or updates a profile. A blank [apiKey] in edit mode keeps the existing key.
     * Validation happens here so the dialog can show one clear Persian message.
     * For a new profile the keys and the model selection picked before saving are persisted
     * right after it gets an id.
     */
    fun save(name: String, baseUrl: String, model: String, apiKey: String) {
        val cleanName = name.trim()
        val cleanUrl = normalizeUrl(baseUrl)
        val cleanModel = model.trim()
        val error = when {
            cleanName.isEmpty() -> "نام پروفایل را بنویس."
            cleanUrl.isBlank() -> "آدرس سرویس مدل را وارد کن."
            cleanModel.isEmpty() -> "نام مدل را وارد کن."
            else -> null
        }
        if (error != null) {
            _ui.value = _ui.value.copy(dialogError = error)
            return
        }
        val editing = _ui.value.dialog
        actionJob = viewModelScope.launch {
            if (editing == null) {
                val id = repository.add(cleanName, cleanUrl, cleanModel, apiKey)
                if (id > 0) {
                    settings.setProfileRelayEnabled(id, _ui.value.dialogRelayEnabled, isActive = false)
                    val cleanKey = SecretStore.sanitize(apiKey)
                    pendingKeys.distinct().filterNot { it == cleanKey }.forEach { repository.addKey(id, it) }
                    if (_ui.value.modelSelection.isNotEmpty()) {
                        settings.setSelectedModels(id, orderedSelection())
                    }
                }
            } else {
                repository.update(editing, cleanName, cleanUrl, cleanModel, apiKey.ifBlank { null })
            }
            _ui.value = _ui.value.copy(dialogOpen = false, dialog = null, dialogError = null)
        }
    }

    // ---- keys ----

    fun openKeyInput() {
        _ui.value = _ui.value.copy(dialogKeyInputOpen = true, dialogKeyMessage = null, dialogKeyError = false)
    }

    fun closeKeyInput() {
        _ui.value = _ui.value.copy(dialogKeyInputOpen = false)
    }

    /**
     * Adds one key. With a saved profile it goes straight to [ProviderProfileRepository.addKey];
     * in the add dialog it is kept in memory and written when the profile is saved.
     * Requests rotate through the keys, so a key that hits a limit is not lost.
     */
    fun addKey(input: String) {
        val key = SecretStore.sanitize(input)
        if (key.isBlank()) {
            _ui.value = _ui.value.copy(dialogKeyMessage = "کلید API خالی است.", dialogKeyError = true)
            return
        }
        val profileId = _ui.value.dialog?.id
        if (profileId == null || profileId <= 0) {
            if (key !in pendingKeys) pendingKeys = pendingKeys + key
            rawDialogKeys = pendingKeys
            _ui.value = _ui.value.copy(
                dialogKeys = maskedKeys(pendingKeys),
                dialogKeyInputOpen = false,
                dialogKeyMessage = "کلید با ذخیرهٔ پروفایل ثبت می‌شود.",
                dialogKeyError = false,
            )
            return
        }
        actionJob = viewModelScope.launch {
            _ui.value = _ui.value.copy(dialogKeyBusy = true, dialogKeyMessage = null)
            when (val result = repository.addKey(profileId, key)) {
                is Outcome.Ok -> {
                    _ui.value = _ui.value.copy(
                        dialogKeyBusy = false,
                        dialogKeyInputOpen = false,
                        dialogKeyMessage = "کلید اضافه شد.",
                        dialogKeyError = false,
                    )
                    refreshKeys(profileId)
                }
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    dialogKeyBusy = false,
                    dialogKeyMessage = result.error.messageFa,
                    dialogKeyError = true,
                )
            }
        }
    }

    /** Removes the key at [index] of the masked list (the raw key never leaves the ViewModel). */
    fun removeKey(index: Int) {
        val key = rawDialogKeys.getOrNull(index) ?: return
        val profileId = _ui.value.dialog?.id
        if (profileId == null || profileId <= 0) {
            pendingKeys = pendingKeys.filterNot { it == key }
            rawDialogKeys = pendingKeys
            _ui.value = _ui.value.copy(dialogKeys = maskedKeys(pendingKeys), dialogKeyMessage = "کلید حذف شد.", dialogKeyError = false)
            return
        }
        actionJob = viewModelScope.launch {
            _ui.value = _ui.value.copy(dialogKeyBusy = true, dialogKeyMessage = null)
            when (val result = repository.removeKey(profileId, key)) {
                is Outcome.Ok -> {
                    _ui.value = _ui.value.copy(dialogKeyBusy = false, dialogKeyMessage = "کلید حذف شد.", dialogKeyError = false)
                    refreshKeys(profileId)
                }
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    dialogKeyBusy = false,
                    dialogKeyMessage = result.error.messageFa,
                    dialogKeyError = true,
                )
            }
        }
    }

    /** Loads the profile's keys into the masked list; the raw values stay in [rawDialogKeys]. */
    private suspend fun refreshKeys(profileId: Long) {
        val keys = repository.keysOf(profileId)
        rawDialogKeys = keys
        _ui.value = _ui.value.copy(dialogKeys = maskedKeys(keys))
    }

    private fun maskedKeys(keys: List<String>): List<MaskedKey> =
        keys.mapIndexed { index, key -> MaskedKey(index, maskKey(key)) }

    // ---- models ----

    /**
     * Fetches the model list with [OpenAiCompatibleClient.listModels] using the profile's first
     * key ([typedKey] is the dialog's key field, a fallback for a profile that is not saved yet)
     * and [baseUrl] as typed in the dialog. On success the picker modal opens.
     */
    fun fetchModels(baseUrl: String, typedKey: String) {
        if (_ui.value.modelsLoading) return
        if (normalizeUrl(baseUrl).isBlank()) {
            _ui.value = _ui.value.copy(modelsError = "آدرس سرویس مدل را وارد کن.")
            return
        }
        val profileId = _ui.value.dialog?.id
        modelsJob = viewModelScope.launch {
            _ui.value = _ui.value.copy(modelsLoading = true, modelsError = null, modelsMessage = null)
            val firstKey = rawDialogKeys.firstOrNull()
                ?: profileId?.takeIf { it > 0 }?.let { repository.keysOf(it).firstOrNull() }
                ?: SecretStore.sanitize(typedKey).ifBlank { null }
            if (firstKey == null) {
                _ui.value = _ui.value.copy(modelsLoading = false, modelsError = "اول یک کلید API ثبت کن.")
                return@launch
            }
            when (val result = OpenAiCompatibleClient(container.logger).listModels(
                normalizeUrl(baseUrl),
                listOf(firstKey),
                relayUrl = effectiveRelayUrl(_ui.value.relayUrl, _ui.value.relayEnabled),
            )) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(
                    modelsLoading = false,
                    models = result.value,
                    modelsError = null,
                    modelPickerOpen = true,
                    modelQuery = "",
                )
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    modelsLoading = false,
                    modelsError = result.error.messageFa,
                )
            }
        }
    }

    /**
     * Turns the relay on or off for the profile being edited. It is refused while no relay
     * address is saved (there is nothing to route through), and it persists immediately for a
     * saved profile; for a new one it is written when the profile is saved.
     */
    fun setDialogRelayEnabled(enabled: Boolean) {
        if (enabled && !relaySwitchAllowed(_ui.value.relayUrl)) {
            _ui.value = _ui.value.copy(dialogError = "اول آدرس رله را در بالای صفحه ذخیره کن.")
            return
        }
        _ui.value = _ui.value.copy(dialogRelayEnabled = enabled, dialogError = null)
        val profile = _ui.value.dialog ?: return
        viewModelScope.launch { settings.setProfileRelayEnabled(profile.id, enabled, profile.isActive) }
    }

    fun openModelPicker() {
        if (_ui.value.models.isEmpty()) return
        _ui.value = _ui.value.copy(modelPickerOpen = true, modelQuery = "", modelDraft = _ui.value.modelSelection)
    }

    /** Closes the modal and drops the unchecked draft edits. */
    fun closeModelPicker() {
        _ui.value = _ui.value.copy(modelPickerOpen = false, modelDraft = _ui.value.modelSelection)
    }

    fun updateModelQuery(query: String) {
        _ui.value = _ui.value.copy(modelQuery = query)
    }

    fun setModelChecked(model: String, checked: Boolean) {
        _ui.value = _ui.value.copy(
            modelDraft = toggleModel(_ui.value.models, _ui.value.modelDraft, model, checked),
        )
    }

    fun selectAllModels() {
        _ui.value = _ui.value.copy(modelDraft = toggleAll(_ui.value.models, true))
    }

    fun clearModels() {
        _ui.value = _ui.value.copy(modelDraft = toggleAll(_ui.value.models, false))
    }

    /**
     * Persists the checked models for a saved profile with [SettingsRepository.setSelectedModels]
     * and closes only the picker; the provider dialog keeps its state. For a profile that is not
     * saved yet the selection stays in the dialog and is written when the profile is saved.
     */
    fun saveModelSelection() {
        val profile = _ui.value.dialog
        val selected = orderedSelection()
        _ui.value = _ui.value.copy(modelPickerOpen = false, modelSelection = _ui.value.modelDraft)
        if (profile == null || profile.id <= 0) {
            _ui.value = _ui.value.copy(modelsMessage = "مدل‌های انتخابی با ذخیرهٔ پروفایل ثبت می‌شوند.")
            return
        }
        actionJob = viewModelScope.launch {
            settings.setSelectedModels(profile.id, selected)
            _ui.value = _ui.value.copy(modelsMessage = "مدل‌های انتخابی ذخیره شد.")
        }
    }

    /** Draft selection in the server's list order, keeping names that the fetched list no longer has. */
    private fun orderedSelection(): List<String> {
        val selected = _ui.value.modelDraft
        val models = _ui.value.models
        return models.filter { it in selected } + selected.filter { it !in models }
    }

    // ---- row actions ----

    fun activate(profile: ProviderProfileEntity) {
        viewModelScope.launch {
            repository.activate(profile)
            _ui.value = _ui.value.copy(message = "پروفایل «${profile.name}» فعال شد.")
        }
    }

    fun confirmDelete(profile: ProviderProfileEntity) {
        _ui.value = _ui.value.copy(deleteTarget = profile)
    }

    fun cancelDelete() {
        _ui.value = _ui.value.copy(deleteTarget = null)
    }

    fun delete(profile: ProviderProfileEntity) {
        viewModelScope.launch {
            val message = when (val result = repository.delete(profile)) {
                is Outcome.Ok -> "پروفایل «${profile.name}» حذف شد."
                is Outcome.Err -> result.error.messageFa
            }
            _ui.value = _ui.value.copy(deleteTarget = null, message = message)
        }
    }

    /** Fetches the model list; the count or the Persian error is shown under the card. */
    fun test(profile: ProviderProfileEntity) {
        if (_ui.value.progress.busy) return
        viewModelScope.launch {
            _ui.value = _ui.value.copy(progress = ProviderProgress(profile.id, busy = true))
            val result = repository.test(profile)
            val message = when (result) {
                is Outcome.Ok -> "${result.value.size} مدل دریافت شد."
                is Outcome.Err -> result.error.messageFa
            }
            _ui.value = _ui.value.copy(
                progress = ProviderProgress(profile.id, busy = false, message = message, ok = result is Outcome.Ok),
            )
        }
    }

    fun dismissMessage() {
        _ui.value = _ui.value.copy(message = null)
    }

    companion object {
        /** Trims the URL and adds https when the user typed only a host. */
        fun normalizeUrl(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
        }

        /** Host part for the card subtitle; falls back to the raw URL when it cannot be parsed. */
        fun hostOf(url: String): String =
            runCatching { java.net.URI(normalizeUrl(url)).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: url
    }
}
