# Plugin SDK

A **plugin** is a compiled-in Kotlin extension unit with a manifest and a host-owned
lifecycle. The implementation is in `app/src/main/kotlin/ir/shopmanager/agent/plugin/`
(`Plugin.kt`, `PluginManifest.kt`, `PluginHost.kt`, `PluginRegistry.kt`,
`PluginDiscovery.kt`) with sample plugins in `samples/`.

## The contract

```kotlin
interface Plugin {
    val manifest: PluginManifest
    suspend fun install(context: PluginContext): Outcome<Unit>
    suspend fun uninstall(context: PluginContext)
}

interface PluginContext {
    fun registerTool(tool: AgentTool, manifest: ToolManifest)
    fun unregisterTool(name: String)
    fun logger(): AppLogger?
    fun appVersion(): Int
}
```

- `install` prepares the plugin and registers its tools through the context. Returning
  `Outcome.Err` (or throwing) fails the install, and the registry removes every tool it
  registered, so a half-installed plugin never stays active.
- `uninstall` releases resources; the registry has already removed the plugin's tools.
- `registerTool` is owner-scoped: `PluginHost` binds the plugin id before calling it and
  rejects a manifest whose `source` is not that id, so a plugin cannot replace another
  plugin's tool.

## Manifest

`PluginManifest` (`@Serializable`, persisted as JSON):

| Field | Meaning |
| --- | --- |
| `id` | Stable identity, `^[a-z][a-z0-9_.-]{2,63}$`; also the tool source prefix. |
| `name`, `description` | Persian text for the UI. |
| `version` | `major.minor.patch` (optional fourth segment). |
| `author` | Free text. |
| `minAppVersion` | Version code of the app the plugin needs (`>= 1`). |
| `permissions` | Requested permissions (at most 50, no duplicates). |
| `tools` | Tool ids it provides. |
| `enabledByDefault` | Whether it starts enabled after install. |

`validate()` returns Persian messages for every problem (empty = valid). Permission
*policy* is enforced by the registry against `DEFAULT_PERMISSIONS`:

```
tools.register  network.http  storage.read  storage.write
shop.read       shop.write    agent.memory  logger.write
```

A plugin asking for a permission the runtime does not know is rejected rather than
installed with a permission nobody checks.

## Lifecycle

`PluginRegistry(host, logger, storage, plugins, allowedPermissions)` offers:

- `registerAvailable(plugin)`, `discovered()` (manifests without loading code);
- `install(id)`, `uninstall(id)`, `enable(id)`, `disable(id)`, `restoreEnabled()`
  (all suspend, serialized by a mutex);
- `installed()` for the UI.

State is persisted through `PluginStorage`, so enabled plugins come back after a restart.
`PluginDiscovery` registers all compiled-in plugins and restores the persisted state at
startup.

## Adding a plugin

1. Write a class implementing `Plugin` with a unique lowercase `id`.
2. Implement `install` to register tools with `tool.toManifest(source = manifest.id, ...)`.
3. Add it to `PluginDiscovery`/`AppContainer.pluginRegistry`.
4. Add JVM tests with a fake `ToolRegistry` (`PluginRegistryTest` exists).

Samples: `ShopReportPlugin` (a read-only shop report tool) and `SkillHelperPlugin`.

## What is not here yet

Plugin code is **compiled into the APK**: there is no dynamic loading of JavaScript or
DEX from disk or network, no plugin marketplace, and no sandbox beyond the ownership and
permission checks above. A script-plugin runtime would be a separate, security-reviewed
design (see `SECURITY.md`).
