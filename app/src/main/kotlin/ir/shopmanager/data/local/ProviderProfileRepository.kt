package ir.shopmanager.data.local

import ir.shopmanager.agent.OpenAiCompatibleClient
import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.data.secure.SecretStore
import kotlinx.coroutines.flow.Flow

/**
 * Saved model-service profiles (endpoint + model) with exactly one active profile.
 *
 * Row data lives in Room; each profile's API key is a secret kept only in [SecretStore]
 * under `provider_key_<id>`. Activating a profile writes its endpoint/model into
 * [SettingsRepository] and copies its key into the legacy [SecretStore.PROVIDER_API_KEY]
 * slot, so the chat, dashboard and agent code keep working unchanged.
 */
class ProviderProfileRepository(
    private val dao: ProviderProfileDao,
    private val secretStore: SecretStore,
    private val settingsRepository: SettingsRepository,
    private val logger: AppLogger? = null,
    private val client: OpenAiCompatibleClient? = null,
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
            apiKey.isBlank() -> secretStore.remove(keyOf(profile.id))
            else -> secretStore.put(keyOf(profile.id), SecretStore.sanitize(apiKey))
        }
        if (profile.isActive) syncLegacy(profile.copy(name = name.trim(), baseUrl = baseUrl.trim(), model = model.trim()))
        logger?.i("Providers", "profile updated id=${profile.id}")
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
        secretStore.remove(keyOf(profile.id))
        logger?.i("Providers", "profile deleted id=${profile.id}")
        return Outcome.Ok(Unit)
    }

    /** Makes [profile] the only active profile and applies it to the rest of the app. */
    suspend fun activate(profile: ProviderProfileEntity) {
        dao.activate(profile.id, System.currentTimeMillis())
        syncLegacy(profile)
        logger?.i("Providers", "profile activated id=${profile.id} model=${profile.model}")
    }

    /**
     * Fetches the model list of a profile with [OpenAiCompatibleClient.listModels] and stores
     * the result on the row as lastStatus. A profile without a saved key is reported as an error.
     */
    suspend fun test(profile: ProviderProfileEntity): Outcome<List<String>> {
        val key = secretStore.get(keyOf(profile.id))
        val result = if (key.isNullOrBlank()) {
            Outcome.Err(AppError.Unauthorized("کلید API این پروفایل ثبت نشده است."))
        } else {
            (client ?: OpenAiCompatibleClient(logger)).listModels(profile.baseUrl, key)
        }
        dao.updateStatus(profile.id, if (result is Outcome.Ok) STATUS_OK else STATUS_ERROR, System.currentTimeMillis())
        return result
    }

    /** Writes endpoint/model to settings and copies the profile key into the legacy provider slot. */
    private suspend fun syncLegacy(profile: ProviderProfileEntity) {
        settingsRepository.setProvider(profile.baseUrl, profile.model)
        val key = secretStore.get(keyOf(profile.id))
        if (!key.isNullOrBlank()) {
            secretStore.put(SecretStore.PROVIDER_API_KEY, key)
        } else {
            secretStore.remove(SecretStore.PROVIDER_API_KEY)
        }
    }

    companion object {
        const val STATUS_OK = "ok"
        const val STATUS_ERROR = "error"

        /** Keystore slot of one profile's API key. */
        fun keyOf(profileId: Long): String = "${KEY_PREFIX}$profileId"

        const val KEY_PREFIX = "provider_key_"
    }
}
