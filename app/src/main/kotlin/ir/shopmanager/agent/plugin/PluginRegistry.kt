package ir.shopmanager.agent.plugin

import ir.shopmanager.core.common.AppError
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One installed plugin as the UI sees it: its manifest plus the persisted runtime state. */
data class InstalledPlugin(
    val manifest: PluginManifest,
    val enabled: Boolean,
    val installedAt: Long,
)

/**
 * Tiny persistence port for the plugin state file.
 *
 * Keeping it behind an interface lets the app use a private directory while tests use an
 * in-memory implementation, and keeps the registry free of Android file APIs.
 */
interface PluginStorage {
    /** Returns the stored JSON, or null when nothing has been written yet. */
    fun read(): String?

    /** Replaces the stored JSON. Implementations must reject paths outside their root. */
    fun write(text: String)
}

/**
 * [PluginStorage] backed by `plugins.json` inside a private directory.
 *
 * Every access resolves the canonical path and refuses to touch anything outside [dir], so a
 * symlink planted in the directory cannot redirect reads or writes to another file.
 */
class FilePluginStorage(
    private val dir: File,
    private val fileName: String = "plugins.json",
) : PluginStorage {

    private fun root(): File = dir.canonicalFile

    private fun target(): File {
        require(fileName.isNotBlank() && '/' !in fileName && '\\' !in fileName) {
            "invalid plugin state file name: $fileName"
        }
        val root = root()
        val file = File(root, fileName).canonicalFile
        val rootPath = root.path + File.separator
        if (file != root && !file.path.startsWith(rootPath)) {
            throw IllegalStateException("مسیر فایل وضعیت افزونه‌ها خارج از پوشهٔ مجاز است.")
        }
        return file
    }

    override fun read(): String? {
        val file = target()
        if (!file.isFile) return null
        return file.readText(Charsets.UTF_8)
    }

    override fun write(text: String) {
        val file = target()
        val parent = file.parentFile ?: throw IllegalStateException("پوشهٔ وضعیت افزونه‌ها پیدا نشد.")
        if (!parent.exists() && !parent.mkdirs()) {
            throw IllegalStateException("ساخت پوشهٔ وضعیت افزونه‌ها ممکن نشد.")
        }
        // Re-check after mkdirs: a directory created concurrently could be a symlink.
        val canonicalParent = parent.canonicalFile
        val root = root()
        val rootPath = root.path + File.separator
        if (canonicalParent != root && !canonicalParent.path.startsWith(rootPath)) {
            throw IllegalStateException("مسیر فایل وضعیت افزونه‌ها خارج از پوشهٔ مجاز است.")
        }

        val temp = File.createTempFile("plugins-", ".tmp", canonicalParent)
        try {
            temp.writeText(text, Charsets.UTF_8)
            val moved = runCatching {
                java.nio.file.Files.move(
                    temp.toPath(),
                    file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                )
            }.recoverCatching {
                java.nio.file.Files.move(
                    temp.toPath(),
                    file.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
            }.isSuccess
            if (!moved) throw IllegalStateException("ذخیرهٔ وضعیت افزونه‌ها ممکن نشد.")
        } finally {
            if (temp.exists()) temp.delete()
        }
    }
}

/**
 * Lifecycle and persistence for compiled-in plugins.
 *
 * Plugins are Kotlin classes the app hands to this registry at startup; there is no dynamic
 * code loading and no network install. The registry is the only component allowed to decide
 * whether a plugin may run: it validates the manifest, checks the app version and permissions,
 * and treats installation as a transaction so a failing plugin cannot leave tools behind.
 *
 * [storage] is optional: when it is null the registry keeps state in memory only (tests,
 * headless runs). The Android app passes a [FilePluginStorage] pointing at a private directory.
 * Lifecycle calls are serialized by a mutex; discovery is expected at startup, before any call.
 */
class PluginRegistry(
    private val host: PluginHost,
    private val logger: AppLogger? = null,
    private val storage: PluginStorage? = null,
    plugins: List<Plugin> = emptyList(),
    private val allowedPermissions: Set<String> = DEFAULT_PERMISSIONS,
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val available = LinkedHashMap<String, Plugin>()
    private val mutex = Mutex()

    @Volatile
    private var state: PersistedState = PersistedState()

    init {
        plugins.forEach { registerAvailable(it) }
        state = loadState()
    }

    /** Adds one compiled-in plugin to the discovery catalog; duplicate ids are ignored. */
    fun registerAvailable(plugin: Plugin) {
        val id = plugin.manifest.id
        if (available.containsKey(id)) {
            logger?.w(TAG, "plugin $id is already available; ignoring duplicate")
            return
        }
        available[id] = plugin
        logger?.i(TAG, "discovered plugin $id ${plugin.manifest.version}")
    }

    /** Manifests of every plugin the app compiled in, sorted by id for a stable UI list. */
    fun discovered(): List<PluginManifest> = available.values.map { it.manifest }.sortedBy { it.id }

    /** Installed plugins with their persisted enabled flag and install timestamp. */
    fun installed(): List<InstalledPlugin> =
        state.plugins.entries.mapNotNull { (id, record) ->
            val manifest = available[id]?.manifest
            if (manifest == null) {
                logger?.w(TAG, "installed plugin $id is no longer available")
                null
            } else {
                InstalledPlugin(manifest, record.enabled, record.installedAt)
            }
        }

    /**
     * Installs [id] if it is not installed yet.
     *
     * Steps: validate the manifest, check `minAppVersion` against [PluginHost.appVersion],
     * check every requested permission against [allowedPermissions], then let the plugin
     * register its tools. Any failure unregisters exactly the tools this attempt added.
     * Installing an already installed plugin is idempotent and returns success.
     */
    suspend fun install(id: String): Outcome<Unit> = mutex.withLock {
        val plugin = available[id] ?: return@withLock failure("افزونهٔ «$id» پیدا نشد.")
        val manifest = plugin.manifest

        val manifestErrors = manifest.validate()
        if (manifestErrors.isNotEmpty()) {
            return@withLock failure(
                "نصب افزونهٔ «${manifest.name}» ممکن نشد: ${manifestErrors.joinToString(" ")}",
            )
        }
        if (manifest.id != id) {
            return@withLock failure("شناسهٔ افزونه با فهرست شناخته‌شده هم‌خوانی ندارد.")
        }
        if (state.plugins.containsKey(id)) {
            logger?.i(TAG, "plugin $id is already installed; install is idempotent")
            return@withLock Outcome.Ok(Unit)
        }
        if (manifest.minAppVersion > host.appVersion()) {
            return@withLock failure(
                "این افزونه به نسخهٔ ${manifest.minAppVersion} اپ یا بالاتر نیاز دارد؛ نسخهٔ فعلی ${host.appVersion()} است. لطفاً اپ را به‌روزرسانی کنید.",
            )
        }
        val unknown = manifest.permissions.filterNot { it in allowedPermissions }
        if (unknown.isNotEmpty()) {
            return@withLock failure(
                "افزونهٔ «${manifest.name}» مجوزهای ناشناخته درخواست کرده است: ${unknown.joinToString("، ")}",
            )
        }

        val result = runInstall(plugin)
        if (result is Outcome.Err) return@withLock result

        val record = PersistedPlugin(enabled = true, installedAt = System.currentTimeMillis())
        state = state.copy(plugins = state.plugins + (id to record))
        if (!persistState()) {
            state = state.copy(plugins = state.plugins - id)
            host.unregisterOwned(id)
            return@withLock failure("ذخیرهٔ وضعیت افزونه ممکن نشد؛ نصب لغو شد.")
        }
        logger?.i(TAG, "installed plugin $id")
        Outcome.Ok(Unit)
    }

    /**
     * Uninstalls [id]: unregisters its tools, lets the plugin release resources and forgets the
     * persisted record. Unknown ids are ignored so the call is safe to repeat.
     */
    suspend fun uninstall(id: String) {
        mutex.withLock {
            val record = state.plugins[id] ?: return@withLock
            host.unregisterOwned(id)
            val plugin = available[id]
            if (plugin != null) {
                host.bindOwner(id)
                try {
                    plugin.uninstall(host)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    logger?.e(TAG, "uninstall failed for $id", e)
                } finally {
                    host.clearOwner()
                }
            }
            state = state.copy(plugins = state.plugins - id)
            persistState()
            logger?.i(TAG, "uninstalled plugin $id (was enabled=${record.enabled})")
        }
    }

    /** Enables a disabled plugin by registering its tools again. */
    suspend fun enable(id: String) {
        mutex.withLock {
            val record = state.plugins[id] ?: return@withLock
            if (record.enabled) return@withLock
            val plugin = available[id] ?: return@withLock
            val result = runInstall(plugin)
            if (result is Outcome.Err) {
                logger?.w(TAG, "enable failed for $id")
                return@withLock
            }
            state = state.copy(plugins = state.plugins + (id to record.copy(enabled = true)))
            if (!persistState()) {
                state = state.copy(plugins = state.plugins + (id to record))
                host.unregisterOwned(id)
            } else {
                logger?.i(TAG, "enabled plugin $id")
            }
        }
    }

    /** Disables a plugin: its record and files stay, but every tool it registered is removed. */
    suspend fun disable(id: String) {
        mutex.withLock {
            val record = state.plugins[id] ?: return@withLock
            if (!record.enabled) return@withLock
            host.unregisterOwned(id)
            state = state.copy(plugins = state.plugins + (id to record.copy(enabled = false)))
            if (!persistState()) {
                state = state.copy(plugins = state.plugins + (id to record))
            } else {
                logger?.i(TAG, "disabled plugin $id")
            }
        }
    }

    /**
     * Re-registers the tools of every installed and enabled plugin.
     *
     * Tool registrations live in memory, so after a process restart the persisted state alone
     * is not enough: the app calls this once at startup to bring enabled plugins back online.
     * Failures are logged per plugin and do not stop the others.
     */
    suspend fun restoreEnabled() {
        mutex.withLock {
            val enabledIds = state.plugins.filterValues { it.enabled }.keys.sorted()
            for (id in enabledIds) {
                val plugin = available[id] ?: continue
                val result = runInstall(plugin)
                if (result is Outcome.Err) logger?.w(TAG, "restore failed for $id")
            }
            if (enabledIds.isNotEmpty()) logger?.i(TAG, "restored ${enabledIds.size} enabled plugin(s)")
        }
    }

    /**
     * Runs [Plugin.install] under the host's ownership binding and rolls back the tools it
     * added when it fails or throws. Caller holds [mutex].
     */
    private suspend fun runInstall(plugin: Plugin): Outcome<Unit> {
        val id = plugin.manifest.id
        val before = host.registeredToolIds(id)
        host.bindOwner(id)
        val result: Outcome<Unit> = try {
            plugin.install(host)
        } catch (e: CancellationException) {
            rollback(id, before)
            throw e
        } catch (e: Exception) {
            logger?.e(TAG, "install threw for $id", e)
            failure("نصب افزونهٔ «${plugin.manifest.name}» با خطا متوقف شد: ${e.message ?: "خطای نامشخص"}")
        } finally {
            host.clearOwner()
        }
        if (result is Outcome.Err) rollback(id, before)
        return result
    }

    private fun rollback(pluginId: String, keep: Set<String>) {
        val added = host.registeredToolIds(pluginId) - keep
        if (added.isEmpty()) return
        val removed = host.unregisterOwned(pluginId, added)
        logger?.w(TAG, "rolled back $removed tool(s) of $pluginId: ${added.joinToString()}")
    }

    private fun loadState(): PersistedState {
        val text = try {
            storage?.read()
        } catch (e: Exception) {
            logger?.e(TAG, "reading plugin state failed", e)
            null
        } ?: return PersistedState()
        return try {
            json.decodeFromString(PersistedState.serializer(), text)
        } catch (e: Exception) {
            logger?.w(TAG, "plugin state is unreadable; starting empty: ${e.message}")
            PersistedState()
        }
    }

    private fun persistState(): Boolean {
        val storage = storage ?: return true
        return try {
            storage.write(json.encodeToString(PersistedState.serializer(), state))
            true
        } catch (e: Exception) {
            logger?.e(TAG, "writing plugin state failed", e)
            false
        }
    }

    private fun failure(message: String): Outcome<Unit> = Outcome.Err(AppError.Unknown(message))

    @Serializable
    private data class PersistedState(
        val version: Int = 1,
        val plugins: Map<String, PersistedPlugin> = emptyMap(),
    )

    @Serializable
    private data class PersistedPlugin(
        val enabled: Boolean = true,
        val installedAt: Long = 0L,
    )

    companion object {
        private const val TAG = "PluginRegistry"

        /**
         * Permissions the runtime knows how to enforce. A plugin asking for anything else is
         * rejected instead of being installed with a permission nobody checks.
         */
        val DEFAULT_PERMISSIONS: Set<String> = setOf(
            "tools.register",
            "network.http",
            "storage.read",
            "storage.write",
            "shop.read",
            "shop.write",
            "agent.memory",
            "logger.write",
        )
    }
}
