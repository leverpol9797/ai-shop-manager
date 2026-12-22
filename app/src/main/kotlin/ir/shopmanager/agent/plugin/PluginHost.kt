package ir.shopmanager.agent.plugin

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.agent.registry.ToolRegistry
import ir.shopmanager.core.common.AppLogger

/**
 * Binds a plugin's requests to the real [ToolRegistry] and to app-wide facts.
 *
 * Ownership is enforced here, not inside the plugin: a plugin may only register a tool id that
 * is free or already owned by its own source (the plugin id). Another owner's tool is never
 * silently replaced, even if a plugin asks for it.
 */
class PluginHost(
    private val toolRegistry: ToolRegistry,
    private val appVersion: Int,
    private val logger: AppLogger? = null,
) : PluginContext {

    /** Id of the plugin currently installing; set by the registry around [Plugin.install]. */
    @Volatile
    private var ownerId: String? = null

    /** Called by the registry before invoking a plugin so ownership checks know who is asking. */
    fun bindOwner(pluginId: String) {
        ownerId = pluginId
    }

    /** Clears the owner binding after a plugin returns. */
    fun clearOwner() {
        ownerId = null
    }

    /** Tool ids currently owned by [pluginId], i.e. registered with it as their manifest source. */
    fun registeredToolIds(pluginId: String): Set<String> =
        toolRegistry.list().asSequence()
            .filter { it.manifest.source == pluginId }
            .map { it.manifest.id }
            .toSet()

    /**
     * Removes tools owned by [pluginId], optionally only those in [only].
     * Returns how many tools were removed. Used for disable and install rollback.
     */
    fun unregisterOwned(pluginId: String, only: Set<String>? = null): Int {
        val ids = registeredToolIds(pluginId).let { owned -> if (only == null) owned else owned intersect only }
        ids.forEach { toolRegistry.unregister(it) }
        if (ids.isNotEmpty()) logger?.i(TAG, "unregistered ${ids.size} tool(s) of $pluginId")
        return ids.size
    }

    override fun registerTool(tool: AgentTool, manifest: ToolManifest) {
        val owner = ownerId ?: run {
            logger?.w(TAG, "registerTool(${manifest.id}) without a bound plugin owner; rejected")
            return
        }
        // The source is the ownership key, so a plugin may not claim to be someone else.
        if (manifest.source != owner) {
            logger?.w(TAG, "plugin $owner tried to register ${manifest.id} as source ${manifest.source}; rejected")
            return
        }
        val existing = toolRegistry.get(manifest.id)
        if (existing != null && existing.manifest.source != manifest.source) {
            logger?.w(TAG, "plugin $owner tried to register ${manifest.id} already owned by ${existing.manifest.source}; rejected")
            return
        }
        toolRegistry.register(tool, manifest)
    }

    override fun unregisterTool(name: String) {
        val existing = toolRegistry.get(name) ?: return
        val owner = ownerId
        if (owner != null && existing.manifest.source != owner) {
            logger?.w(TAG, "plugin $owner tried to unregister $name owned by ${existing.manifest.source}; ignored")
            return
        }
        toolRegistry.unregister(name)
    }

    override fun logger(): AppLogger? = logger

    override fun appVersion(): Int = appVersion

    private companion object {
        const val TAG = "PluginHost"
    }
}
