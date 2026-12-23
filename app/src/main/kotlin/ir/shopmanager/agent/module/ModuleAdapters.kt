package ir.shopmanager.agent.module

import ir.shopmanager.agent.plugin.Plugin
import ir.shopmanager.agent.plugin.PluginContext
import ir.shopmanager.agent.plugin.PluginManifest
import ir.shopmanager.agent.registry.ToolManifest
import ir.shopmanager.core.common.Outcome
import ir.shopmanager.agent.AgentTool

/**
 * Wraps an existing [Plugin] as a [ModuleApi] so the module system is not empty and the
 * plugin registry keeps working unchanged.
 *
 * The adapter keeps the plugin's own manifest identity (id/name/version) and maps:
 * - plugin permissions -> module permissions;
 * - plugin tools -> `provides`;
 * - a module start/stop -> plugin install/uninstall through a [PluginContext] that only
 *   allows this plugin's own tools (the plugin host already enforces that).
 *
 * A module [ModuleContext] is adapted to a [PluginContext] so the wrapped plugin can
 * register tools; ownership is enforced by the module context itself.
 */
class PluginModuleAdapter(private val plugin: Plugin) : ModuleApi {

    override val manifest: ModuleManifest = plugin.manifest.toModuleManifest()

    override suspend fun start(ctx: ModuleContext) {
        val pluginCtx = ModulePluginContext(ctx)
        when (val result = plugin.install(pluginCtx)) {
            is Outcome.Ok -> Unit
            is Outcome.Err -> throw IllegalStateException(result.error.messageFa)
        }
    }

    override suspend fun stop() {
        // The registry unregisters the module's tools before calling stop; the plugin only
        // releases its own resources here.
        plugin.uninstall(UnboundPluginContext)
    }

    override suspend fun healthCheck(): ModuleHealth = ModuleHealth.Healthy

    /** Maps a plugin manifest onto a module manifest, preserving identity and permissions. */
    private fun PluginManifest.toModuleManifest(): ModuleManifest = ModuleManifest(
        id = id,
        name = name,
        version = version,
        description = description,
        dependencies = emptyList(),
        permissions = permissions,
        provides = tools,
    )

    /** Adapts the host-controlled [ModuleContext] to the older [PluginContext] surface. */
    private class ModulePluginContext(private val ctx: ModuleContext) : PluginContext {
        override fun registerTool(tool: AgentTool, manifest: ToolManifest) = ctx.registerTool(tool, manifest)
        override fun unregisterTool(name: String) = ctx.unregisterTool(name)
        override fun logger() = ctx.logger()
        override fun appVersion(): Int = 1
    }

    /** Context used during [stop]: the registry already removed the tools, so it is inert. */
    private object UnboundPluginContext : PluginContext {
        override fun registerTool(tool: AgentTool, manifest: ToolManifest) = Unit
        override fun unregisterTool(name: String) = Unit
        override fun logger() = null
        override fun appVersion(): Int = 1
    }
}
