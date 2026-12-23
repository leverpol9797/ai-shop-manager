package ir.shopmanager.agent.runtime

import cc.noharry.agent.spi.ProviderConcurrencyDeclaration
import cc.noharry.agent.spi.ToolCallContext
import cc.noharry.agent.spi.ToolCallResult
import cc.noharry.agent.spi.ToolDescriptor
import cc.noharry.agent.spi.ToolProvider
import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.AuditRecorder
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.agent.summarizeToolArgs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/**
 * Bridges the app-owned [AgentTool] list to the KMP Agent Runtime's
 * [ToolProvider] SPI so the runtime can list and call our tools.
 *
 * The runtime sees each tool exactly as the model does elsewhere in the app:
 * the descriptor name is [AgentTool.name], its description is
 * [AgentTool.description], and its JSON schema is the string form of
 * [AgentTool.parameters]. A call arrives as a raw JSON string; it is parsed to
 * a [JsonObject] and handed to [AgentTool.execute] unchanged.
 *
 * [callTool] never throws: malformed arguments, unknown tools and exceptions
 * from the tool body all become an unsuccessful [ToolCallResult] whose
 * `resultJson` is `{"content": "<Persian message>"}`. Errors reported by the
 * tool itself keep the tool's own Persian message so the model can react to it.
 */
class ShopToolProvider(
    private val tools: List<AgentTool>,
    override val providerId: String = DEFAULT_PROVIDER_ID,
    private val recorder: AuditRecorder? = null,
) : ToolProvider {

    /**
     * Our tools are safe to overlap: each call carries its own arguments and
     * the store clients are stateless per request.
     */
    override val providerConcurrency: ProviderConcurrencyDeclaration =
        ProviderConcurrencyDeclaration.threadSafe()

    /** Human-readable label shown in runtime catalog listings. */
    override val displayName: String = "Shop Manager Tools"

    private val byName: Map<String, AgentTool> = tools.associateBy { it.name }

    private val json = Json { ignoreUnknownKeys = true }

    override suspend fun listTools(): List<ToolDescriptor> = tools.map { tool ->
        ToolDescriptor(
            name = tool.name,
            description = tool.description,
            inputSchemaJson = tool.parameters.toString(),
        )
    }

    override suspend fun callTool(
        toolName: String,
        argumentsJson: String,
        context: ToolCallContext,
    ): ToolCallResult {
        val tool = byName[toolName]
            ?: return failure("ابزار ناشناخته: $toolName")
        val args: JsonObject = try {
            json.parseToJsonElement(argumentsJson.ifBlank { "{}" }).jsonObject
        } catch (e: Exception) {
            record(toolName, tool.risk, summarizeRaw(argumentsJson), "error")
            return failure("پارامترهای ابزار $toolName معتبر نیستند؛ ورودی باید یک شیء JSON باشد.")
        }
        return try {
            val result: ToolResult = tool.execute(args)
            record(toolName, tool.risk, summarizeToolArgs(args), if (result.isError) "error" else "ok")
            ToolCallResult(success = !result.isError, resultJson = contentJson(result.content))
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Cancellation is control flow, not a tool failure: the runtime must see it as such.
            throw e
        } catch (e: Exception) {
            record(toolName, tool.risk, summarizeToolArgs(args), "error")
            failure("اجرای ابزار $toolName با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}")
        }
    }

    /**
     * Writes exactly one audit row for this invocation.
     *
     * The approval label is always [AuditRecorder.APPROVAL_RUNTIME]: the runtime's approval
     * policy (ASK, with the user deciding through [ToolCallContext]'s turn) decided whether this
     * call ran, and the provider cannot see that decision. Claiming "auto" here would be a lie
     * for tools that required approval, so the row says only what is known.
     */
    private suspend fun record(toolName: String, risk: RiskLevel?, summary: String, status: String) {
        val recorder = recorder ?: return
        // callTool never throws, and an audit failure must never fail the call it describes.
        runCatching {
            recorder.record(
                toolName = toolName,
                risk = risk,
                approval = AuditRecorder.APPROVAL_RUNTIME,
                argsSummary = summary,
                status = status,
            )
        }
    }

    /** Best-effort summary of arguments that are not valid JSON; never echoes raw secrets on purpose. */
    private fun summarizeRaw(argumentsJson: String): String =
        argumentsJson.take(RAW_SUMMARY_CHARS).ifBlank { "بدون پارامتر" }

    companion object {
        /** Stable provider id; the runtime uses it to qualify tool names on collisions. */
        const val DEFAULT_PROVIDER_ID: String = "shop"

        /** Cap for the summary of arguments that were not valid JSON. */
        private const val RAW_SUMMARY_CHARS = 80

        /** Wraps tool output in the shape the model expects: `{"content": "..."}`. */
        fun contentJson(content: String): String = buildJsonObject { put("content", content) }.toString()

        private fun failure(messageFa: String): ToolCallResult =
            ToolCallResult(success = false, resultJson = contentJson(messageFa))
    }
}
