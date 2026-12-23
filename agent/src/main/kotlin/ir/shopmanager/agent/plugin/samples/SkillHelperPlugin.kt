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

/** Minimal sample plugin: one low-risk tool that points the user at the skills list. */
class SkillHelperPlugin : Plugin {

    override val manifest = PluginManifest(
        id = "skill.helper",
        name = "کمک‌مهارت‌ها",
        version = "1.0.0",
        description = "نمونهٔ افزونه که یک ابزار راهنمای مهارت‌ها ثبت می‌کند.",
        permissions = listOf("tools.register"),
        tools = listOf(QuickSkillListTool.NAME),
    )

    override suspend fun install(context: PluginContext): Outcome<Unit> {
        val tool = QuickSkillListTool()
        context.registerTool(
            tool,
            tool.toManifest(
                kind = ToolKind.Plugin,
                source = manifest.id,
                titleFa = "فهرست سریع مهارت‌ها",
            ),
        )
        return Outcome.Ok(Unit)
    }

    override suspend fun uninstall(context: PluginContext) {
        context.unregisterTool(QuickSkillListTool.NAME)
    }

    private class QuickSkillListTool : AgentTool {
        override val name = NAME
        override val description = "راهنمای دیدن فهرست مهارت‌ها. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        }

        override suspend fun execute(args: JsonObject): ToolResult =
            ToolResult("مهارت‌ها در صفحهٔ افزونه‌ها و مهارت‌ها (Extensions) فهرست می‌شوند.")

        companion object {
            const val NAME = "skills.quick_list"
        }
    }
}
