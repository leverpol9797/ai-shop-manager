package ir.shopmanager.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.local.AuditEntry
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.secure.SecretStore
import ir.shopmanager.data.woo.WooCredentials
import ir.shopmanager.agent.OpenAiCompatibleClient
import ir.shopmanager.agent.ProviderEvent
import ir.shopmanager.data.woo.WooRestClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SettingsUi(
    val storeUrl: String = "",
    val storeName: String = "",
    val consumerKey: String = "",
    val consumerSecret: String = "",
    val providerBaseUrl: String = "",
    val providerModel: String = "",
    val providerKeySet: Boolean = false,
    // MCP servers are managed on their own screen now; these stay only so the chat keeps its legacy single-server setting.
    val mcpServerName: String = "",
    val mcpServerUrl: String = "",
    val darkTheme: Boolean = false,
    val agentEnabled: Boolean = true,
    val terminalEnabled: Boolean = false,
    val agentProfile: String = "consumer",
    // The runtime engine is not selectable: the KMP Agent Runtime is the only engine. The field
    // stays in sync with the stored setting (owned by SettingsRepository) but never decides
    // anything here.
    val runtimeEngine: String = "kmp",
    val currency: String = "IRT",
    val calendar: String = "jalali",
    val testing: Boolean = false,
    val testMessage: String? = null,
    val testOk: Boolean = false,
    val providerTesting: Boolean = false,
    val availableModels: List<String> = emptyList(),
    val fetchingModels: Boolean = false,
    val modelsMessage: String? = null,
    val providerTestMessage: String? = null,
    val providerTestOk: Boolean = false,
    val saved: Boolean = false,
    val audit: List<AuditEntry> = emptyList(),
)

class SettingsViewModel(private val container: AppContainer, initial: ShopSettings) : ViewModel() {
    private val _ui = MutableStateFlow(
        SettingsUi(
            storeUrl = initial.storeUrl,
            storeName = initial.storeName,
            providerBaseUrl = initial.providerBaseUrl,
            providerModel = initial.providerModel,
            providerKeySet = container.secretStore.contains(SecretStore.PROVIDER_API_KEY),
            darkTheme = initial.darkTheme,
            agentEnabled = initial.agentEnabled,
            terminalEnabled = initial.terminalEnabled,
            agentProfile = initial.agentProfile,
            runtimeEngine = initial.runtimeEngine,
            currency = initial.currency,
            calendar = initial.calendar,
        ),
    )
    val ui: StateFlow<SettingsUi> = _ui.asStateFlow()

    init {
        _ui.value = _ui.value.copy(
            consumerKey = container.secretStore.get(SecretStore.WOO_CONSUMER_KEY).orEmpty(),
            consumerSecret = mask(container.secretStore.get(SecretStore.WOO_CONSUMER_SECRET)),
        )
        viewModelScope.launch {
            container.database.auditDao().recent(20).collect { entries ->
                _ui.value = _ui.value.copy(audit = entries)
            }
        }
    }

    fun update(block: SettingsUi.() -> SettingsUi) {
        _ui.value = _ui.value.block().copy(saved = false)
    }

    /**
     * Selects the assistant profile and persists it immediately (same behaviour as the
     * permissions screen), so the next agent turn uses it without pressing «ذخیره».
     *
     * Only this field is written: persisting the whole form here would also save half-typed
     * store or provider values. The «ذخیره» button keeps saving every field and its `saved`
     * feedback is left untouched (a tap clears it like any other edit).
     */
    fun setAgentProfile(id: String) {
        _ui.value = _ui.value.copy(agentProfile = id, saved = false)
        viewModelScope.launch { container.settingsRepository.setAgentProfile(id) }
    }

    /** Toggles the terminal/workspace tools and persists the switch immediately, like [setAgentProfile]. */
    fun setTerminalEnabled(enabled: Boolean) {
        _ui.value = _ui.value.copy(terminalEnabled = enabled, saved = false)
        viewModelScope.launch { container.settingsRepository.setTerminalEnabled(enabled) }
    }

    /** Keeps the chat/agent settings in the VM in sync with what the user typed, without a save round-trip. */
    fun currentSettings(initial: ShopSettings): ShopSettings {
        val u = _ui.value
        return initial.copy(
            storeUrl = u.storeUrl,
            storeName = u.storeName,
            providerBaseUrl = u.providerBaseUrl,
            providerModel = u.providerModel,
            darkTheme = u.darkTheme,
            agentEnabled = u.agentEnabled,
            terminalEnabled = u.terminalEnabled,
            agentProfile = u.agentProfile,
            runtimeEngine = u.runtimeEngine,
            currency = u.currency,
            calendar = u.calendar,
        )
    }

    fun save() {
        val u = _ui.value
        viewModelScope.launch {
            val repo = container.settingsRepository
            repo.setStore(u.storeUrl, u.storeName)
            repo.setProvider(u.providerBaseUrl, u.providerModel)
            // MCP servers are managed on the MCP screen; the legacy mcp_server_url setting is left untouched here.
            repo.setDarkTheme(u.darkTheme)
            repo.setAgentEnabled(u.agentEnabled)
            repo.setTerminalEnabled(u.terminalEnabled)
            repo.setAgentProfile(u.agentProfile)
            repo.setRuntimeEngine(u.runtimeEngine)
            repo.setCurrency(u.currency)
            repo.setCalendar(u.calendar)
            if (u.consumerKey.isNotBlank()) container.secretStore.put(SecretStore.WOO_CONSUMER_KEY, u.consumerKey.trim())
            if (u.consumerSecret.isNotBlank() && u.consumerSecret != "••••••••") {
                container.secretStore.put(SecretStore.WOO_CONSUMER_SECRET, u.consumerSecret.trim())
            }
            _ui.value = _ui.value.copy(saved = true)
        }
    }

