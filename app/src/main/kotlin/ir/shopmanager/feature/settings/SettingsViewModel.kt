package ir.shopmanager.feature.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.AppContainer
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.local.AuditEntry
import ir.shopmanager.data.local.ShopSettings
import ir.shopmanager.data.secure.SecretStore
import ir.shopmanager.data.woo.WooCredentials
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
    val mcpServerName: String = "",
    val mcpServerUrl: String = "",
    val darkTheme: Boolean = false,
    val agentEnabled: Boolean = true,
    val currency: String = "IRT",
    val calendar: String = "jalali",
    val testing: Boolean = false,
    val testMessage: String? = null,
    val testOk: Boolean = false,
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
            mcpServerName = initial.mcpServerName,
            mcpServerUrl = initial.mcpServerUrl,
            darkTheme = initial.darkTheme,
            agentEnabled = initial.agentEnabled,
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

    fun save() {
        val u = _ui.value
        viewModelScope.launch {
            val repo = container.settingsRepository
            repo.setStore(u.storeUrl, u.storeName)
            repo.setProvider(u.providerBaseUrl, u.providerModel)
            repo.setMcpServer(u.mcpServerName, u.mcpServerUrl)
            repo.setDarkTheme(u.darkTheme)
            repo.setAgentEnabled(u.agentEnabled)
            repo.setCurrency(u.currency)
            repo.setCalendar(u.calendar)
            if (u.consumerKey.isNotBlank()) container.secretStore.put(SecretStore.WOO_CONSUMER_KEY, u.consumerKey.trim())
            if (u.consumerSecret.isNotBlank() && u.consumerSecret != "••••••••") {
                container.secretStore.put(SecretStore.WOO_CONSUMER_SECRET, u.consumerSecret.trim())
            }
            container.updateStoreUrl(u.storeUrl)
            _ui.value = _ui.value.copy(saved = true)
        }
    }

    fun saveProviderKey(key: String) {
        if (key.isBlank()) return
        container.secretStore.put(SecretStore.PROVIDER_API_KEY, key.trim())
        _ui.value = _ui.value.copy(providerKeySet = true)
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
