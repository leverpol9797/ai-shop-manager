package ir.shopmanager.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "shop_settings")

/** Non-secret settings. Secrets live in [ir.shopmanager.data.secure.SecretStore]. */
data class ShopSettings(
    val storeUrl: String = "",
    val storeName: String = "",
    val currency: String = "IRT",
    val calendar: String = "jalali",
    val providerBaseUrl: String = "https://api.openai.com/v1",
    val providerModel: String = "gpt-4o-mini",
    val darkTheme: Boolean = false,
    val agentEnabled: Boolean = true,
    val mcpServerUrl: String = "",
    val mcpServerName: String = "",
    val terminalEnabled: Boolean = false,
    val agentProfile: String = "consumer",
    val runtimeEngine: String = "kmp",
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val storeUrl = stringPreferencesKey("store_url")
        val storeName = stringPreferencesKey("store_name")
        val currency = stringPreferencesKey("currency")
        val calendar = stringPreferencesKey("calendar")
        val providerBaseUrl = stringPreferencesKey("provider_base_url")
        val providerModel = stringPreferencesKey("provider_model")
        val darkTheme = booleanPreferencesKey("dark_theme")
        val agentEnabled = booleanPreferencesKey("agent_enabled")
        val mcpServerUrl = stringPreferencesKey("mcp_server_url")
        val mcpServerName = stringPreferencesKey("mcp_server_name")
        val terminalEnabled = booleanPreferencesKey("terminal_enabled")
        val agentProfile = stringPreferencesKey("agent_profile")
        val runtimeEngine = stringPreferencesKey("runtime_engine")
    }

    val settings: Flow<ShopSettings> = context.dataStore.data.map { p ->
        ShopSettings(
            storeUrl = p[Keys.storeUrl] ?: "",
            storeName = p[Keys.storeName] ?: "",
            currency = p[Keys.currency] ?: "IRT",
            calendar = p[Keys.calendar] ?: "jalali",
            providerBaseUrl = p[Keys.providerBaseUrl] ?: "https://api.openai.com/v1",
            providerModel = p[Keys.providerModel] ?: "gpt-4o-mini",
            darkTheme = p[Keys.darkTheme] ?: false,
            agentEnabled = p[Keys.agentEnabled] ?: true,
            mcpServerUrl = p[Keys.mcpServerUrl] ?: "",
            mcpServerName = p[Keys.mcpServerName] ?: "",
            terminalEnabled = p[Keys.terminalEnabled] ?: false,
            agentProfile = p[Keys.agentProfile] ?: "consumer",
            runtimeEngine = p[Keys.runtimeEngine] ?: "kmp",
        )
    }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.dataStore.edit(block)
    }

    suspend fun setStore(url: String, name: String) = edit { it[Keys.storeUrl] = url.trim(); it[Keys.storeName] = name.trim() }
    suspend fun setCurrency(code: String) = edit { it[Keys.currency] = code }
    suspend fun setCalendar(kind: String) = edit { it[Keys.calendar] = kind }
    suspend fun setProvider(baseUrl: String, model: String) = edit {
        it[Keys.providerBaseUrl] = baseUrl.trim(); it[Keys.providerModel] = model.trim()
    }
    suspend fun setDarkTheme(dark: Boolean) = edit { it[Keys.darkTheme] = dark }
    suspend fun setAgentEnabled(enabled: Boolean) = edit { it[Keys.agentEnabled] = enabled }
    suspend fun setTerminalEnabled(enabled: Boolean) = edit { it[Keys.terminalEnabled] = enabled }
    suspend fun setAgentProfile(profileId: String) = edit { it[Keys.agentProfile] = profileId }
    suspend fun setRuntimeEngine(engineId: String) = edit { it[Keys.runtimeEngine] = engineId }
    suspend fun setMcpServer(name: String, url: String) = edit {
        it[Keys.mcpServerName] = name.trim(); it[Keys.mcpServerUrl] = url.trim()
    }
}
