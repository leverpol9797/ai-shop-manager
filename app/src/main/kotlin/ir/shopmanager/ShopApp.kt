package ir.shopmanager

import android.content.Context
import androidx.room.Room
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.data.local.McpServerRepository
import ir.shopmanager.data.local.SettingsRepository
import ir.shopmanager.data.local.ShopDatabase
import ir.shopmanager.data.secure.SecretStore
import ir.shopmanager.data.woo.WooCredentials
import ir.shopmanager.data.woo.WooRestClient
import ir.shopmanager.data.woo.WooStore
import ir.shopmanager.data.woo.WooWriteClient
import ir.shopmanager.data.woo.WooStoreWriter
import ir.shopmanager.agent.session.SessionStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Composition root: single instance of each dependency, created by hand. */
class ShopApp : android.app.Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
    }
}

class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val secretStore = SecretStore(context)
    val settingsRepository = SettingsRepository(context)
    val database: ShopDatabase = Room.databaseBuilder(context, ShopDatabase::class.java, "shop.db")
        .addMigrations(ShopDatabase.MIGRATION_1_2, ShopDatabase.MIGRATION_2_3)
        .fallbackToDestructiveMigration()
        .build()

    val logger = AppLogger(database.logDao(), appScope)

    /** MCP server registry (Room rows) with header secrets in the Keystore. */
    val mcpServerRepository: McpServerRepository by lazy {
        McpServerRepository(database.mcpServerDao(), secretStore, logger)
    }

    /**
     * Builds a Woo client from the given URL + Keystore secrets.
     * Returns null when the store is not configured yet.
     */
    fun wooStore(url: String): WooStore? {
        val key = secretStore.get(SecretStore.WOO_CONSUMER_KEY) ?: return null
        val secret = secretStore.get(SecretStore.WOO_CONSUMER_SECRET) ?: return null
        if (url.isBlank()) return null
        return WooRestClient(WooCredentials(url, key, secret), logger = logger)
    }

    /** Writer with optimistic concurrency; null when the store is not configured. */
    fun wooWriter(url: String): WooStoreWriter? {
        val key = secretStore.get(SecretStore.WOO_CONSUMER_KEY) ?: return null
        val secret = secretStore.get(SecretStore.WOO_CONSUMER_SECRET) ?: return null
        if (url.isBlank()) return null
        return WooWriteClient(WooCredentials(url, key, secret), logger = logger)
    }

    /** Durable agent history backed by Room. */
    val sessionStore: SessionStore by lazy { SessionStore(database.agentDao()) }

    /** Private workspace the terminal/workspace tools are confined to. */
    fun workspaceDir(context: android.content.Context): java.io.File =
        java.io.File(context.noBackupFilesDir, "agent-workspace").apply { mkdirs() }
}
