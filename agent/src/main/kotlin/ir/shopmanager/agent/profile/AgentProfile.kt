package ir.shopmanager.agent.profile

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel

/**
 * Two operator profiles, chosen in settings:
 *
 * - [Consumer] is the shop assistant: store and general tools plus its own long-term memory
 *   (`memory.read`/`memory.save`), no terminal, workspace, web, developer or extension management.
 * - [Developer] can use everything, but High/Critical tools still require explicit approval
 *   in [ir.shopmanager.agent.ToolExecutor]; the profile only decides which tools are offered.
 *
 * Filtering happens on the executable side (when the tool list is built), never only in the UI.
 */
enum class AgentProfile(val id: String, val labelFa: String) {
    Consumer("consumer", "مصرف‌کننده (دستیار فروشگاه)"),
    Developer("developer", "توسعه‌دهنده (دسترسی کامل)"),
    ;

    fun allows(tool: AgentTool): Boolean = when (this) {
        Developer -> true
        Consumer -> tool.risk == RiskLevel.Low || tool.name.substringBefore('.') in consumerFamilies
    }

    companion object {
        /**
         * Tool families the consumer profile may use: the shop itself, harmless helpers and its
         * own memory. `memory.save` stays Medium risk, so the approval gate still applies to a
         * write while `memory.read` (Low) is allowed outright.
         *
         * `logs` and `system` are here so the assistant can diagnose itself: the reads are Low
         * risk, and `logs.clear` stays Medium risk so the approval gate still applies to it.
         */
        val consumerFamilies =
            setOf(
                "products", "orders", "customers", "inventory", "audit", "general", "json",
                "self", "skill", "memory", "logs", "system",
            )

        fun fromId(id: String?): AgentProfile = entries.firstOrNull { it.id == id } ?: Consumer
    }
}
