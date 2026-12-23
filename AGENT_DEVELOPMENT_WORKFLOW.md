# Agent Development Workflow

How the agent extends itself and how a developer (human or agent) changes this platform,
using the tools that actually exist.

## The agent's own tools

Tools are grouped by `AgentProfile` (`agent/profile/AgentProfile.kt`):

- **Consumer**: store tools (`shop.*`, orders, customers), local ledger tools, the audit
  tool, `http.fetch`, `json`, `logs.*` and self-report tools (`self.environment`,
  `self.capabilities`, `self.tools`), skills (`skill.list`, `skill.load`).
- **Developer**: the workspace tools on top of that: `glob`, `grep`, `dev.read`,
  `dev.preview_patch`, `dev.apply_patch`, `workspace.list`, `read`, `write`, and `shell`
  when the terminal is enabled in settings.

Every tool declares a risk level (`Low`, `Medium`, `High`, `Critical`). Low runs
automatically; the rest go through the approval gate, which binds a grant to a SHA-256 hash
of the arguments and to the conversation that asked. The model can never approve itself.

## The development loop

1. **Orient**: `self.environment` (version, device, store/provider configured, tool count),
   `self.tools` (what is available now), `logs.recent` / `logs.errors` (what went wrong).
2. **Read**: `workspace.list`, `glob`, `grep`, `dev.read` over the workspace directory
   (`AppContainer.workspaceDir`). Paths are confined to the workspace by
   `DeveloperWorkspace`.
3. **Change**: write the whole new file with `write`, or produce a unified diff and check it
   with `dev.preview_patch` before `dev.apply_patch` (bounded by
   `devPatchMaxBytes`).
4. **Verify**: `shell` (when enabled) can run the project's own checks, for example
   `./gradlew :app:testDebugUnitTest` on a server, or a JVM compile of an isolated file.
5. **Diagnose**: `logs.search` for the failed request, `logs.errors` for the stack.
6. **Report**: the agent explains what changed and what it could not verify.

Limits are settings (`devSearchMaxFiles`, `devSearchMaxBytes`, `devPatchMaxBytes`,
`httpFetchMaxBytes`, ...) so a runaway loop cannot exhaust the device.

## Skills

A skill is a markdown instruction file plus optional resources. `skill.list` shows what is
installed, `skill.load` pulls one into the conversation. Skills are the supported way to
teach the agent a procedure without shipping code; `SkillCatalog` reads built-ins plus
user-defined ones from `FileSkillStorage` in the workspace.

## Plugins and modules

- A **plugin** (`agent/plugin/`) is a compiled-in Kotlin class with a manifest, installed
  and enabled through `PluginRegistry`; its tools register in the shared `ToolRegistry`
  under the plugin id as owner.
- A **module** (`agent/module/`) adds dependencies, version checks and health on top of the
  same registry (see `MODULE_SDK.md`).
- Both are code in the APK: there is no dynamic script loading yet.

## Adding a tool to the platform

1. Implement `AgentTool` in the right package under `agent/` (store tools in `agent/shop`,
   workspace tools in `agent/dev`/`agent/shell`, ...).
2. Give it a precise Persian `description`, a JSON schema in `parameters`, and the honest
   risk level.
3. Register it in the owning `*.all()` factory and, if it needs app services, add them to
   `AgentToolServices` instead of importing `AppContainer`.
4. Add a JVM test with fakes for every dependency you can replace.
5. If it is a catalog tool, update `SELF_TOOL_NAMES`/the profile families and
   `ToolSetWiringTest`.

## Subagents

When the harness supports it, an agent can delegate a bounded task to a subagent (for
example "fix this failing test and report the diff"). The rule is: give it only the
context it needs, tell it exactly what to do, and verify its output yourself before
merging.
