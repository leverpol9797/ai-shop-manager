package ir.shopmanager.agent

import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.data.local.AuditDao
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.security.MessageDigest

sealed interface ApprovalDecision {
    data object ApproveOnce : ApprovalDecision
    data object ApproveForSession : ApprovalDecision
    data object Deny : ApprovalDecision
}

data class PendingApproval(
    val toolName: String,
    val argsSummary: String,
    val risk: RiskLevel,
    val argsHash: String,
)

/** Raised through [ApprovalGate] to the UI; the turn suspends until the user decides. */
interface ApprovalGate {
    suspend fun request(approval: PendingApproval): ApprovalDecision
}

/**
 * Enforces permissions independently of the model: risk -> policy -> approval -> execute -> audit.
 * The approval is bound to a hash of the arguments so the model cannot change them after approval.
 */
class ToolExecutor(
    private val tools: Map<String, AgentTool>,
    private val gate: ApprovalGate,
    private val recorder: AuditRecorder?,
    private val logger: AppLogger? = null,
) {
    /** Keeps the pre-recorder constructor working: the DAO is wrapped into the shared recorder. */
    constructor(
        tools: Map<String, AgentTool>,
        gate: ApprovalGate,
        audit: AuditDao?,
        actor: String = "agent",
        logger: AppLogger? = null,
    ) : this(tools, gate, audit?.let { DaoAuditRecorder(it, actor) }, logger)

    private val approvedForSession = mutableSetOf<String>()
    private val mutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun execute(call: ToolCall): ToolResult {
        val tool = tools[call.name] ?: run {
            logger?.w("Tool", "unknown tool ${call.name}")
            return ToolResult("ابزار ناشناخته: ${call.name}", true)
        }
        val args = runCatching { json.parseToJsonElement(call.argumentsJson).jsonObject }.getOrElse { JsonObject(emptyMap()) }
        val argsHash = hash(call.name + args.toString())
        val summary = summarizeToolArgs(args)

        val policy = policyFor(tool.risk)
        var approvalLabel = "auto"
        if (policy != Policy.Auto) {
            val alreadyApproved = mutex.withLock { argsHash in approvedForSession }
            if (!alreadyApproved) {
                val decision = gate.request(PendingApproval(tool.name, summary, tool.risk, argsHash))
                approvalLabel = when (decision) {
                    ApprovalDecision.ApproveOnce -> "approved_once"
                    ApprovalDecision.ApproveForSession -> {
                        mutex.withLock { approvedForSession.add(argsHash) }
                        "approved_session"
                    }
                    ApprovalDecision.Deny -> {
                        logger?.i("Tool", "denied ${tool.name}")
                        record(tool, "denied", summary, AuditRecorder.APPROVAL_DENIED)
                        return ToolResult("کاربر اجرای این ابزار را رد کرد.", true)
                    }
                }
            } else {
                approvalLabel = "approved_session"
            }
        }

        logger?.i("Tool", "run ${tool.name} risk=${tool.risk} approval=$approvalLabel")
        val result = runCatching { tool.execute(args) }
            .getOrElse {
                logger?.e("Tool", "failed ${tool.name}", it)
                ToolResult("اجرای ابزار با خطا متوقف شد: ${it.message ?: "خطای ناشناخته"}", true)
            }
        record(tool, if (result.isError) "error" else "ok", summary, approvalLabel)
        return result
    }

    private fun policyFor(risk: RiskLevel): Policy = when (risk) {
        RiskLevel.Low -> Policy.Auto
        RiskLevel.Medium, RiskLevel.High, RiskLevel.Critical -> Policy.Ask
    }

    private suspend fun record(tool: AgentTool, status: String, summary: String, approval: String = "auto") {
        val recorder = recorder ?: return
        // An audit failure must never fail the tool call it describes.
        runCatching {
            recorder.record(
                toolName = tool.name,
                risk = tool.risk,
                approval = approval,
                argsSummary = summary,
                status = status,
            )
        }
    }

    private fun hash(text: String): String =
        MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

    private enum class Policy { Auto, Ask }
}

/** Runs the agent loop: model -> tool calls -> approvals -> tool results -> model, with a hard step budget. */
class AgentLoop(
    private val provider: OpenAiCompatibleClient,
    private val executor: ToolExecutor,
    private val tools: List<AgentTool>,
    private val maxSteps: Int = 6,
) {
    data class Config(
        val baseUrl: String,
        val apiKey: String,
        val model: String,
        /** Effective relay host; blank keeps [baseUrl] (see OpenAiCompatibleClient.chat). */
        val relayUrl: String = "",
    )

    /** Streams events; tool execution is reported as text lines for the chat UI. */
    suspend fun run(
        config: Config,
        history: MutableList<ChatMessage>,
        systemPrompt: String,
        onEvent: suspend (ProviderEvent) -> Unit,
        onToolEvent: suspend (tool: String, summary: String, ok: Boolean, result: String) -> Unit,
    ) {
        val specs = tools.toSpecs()
        repeat(maxSteps) {
            val messages = listOf(ChatMessage(Role.System, systemPrompt)) + history
            var assistant: ChatMessage? = null
            var failed = false
            provider.chat(config.baseUrl, config.apiKey, config.model, messages, specs, relayUrl = config.relayUrl).collect { ev ->
                when (ev) {
                    is ProviderEvent.TextDelta -> onEvent(ev)
                    is ProviderEvent.Failed -> { onEvent(ev); failed = true }
                    is ProviderEvent.AssistantDone -> assistant = ev.message
                }
            }
            if (failed) return
            val msg = assistant ?: return
            history.add(msg)
            if (msg.toolCalls.isEmpty()) return
            for (call in msg.toolCalls) {
                onToolEvent(call.name, call.argumentsJson.take(120), true, "")
                val result = executor.execute(call)
                onToolEvent(call.name, result.content.take(200), !result.isError, result.content)
                history.add(ChatMessage(Role.Tool, result.content, toolCallId = call.id))
            }
        }
    }
}
