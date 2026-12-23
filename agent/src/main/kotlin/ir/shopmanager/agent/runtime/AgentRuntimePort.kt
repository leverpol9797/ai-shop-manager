package ir.shopmanager.agent.runtime

import ir.shopmanager.agent.AgentLoop
import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.ApprovalGate
import ir.shopmanager.agent.ChatMessage
import ir.shopmanager.agent.OpenAiCompatibleClient
import ir.shopmanager.agent.ProviderEvent
import ir.shopmanager.agent.ToolExecutor
import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.data.local.AuditDao

/**
 * App-owned boundary around the agent engine.
 *
 * The harness guide names the KMP Agent Runtime as the intended engine, but its current
 * 1.0.0-SNAPSHOT requires AGP 9.4.1 / Kotlin 2.4.21 / Gradle 9.x while this project builds with
 * AGP 8.7.3 / Kotlin 2.1.0 / Gradle 8.13. Per the guide's rule "do not fake a missing capability;
 * document the limitation and propose an independent solution", the UI and domain depend only on
 * this port. [LocalHarnessRuntime] is the working implementation today; a KMP runtime adapter can
 * replace it later (see docs/runtime-integration-fa.md) without touching features.
 */
interface AgentRuntimePort {
    val engineId: String

    /** Runs one turn and streams events back to the caller. */
    suspend fun runTurn(request: TurnRequest, sink: TurnSink)

    /** Cancels the running turn, if any. */
    suspend fun cancel()
}

data class TurnRequest(
    val baseUrl: String,
    val apiKey: String,
    val model: String,
    val history: MutableList<ChatMessage>,
    val systemPrompt: String,
    val tools: List<AgentTool>,
    /** Model <-> tool rounds per turn; the app passes the configured limit. */
    val maxSteps: Int = 6,
    /**
     * Effective relay host (blank when the relay is off). The KMP adapter takes it from its
     * constructor; this field is for the local harness, whose client is built per turn.
     */
    val relayUrl: String = "",
)

/** UI-facing events of a turn. Tool events are already human readable. */
sealed interface TurnUpdate {
    data class TextDelta(val text: String) : TurnUpdate
    data class ToolStarted(val name: String, val argsSummary: String) : TurnUpdate
    data class ToolFinished(val name: String, val summary: String, val ok: Boolean, val result: String) : TurnUpdate

    /**
     * One model-side message the runtime added to the conversation: the assistant reply with its
     * tool calls, or a tool result answering one.
     *
     * The chat screen appends it to its own history so the turn survives a session switch.
     * Runtimes never mutate the caller's [TurnRequest.history]; this event is the only way the
     * produced messages travel back. A turn that failed or was interrupted reports the messages it
     * did produce but no [Completed].
     */
    data class MessageProduced(val message: ChatMessage) : TurnUpdate
    data class Failed(val messageFa: String) : TurnUpdate

    /**
     * A neutral line for the transcript (not an error): for example that a tool card came from
     * the settled turn history because the live event stream never reported it.
     */
    data class Info(val messageFa: String) : TurnUpdate

    /**
     * The turn finished; [finalText] is the authoritative final assistant reply.
     *
     * It matters because [TextDelta] streaming is best effort: the KMP adapter only keeps deltas
     * whose item id ends in `.msg`, so a runtime id change would silently drop the text from the
     * UI. A consumer must treat a blank live buffer plus a non-blank [finalText] as the reply
     * (see [TurnCompletionRules.missingFinalText]); a non-blank buffer already shows it.
     */
    data class Completed(val finalText: String) : TurnUpdate
}

fun interface TurnSink {
    suspend fun emit(update: TurnUpdate)
}

/** Current engine: our own agent loop on top of the existing provider client and tool executor. */
class LocalHarnessRuntime(
    private val gate: ApprovalGate,
    private val audit: AuditDao?,
    private val logger: AppLogger? = null,
    /** Character budget for the model history; the app passes the configured limit. */
    private val contextMaxChars: Int = ir.shopmanager.agent.loop.ContextBudget.DEFAULT_MAX_CHARS,
    private val maxIdenticalCalls: Int = 3,
    private val maxTotalCalls: Int = 40,
    private val providerTextAttachmentChars: Int = 20_000,
) : AgentRuntimePort {
    override val engineId: String = "local-harness"

    private val provider = OpenAiCompatibleClient(logger, maxTextAttachmentChars = providerTextAttachmentChars)
    private val loopGuard = ir.shopmanager.agent.loop.LoopGuard(maxIdenticalCalls, maxTotalCalls)
    private val contextBudget = ir.shopmanager.agent.loop.ContextBudget(maxChars = contextMaxChars)
    private var stopped = false

    /**
     * Runs one turn on the local harness.
     *
     * The caller's [TurnRequest.history] is left untouched: it is trimmed and extended on a copy
     * (the chat screen trims its own history before the turn), and every message the loop adds is
     * reported as [TurnUpdate.MessageProduced] so the caller can persist it.
     */
    override suspend fun runTurn(request: TurnRequest, sink: TurnSink) {
        stopped = false
        loopGuard.reset()
        val budgeted = contextBudget.trim(request.history)
        if (budgeted.notice != null) {
            logger?.i("Agent", "context trimmed: ${budgeted.notice}")
        }
        val turnHistory = budgeted.messages.toMutableList()
        val executor = ToolExecutor(
            tools = request.tools.associateBy { it.name },
            gate = gate,
            audit = audit,
            logger = logger,
        )
        val loop = AgentLoop(provider, executor, request.tools, maxSteps = request.maxSteps)
        val streaming = StringBuilder()
        var failed = false
        // Messages already handed to the sink, so a tool event can report the pair exactly once.
        var producedCount = turnHistory.size
        suspend fun emitProduced() {
            while (producedCount < turnHistory.size) {
                sink.emit(TurnUpdate.MessageProduced(turnHistory[producedCount]))
                producedCount++
            }
        }
        loop.run(
            config = AgentLoop.Config(request.baseUrl, request.apiKey, request.model, request.relayUrl),
            history = turnHistory,
            systemPrompt = request.systemPrompt,
            onEvent = { event ->
                when (event) {
                    is ProviderEvent.TextDelta -> {
                        streaming.append(event.text)
                        sink.emit(TurnUpdate.TextDelta(event.text))
                    }
                    is ProviderEvent.Failed -> {
                        failed = true
                        sink.emit(TurnUpdate.Failed(event.messageFa))
                    }
                    is ProviderEvent.AssistantDone -> emitProduced()
                }
            },
            onToolEvent = { tool, summary, ok, result ->
                if (result.isEmpty()) {
                    // A repeated call stops the run before its side effect executes again.
                    when (val decision = loopGuard.record(tool, summary)) {
                        is ir.shopmanager.agent.loop.LoopDecision.Stop -> {
                            stopped = true
                            sink.emit(TurnUpdate.Failed(decision.reasonFa))
                            return@run
                        }
                        is ir.shopmanager.agent.loop.LoopDecision.Allow -> Unit
                    }
                    sink.emit(TurnUpdate.ToolStarted(tool, summary))
                } else {
                    // The tool result follows its assistant call in the history; report it too.
                    emitProduced()
                    sink.emit(TurnUpdate.ToolFinished(tool, summary, ok, result))
                }
            },
        )
        emitProduced()
        if (!stopped && !failed) sink.emit(TurnUpdate.Completed(streaming.toString()))
    }

    override suspend fun cancel() {
        stopped = true
        // The caller cancels the coroutine running runTurn; the loop is cooperative.
    }
}
