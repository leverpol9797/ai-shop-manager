package ir.shopmanager.agent.plugin

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.core.common.Outcome

/**
 * A compiled-in extension unit.
 *
 * Plugins are ordinary Kotlin classes the app registers at startup; nothing here loads code
 * from disk or the network. The host owns the lifecycle ([install] / [uninstall]) and the
 * [PluginContext] through which a plugin is allowed to change the tool registry.
 */
interface Plugin {
    val manifest: PluginManifest

    /**
     * Prepares the plugin and registers its tools through [context].
     *
     * Returning [Outcome.Err] (or throwing) means the install failed; the registry then removes
     * every tool the plugin registered, so a half-installed plugin never stays active.
     */
    suspend fun install(context: PluginContext): Outcome<Unit>

    /**
     * Releases whatever [install] acquired. The registry already unregisters the plugin's tools
     * before calling this, so the plugin only has to clean up its own resources.
     */
    suspend fun uninstall(context: PluginContext)
}

/** The narrow, host-controlled surface a plugin may use while installing or uninstalling. */
interface PluginContext {
    /** Registers [tool] under `manifest.id`; rejects ids already owned by another source. */
    fun registerTool(tool: AgentTool, manifest: ToolManifest)

    /** Removes the tool registered under [name], if any. */
    fun unregisterTool(name: String)

    /** App logger, or null when logging is not wired (tests, headless runs). */
    fun logger(): AppLogger?

    /** Version code of the running app, used for `minAppVersion` checks. */
    fun appVersion(): Int
}
