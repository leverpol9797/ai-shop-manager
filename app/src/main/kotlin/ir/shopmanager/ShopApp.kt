package ir.shopmanager

import android.content.Context
import androidx.room.Room
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.data.local.AppLogEntry
import ir.shopmanager.data.local.InventoryLedger
import ir.shopmanager.data.local.McpServerRepository
import ir.shopmanager.data.local.ProviderProfileRepository
import ir.shopmanager.data.local.AttachmentStore
import ir.shopmanager.data.local.SettingsRepository
import ir.shopmanager.data.local.ShopDatabase
import ir.shopmanager.data.secure.SecretStore
import ir.shopmanager.data.woo.WooCredentials
import ir.shopmanager.data.woo.WooRestClient
import ir.shopmanager.data.woo.WooStore
import ir.shopmanager.data.woo.WooWriteClient
import ir.shopmanager.data.woo.WooStoreWriter
import ir.shopmanager.agent.session.SessionStore
import ir.shopmanager.agent.mcp.McpClient
import ir.shopmanager.agent.OpenAiCompatibleClient
import ir.shopmanager.agent.plugin.FilePluginStorage
import ir.shopmanager.agent.plugin.PluginDiscovery
import ir.shopmanager.agent.plugin.samples.ShopReportPlugin
import ir.shopmanager.agent.plugin.samples.SkillHelperPlugin
import ir.shopmanager.agent.plugin.PluginHost
import ir.shopmanager.agent.plugin.PluginRegistry
import ir.shopmanager.agent.module.ModuleRegistry
import ir.shopmanager.agent.module.PluginModuleAdapter
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.agent.skill.FileSkillStorage
import ir.shopmanager.agent.skill.SkillCatalog
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/** Composition root: single instance of each dependency, created by hand. */
class ShopApp : android.app.Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        // Static plugin discovery: compiled-in extensions, no code is loaded from disk or network.
        container.pluginDiscovery.registerAll()
        container.appScope.launch { container.pluginDiscovery.restore() }
    }
}

class AppContainer(private val context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    val secretStore = SecretStore(context)
    val settingsRepository = SettingsRepository(context)
    val database: ShopDatabase = Room.databaseBuilder(context, ShopDatabase::class.java, "shop.db")
        .addMigrations(
            ShopDatabase.MIGRATION_1_2,
            ShopDatabase.MIGRATION_2_3,
            ShopDatabase.MIGRATION_3_4,
            ShopDatabase.MIGRATION_4_5,
            ShopDatabase.MIGRATION_5_6,
        )
        .fallbackToDestructiveMigration()
        .build()

    val logger = AppLogger(
        sink = { timestamp, level, tag, message ->
            database.logDao().insert(AppLogEntry(timestamp = timestamp, level = level, tag = tag, message = message))
        },
        scope = appScope,
    )

    /** Local inventory history; rows are written only after a Woo write succeeded. */
    val inventoryLedger: InventoryLedger by lazy { InventoryLedger(database.inventoryLedgerDao()) }

    /** MCP server registry (Room rows) with header secrets in the Keystore. */
    val mcpServerRepository: McpServerRepository by lazy {
        McpServerRepository(
            dao = database.mcpServerDao(),
            secretStore = secretStore,
            logger = logger,
            // The client lives in the agent layer; the data layer only sees its contract.
            connections = { server, headerValue ->
                val headerName = server.headerName?.takeIf { it.isNotBlank() }
                McpClient(
                    baseUrl = server.url,
                    headers = {
                        if (headerName != null && !headerValue.isNullOrBlank()) mapOf(headerName to headerValue) else emptyMap()
                    },
                    logger = logger,
                )
            },
        )
    }

    /** Saved model-service profiles; one is active and mirrors into settings + the legacy key slot. */
    val providerProfileRepository: ProviderProfileRepository by lazy {
        ProviderProfileRepository(
            dao = database.providerProfileDao(),
            secretStore = secretStore,
            settingsRepository = settingsRepository,
            logger = logger,
            // The provider client lives in the agent layer; the data layer gets only this function.
            listModels = { baseUrl, keys, relay ->
                OpenAiCompatibleClient(logger).listModels(baseUrl, keys, relayUrl = relay)
            },
        )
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

    /** Central tool registry; extension tools are registered here at startup. */
    val toolRegistry: ToolRegistry by lazy { ToolRegistry(logger = logger) }

    /** Extension runtime: compiled-in plugins with explicit permissions and persisted state. */
    val pluginRegistry: PluginRegistry by lazy {
        PluginRegistry(
            host = PluginHost(toolRegistry, appVersion = 1, logger = logger),
            logger = logger,
            storage = FilePluginStorage(workspaceDir(context)),
        )
    }

    /** Discovered extensions and their lifecycle. */
    val pluginDiscovery: PluginDiscovery by lazy {
        PluginDiscovery(
            registry = pluginRegistry,
            plugins = listOf(ShopReportPlugin(), SkillHelperPlugin()),
            logger = logger,
        )
    }

    /**
     * Module system: compiled-in modules with dependency-aware lifecycle on top of the same
     * tool registry. The existing plugins are adapted as modules so the system is not empty;
     * [pluginRegistry] keeps working unchanged.
     */
    val moduleRegistry: ModuleRegistry by lazy {
        ModuleRegistry(
            toolRegistry = toolRegistry,
            logger = logger,
            modules = listOf(
                PluginModuleAdapter(ShopReportPlugin()),
                PluginModuleAdapter(SkillHelperPlugin()),
            ),
        )
    }

    /** Skills available to the agent (built-ins plus user-defined ones persisted as JSON). */
    val skillCatalog: SkillCatalog by lazy {
        SkillCatalog(FileSkillStorage(workspaceDir(context)))
    }

    /** Chat attachments live in app-private storage, never in the DB. */
    val attachmentStore: AttachmentStore by lazy {
        AttachmentStore(java.io.File(context.noBackupFilesDir, "attachments"))
    }

    /** Durable agent history backed by Room; stored attachments resolve back to their files. */
    val sessionStore: SessionStore by lazy {
        SessionStore(database.agentDao()) { id ->
            attachmentStore.list().firstOrNull { it.id == id }?.localPath
        }
    }

    /** Private workspace the terminal/workspace tools are confined to. */
    fun workspaceDir(context: android.content.Context): java.io.File =
        java.io.File(context.noBackupFilesDir, "agent-workspace").apply { mkdirs() }
}
