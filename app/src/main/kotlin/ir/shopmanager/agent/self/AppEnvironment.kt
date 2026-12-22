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
    /** Engine id selected in settings (`kmp` or `local`), see [runtimeEngineLabelFa]. */
    val runtimeEngine: String = "",
    /**
     * Base URL of the model service from settings. It is the user's own endpoint, not a secret:
     * API keys live in the Keystore and must never be added to this snapshot.
     */
    val providerBaseUrl: String = "",
    /**
     * Model name selected in settings (for example `gpt-4o`). Only the name belongs here:
     * the API key lives in the Keystore and must never be added to this snapshot.
     */
    val modelName: String = "",
)

/** One tool family the agent can recognize from tool-name prefixes. */
internal enum class ToolFamily(val labelFa: String) {
    Store("فروشگاه"),
    Orders("سفارش"),
    Terminal("ترمینال"),
    Files("فایل"),
    Developer("توسعه"),
    Skills("مهارت"),
    Memory("حافظه"),
    Web("وب"),
    Json("JSON"),
    General("عمومی"),
    Audit("گزارش رویدادها"),
    Mcp("MCP"),
}

/**
 * Maps one tool name to its family; MCP tools are namespaced as `<server>__<tool>`.
 *
 * `dev.*` (workspace patches) and `project.*` (build/test) are grouped as [ToolFamily.Developer]
 * because both are developer-profile work, not plain file access. The OpenCode-style names
 * (`shell`, `webfetch`, `read`, `write`, `grep`, `glob`) are matched exactly and the old prefixes
 * are kept for the tools that did not rename. Unknown prefixes stay unmapped (`null`) instead of
 * being guessed into a family.
 */
internal fun familyOf(toolName: String): ToolFamily? = when {
    toolName.contains("__") || toolName.startsWith("mcp") -> ToolFamily.Mcp
    toolName == "shell" || toolName.startsWith("terminal.") -> ToolFamily.Terminal
    toolName == "read" || toolName == "write" -> ToolFamily.Files
    toolName.startsWith("workspace.") || toolName.startsWith("file.") -> ToolFamily.Files
    toolName == "grep" || toolName == "glob" -> ToolFamily.Developer
    toolName.startsWith("dev.") || toolName.startsWith("project.") -> ToolFamily.Developer
    toolName.startsWith("skill.") -> ToolFamily.Skills
    toolName.startsWith("memory.") -> ToolFamily.Memory
    toolName == "webfetch" || toolName.startsWith("web.") -> ToolFamily.Web
    toolName.startsWith("json.") -> ToolFamily.Json
    toolName.startsWith("general.") -> ToolFamily.General
    toolName.startsWith("audit.") -> ToolFamily.Audit
    toolName.startsWith("orders.") -> ToolFamily.Orders
    toolName.startsWith("products.") || toolName.startsWith("inventory.") || toolName.startsWith("shop.") -> ToolFamily.Store
    else -> null
}

/** Families present in [toolNames], in declaration order when iterated through [ToolFamily.entries]. */
internal fun availableFamilies(toolNames: List<String>): Set<ToolFamily> =
    toolNames.mapNotNull(::familyOf).toSet()

/**
 * Whether the assembled tool list really contains terminal access.
 *
 * The self-report derives the terminal flag from this, not from the raw setting, so it can never
 * claim a terminal the profile filtered out (or hide one that is there).
 */
fun terminalAvailable(toolNames: List<String>): Boolean =
    toolNames.any { it == "shell" || it.startsWith("terminal.") }

/**
 * Persian label for the runtime engine id stored in settings.
 *
 * Unknown ids are shown verbatim instead of being hidden, so a typo or an engine added later
 * is visible in the report rather than silently reported as the default.
 */
internal fun runtimeEngineLabelFa(engineId: String): String = when (engineId.trim()) {
    "" -> "نامشخص"
    "kmp" -> "KMP Agent Runtime"
    "local" -> "Harness محلی"
    else -> engineId.trim()
}

/**
 * The provider endpoint as shown in the report: trimmed, with a scheme added when the user
 * typed only a host (the provider client does the same).
 *
 * An empty value means the caller did not supply it, not that the user configured nothing,
 * so it is reported as unknown instead of claiming the endpoint is unset.
 */
internal fun providerEndpointFa(baseUrl: String): String {
    val trimmed = baseUrl.trim()
    if (trimmed.isEmpty()) return "نامشخص"
    return if (trimmed.startsWith("http://") || trimmed.startsWith("https://")) trimmed else "https://$trimmed"
}

/**
 * The selected model name as shown in the report.
 *
 * An empty value means the caller did not supply it, not that no model is configured, so it is
 * reported as unknown. Only the name is formatted here; the API key is not part of the snapshot
 * and must never be printed by the self-report.
 */
internal fun modelNameFa(name: String): String {
    val trimmed = name.trim()
    return trimmed.ifEmpty { "«نامشخص»" }
}

/** Compact Persian report of the environment: version, device, capabilities and tool count. */
fun describeFa(env: AppEnvironment): String {
    val families = ToolFamily.entries.filter { it in availableFamilies(env.toolNames) }
    val capabilities = families.joinToString("، ") { it.labelFa }.ifBlank { "هیچ ابزاری ثبت نشده" }
    return buildString {
        appendLine("محیط اپلیکیشن:")
        appendLine("- نسخه: ${env.appVersion} · بسته: ${env.packageName}")
        appendLine("- دستگاه: ${env.deviceModel} · اندروید ${env.androidVersion.toPersianDigits()}")
        appendLine("- زبان/منطقه: ${env.locale}")
        appendLine("- موتور اجرا: ${runtimeEngineLabelFa(env.runtimeEngine)} · سرویس مدل: ${providerEndpointFa(env.providerBaseUrl)}")
        appendLine("- مدل: ${modelNameFa(env.modelName)}")
        appendLine("- فروشگاه: ${statusFa(env.storeConfigured, "تنظیم‌شده", "تنظیم نشده")} · ارائه‌دهندهٔ مدل: ${statusFa(env.providerConfigured, "تنظیم‌شده", "تنظیم نشده")}")
        appendLine("- سرورهای MCP: ${env.mcpServerCount.toPersianDigits()} · ترمینال: ${statusFa(env.terminalEnabled, "فعال", "غیرفعال")}")
        appendLine("- قابلیت‌ها: $capabilities")
        append("- ابزارهای در دسترس: ${env.toolNames.size.toPersianDigits()} عدد")
    }
}

private fun statusFa(value: Boolean, yes: String, no: String): String = if (value) yes else no
