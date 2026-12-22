package ir.shopmanager.agent.runtime

import cc.noharry.agent.spi.ProviderConcurrencyDeclaration
import cc.noharry.agent.spi.ToolCallContext
import cc.noharry.agent.spi.ToolCallResult
import cc.noharry.agent.spi.ToolDescriptor
import cc.noharry.agent.spi.ToolProvider
import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.ToolResult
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
            return failure("پارامترهای ابزار $toolName معتبر نیستند؛ ورودی باید یک شیء JSON باشد.")
        }
        return try {
            val result: ToolResult = tool.execute(args)
            ToolCallResult(success = !result.isError, resultJson = contentJson(result.content))
        } catch (e: kotlinx.coroutines.CancellationException) {
            // Cancellation is control flow, not a tool failure: the runtime must see it as such.
            throw e
        } catch (e: Exception) {
            failure("اجرای ابزار $toolName با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}")
        }
    }

    companion object {
        /** Stable provider id; the runtime uses it to qualify tool names on collisions. */
        const val DEFAULT_PROVIDER_ID: String = "shop"

        /** Wraps tool output in the shape the model expects: `{"content": "..."}`. */
        fun contentJson(content: String): String = buildJsonObject { put("content", content) }.toString()

        private fun failure(messageFa: String): ToolCallResult =
            ToolCallResult(success = false, resultJson = contentJson(messageFa))
    }
}
