package ir.shopmanager.feature.permissions

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import ir.shopmanager.agent.profile.AgentProfile
import ir.shopmanager.data.local.AuditDao
import ir.shopmanager.data.local.AuditEntry
import ir.shopmanager.data.local.SettingsRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/**
 * One sample tool of a family together with the decision of each profile.
 * Every boolean comes from [AgentProfile.allows], never from a hand-written table,
 * so this screen cannot drift from the real tool filter.
 */
data class ToolAccess(
    val name: String,
    val risk: RiskLevel,
    val consumerAllowed: Boolean,
    val developerAllowed: Boolean,
)

/**
 * One tool family of the permissions matrix.
 *
 * [consumerAllowed] and [developerAllowed] are true only when every sample tool is allowed.
 * A family can be mixed (e.g. a Low read tool and a High write tool), so the per-tool detail in
 * [tools] is what the screen shows; the family flag is only a summary for the selected profile.
 */
data class PermissionRow(
    val family: String,
    val tools: List<ToolAccess>,
    val consumerAllowed: Boolean,
    val developerAllowed: Boolean,
    /** True when every sample tool of this family is allowed for the currently selected profile. */
    val selectedAllowed: Boolean,
) {
    /** Sample tool names, kept for compact display and tests. */
    val toolNames: List<String> get() = tools.map { it.name }
}

data class AgentPermissionsUi(
    val profileId: String = AgentProfile.Consumer.id,
    val rows: List<PermissionRow> = emptyList(),
) {
    val profile: AgentProfile get() = AgentProfile.fromId(profileId)
}

/**
 * Drives the permissions screen: which role is active and the tool matrix of both roles.
 *
 * The matrix is always derived from [AgentProfile.allows] on sample tools copied from the real
 * tool set. A profile switch is persisted in [SettingsRepository] and recorded in the audit log.
 */
class AgentPermissionsViewModel(
    private val settingsRepository: SettingsRepository,
    private val audit: AuditDao? = null,
) : ViewModel() {

    private val _ui = MutableStateFlow(AgentPermissionsUi(rows = matrixFor(AgentProfile.Consumer)))
    val ui: StateFlow<AgentPermissionsUi> = _ui.asStateFlow()

    init {
        // Start from the persisted role; setProfile also writes there, so this flow stays the source of truth.
        viewModelScope.launch {
            settingsRepository.settings.collect { settings ->
                val profile = AgentProfile.fromId(settings.agentProfile)
                _ui.value = _ui.value.copy(profileId = profile.id, rows = matrixFor(profile))
            }
        }
    }

    /**
     * Selects a role and persists it. The switch is recorded in the audit log (when a DAO is
     * provided); reselecting the active role still persists but writes no duplicate audit row.
     */
    fun setProfile(id: String) {
        val next = AgentProfile.fromId(id)
        val previous = _ui.value.profile
        _ui.value = _ui.value.copy(profileId = next.id, rows = matrixFor(next))
        viewModelScope.launch {
            settingsRepository.setAgentProfile(next.id)
            if (next != previous) audit?.insert(profileChangeEntry(previous, next))
        }
    }

    /**
     * The matrix for [profile]. The Consumer and Developer columns are always computed for both
     * profiles so they can be compared side by side; [profile] only marks which families the
     * selected role may fully use.
     */
    fun matrixFor(profile: AgentProfile): List<PermissionRow> = PermissionMatrix.forProfile(profile)

    companion object {
        /**
         * Audit row for a profile switch. Kept pure so it can be checked without the Room DAO.
         * The actor is the user (not the agent) because the switch is an explicit UI action.
         */
        fun profileChangeEntry(
            from: AgentProfile,
            to: AgentProfile,
            now: Long = System.currentTimeMillis(),
        ): AuditEntry = AuditEntry(
            timestamp = now,
            actor = "user",
            action = "profile.change",
            toolName = null,
            riskLevel = "Low",
            approval = "user",
            argsSummary = "${from.id} -> ${to.id}",
            resultStatus = "ok",
        )
    }
}

