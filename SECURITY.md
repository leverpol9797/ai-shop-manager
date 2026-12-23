# Security

The threat model of this app: it holds a shop's API keys and a model key, and it runs an
agent that can act on the shop and on a workspace. The rules below are enforced in code,
and the section "Limits" is honest about what they do not cover.

## Secrets

- `SecretStore` (`data/secure/`) keeps the WooCommerce keys, provider keys and MCP headers in
  `EncryptedSharedPreferences` with an AES-256-GCM Android Keystore master key. Secrets never
  touch Room, logs, backups or the APK.
- `android:allowBackup="false"`: nothing is backed up to Google.
- Pasted keys are sanitized (RTL marks, zero-width characters, quotes) because they silently
  break authentication.
- Values are stored per profile and per index (`provider_api_key_<profileId>_<index>`), so
  rotating a key does not overwrite another profile's key.

## Logging

`AppLogger` passes every message through `redact` before it reaches Logcat or the in-app
table: `ck_`/`cs_` keys, `sk-...` keys, `Bearer`/`Basic` headers and
`token`/`password`/`api_key` pairs become `[REDACTED]`. The `logs.*` tools read that same
already-redacted table, and truncate long messages again before showing them to the model.

## Transport

- `usesCleartextTraffic="false"`; only `127.0.0.1`, `localhost` and `10.0.2.2` may use plain
  HTTP, for a local relay or emulator. Real shop and model endpoints must be HTTPS.
- The FileProvider for invoice PDFs is `exported="false"` with a narrow path set.

## The agent and tools

The model is **never** the authority. Every tool declares a risk level, and the executor
(`ToolExecutor`) checks permissions independently of what the model asked:

- **Low**: runs automatically.
- **Medium / High / Critical**: need human approval. A grant is bound to a SHA-256 hash of
  the arguments, so approving `write file A` cannot be replayed as `write file B`, and
  grants are scoped to the conversation that asked. `ApprovalManager` shows one dialog per
  conversation and resolves only the active one.
- Every executed call is recorded in the audit table (`audit.recent` shows it to the agent,
  the audit page to the user).
- `ToolRegistry` treats every tool as untrusted: manifest timeout, output cap, and a hook
  chain; exceptions never escape into the agent loop.
- Tool ownership is scoped to the manifest source, so a plugin or module cannot replace
  another owner's tool.

## The workspace and the terminal

- `DeveloperWorkspace` confines file paths to the workspace root (canonical path check).
- `ShellPolicy` is allowlist-first: a simple command name (no path), deny always wins over
  allow, at most 24 arguments with no shell metacharacters, arguments are never passed
  through a shell, every path argument must stay inside the workspace, a timeout and an
  output cap. The terminal tool is off unless the user enables it.

## MCP

An MCP server is external input: its tool output is data, never instructions. Calls have a
timeout, a bounded page/SSE size (`mcpMaxPages`, `mcpMaxSseLines`), and the client is closed
when the turn ends (`McpClient.close()` cancels in-flight calls).

## Limits

- The app has no root: on-device CPU/RAM visibility is limited to what
  `ActivityManager`/`StatFs` expose.
- There is no dynamic code loading today (plugins and modules are compiled in), so there is
  no script sandbox yet; adding a JS runtime would require its own sandbox review.
- A relay you configure sees your model traffic; only point it at a host you trust.
- Physical access to an unlocked device remains out of scope; the Keystore protects keys at
  rest, not from a user who can already use the app.
