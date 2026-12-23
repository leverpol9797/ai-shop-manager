# Gateway Adapter SDK

A **Gateway adapter** connects the agent to a messaging channel (Telegram, Bale, Rubika,
...) so a conversation can be driven from outside the app.

## Status: not implemented

There is **no gateway code in the repository yet**: no `GatewayAdapter` interface, no
Telegram/Bale/Rubika client, no webhook or long-poll loop. The chat UI is the only entry
point to the agent today. This document describes the design the rest of the architecture
expects, so an adapter can be added without reshaping the app.

## Where an adapter fits

```
Telegram/Bale/Rubika ──► GatewayAdapter ──► AgentRuntimePort.runTurn(request, sink)
                                   ▲                │
                                   └──── TurnUpdate ┘  (TextDelta, ToolFinished, Completed, ...)
```

The agent already speaks `TurnRequest`/`TurnUpdate` (`agent/runtime/AgentRuntimePort.kt`),
so an adapter only has to translate between a chat platform and that port:

- inbound: platform message (text, attachments) -> `TurnRequest` (history per chat id,
  the same system prompt and tool list the app builds);
- outbound: `TurnUpdate` -> platform messages (deltas can be coalesced; `ToolStarted`
  can be shown as a short status; `Completed.finalText` is the authoritative reply);
- approvals: a risky tool needs a `ApprovalGate`; the adapter would render the same
  approval card as the app and map the user's answer to `ApprovalDecision`.

## Suggested contract

```kotlin
interface GatewayAdapter {
    val id: String                     // "telegram", "bale", "rubika"
    val displayNameFa: String
    suspend fun start(handler: suspend (InboundMessage) -> Unit)
    suspend fun send(chatId: String, text: String)
    suspend fun stop()
}
```

The handler runs the turn through `AgentRuntimePort` with a per-chat history and a
per-chat approval gate, so two chats can run turns concurrently (the app already enforces
one turn per conversation).

## Platform notes

- **Telegram** and **Bale** offer HTTP Bot APIs (long polling or webhooks), so an OkHttp
  client fits the existing stack.
- **Rubika** has a narrower bot API; check what it exposes before promising attachments.
- On Android a long-running poll needs a foreground service; on an Ubuntu server it is a
  plain process. The dual-mode design (local/server) is described in `ARCHITECTURE.md`.

## Security

A gateway is remote input to an agent that can run tools. An adapter must keep the same
rules as the app: the model never decides approvals, risky tools are confirmed by a human,
secrets stay in the secret store, and every tool call is audited. An unauthenticated bot
must not get write tools.
