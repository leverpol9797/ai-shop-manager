package ir.shopmanager.agent.profile

import ir.shopmanager.agent.AgentTool
import ir.shopmanager.agent.RiskLevel
import ir.shopmanager.agent.ToolResult
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentProfileTest {

    /** Minimal [AgentTool]: the profile filter only reads [name] and [risk], so nothing executes. */
    private class FakeTool(
        override val name: String,
        override val risk: RiskLevel,
    ) : AgentTool {
        override val description = "ابزار آزمایشی"
        override val parameters: JsonObject = JsonObject(emptyMap())
        override suspend fun execute(args: JsonObject): ToolResult = ToolResult("ok")
    }

    private fun tool(name: String, risk: RiskLevel = RiskLevel.Low) = FakeTool(name, risk)

    @Test
    fun `consumer allows low risk store tools`() {
        val consumer = AgentProfile.Consumer
        assertTrue(consumer.allows(tool("products.search")))
        assertTrue(consumer.allows(tool("inventory.get_by_sku")))
        assertTrue(consumer.allows(tool("orders.recent")))
    }

    @Test
    fun `consumer allows general and json tools`() {
        val consumer = AgentProfile.Consumer
        assertTrue(consumer.allows(tool("general.current_time")))
        assertTrue(consumer.allows(tool("general.calculate")))
        assertTrue(consumer.allows(tool("json.query")))
    }

    @Test
    fun `consumer allows any low risk tool regardless of family`() {
        // The real rule is risk OR family: glob is Low, so it is offered even outside the shop families.
        assertTrue(AgentProfile.Consumer.allows(tool("glob", RiskLevel.Low)))
    }

    @Test
    fun `consumer denies high risk and non shop families`() {
        val consumer = AgentProfile.Consumer
        assertFalse(consumer.allows(tool("shell", RiskLevel.High)))
        assertFalse(consumer.allows(tool("webfetch", RiskLevel.High)))
        assertFalse(consumer.allows(tool("dev.apply_patch", RiskLevel.High)))
        assertFalse(consumer.allows(tool("write", RiskLevel.Medium)))
    }

    @Test
    fun `consumer allows its own memory tools`() {
        // The user explicitly wants memory.read/save for the consumer profile: the assistant
        // should remember preferences across conversations.
        val consumer = AgentProfile.Consumer
        assertTrue(consumer.allows(tool("memory.read", RiskLevel.Low)))
        assertTrue(consumer.allows(tool("memory.save", RiskLevel.Medium)))
    }

    @Test
    fun `memory is allowed for consumer by family and keeps honest risk levels`() {
        // The family half of the rule is what admits memory.save (Medium); the real tools keep
        // their risk, so the approval gate still applies to the write.
        assertTrue("memory" in AgentProfile.consumerFamilies)
        val dir = java.io.File.createTempFile("memory-profile-test", "").apply { delete(); mkdirs(); deleteOnExit() }
        val real = ir.shopmanager.agent.self.MemoryTools(
            ir.shopmanager.agent.self.MemoryStore(dir),
        ).all()
        val save = real.single { it.name == "memory.save" }
        val read = real.single { it.name == "memory.read" }
        assertEquals(setOf("memory.save", "memory.read"), real.map { it.name }.toSet())
        assertEquals(RiskLevel.Medium, save.risk)
        assertEquals(RiskLevel.Low, read.risk)
        real.forEach { assertTrue(it.name.substringBefore('.') == "memory") }
        assertTrue(AgentProfile.Consumer.allows(save))
    }

    @Test
    fun `consumer web capability is gated by risk, not by a missing family key`() {
        // `webfetch` is High risk (untrusted network content), so the consumer profile denies it
        // even though HttpFetchTool is assembled in buildAgentTools for every profile. The
        // self.capabilities report shows the وب family as ✗ because the tool never reaches the run.
        assertFalse(AgentProfile.Consumer.allows(tool("webfetch", RiskLevel.High)))
        assertTrue(AgentProfile.Developer.allows(tool("webfetch", RiskLevel.High)))
    }

    @Test
    fun `developer allows everything`() {
        val developer = AgentProfile.Developer
        listOf(
            tool("products.search", RiskLevel.Low),
            tool("orders.recent", RiskLevel.Low),
            tool("general.current_time", RiskLevel.Low),
            tool("json.query", RiskLevel.Low),
            tool("shell", RiskLevel.High),
            tool("webfetch", RiskLevel.High),
            tool("dev.apply_patch", RiskLevel.High),
            tool("write", RiskLevel.Medium),
            tool("memory.save", RiskLevel.Medium),
            tool("server__tool", RiskLevel.Medium),
            tool("demo.high_risk_action", RiskLevel.High),
            tool("payment.capture", RiskLevel.Critical),
        ).forEach { assertTrue("developer must allow ${it.name}", developer.allows(it)) }
    }

    @Test
    fun `fromId maps known ids`() {
        assertEquals(AgentProfile.Consumer, AgentProfile.fromId("consumer"))
        assertEquals(AgentProfile.Developer, AgentProfile.fromId("developer"))
    }

    @Test
    fun `fromId maps unknown and null to consumer`() {
        assertEquals(AgentProfile.Consumer, AgentProfile.fromId(null))
        assertEquals(AgentProfile.Consumer, AgentProfile.fromId(""))
        assertEquals(AgentProfile.Consumer, AgentProfile.fromId("owner"))
        // Ids are case sensitive: an unexpected casing falls back to the least privileged role.
        assertEquals(AgentProfile.Consumer, AgentProfile.fromId("Developer"))
    }
}
