# Implementation Report

This report covers the work done in this series of changes: the dependency cleanup, the
per-conversation turn fix, the transport retry, the module and log-tool subsystems, and the
documentation set. It states what was verified and how, and what was not.

## What changed

| Area | Change | Verification |
| --- | --- | --- |
| Layering | `agent` no longer imports `AppContainer`: `AgentToolServices` is the contract the composition root implements. `McpConnection` (data) is implemented by `McpClient` (agent). `core` no longer imports `data` (`LogSink`); `ui` no longer imports `feature` (`SetupState` moved to `core`). | Import counts across packages: no rule violations remain (see `ARCHITECTURE.md`). Full Android build via CI. |
| Turns | One turn per conversation: a runtime, a lock and a turn record per session id, so two conversations run concurrently but one cannot double-send. | CI compile + unit tests; device behaviour listed under "Not verified". |
| Approvals | `ApprovalManager` keeps one dialog per conversation, binds a grant to a SHA-256 argument hash and resolves only the active conversation. | `ApprovalManagerTest` (17 tests). |
| Transport | `RetryingHttpTransport` retries once on a stale pooled connection to the relay. | `RetryingHttpTransportTest` with MockWebServer: a pooled connection closed by the server is retried; a success or a provider error is not. |
| Empty turn | A completed turn with no text, no tool card and no error now appends a Persian notice with a retry hint instead of showing nothing; a tool-only turn gets a different "no final answer" notice. A tool call dropped from the live stream is recovered from the settled turn. | `TurnCompletionRulesTest`; `KmpAgentRuntimeTest`. |
| Modules | `ModuleSdk` (manifest, lifecycle, context, event bus, Semver) and `ModuleRegistry` (dependency order, cycles, version checks, health, failure isolation, rollback, enable/disable) plus `PluginModuleAdapter`. | `ModuleRegistryTest` (30 tests) compiled against the real `ToolRegistry`, `ToolManifest`, plugin API and `Outcome`. |
| Log tools | `logs.search`, `logs.recent`, `logs.errors` (Low) and `logs.clear` (Medium, approval-gated) over the in-app log table. | `LogToolsTest` (9 tests); wired in `ChatViewModel` through `AgentToolServices.logReader`. |
| Resource tool | `system.resource_usage`: device and app memory, heap, storage and low-memory pressure from `ActivityManager`/`StatFs`/`Runtime` - only what Android exposes without root. | `ResourceUsageToolsTest` (7 tests); wired through `AgentToolServices.usageProvider`. |
| Docs | `ARCHITECTURE_AUDIT.md`, `ARCHITECTURE.md`, `MODULE_SDK.md`, `PLUGIN_SDK.md`, `PROVIDER_SDK.md`, `GATEWAY_ADAPTER_SDK.md`, `AGENT_DEVELOPMENT_WORKFLOW.md`, `SECURITY.md`, this report. | - |

The test suite is now **64 classes / 629 test methods** (`app/src/test`). The last CI run for the current head (`bb64b30`) passed, including `:app:testDebugUnitTest`.

## How it was verified

1. **Full Android build and unit tests: CI only.** Gradle cannot run in the local
   environment (aarch64 host, no Android SDK/Gradle), so every claim about the APK comes
   from a GitHub Actions run. A green run means the app compiled and the JVM unit tests
   passed.
2. **Local JVM checks** for code that does not need Android: the isolated sources were
   compiled with `kotlinc` against the real neighbouring sources and small stubs
   (for example `android.util.Log`, `AppLogEntry`), then run with JUnit. This is how
   `LogToolsTest`, `ModuleRegistryTest`, `TurnCompletionRulesTest` and the `AppLogger`
   compilation were checked before pushing.
3. **Every fix was pushed and built** rather than assumed: three CI failures from this
   series were diagnosed from the logs and fixed (`Tools.kt` missing imports, `McpClient.close`
   missing `override`, `AppLogDao` not satisfying the log port).

## What is not done

The original request also described a **dynamic self-extensible platform**: JavaScript
script plugins loaded at runtime, a gateway with Telegram/Bale/Rubika adapters, a separate
WooCommerce module, a provider SDK with adapters, server mode on an Ubuntu VPS, and
self-development of modules by the agent. What exists is described honestly below.

| Requested | Status |
| --- | --- |
| Module SDK and lifecycle | **Implemented** (compiled-in modules, registry, dependencies, health, events). |
| Plugin SDK | **Implemented** for compiled-in plugins; no dynamic loading. |
| Dynamic JS/TS script plugins | **Not implemented.** No script engine is embedded and no sandbox is designed; this needs a separate security review (QuickJS/GraalJS/WebView are candidates, none chosen). |
| Provider SDK | **Partial.** The provider is configuration over one OpenAI-compatible client; there is no adapter interface, and the relay is a global setting, not per profile. |
| Gateway adapters (Telegram/Bale/Rubika) | **Not implemented.** The design is in `GATEWAY_ADAPTER_SDK.md`; there is no adapter code. |
| WooCommerce as an independent module | **Partial.** The Woo clients live in `data/woo` behind interfaces (`WooStore`, `WooStoreWriter`), but it is not a module with its own lifecycle. |
| Centralised logging with agent tools | **Implemented** for the in-app table (`logs.*`); no log export/clear UI changes beyond the existing logs screen. |
| System access tools (`system.status`, restart/reload modules, resource usage) | **Partial.** `self.environment`/`self.tools`, `system.status`/`capabilities`/`modules`/`version`, `system.resource_usage` and module `update`/`rollback` exist; CPU and per-process RAM are not readable on Android without root, and there is no agent-facing restart/enable tool (the UI drives the registry). |
| Dual Android + Ubuntu VPS mode | **Not implemented.** The app is Android-only; `agent`/`data`/`core` are plain JVM code, which is the shape server mode would reuse. |
| Agent self-development | **Partial.** The agent has workspace/patch/shell tools and logs; it cannot install modules dynamically. |
| Acceptance tests TEST 1-10 | **Not delivered as a separate suite.** The behaviours they target are covered by the unit tests listed above; anything that needs a device (see below) is not covered. |

## Not verified (needs a device)

These need a running Android device and were not exercised here: the session-switch message
persistence, image attachments end to end, the approval dialog per conversation, MCP against
a real server, the terminal tool, and the relay retry against a real relay. The code paths
have unit tests or CI compilation, but no claim is made that they work on a device until
checked.

## Honest summary

The architecture is now layered one-way, the agent has a real module system and log tools,
and the turn handling is per conversation. The bigger platform vision (dynamic script
plugins, gateways, server mode) is documented as design, not built, and that gap is not
hidden behind interfaces with no implementation.
