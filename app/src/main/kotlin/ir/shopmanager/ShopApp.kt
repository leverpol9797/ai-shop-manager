package ir.shopmanager

import android.app.Application
import android.content.Context
import androidx.room.Room
import ir.shopmanager.data.local.SettingsRepository
import ir.shopmanager.data.local.ShopDatabase
import ir.shopmanager.data.secure.SecretStore
import ir.shopmanager.data.woo.WooCredentials
import ir.shopmanager.data.woo.WooRestClient
import ir.shopmanager.data.woo.WooStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Composition root: single instance of each dependency, created by hand. */
class ShopApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

class AppContainer(context: Context) {
    val secretStore = SecretStore(context)
    val settingsRepository = SettingsRepository(context)
    val database: ShopDatabase = Room.databaseBuilder(context, ShopDatabase::class.java, "shop.db")
        .fallbackToDestructiveMigration()
        .build()

    private val _storeUrl = MutableStateFlow("")
    val storeUrl: StateFlow<String> = _storeUrl.asStateFlow()

    fun updateStoreUrl(url: String) {
        _storeUrl.value = url
    }

    /**
     * Builds a Woo client from the current settings + Keystore secrets.
     * Returns null when the store is not configured yet.
     */
    fun wooStore(url: String): WooStore? {
        val key = secretStore.get(SecretStore.WOO_CONSUMER_KEY) ?: return null
        val secret = secretStore.get(SecretStore.WOO_CONSUMER_SECRET) ?: return null
        if (url.isBlank()) return null
        return WooRestClient(WooCredentials(url, key, secret))
    }
}