/**
 * The permission matrix, free of Android and Compose types so it is unit-testable on the JVM.
 *
 * Sample tools mirror the real tool set (exact name and risk) and are grouped by family.
 * Every cell is computed with [AgentProfile.allows], so a change to the real filter is
 * reflected here automatically; only the sample list needs updating when a tool is added.
 */
object PermissionMatrix {

    fun forProfile(profile: AgentProfile): List<PermissionRow> = TOOL_FAMILIES.map { family ->
        val tools = family.tools.map { sample ->
            ToolAccess(
                name = sample.name,
                risk = sample.risk,
                consumerAllowed = AgentProfile.Consumer.allows(sample),
                developerAllowed = AgentProfile.Developer.allows(sample),
            )
        }
        PermissionRow(
            family = family.labelFa,
            tools = tools,
            consumerAllowed = tools.all { it.consumerAllowed },
            developerAllowed = tools.all { it.developerAllowed },
            selectedAllowed = family.tools.all { profile.allows(it) },
        )
    }

    /** Minimal [AgentTool] used only to ask [AgentProfile.allows]; it never executes. */
    private class SampleTool(
        override val name: String,
        override val risk: RiskLevel,
    ) : AgentTool {
        override val description: String = "نمونهٔ ابزار برای نمایش مجوزها"
        override val parameters: JsonObject = JsonObject(emptyMap())
        override suspend fun execute(args: JsonObject): ToolResult =
            ToolResult("این ابزار نمونه است و اجرا نمی‌شود.", isError = true)
    }

    private data class ToolFamily(val labelFa: String, val tools: List<SampleTool>)

    private fun sample(name: String, risk: RiskLevel): SampleTool = SampleTool(name, risk)

    /**
     * Sample tools copied from the real tool set (exact name and risk), grouped by family.
     * Update this list when a tool is added or its risk changes.
     */
    private val TOOL_FAMILIES: List<ToolFamily> = listOf(
        ToolFamily(
            "فروشگاه و محصولات",
            listOf(sample("products.search", RiskLevel.Low), sample("products.update_price", RiskLevel.High)),
        ),
        ToolFamily(
            "انبار و موجودی",
            listOf(sample("inventory.get_by_sku", RiskLevel.Low), sample("inventory.set_stock", RiskLevel.High)),
        ),
        ToolFamily(
            "سفارش‌ها",
            listOf(
                sample("orders.recent", RiskLevel.Low),
                sample("orders.get", RiskLevel.Low),
                sample("orders.set_status", RiskLevel.High),
            ),
        ),
        ToolFamily("گزارش رویدادها", listOf(sample("audit.recent", RiskLevel.Low))),
        ToolFamily(
            "عمومی و JSON",
            listOf(
                sample("general.current_time", RiskLevel.Low),
                sample("general.calculate", RiskLevel.Low),
                sample("json.query", RiskLevel.Low),
            ),
        ),
        ToolFamily("وب", listOf(sample("web.fetch", RiskLevel.High))),
        ToolFamily("ترمینال", listOf(sample("terminal.exec", RiskLevel.High))),
        ToolFamily(
            "فضای کاری",
            listOf(
                sample("workspace.list", RiskLevel.Low),
                sample("workspace.read", RiskLevel.Low),
                sample("workspace.write", RiskLevel.Medium),
            ),
        ),
        ToolFamily(
            "توسعه‌دهنده",
            listOf(
                sample("dev.list", RiskLevel.Low),
                sample("dev.preview_patch", RiskLevel.Medium),
                sample("dev.apply_patch", RiskLevel.High),
            ),
        ),
        ToolFamily(
            "حافظه",
            listOf(sample("memory.save", RiskLevel.Medium), sample("memory.read", RiskLevel.Low)),
        ),
        ToolFamily(
            "مهارت‌ها",
            listOf(sample("skill.list", RiskLevel.Low), sample("skill.load", RiskLevel.Low)),
        ),
        ToolFamily("ابزارهای آزمایشی", listOf(sample("demo.high_risk_action", RiskLevel.High))),
        // External MCP tools are namespaced `<serverId>__<tool>` and always Medium risk.
        ToolFamily("سرورهای MCP", listOf(sample("server__tool", RiskLevel.Medium))),
    )
}
