# Provider SDK

The model side of the app is reached through the app-owned runtime port, and the concrete
client speaks the OpenAI-compatible protocol. This document describes what a provider
integration actually is in this codebase today, and what it would take to add one.

## Layers

```
feature/chat  ──►  AgentRuntimePort  ──►  KmpAgentRuntime  ──►  OpenAiCompatibleClient
                                          (agent/runtime)      (agent/ProviderClient.kt)
                                                                   │
                                                                   ▼
                                                    {baseUrl or relayUrl}/chat/completions
```

- `AgentRuntimePort` (`agent/runtime/AgentRuntimePort.kt`) is the boundary features depend
  on: `runTurn(request, sink)` and `cancel()`. `TurnRequest` carries the base URL, the API
  key, the model, the history, the system prompt, the tools, the step limit and the relay URL;
  `TurnSink` receives `TextDelta`, `ToolStarted`, `ToolFinished`, `MessageProduced`, `Failed`
  and `Completed(finalText)`.
- `KmpAgentRuntime` is the only engine. It adapts the KMP Agent Runtime and the app's tools,
  and it resolves the endpoint as `relayUrl.ifBlank { baseUrl }` when a relay is configured.
- `OpenAiCompatibleClient` (`agent/ProviderClient.kt`) is the HTTP client: chat completions,
  model listing (`listModels(baseUrl, apiKeys, relayUrl)`), key rotation (`KeyRotator`), and
  `RetryingHttpTransport` for a stale pooled connection.

## What a provider profile stores

A profile (`data/local/ProviderProfileRepository`) keeps a name, base URL, one or more API
keys (in `SecretStore`, never in the database), and a selected model. Keys are tried in
order on 401/403/429 by `KeyRotator`.

The relay is currently a **single global setting** (`ShopSettings.relayUrl` +
`relayEnabled`), not a per-profile field: `effectiveRelayUrl(url, enabled)` returns the relay
only while the switch is on, and `relaySwitchAllowed(url)` decides whether a profile may use
it. Making the relay per profile would be a schema change.

## Adding a provider

1. **If it is OpenAI-compatible** (most local and hosted gateways are), no code is needed:
   create a profile with its base URL (for example `http://192.168.1.10:1234/v1`), add the
   key and pick a model. The client appends the protocol paths itself.
2. **If it speaks another protocol**, implement a client with the same surface as
   `OpenAiCompatibleClient` (chat completion with tool calls, model listing) and inject it
   where the runtime builds its client. `AgentRuntimePort` stays unchanged, so features do
   not change.
3. **If it is a relay**, point the relay setting at it; the provider base URL is still used
   for identity in the profile, while requests go to the relay.

## Error handling

Errors are typed (`AppError`: `Network`, `Timeout`, `Unauthorized`, `Forbidden`, `Parse`,
`Unknown`, ...) with Persian messages that reach the UI directly. A transport failure is
retried once on a fresh connection by `RetryingHttpTransport`; provider errors are not
retried blindly.

## Not implemented

- No formal `ProviderAdapter` interface or dynamic provider plugins yet: providers are
  configuration over one OpenAI-compatible client, or code changes to the client.
- The relay is global, not per profile.
- Only the OpenAI-compatible wire format is supported.