    fun saveProviderKey(key: String) {
        val clean = SecretStore.sanitize(key)
        if (clean.isBlank()) return
        container.secretStore.put(SecretStore.PROVIDER_API_KEY, clean)
        container.logger.i("Settings", "provider key saved len=${clean.length}")
        _ui.value = _ui.value.copy(providerKeySet = true, providerTestMessage = null)
    }

    fun fetchModels() {
        val u = _ui.value
        viewModelScope.launch {
            // Persist the endpoint first: other screens read the saved settings, not this form.
            container.settingsRepository.setProvider(u.providerBaseUrl, u.providerModel)
            _ui.value = _ui.value.copy(fetchingModels = true, modelsMessage = null)
            val key = container.secretStore.get(SecretStore.PROVIDER_API_KEY).orEmpty()
            // The relay is global and optional: an empty effective URL keeps the provider host.
            val relay = container.settingsRepository.relayUrlNow()
            when (val r = OpenAiCompatibleClient(container.logger).listModels(u.providerBaseUrl, key, relayUrl = relay)) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(
                    fetchingModels = false, availableModels = r.value,
                    modelsMessage = "${r.value.size} مدل دریافت شد.",
                )
                is Outcome.Err -> _ui.value = _ui.value.copy(
                    fetchingModels = false, modelsMessage = r.error.messageFa,
                )
            }
        }
    }

    fun selectModel(model: String) {
        _ui.value = _ui.value.copy(providerModel = model)
    }

    fun testProvider() {
        val u = _ui.value
        viewModelScope.launch {
            container.settingsRepository.setProvider(u.providerBaseUrl, u.providerModel)
            _ui.value = _ui.value.copy(providerTesting = true, providerTestMessage = null)
            val key = container.secretStore.get(SecretStore.PROVIDER_API_KEY)
            if (key.isNullOrBlank()) {
                _ui.value = _ui.value.copy(
                    providerTesting = false, providerTestOk = false,
                    providerTestMessage = "اول کلید API را ثبت کن.",
                )
                return@launch
            }
            val event = OpenAiCompatibleClient(container.logger).probe(
                u.providerBaseUrl,
                key,
                u.providerModel,
                relayUrl = container.settingsRepository.relayUrlNow(),
            )
            _ui.value = when (event) {
                is ProviderEvent.AssistantDone -> _ui.value.copy(
                    providerTesting = false, providerTestOk = true, providerTestMessage = event.message.content,
                )
                is ProviderEvent.Failed -> _ui.value.copy(
                    providerTesting = false, providerTestOk = false, providerTestMessage = event.messageFa,
                )
                else -> _ui.value.copy(providerTesting = false, providerTestOk = false, providerTestMessage = "پاسخ نامنتظره")
            }
        }
    }

    fun testConnectionWithForm() {
        viewModelScope.launch {
            _ui.value = _ui.value.copy(testing = true, testMessage = null)
            val u = _ui.value
            val key = u.consumerKey.trim().ifBlank { container.secretStore.get(SecretStore.WOO_CONSUMER_KEY).orEmpty() }
            val secret = if (u.consumerSecret.isNotBlank() && u.consumerSecret != "••••••••") u.consumerSecret.trim()
            else container.secretStore.get(SecretStore.WOO_CONSUMER_SECRET).orEmpty()
            if (key.isBlank() || secret.isBlank() || u.storeUrl.isBlank()) {
                _ui.value = _ui.value.copy(testing = false, testOk = false, testMessage = "آدرس فروشگاه، Consumer Key و Secret را کامل وارد کن.")
                return@launch
            }
            val client = WooRestClient(WooCredentials(u.storeUrl, key, secret), logger = container.logger)
            when (val r = client.testConnection()) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(
                    testing = false, testOk = true,
                    testMessage = "اتصال برقرار شد: ${r.value.name} (ووکامرس ${r.value.wcVersion})",
                )
                is Outcome.Err -> _ui.value = _ui.value.copy(testing = false, testOk = false, testMessage = r.error.messageFa)
            }
        }
    }

    fun testConnection() {
        val u = _ui.value
        viewModelScope.launch {
            _ui.value = _ui.value.copy(testing = true, testMessage = null)
            val key = container.secretStore.get(SecretStore.WOO_CONSUMER_KEY)
            val secret = container.secretStore.get(SecretStore.WOO_CONSUMER_SECRET)
            if (key == null || secret == null || u.storeUrl.isBlank()) {
                _ui.value = _ui.value.copy(testing = false, testOk = false, testMessage = "اول آدرس فروشگاه و کلیدها را ذخیره کن.")
                return@launch
            }
            val client = WooRestClient(WooCredentials(u.storeUrl, key, secret))
            when (val r = client.testConnection()) {
                is Outcome.Ok -> _ui.value = _ui.value.copy(
                    testing = false, testOk = true,
                    testMessage = "اتصال برقرار شد: ${r.value.name} (ووکامرس ${r.value.wcVersion})",
                )
                is Outcome.Err -> _ui.value = _ui.value.copy(testing = false, testOk = false, testMessage = r.error.messageFa)
            }
        }
    }

    private fun mask(value: String?): String = if (value.isNullOrBlank()) "" else "••••••••"
}
