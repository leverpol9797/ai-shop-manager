package ir.shopmanager.agent.self

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Tools that let the agent inspect its own runtime: what app it lives in and which
 * tool families it can reach. Both are read-only and take no arguments, so they are
 * safe to run without approval.
 *
 * The environment is supplied as a snapshot ([envProvider]) instead of being read from
 * Android here, so the tools stay testable on a plain JVM and never touch platform state.
 */
class SelfTools(private val envProvider: () -> AppEnvironment) {

    fun all(): List<AgentTool> = listOf(EnvironmentInfoTool(), CapabilitiesTool())

    private inner class EnvironmentInfoTool : AgentTool {
        override val name = "self.environment"
        override val description = "گزارش کوتاه از محیط اجرا: نسخه اپ، دستگاه، اندروید، وضعیت فروشگاه، ارائه‌دهندهٔ مدل، MCP و ترمینال. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = noParams

        override suspend fun execute(args: JsonObject): ToolResult = ToolResult(describeFa(envProvider()))
    }

    private inner class CapabilitiesTool : AgentTool {
        override val name = "self.capabilities"
        override val description = "فهرست خانواده‌های ابزار در دسترس (فروشگاه، سفارش، ترمینال، فایل، توسعه، مهارت، حافظه، وب، JSON، عمومی، گزارش رویدادها، MCP) به صورت چک‌لیست فارسی. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = noParams

        override suspend fun execute(args: JsonObject): ToolResult = ToolResult(capabilitiesFa(envProvider().toolNames))
    }

    private companion object {
        val noParams: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        }

        /** Persian checklist of every known family, marked available by [availableFamilies]. */
        fun capabilitiesFa(toolNames: List<String>): String {
            val present = availableFamilies(toolNames)
            val counts = toolNames.mapNotNull(::familyOf).groupingBy { it }.eachCount()
            return buildString {
                appendLine("قابلیت‌های ابزار:")
                for (family in ToolFamily.entries) {
                    val mark = if (family in present) "✓" else "✗"
                    val count = counts[family] ?: 0
                    val suffix = if (count > 0) " (${count} ابزار)" else ""
                    appendLine("- [$mark] ${family.labelFa}$suffix")
                }
                append("- جمع ابزارها: ${toolNames.size}")
            }
        }
    }
}
