package ir.shopmanager.agent

import ir.shopmanager.agent.profile.AgentProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The tool set is assembled by `buildAgentTools`, which needs an Android `AppContainer`.
 * These tests pin the two rules of that assembly that do not depend on the store or the
 * platform: the profile filter is a superset rule (risk OR family) and the developer-only
 * tools are guarded by the profile, so a mismatch shows up here before it reaches a device.
 */
class ToolSetWiringTest {

    /** Minimal [AgentTool]: the profile filter only reads [name] and [risk]. */
    private class FakeTool(
        override val name: String,
        override val risk: RiskLevel,
    ) : AgentTool {
        override val description = "ابزار آزمایشی"
        override val parameters: kotlinx.serialization.json.JsonObject =
            kotlinx.serialization.json.JsonObject(emptyMap())
        override suspend fun execute(args: kotlinx.serialization.json.JsonObject): ToolResult = ToolResult("ok")
    }

    private fun tool(name: String, risk: RiskLevel = RiskLevel.Low): AgentTool = FakeTool(name, risk)

    /** Names `buildAgentTools` can produce when the store is configured and terminal is on. */
    private val developerOnly = listOf(
        tool("glob", RiskLevel.Low),
        tool("dev.preview_patch", RiskLevel.Medium),
        tool("dev.apply_patch", RiskLevel.High),
        tool("shell", RiskLevel.High),
        tool("workspace.list", RiskLevel.Low),
        tool("write", RiskLevel.Medium),
        tool("webfetch", RiskLevel.High),
        tool("memory.save", RiskLevel.Medium),
        tool("demo.high_risk_action", RiskLevel.High),
    )

    @Test
    fun `developer profile keeps every developer-only tool`() {
        developerOnly.forEach { assertTrue("developer must keep ${it.name}", AgentProfile.Developer.allows(it)) }
    }

    @Test
    fun `low risk developer tools leak into the consumer profile`() {
        // Known behaviour of the risk OR family rule: glob/grep and read are
        // Low risk, so Consumer keeps them. This test documents it; change it if the rule changes.
        val lowRisk = developerOnly.filter { it.risk == RiskLevel.Low }.map { it.name }.toSet()
        val kept = developerOnly.filter { AgentProfile.Consumer.allows(it) }.map { it.name }.toSet()
        assertTrue(kept.containsAll(lowRisk))
        assertTrue("shell must stay developer-only", "shell" !in kept)
        assertTrue("webfetch must stay developer-only", "webfetch" !in kept)
    }

    @Test
    fun `consumer keeps shop families even when their risk is high`() {
        // Because the family half of the rule is an OR, a High-risk shop write is still offered
        // to Consumer; only the approval gate protects it. Documented, not intended as a guarantee.
        assertTrue(AgentProfile.Consumer.allows(tool("products.update_price", RiskLevel.High)))
        assertTrue(AgentProfile.Consumer.allows(tool("orders.set_status", RiskLevel.High)))
    }

    @Test
    fun `consumer drops high risk tools outside the shop families`() {
        assertFalse(AgentProfile.Consumer.allows(tool("webfetch", RiskLevel.High)))
        assertFalse(AgentProfile.Consumer.allows(tool("shell", RiskLevel.High)))
        assertFalse(AgentProfile.Consumer.allows(tool("demo.high_risk_action", RiskLevel.High)))
    }
}
