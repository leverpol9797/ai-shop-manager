package ir.shopmanager.agent.plugin.samples

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.agent.plugin.Plugin
import ir.shopmanager.agent.plugin.PluginContext
import ir.shopmanager.agent.plugin.PluginManifest
import ir.shopmanager.agent.registry.ToolKind
import ir.shopmanager.agent.registry.toManifest
import ir.shopmanager.core.common.Outcome
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Sample plugin that exercises the full lifecycle with one harmless tool.
 *
 * It deliberately has no store access: the tool only tells the user how to get a live report,
 * so installing and uninstalling it can never touch real shop data.
 */
class ShopReportPlugin : Plugin {

    override val manifest = PluginManifest(
        id = "shop.report",
        name = "گزارش فروشگاه",
        version = "1.0.0",
        description = "نمونهٔ افزونه که یک ابزار خلاصهٔ موجودی کم را ثبت می‌کند.",
        permissions = listOf("tools.register"),
        tools = listOf(LowStockSummaryTool.NAME),
    )

    override suspend fun install(context: PluginContext): Outcome<Unit> {
        val tool = LowStockSummaryTool()
        context.registerTool(
            tool,
            tool.toManifest(
                kind = ToolKind.Plugin,
                source = manifest.id,
                titleFa = "خلاصهٔ موجودی کم",
            ),
        )
        return Outcome.Ok(Unit)
    }

    override suspend fun uninstall(context: PluginContext) {
        context.unregisterTool(LowStockSummaryTool.NAME)
    }

    /** Low-risk, read-only placeholder: it reports nothing about the real store. */
    private class LowStockSummaryTool : AgentTool {
        override val name = NAME
        override val description =
            "خلاصهٔ کالاهای کم‌موجود. این نمونه به فروشگاه دسترسی ندارد و فقط راهنمایی می‌دهد."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        }

        override suspend fun execute(args: JsonObject): ToolResult =
            ToolResult("برای گزارش زنده، ابزار فروشگاه را متصل کن.")

        companion object {
            const val NAME = "report.low_stock_summary"
        }
    }
}
