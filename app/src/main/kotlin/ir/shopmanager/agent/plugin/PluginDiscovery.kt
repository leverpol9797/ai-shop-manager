package ir.shopmanager.agent.plugin

import ir.shopmanager.core.common.AppLogger

/**
 * Feeds the compiled-in plugins to [PluginRegistry] at startup and brings persisted state back.
 *
 * Discovery is static by design: [plugins] is exactly what the app compiled in. Nothing is
 * loaded from disk or the network, so a plugin can only ever run code that shipped with the app.
 * Startup wiring lives in the composition root; this class stays free of Android APIs.
 */
class PluginDiscovery(
    private val registry: PluginRegistry,
    private val plugins: List<Plugin>,
    private val logger: AppLogger? = null,
) {

    /**
     * Adds every compiled-in plugin to the registry catalog.
     *
     * The registry ignores duplicate ids, so this is safe to call once per process start even
     * when the registry was constructed with some of the same plugins. Returns the number of
     * plugins in the catalog afterwards and logs it.
     */
    fun registerAll(): Int {
        plugins.forEach { registry.registerAvailable(it) }
        val count = registry.discovered().size
        logger?.i(TAG, "discovered $count compiled-in plugin(s)")
        return count
    }

    /**
     * Re-registers the tools of every installed and enabled plugin.
     *
     * Tool registrations live in memory, so after a process restart the persisted state alone
     * is not enough: this must run once at startup. Returns how many installed plugins are
     * enabled afterwards.
     */
    suspend fun restore(): Int {
        registry.restoreEnabled()
        val installed = registry.installed()
        val enabled = installed.count { it.enabled }
        logger?.i(TAG, "restored $enabled enabled plugin(s) of ${installed.size} installed")
        return enabled
    }

    /** Ids of every discovered plugin, sorted for a stable UI list. */
    fun discoveredIds(): List<String> = registry.discovered().map { it.id }.sorted()

    private companion object {
        const val TAG = "PluginDiscovery"
    }
}
