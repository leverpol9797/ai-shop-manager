package ir.shopmanager.agent.self

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Tools that let the agent inspect its own runtime: what app it lives in, which
 * tool families it can reach and the exact tool names it was offered. All are
 * read-only and take no arguments, so they are safe to run without approval.
 *
 * The environment is supplied as a snapshot ([envProvider]) instead of being read from
 * Android here, so the tools stay testable on a plain JVM and never touch platform state.
 */
class SelfTools(private val envProvider: () -> AppEnvironment) {

    fun all(): List<AgentTool> = listOf(EnvironmentInfoTool(), CapabilitiesTool(), ToolNamesTool())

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

    private inner class ToolNamesTool : AgentTool {
        override val name = "self.tools"
        override val description = "فهرست دقیق نام ابزارهایی که در این اجرا در اختیار دارم، به ترتیب الفبا و همراه با تعداد. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters: JsonObject = noParams

        override suspend fun execute(args: JsonObject): ToolResult = ToolResult(toolNamesFa(envProvider().toolNames))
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

        /**
         * The exact offered tool names, sorted and one per line, plus the count.
         *
         * Names are printed verbatim (no family grouping) so the model can quote reality
         * instead of inventing tools; duplicates are kept out because the snapshot may list
         * a name once per source (base set and self tools).
         */
        fun toolNamesFa(toolNames: List<String>): String {
            val sorted = toolNames.distinct().sorted()
            if (sorted.isEmpty()) return "هیچ ابزاری در اختیار ندارم."
            return buildString {
                appendLine("ابزارهای در اختیار:")
                for (name in sorted) appendLine("- $name")
                append("- تعداد: ${sorted.size}")
            }
        }
    }
}
