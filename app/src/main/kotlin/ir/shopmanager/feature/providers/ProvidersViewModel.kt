package ir.shopmanager.feature.providers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.local.ProviderProfileEntity
import ir.shopmanager.data.local.ProviderProfileRepository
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

data class ProvidersUi(
    val profiles: List<ProviderProfileEntity> = emptyList(),
    val loaded: Boolean = false,
    val dialog: ProviderProfileEntity? = null,
    val dialogOpen: Boolean = false,
    val deleteTarget: ProviderProfileEntity? = null,
    val dialogError: String? = null,
    val progress: ProviderProgress = ProviderProgress(),
    val message: String? = null,
)

/**
 * State for the provider profiles screen. API keys never enter [ProvidersUi]:
 * the dialog's password field goes straight from the composable into the [SecretStore]
 * through [ProviderProfileRepository].
 */
class ProvidersViewModel(
    private val container: AppContainer,
) : ViewModel() {
    private val repository: ProviderProfileRepository = container.providerProfileRepository
    private val secretStore: SecretStore = container.secretStore

    private val _ui = MutableStateFlow(ProvidersUi())
    val ui: StateFlow<ProvidersUi> = _ui.asStateFlow()

    private var actionJob: Job? = null

    init {
        viewModelScope.launch {
            repository.profiles.collect { profiles ->
                _ui.value = _ui.value.copy(profiles = profiles, loaded = true)
            }
        }
    }

    // ---- dialog ----

    /** Opens the add dialog ([profile] null) or the edit dialog for [profile]. */
    fun openDialog(profile: ProviderProfileEntity? = null) {
        _ui.value = _ui.value.copy(dialog = profile, dialogOpen = true, dialogError = null)
    }

    fun closeDialog() {
        actionJob?.cancel()
        _ui.value = _ui.value.copy(dialogOpen = false, dialog = null, dialogError = null)
    }

    /** Whether a key is already stored for [profile]; only used to label the password field. */
    fun hasStoredKey(profile: ProviderProfileEntity): Boolean =
        secretStore.contains(ProviderProfileRepository.keyOf(profile.id))

    /**
     * Creates or updates a profile. A blank [apiKey] in edit mode keeps the existing key.
     * Validation happens here so the dialog can show one clear Persian message.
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
                repository.add(cleanName, cleanUrl, cleanModel, apiKey)
            } else {
                repository.update(editing, cleanName, cleanUrl, cleanModel, apiKey.ifBlank { null })
            }
            _ui.value = _ui.value.copy(dialogOpen = false, dialog = null, dialogError = null)
        }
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
