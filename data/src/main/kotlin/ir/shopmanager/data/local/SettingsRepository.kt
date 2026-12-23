package ir.shopmanager.data.local

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json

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
    /**
     * Optional relay host for model requests (an OpenAI-compatible forwarder). Empty means the
     * provider base URL is used directly. The relay never carries its own key: the provider key
     * stays in [ir.shopmanager.data.secure.SecretStore] and is sent in the Authorization header.
     */
    val relayUrl: String = "",
    /**
     * Whether the relay in [relayUrl] is used. The URL is kept while the relay is off, so the
     * switch can turn it back on without retyping the address. Default true: a URL saved before
     * this flag existed keeps routing through the relay, as it did before.
     */
    val relayEnabled: Boolean = true,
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

    /** Cap for a stored image attachment, see [SystemLimits.ATTACHMENT_MAX_IMAGE_MB]. */
    val attachmentMaxImageMb: Int = 20,
)

class SettingsRepository(private val context: Context) {
    private object Keys {
        val storeUrl = stringPreferencesKey("store_url")
        val storeName = stringPreferencesKey("store_name")
        val currency = stringPreferencesKey("currency")
        val calendar = stringPreferencesKey("calendar")
        val providerBaseUrl = stringPreferencesKey("provider_base_url")
        val providerModel = stringPreferencesKey("provider_model")
        val providerRelayUrl = stringPreferencesKey("provider_relay_url")
        val providerRelayEnabled = booleanPreferencesKey("provider_relay_enabled")
        val darkTheme = booleanPreferencesKey("dark_theme")

        /** Selected models of one profile; the value is a JSON array string. */
        fun selectedModels(profileId: Long) = stringPreferencesKey("selected_models_$profileId")

        /**
         * Whether one profile routes through the relay. The relay address stays global
         * ([providerRelayUrl]); only the on/off decision belongs to the profile, so zenproxy can
         * use the relay while a Google profile does not.
         */
        fun relayOfProfile(profileId: Long) = booleanPreferencesKey("relay_enabled_$profileId")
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
            relayUrl = p[Keys.providerRelayUrl] ?: "",
            relayEnabled = p[Keys.providerRelayEnabled] ?: true,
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

    /**
     * Sets the relay host used for model requests (empty clears it). Only the URL is stored:
     * a relay key is never kept here, the provider key from the Keystore is reused.
     */
    suspend fun setRelay(url: String) = edit {
        val clean = url.trim()
        if (clean.isEmpty()) it.remove(Keys.providerRelayUrl) else it[Keys.providerRelayUrl] = clean
    }

    /**
     * Turns the relay on or off without touching its address: the URL stays stored, and
     * [effectiveRelayUrl] decides whether requests use it.
     */
    suspend fun setRelayEnabled(enabled: Boolean) = edit { it[Keys.providerRelayEnabled] = enabled }

    /**
     * One read of the current relay for code that has no settings flow at hand (a one-shot
     * model-list fetch or connection test).
     */
    suspend fun relayUrlNow(): String = context.dataStore.data.first().let {
        effectiveRelayUrl(it[Keys.providerRelayUrl] ?: "", it[Keys.providerRelayEnabled] ?: true)
    }

    /**
     * Stores the models the user selected for one provider profile as a JSON array string.
     * Values are trimmed, blanks dropped and duplicates removed; an empty list means
     * "all models" and clears the entry.
     */
    suspend fun setSelectedModels(profileId: Long, models: List<String>) = edit {
        val clean = normalizeModelIds(models)
        if (clean.isEmpty()) it.remove(Keys.selectedModels(profileId))
        else it[Keys.selectedModels(profileId)] = encodeModelIds(clean)
    }

    /** Selected models of one profile; an empty list means "all models". */
    fun selectedModels(profileId: Long): Flow<List<String>> = context.dataStore.data.map { p ->
        decodeModelIds(p[Keys.selectedModels(profileId)])
    }
    /**
     * Saves whether [profileId] uses the relay. [isActive] comes from the profile row (the
     * active flag is Room's, not a settings key); for the active profile the effective flag the
     * rest of the app reads is updated too, so the change takes effect immediately.
     */
    suspend fun setProfileRelayEnabled(profileId: Long, enabled: Boolean, isActive: Boolean) = edit {
        it[Keys.relayOfProfile(profileId)] = enabled
        if (isActive) it[Keys.providerRelayEnabled] = enabled
    }

    /** Whether [profileId] uses the relay; the default is the current global flag. */
    suspend fun profileRelayEnabled(profileId: Long): Boolean = context.dataStore.data.first().let {
        profileRelayChoice(it[Keys.relayOfProfile(profileId)], it[Keys.providerRelayEnabled] ?: true)
    }

    /** Copies the profile's relay choice into the effective flag (called on activation). */
    suspend fun applyProfileRelay(profileId: Long) = edit {
        it[Keys.providerRelayEnabled] = profileRelayChoice(it[Keys.relayOfProfile(profileId)], it[Keys.providerRelayEnabled] ?: true)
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

/**
 * Cleans a model-id list: trims each entry, drops blanks and keeps the first occurrence.
 * Pure so it can be unit-tested without Android.
 */
fun normalizeModelIds(models: List<String>): List<String> =
    models.map { it.trim() }.filter { it.isNotEmpty() }.distinct()

/** Encodes model ids as a JSON array string. */
fun encodeModelIds(models: List<String>): String =
    Json.encodeToString(ListSerializer(String.serializer()), normalizeModelIds(models))

/**
 * Decodes the stored JSON array. Anything unreadable (null, old format, corrupted file)
 * becomes an empty list, which means "all models".
 */
fun decodeModelIds(raw: String?): List<String> {
    if (raw.isNullOrBlank()) return emptyList()
    val parsed = runCatching {
        Json.decodeFromString(ListSerializer(String.serializer()), raw)
    }.getOrNull() ?: return emptyList()
    return normalizeModelIds(parsed)
}

/**
 * The relay actually handed to the model client: the saved URL only while the relay is on,
 * otherwise blank, which makes the provider client endpoint resolution fall
 * back to the provider base URL. The stored URL is never cleared by turning the relay off, so
 * the switch is reversible without retyping the address. Pure so it can be unit-tested.
 */
fun effectiveRelayUrl(relayUrl: String, enabled: Boolean): String =
    if (enabled) relayUrl.trim() else ""

/**
 * The relay decision of one profile: its own saved choice, or the global flag when the profile
 * has none yet (a profile created before the switch moved here keeps the old behavior).
 */
fun profileRelayChoice(profileFlag: Boolean?, globalFlag: Boolean): Boolean = profileFlag ?: globalFlag

/**
 * Whether the «استفاده از رله» switch may be turned on: with no saved address there is nothing
 * to route through, so the switch stays disabled until the user saves a URL.
 */
fun relaySwitchAllowed(relayUrl: String): Boolean = relayUrl.isNotBlank()
