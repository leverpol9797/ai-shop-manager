package ir.shopmanager.data.local

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.secure.SecretStore
import kotlinx.coroutines.flow.Flow

/**
 * Saved model-service profiles (endpoint + model) with exactly one active profile.
 *
 * Row data lives in Room; each profile's API keys are secrets kept only in [SecretStore].
 * The first key stays in the legacy slot `provider_key_<id>` and further keys live under
 * `provider_api_key_<id>_<index>` (see [SecretStore.keyOf]). [keysOf], [addKey] and [removeKey]
 * manage that list for round-robin failover; [add]/[update] keep working with a single key.
 * Activating a profile writes its endpoint/model into [SettingsRepository] and copies its
 * first key into the legacy [SecretStore.PROVIDER_API_KEY] slot, so the chat, dashboard and
 * agent code keep working unchanged.
 *
 * [listModels] is injected by the composition root: it is the provider client's model list, and
 * the data layer must not depend on the agent layer that implements it.
 */
class ProviderProfileRepository(
    private val dao: ProviderProfileDao,
    private val secretStore: SecretStore,
    private val settingsRepository: SettingsRepository,
    private val logger: AppLogger? = null,
    /**
     * Lists the models of an endpoint with the given keys and relay, or null when the caller
     * did not provide one (the profile is then reported as untestable).
     */
    private val listModels: (suspend (baseUrl: String, keys: List<String>, relayUrl: String) -> Outcome<List<String>>)? = null,
) {
    val profiles: Flow<List<ProviderProfileEntity>> = dao.observeAll()

    /**
     * Inserts a profile and stores its key in the Keystore. The first profile becomes active
     * automatically so the app never ends up with profiles but no active endpoint.
     */
    suspend fun add(name: String, baseUrl: String, model: String, apiKey: String): Long {
        val now = System.currentTimeMillis()
        val profile = ProviderProfileEntity(
            name = name.trim(),
            baseUrl = baseUrl.trim(),
            model = model.trim(),
            isActive = false,
            createdAt = now,
            updatedAt = now,
        )
        val id = dao.insert(profile)
        val cleanKey = SecretStore.sanitize(apiKey)
        if (cleanKey.isNotEmpty()) secretStore.put(keyOf(id), cleanKey)
        logger?.i("Providers", "profile added id=$id key=${cleanKey.isNotEmpty()}")
        if (dao.active() == null) activate(profile.copy(id = id))
        return id
    }

    /**
     * Updates a profile. [apiKey] null keeps the stored secret, blank clears it,
     * anything else replaces it. The active profile's endpoint is re-applied to settings.
     */
    suspend fun update(profile: ProviderProfileEntity, name: String, baseUrl: String, model: String, apiKey: String?) {
        dao.update(
            profile.copy(
                name = name.trim(),
                baseUrl = baseUrl.trim(),
                model = model.trim(),
                updatedAt = System.currentTimeMillis(),
            ),
        )
        when {
            apiKey == null -> Unit
            apiKey.isBlank() -> writeKeys(profile.id, emptyList())
            // Replaces the first key and keeps the extra keys of the profile.
            else -> writeKeys(profile.id, listOf(apiKey) + keysOf(profile.id).drop(1))
        }
        if (profile.isActive) syncLegacy(profile.copy(name = name.trim(), baseUrl = baseUrl.trim(), model = model.trim()))
        logger?.i("Providers", "profile updated id=${profile.id}")
    }

    // ---- multiple API keys per profile (round-robin failover) ----

    /**
     * All keys of [profileId] in order, ready for key rotation.
     * The legacy single key (`provider_key_<id>`) comes first when present, then the numbered
     * slots in index order. Blank entries are skipped and duplicates removed.
     */
    suspend fun keysOf(profileId: Long): List<String> {
        val all = ArrayList<String>()
        secretStore.get(keyOf(profileId))?.let { all.add(it) }
        var index = 0
        while (true) {
            val key = secretStore.get(SecretStore.keyOf(profileId, index)) ?: break
            all.add(key)
            index++
        }
        return normalizeKeys(all)
    }

    /**
     * Adds [apiKey] to the profile. It is sanitized; a blank or already-stored key is ignored
     * (Outcome.Ok), so the UI can call this blindly. The first key of a profile keeps using the
     * legacy slot, so single-key behavior is unchanged.
     */
    suspend fun addKey(profileId: Long, apiKey: String): Outcome<Unit> {
        val clean = SecretStore.sanitize(apiKey)
        if (clean.isEmpty()) return Outcome.Ok(Unit)
        val existing = keysOf(profileId)
        if (clean in existing) return Outcome.Ok(Unit)
        writeKeys(profileId, existing + clean)
        logger?.i("Providers", "key added id=$profileId count=${existing.size + 1}")
        return Outcome.Ok(Unit)
    }

    /** Removes [apiKey] from the profile; an unknown key is a no-op. */
    suspend fun removeKey(profileId: Long, apiKey: String): Outcome<Unit> {
        val clean = SecretStore.sanitize(apiKey)
        val existing = keysOf(profileId)
        val remaining = existing - clean
        if (remaining.size == existing.size) return Outcome.Ok(Unit)
        writeKeys(profileId, remaining)
        logger?.i("Providers", "key removed id=$profileId count=${remaining.size}")
        return Outcome.Ok(Unit)
    }

    /** Rewrites the legacy slot plus the numbered slots so they exactly match [keys]. */
    private suspend fun writeKeys(profileId: Long, keys: List<String>) {
        val clean = normalizeKeys(keys)
        if (clean.isEmpty()) {
            secretStore.remove(keyOf(profileId))
        } else {
            secretStore.put(keyOf(profileId), clean.first())
        }
        // Clear old numbered slots first; a stale higher index would reappear in keysOf.
        var index = 0
        while (secretStore.contains(SecretStore.keyOf(profileId, index))) {
            secretStore.remove(SecretStore.keyOf(profileId, index))
            index++
        }
        clean.drop(1).forEachIndexed { i, key -> secretStore.put(SecretStore.keyOf(profileId, i), key) }
        // The rest of the app reads the legacy slot, so an active profile's first key must win.
        if (dao.active()?.id == profileId) {
            if (clean.isEmpty()) secretStore.remove(SecretStore.PROVIDER_API_KEY)
            else secretStore.put(SecretStore.PROVIDER_API_KEY, clean.first())
        }
    }

    /**
     * Deletes a profile and its secret. The active profile cannot be deleted:
     * another profile must be activated first.
     */
    suspend fun delete(profile: ProviderProfileEntity): Outcome<Unit> {
        if (profile.isActive || dao.active()?.id == profile.id) {
            return Outcome.Err(AppError.Forbidden("پروفایل فعال را نمی‌توان حذف کرد؛ اول یک پروفایل دیگر را فعال کن."))
        }
        dao.delete(profile.id)
        writeKeys(profile.id, emptyList())
        logger?.i("Providers", "profile deleted id=${profile.id}")
        return Outcome.Ok(Unit)
    }

    /** Makes [profile] the only active profile and applies it to the rest of the app. */
    suspend fun activate(profile: ProviderProfileEntity) {
        dao.activate(profile.id, System.currentTimeMillis())
        syncLegacy(profile)
        // The relay is per profile: activating one makes its on/off choice the effective one.
        settingsRepository.applyProfileRelay(profile.id)
        logger?.i("Providers", "profile activated id=${profile.id} model=${profile.model}")
    }

    /**
     * Fetches the model list of a profile and stores the result on the row as lastStatus.
     * A profile without a saved key, or a repository built without a model lister, is an error.
     */
    suspend fun test(profile: ProviderProfileEntity): Outcome<List<String>> {
        val keys = keysOf(profile.id)
        val lister = listModels
        val result = when {
            keys.isEmpty() -> Outcome.Err(AppError.Unauthorized("کلید API این پروفایل ثبت نشده است."))
            lister == null -> Outcome.Err(AppError.Unknown("لیست‌کنندهٔ مدل‌ها در دسترس نیست."))
            else -> lister(profile.baseUrl, keys, settingsRepository.relayUrlNow())
        }
        dao.updateStatus(profile.id, if (result is Outcome.Ok) STATUS_OK else STATUS_ERROR, System.currentTimeMillis())
        return result
    }

    /** Writes endpoint/model to settings and copies the profile's first key into the legacy slot. */
    private suspend fun syncLegacy(profile: ProviderProfileEntity) {
        settingsRepository.setProvider(profile.baseUrl, profile.model)
        val key = keysOf(profile.id).firstOrNull()
        if (!key.isNullOrBlank()) {
            secretStore.put(SecretStore.PROVIDER_API_KEY, key)
        } else {
            secretStore.remove(SecretStore.PROVIDER_API_KEY)
        }
    }

    companion object {
        const val STATUS_OK = "ok"
        const val STATUS_ERROR = "error"

        /** Keystore slot of one profile's first API key. */
        fun keyOf(profileId: Long): String = "${KEY_PREFIX}$profileId"

        const val KEY_PREFIX = "provider_key_"

        /**
         * Cleans a key list: sanitizes each entry, drops blanks and duplicate keys while keeping
         * the first occurrence's order. Pure, so the round-robin list rules are unit-testable.
         */
        fun normalizeKeys(keys: List<String>): List<String> =
            keys.map { SecretStore.sanitize(it) }.filter { it.isNotEmpty() }.distinct()
    }
}
