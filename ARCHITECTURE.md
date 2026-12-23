# Architecture

AI Shop Manager is an Android app (Kotlin, Jetpack Compose, Room, OkHttp) that puts an
agent in front of a WordPress/WooCommerce store. This document describes the structure as
it is now; the measured audit is in `ARCHITECTURE_AUDIT.md`.

## Eight Gradle modules, one dependency direction

The code is split into Gradle modules, so a forbidden dependency is a compile error instead
of a review comment:

```
:core  ◄── :data  ◄── :agent
  ▲        ▲            ▲
  │        │            │
  ├──── :ui             │
  │        ▲            │
  │        │            │
  └── :composition ─────┘
        ▲
        │
     :feature ──► :nav ──► :app
```

| Module | May depend on | Must not depend on |
| --- | --- | --- |
| `:core` | Kotlin/Android/platform only | every other app module |
| `:data` | `:core` | `:agent`, `:feature`, `:ui`, `:nav`, `:composition` |
| `:agent` | `:core`, `:data` | `:feature`, `:ui`, `:nav` |
| `:ui` | `:core` | `:feature`, `:agent`, `:data`, `:nav` |
| `:composition` | `:core`, `:data`, `:agent` | `:feature`, `:ui`, `:nav`, `:app` |
| `:feature` | `:composition`, `:agent`, `:data`, `:core`, `:ui` | `:nav`, `:app` |
| `:nav` | `:feature`, `:composition`, `:data` | `:app` |
| `:app` | everything (it is the shell) | - |

`:app` holds only the Android entry points (`MainActivity`, `ShopApp`); the composition
root (`AppContainer`) is its own module below `:feature`, because screens take it as a
parameter and `:nav` needs it too. `:core` and `:ui` own no resources of `:app`: the theme
fonts live in `:ui`.

Ports keep the direction one-way: `AgentToolServices` (agent) is implemented in
`ChatViewModel` (feature) instead of the agent importing the container; `McpConnection`
(data) is implemented by `McpClient` (agent); `LogSink` (core) is implemented at the
composition root; `SetupState` lives in `core` because `feature` and `ui` both use it.

## Modules and their packages

| Module | Role | Files |
| --- | --- | --- |
| `:core` | Models, `Outcome`/`AppError`, Jalali formatting, `AppLogger`, `SetupState`. No Android UI. | 5 |
| `:data` | Room (`ShopDatabase`), settings and profiles, `SecretStore`, WooCommerce REST/write clients, MCP connection port, attachment store. | 13 |
| `:agent` | The agent: runtime adapter, tools (shop, ledger, dev, shell, self, skills, MCP, logs, system), registry, plugins, modules, approvals, loop guards, sessions, memory. | 58 |
| `:ui` | Shared Compose components, theme and the theme fonts. | 6 |
| `:composition` | `AppContainer`: the composition root that builds every dependency. | 1 |
| `:feature` | Screens and their view models: chat, products, providers, dashboard, settings, MCP, logs, extensions, permissions, inventory, customers, invoice, system settings. | 41 |
| `:nav` | `ShopNavHost` and routes: the only module that knows every screen. | 1 |
| `:app` | The Android shell: `MainActivity`, `ShopApp`. | 2 |

## The agent

- **Engine**: the KMP Agent Runtime is the only engine, behind the app-owned
  `AgentRuntimePort` (`runTurn`, `cancel`). `KmpAgentRuntime` adapts it: it binds tools,
  approval gate and sink per turn.
- **Turns**: one turn per conversation. `ChatViewModel` keeps a runtime and a lock per
  session id, so two conversations can run concurrently while the same conversation cannot
  double-send. Each conversation gets its own store directory
  (`noBackupFilesDir/agent-runtime/<sessionId>`).
- **Tools**: `AgentTool` with name, description, risk, JSON schema and `execute`. The
  `ToolRegistry` adds manifests, hooks, timeouts and output caps; `ToolExecutor` enforces
  permissions and approval independently of the model; `ShopToolProvider` adapts the tool
  set to the runtime.
- **Approvals**: `ApprovalManager` holds one dialog per conversation, binds a grant to a
  SHA-256 argument hash and resolves only the active conversation.
- **Profiles**: `AgentProfile.Consumer` (store work) vs `Developer` (workspace, patches,
  terminal).
- **Extensions**: `PluginRegistry` (compiled-in plugins) and `ModuleRegistry`
  (dependency-aware modules) share the same tool registry; ownership is scoped by the
  manifest source.
- **Self-knowledge**: `SelfTools` (`self.environment`, `self.capabilities`, `self.tools`),
  `MemoryTools`, `SkillTools` and the `logs.*` diagnostics.

## Data

Room entities and DAOs live in one `ShopDatabase` (version 6) with explicit migrations.
Settings are DataStore/JSON-backed (`SettingsRepository`) and secrets are in
`SecretStore`. The WooCommerce side is split into `WooRestClient` (reads) and
`WooWriteClient`/`WooStoreWriter` (writes), so a write tool needs a writer that a read-only
setup does not have.

## Server mode

The same code is meant to run on an Ubuntu VPS as well as on Android. Today it is an Android
app only: the Android-specific pieces (`Context`, Keystore, Compose UI) are concentrated in
`data/secure`, `ui`, `nav` and the composition root, and the agent/data/core layers are plain
JVM code. Running server-side would need a JVM entry point, a non-Android secret store and a
gateway (see `GATEWAY_ADAPTER_SDK.md`); that is a design goal, not a shipped mode.

## Build

AGP 9.4.1 / Gradle 9.6.1 / Kotlin 2.4.21 in CI (GitHub Actions x86-64), compileSdk and
targetSdk 36, minSdk 26. The KMP Agent Runtime is consumed via `includeBuild` after CI
clones it and applies `runtime-patches/*.patch`. The APK is published to GitHub Releases as
`build-<run_number>`.
