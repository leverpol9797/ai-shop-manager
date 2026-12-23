package ir.shopmanager.agent.diagnostics

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.agent.plugin.InstalledPlugin
import ir.shopmanager.agent.registry.RegisteredTool
import ir.shopmanager.agent.self.AppEnvironment
import ir.shopmanager.agent.self.describeFa
import ir.shopmanager.agent.self.runtimeEngineLabelFa
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Read-only introspection of the running app: what is loaded, what the process costs and
 * which version/device it is. Every source is injected, so nothing here touches Android
 * directly and the tools stay testable on a plain JVM.
 *
 * @param tools snapshot of the central tool registry (empty when none is wired)
 * @param plugins snapshot of the installed plugins (empty when none is wired)
 * @param environment the same snapshot `self.environment` uses, or null when unavailable
 */
class SystemTools(
    private val tools: () -> List<RegisteredTool> = { emptyList() },
    private val plugins: () -> List<InstalledPlugin> = { emptyList() },
    private val environment: () -> AppEnvironment? = { null },
) {
    fun all(): List<AgentTool> =
        listOf(StatusTool(), CapabilitiesTool(), ModulesTool(), VersionTool())

    private inner class StatusTool : AgentTool {
        override val name = "system.status"
        override val description = "وضعیت کلی سیستم: تعداد ابزارها، افزونه‌ها، حافظهٔ JVM و نسخهٔ اپ. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = noParams

        override suspend fun execute(args: JsonObject): ToolResult = guarded {
            val registered = tools()
            val installed = plugins()
            val env = environment()
            val lines = listOf(
                "وضعیت سیستم:",
                "- ابزارهای ثبت‌شده: ${registered.size}",
                "- افزونه‌های نصب‌شده: ${installed.size} (فعال: ${installed.count { it.enabled }})",
                "- حافظهٔ JVM: ${jvmMemoryFa()}",
                "- نسخهٔ اپ: ${env?.appVersion ?: "نامشخص"} · بسته: ${env?.packageName ?: "نامشخص"}",
            )
            lines.joinToString("\n")
        }
    }

    private inner class CapabilitiesTool : AgentTool {
        override val name = "system.capabilities"
        override val description = "قابلیت‌های فعال این نصب: فروشگاه، مدل، ترمینال، MCP، افزونه‌ها و ابزارها. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = noParams

        override suspend fun execute(args: JsonObject): ToolResult = guarded {
            val env = environment() ?: return@guarded "اطلاعات محیط در دسترس نیست."
            buildString {
                appendLine("قابلیت‌های سیستم:")
                appendLine("- فروشگاه: ${yesNoFa(env.storeConfigured)} · ارائه‌دهندهٔ مدل: ${yesNoFa(env.providerConfigured)}")
                appendLine("- ترمینال: ${yesNoFa(env.terminalEnabled)} · سرورهای MCP: ${env.mcpServerCount}")
                appendLine("- افزونه‌های نصب‌شده: ${plugins().size} · ابزارهای ثبت‌شده: ${tools().size}")
                append("- ابزارهای در دسترس این اجرا: ${env.toolNames.size}")
            }
        }
    }

    private inner class ModulesTool : AgentTool {
        override val name = "system.modules"
        override val description = "فهرست ماژول‌ها و افزونه‌ها: هر افزونه با وضعیت فعال/غیرفعال و ابزارهای ثبت‌شده بر اساس منبع. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = noParams

        override suspend fun execute(args: JsonObject): ToolResult = guarded {
            val registered = tools()
            val installed = plugins()
            buildString {
                appendLine("ماژول‌ها و افزونه‌ها:")
                if (installed.isEmpty()) {
                    appendLine("- افزونه‌ای نصب نشده است.")
                } else {
                    for (plugin in installed.sortedBy { it.manifest.id }) {
                        val count = registered.count { it.manifest.source == plugin.manifest.id }
                        appendLine(
                            "- ${plugin.manifest.name} (${plugin.manifest.id}) v${plugin.manifest.version} | " +
                                "وضعیت: ${if (plugin.enabled) "فعال" else "غیرفعال"} | ابزارها: $count",
                        )
                    }
                }
                val byKind = registered.groupingBy { it.manifest.kind.name }.eachCount()
                appendLine("- ابزارهای ثبت‌شده بر اساس نوع: ${byKind.entries.joinToString("، ") { "${it.key}: ${it.value}" }.ifEmpty { "هیچ" }}")
                append("- جمع ابزارها: ${registered.size}")
            }
        }
    }

    private inner class VersionTool : AgentTool {
        override val name = "system.version"
        override val description = "نسخهٔ اپ، نام بسته، مدل دستگاه، نسخهٔ اندروید و موتور اجرا. فقط خواندن."
        override val risk = RiskLevel.Low
        override val parameters = noParams

        override suspend fun execute(args: JsonObject): ToolResult = guarded {
            val env = environment() ?: return@guarded "اطلاعات محیط در دسترس نیست."
            buildString {
                appendLine("نسخه و محیط:")
                appendLine("- نسخهٔ اپ: ${env.appVersion} · بسته: ${env.packageName}")
                appendLine("- دستگاه: ${env.deviceModel} · اندروید: ${env.androidVersion}")
                appendLine("- موتور اجرا: ${runtimeEngineLabelFa(env.runtimeEngine)} · زبان/منطقه: ${env.locale}")
                append("- خلاصهٔ محیط: ${describeFa(env).lineSequence().firstOrNull().orEmpty()}")
            }
        }
    }

    private companion object {
        val noParams: JsonObject = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {}
        }
    }
}

/** JVM part of the resource report: used and max heap in megabytes, always available. */
fun jvmMemoryFa(): String {
    val runtime = Runtime.getRuntime()
    val usedMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024 * 1024)
    val maxMb = runtime.maxMemory() / (1024 * 1024)
    return "مصرف ${usedMb} از حداکثر ${maxMb} مگابایت"
}

private fun yesNoFa(value: Boolean): String = if (value) "بله" else "خیر"

/** Runs a tool body and turns any failure into a Persian error result (cancellation stays). */
private inline fun guarded(block: () -> String): ToolResult = try {
    ToolResult(block())
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    ToolResult("خواندن اطلاعات سیستم با خطا متوقف شد: ${e.message ?: "خطای ناشناخته"}", true)
}
