package ir.shopmanager.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "shop_settings")

/**
 * Non-secret settings. Secrets live in [ir.shopmanager.data.secure.SecretStore].
 *
 * The limit fields (`contextMaxChars`, `transcriptMaxChars`, `agentMaxSteps`, `loopMax*`,
 * `retry*`, `shell*`, `workspace*`, `memory*`, `dev*`, `http*`, `mcp*`, attachment caps) are the
 * runtime limits of the «تنظیمات سیستمی» screen. Their defaults equal the old hard-coded
 * constants, so nothing changes for a user who never opens that screen.
 * [SystemLimits] owns their identity, ranges and UI text; [systemValue] and [withSystemValue]
 * map a limit spec onto these fields generically.
 */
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
    // --- system limits (defaults = the constants before the system settings screen) ---
    val contextMaxChars: Int = 60_000,
    val transcriptMaxChars: Int = 60_000,
    val agentMaxSteps: Int = 6,
    val loopMaxIdenticalCalls: Int = 3,
    val loopMaxTotalCalls: Int = 40,
    val retryMaxAttempts: Int = 3,
    val retryInitialDelayMs: Long = 800,
    val retryMaxDelayMs: Long = 8_000,
    val shellTimeoutMs: Long = 15_000,
    val shellMaxOutputBytes: Int = 32_768,
    val workspaceMaxReadBytes: Long = 64L * 1024,
    val workspaceMaxWriteBytes: Int = 128 * 1024,
    val workspaceMaxOverwriteBytes: Long = 256L * 1024,
    val workspaceMaxEntries: Int = 200,
    val memoryMaxBytes: Int = 256 * 1024,
    val devSearchMaxFiles: Int = 2_000,
    val devSearchMaxBytes: Long = 1024L * 1024,
    val devPatchMaxBytes: Long = 1024L * 1024,
    val httpFetchMaxBytes: Int = 65_536,
    val mcpMaxPages: Int = 20,
    val mcpMaxSseLines: Int = 20_000,
    val providerTextAttachmentChars: Int = 20_000,
    val kmpInputTextChars: Int = 20_000,
    val chatAttachmentTextChars: Int = 20_000,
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

        /** One key per tunable limit, named by its stable [SystemLimitSpec.id]. */
        val systemLimits: Map<String, androidx.datastore.preferences.core.Preferences.Key<Long>> =
            SystemLimits.all.associate { it.id to longPreferencesKey(it.id) }
    }

    val settings: Flow<ShopSettings> = context.dataStore.data.map { p ->
        var snapshot = ShopSettings(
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
        // Stored values are clamped to the spec range: a row written by an older version (or a
        // corrupted file) can never make a consumer see an out-of-range limit.
        for (spec in SystemLimits.all) {
            val stored = p[Keys.systemLimits.getValue(spec.id)] ?: continue
            snapshot = snapshot.withSystemValue(spec, stored)
        }
        snapshot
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

    /**
     * Persists one runtime limit. [value] is clamped into the spec's range, so the stored value
     * always satisfies [SystemLimitSpec.min]..[SystemLimitSpec.max] even if a caller passes raw
     * text field content.
     */
    suspend fun setSystemLimit(spec: SystemLimitSpec, value: Long) = edit {
        it[Keys.systemLimits.getValue(spec.id)] = spec.coerce(value)
    }

    /** Writes every limit back to its default, e.g. from the screen's global reset button. */
    suspend fun resetSystemLimits() = edit { prefs ->
        for (spec in SystemLimits.all) prefs.remove(Keys.systemLimits.getValue(spec.id))
    }
}
