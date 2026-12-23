# Module SDK

A **module** is a unit of functionality with a declarative manifest, a lifecycle the host
owns, and a narrow context through which it may change the app. The implementation lives in
`app/src/main/kotlin/ir/shopmanager/agent/module/` (`ModuleSdk.kt`, `ModuleRegistry.kt`,
`ModuleAdapters.kt`) and is covered by `ModuleRegistryTest` (24 JVM tests).

## The contract

```kotlin
interface ModuleApi {
    val manifest: ModuleManifest
    suspend fun start(ctx: ModuleContext)
    suspend fun stop()
    suspend fun healthCheck(): ModuleHealth
}
```

- `start` is called **once** by the host with a `ModuleContext`; throwing (or returning a
  failed outcome) fails the start and rolls back the tools it registered.
- `stop` releases whatever `start` acquired; the registry unregisters the module's tools
  before calling it, so a module never has to clean the registry itself.
- `healthCheck` may be called at any time and must not throw for ordinary failures; it
  returns `ModuleHealth.Healthy`, `Degraded(messageFa)` or `Unhealthy(messageFa)`. An
  `Unhealthy` module is stopped and its dependents are blocked.

## Manifest

`ModuleManifest` is plain data (`@Serializable`), so the UI can list modules without
starting them:

| Field | Meaning |
| --- | --- |
| `id` | Stable identity, `^[a-z][a-z0-9_.-]{2,63}$`; also the tool-ownership key. |
| `name`, `description` | Persian text shown to the user. |
| `version` | `major.minor.patch` (optional pre-release/build suffix). |
| `apiVersion` | Module API the module was written against (default `1.0.0`). |
| `compatRange` | Highest module API it accepts. |
| `dependencies` | Ids that must be started first. |
| `permissions` | Permissions requested (at most 50, no duplicates). |
| `provides` | Tool ids or capability names it exposes. |

`validate()` checks the manifest on its own and returns **Persian messages for every
problem** (empty list = valid). Policy checks that depend on running state (known
permissions, dependency resolution, version compatibility) are enforced by the registry.

## Context

`ModuleContext` is deliberately small: a module never sees the registry itself.

```kotlin
interface ModuleContext {
    val moduleId: String
    fun registerTool(tool: AgentTool, manifest: ToolManifest)
    fun unregisterTool(name: String)
    fun logger(): AppLogger?
    fun emit(event: ModuleEvent)
    fun settings(): ModuleSettings
    fun permissions(): Set<String>
    suspend fun requestApproval(reason: String): Boolean
}
```

Ownership is enforced by the host: `registerTool` rejects a manifest whose `source` is not
the module's own id, so a module cannot replace another module's tool.

`ModuleSettings` is a string key/value surface (`get/put/remove/all`).
`MapModuleSettings` is the in-memory implementation; the host decides where it persists.

## Lifecycle and the registry

`ModuleRegistry(toolRegistry, logger, modules, ...)` keeps a record per module
(installed/enabled/running/failed plus health) and exposes:

- `start(id)`, `stop(id)`, `enable(id)`, `disable(id)` (all suspend, serialized by a mutex);
- `list()` for the UI;
- `eventBus` (`InMemoryEventBus`, replaying the last events to new subscribers).

Ordering rules the registry enforces:

1. **Dependencies first.** A module starts only when every dependency is running; a
   dependency cycle or a missing dependency is reported as an error, not silently ignored.
2. **Version check.** The module's `apiVersion`/`compatRange` must accept the host API
   version (`Semver` compares `major.minor.patch` without an external dependency).
3. **Failure isolation.** A module whose start or health check fails is marked failed; its
   dependents are blocked instead of being started on a broken base.
4. **Rollback.** Tools a module registered during a failed start are removed.

`PluginModuleAdapter` wraps an existing compiled-in `Plugin` as a module (plugin
permissions become module permissions, plugin tools become `provides`), so the module
system shares the same registry and the plugin registry keeps working unchanged.

## What is not here yet

- Dynamic (script) modules. The registry runs **compiled-in** modules. A JavaScript module
  runtime is a separate design decision (QuickJS/GraalJS/WebView) and is not implemented.
- Persistent module settings. `MapModuleSettings` is in memory; persistence across restarts
  would need a storage implementation.
- A module UI. The registry exposes records for the UI; no screen consumes them yet beyond
  the extensions screen's plugin list.

## Writing a module

1. Implement `ModuleApi` with a unique `id` and a valid manifest.
2. Register its tools in `start` via `ctx.registerTool(tool, tool.toManifest(source = manifest.id, ...))`.
3. Release resources in `stop`.
4. Return a meaningful `healthCheck`.
5. Register it in `AppContainer.moduleRegistry` (compiled-in) and add JVM tests with a fake
   `ToolRegistry`.
