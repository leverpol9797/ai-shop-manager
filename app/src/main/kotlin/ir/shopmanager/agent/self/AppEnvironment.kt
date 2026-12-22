package ir.shopmanager.agent.self

import ir.shopmanager.core.common.toPersianDigits

/**
 * Pure snapshot of the app and device environment the agent runs in.
 *
 * No Android types are used here: the platform/UI layer builds the snapshot and hands it
 * over, which keeps the self-awareness tools testable on a plain JVM.
 */
data class AppEnvironment(
    val appVersion: String,
    val packageName: String,
    val deviceModel: String,
    val androidVersion: Int,
    val locale: String,
    val storeConfigured: Boolean,
    val providerConfigured: Boolean,
    val mcpServerCount: Int,
    val terminalEnabled: Boolean,
    val toolNames: List<String>,
)

/** One tool family the agent can recognize from tool-name prefixes. */
internal enum class ToolFamily(val labelFa: String) {
    Store("فروشگاه"),
    Orders("سفارش"),
    Terminal("ترمینال"),
    Files("فایل"),
    Web("وب"),
    Json("JSON"),
    Mcp("MCP"),
}

/** Maps one tool name to its family; MCP tools are namespaced as `<server>__<tool>`. */
internal fun familyOf(toolName: String): ToolFamily? = when {
    toolName.contains("__") || toolName.startsWith("mcp") -> ToolFamily.Mcp
    toolName.startsWith("terminal.") -> ToolFamily.Terminal
    toolName.startsWith("workspace.") || toolName.startsWith("file.") -> ToolFamily.Files
    toolName.startsWith("web.") -> ToolFamily.Web
    toolName.startsWith("json.") -> ToolFamily.Json
    toolName.startsWith("orders.") -> ToolFamily.Orders
    toolName.startsWith("products.") || toolName.startsWith("inventory.") || toolName.startsWith("shop.") -> ToolFamily.Store
    else -> null
}

/** Families present in [toolNames], in declaration order when iterated through [ToolFamily.entries]. */
internal fun availableFamilies(toolNames: List<String>): Set<ToolFamily> =
    toolNames.mapNotNull(::familyOf).toSet()

/** Compact Persian report of the environment: version, device, capabilities and tool count. */
fun describeFa(env: AppEnvironment): String {
    val families = ToolFamily.entries.filter { it in availableFamilies(env.toolNames) }
    val capabilities = families.joinToString("، ") { it.labelFa }.ifBlank { "هیچ ابزاری ثبت نشده" }
    return buildString {
        appendLine("محیط اپلیکیشن:")
        appendLine("- نسخه: ${env.appVersion} · بسته: ${env.packageName}")
        appendLine("- دستگاه: ${env.deviceModel} · اندروید ${env.androidVersion.toPersianDigits()}")
        appendLine("- زبان/منطقه: ${env.locale}")
        appendLine("- فروشگاه: ${statusFa(env.storeConfigured, "تنظیم‌شده", "تنظیم نشده")} · ارائه‌دهندهٔ مدل: ${statusFa(env.providerConfigured, "تنظیم‌شده", "تنظیم نشده")}")
        appendLine("- سرورهای MCP: ${env.mcpServerCount.toPersianDigits()} · ترمینال: ${statusFa(env.terminalEnabled, "فعال", "غیرفعال")}")
        appendLine("- قابلیت‌ها: $capabilities")
        append("- ابزارهای در دسترس: ${env.toolNames.size.toPersianDigits()} عدد")
    }
}

private fun statusFa(value: Boolean, yes: String, no: String): String = if (value) yes else no
