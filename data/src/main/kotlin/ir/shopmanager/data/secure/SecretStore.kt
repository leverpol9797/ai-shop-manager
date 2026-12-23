package ir.shopmanager.data.secure

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Secrets never touch Room, logs, backups or the APK: they are encrypted with an Android Keystore key here.
 * The WooCommerce and provider keys are entered by the user at runtime.
 */
class SecretStore(context: Context) {
    private val prefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "shop_secrets",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun put(key: String, value: String) {
        prefs.edit().putString(key, sanitize(value)).apply()
    }

    fun get(key: String): String? = prefs.getString(key, null)?.let(::sanitize)?.takeIf { it.isNotEmpty() }

    fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    fun contains(key: String): Boolean = prefs.contains(key)

    companion object {
        // RTL marks and zero-width characters sneak in when keys are pasted from Persian pages and break auth.
        private val invisible = Regex("[\u200B-\u200F\u202A-\u202E\u2060-\u2069\uFEFF\u00AD]")

        fun sanitize(value: String): String =
            invisible.replace(value, "").trim().removeSurrounding("\"").removeSurrounding("'").trim()

        const val WOO_CONSUMER_KEY = "woo_consumer_key"
        const val WOO_CONSUMER_SECRET = "woo_consumer_secret"
        const val PROVIDER_API_KEY = "provider_api_key"
        const val MCP_HEADER_PREFIX = "mcp_header_"

        /** Steady-format slot for a numbered API key of a profile: "provider_api_key_<profileId>_<index>" */
        fun keyOf(profileId: Long, index: Int): String = "${KEY_PREFIX}$profileId${INDEX_SEP}$index"

        const val KEY_PREFIX = "provider_api_key_"
        const val INDEX_SEP = "_"
    }
}
