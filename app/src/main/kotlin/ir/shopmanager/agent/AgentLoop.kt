package ir.shopmanager.agent

import ir.shopmanager.core.common.AppLogger
import ir.shopmanager.data.local.AuditDao
import ir.shopmanager.data.local.AuditEntry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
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
    private val audit: AuditDao?,
    private val actor: String = "agent",
    private val logger: AppLogger? = null,
) {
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
        val summary = summarize(args)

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
                        record(tool, args, "denied", summary)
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
        record(tool, args, if (result.isError) "error" else "ok", summary, approvalLabel)
        return result
    }

    private fun policyFor(risk: RiskLevel): Policy = when (risk) {
        RiskLevel.Low -> Policy.Auto
        RiskLevel.Medium, RiskLevel.High, RiskLevel.Critical -> Policy.Ask
    }

    private suspend fun record(tool: AgentTool, args: JsonObject, status: String, summary: String, approval: String = "auto") {
        val dao = audit ?: return
        runCatching {
            dao.insert(
                AuditEntry(
                    timestamp = System.currentTimeMillis(),
                    actor = actor,
                    action = "tool.execute",
                    toolName = tool.name,
                    riskLevel = tool.risk.name,
                    approval = approval,
                    argsSummary = summary,
                    resultStatus = status,
                ),
            )
        }
    }

    private fun summarize(args: JsonObject): String =
        args.entries.joinToString(", ") { (k, v) -> "$k=${v.toString().take(80)}" }.ifBlank { "بدون پارامتر" }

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
    data class Config(val baseUrl: String, val apiKey: String, val model: String)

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
            provider.chat(config.baseUrl, config.apiKey, config.model, messages, specs).collect { ev ->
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
