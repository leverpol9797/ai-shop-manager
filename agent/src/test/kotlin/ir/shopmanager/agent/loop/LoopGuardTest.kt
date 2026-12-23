package ir.shopmanager.agent.loop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoopGuardTest {

    @Test
    fun `identical calls are allowed twice and stopped on the third`() {
        val guard = LoopGuard()

        assertTrue(guard.record("products.search", """{"query":"روسری"}""") is LoopDecision.Allow)
        assertTrue(guard.record("products.search", """{"query":"روسری"}""") is LoopDecision.Allow)

        val third = guard.record("products.search", """{"query":"روسری"}""")
        assertTrue(third is LoopDecision.Stop)
        assertEquals(LoopGuard.REPEATED_CALL_REASON_FA, (third as LoopDecision.Stop).reasonFa)
        assertEquals("فراخوانی تکراری ابزار متوقف شد", third.reasonFa)
    }

    @Test
    fun `different arguments are not treated as the same call`() {
        val guard = LoopGuard()
        val name = "products.search"

        assertTrue(guard.record(name, """{"query":"a"}""") is LoopDecision.Allow)
        assertTrue(guard.record(name, """{"query":"a"}""") is LoopDecision.Allow)
        assertTrue(guard.record(name, """{"query":"b"}""") is LoopDecision.Allow)
        assertTrue(guard.record(name, """{"query":"b"}""") is LoopDecision.Allow)
        assertTrue(guard.record(name, """{"query":"c"}""") is LoopDecision.Allow)
    }

    @Test
    fun `different tool names are not treated as the same call`() {
        val guard = LoopGuard()

        repeat(2) {
            assertTrue(guard.record("products.search", "{}") is LoopDecision.Allow)
            assertTrue(guard.record("orders.recent", "{}") is LoopDecision.Allow)
        }
    }

    @Test
    fun `json key order and whitespace count as the same call`() {
        val guard = LoopGuard()

        assertTrue(guard.record("tool", """{"a":1,"b":2}""") is LoopDecision.Allow)
        assertTrue(guard.record("tool", """{ "b": 2, "a": 1 }""") is LoopDecision.Allow)

        assertTrue(guard.record("tool", """{"b":2,"a":1}""") is LoopDecision.Stop)
    }

    @Test
    fun `nested json is canonicalized too`() {
        val guard = LoopGuard()

        assertTrue(guard.record("tool", """{"outer":{"y":[2,1],"x":true}}""") is LoopDecision.Allow)
        assertTrue(guard.record("tool", """{"outer":{"x":true,"y":[2,1]}}""") is LoopDecision.Allow)
        assertTrue(guard.record("tool", """{"outer":{"x":true,"y":[2,1]}}""") is LoopDecision.Stop)
    }

    @Test
    fun `invalid json falls back to the trimmed raw string`() {
        assertEquals("not json", LoopGuard.canonicalize("  not json  "))
        assertNotEquals(LoopGuard.canonicalize("not json"), LoopGuard.canonicalize("not  json"))

        val guard = LoopGuard()
        assertTrue(guard.record("tool", "raw args") is LoopDecision.Allow)
        assertTrue(guard.record("tool", "  raw args  ") is LoopDecision.Allow)
        assertTrue(guard.record("tool", "raw args") is LoopDecision.Stop)
    }

    @Test
    fun `total calls cap stops the loop`() {
        val guard = LoopGuard(maxIdenticalCalls = 100, maxTotalCalls = 3)

        assertTrue(guard.record("a", "{}") is LoopDecision.Allow)
        assertTrue(guard.record("b", "{}") is LoopDecision.Allow)
        assertTrue(guard.record("c", "{}") is LoopDecision.Allow)

        val fourth = guard.record("d", "{}")
        assertTrue(fourth is LoopDecision.Stop)
        assertEquals(LoopGuard.TOTAL_CALLS_REASON_FA, (fourth as LoopDecision.Stop).reasonFa)
    }

    @Test
    fun `reset clears both identical and total counters`() {
        val guard = LoopGuard(maxIdenticalCalls = 2, maxTotalCalls = 2)

        assertTrue(guard.record("tool", "{}") is LoopDecision.Allow)
        assertTrue(guard.record("tool", "{}") is LoopDecision.Stop)

        guard.reset()

        assertTrue(guard.record("tool", "{}") is LoopDecision.Allow)
        assertTrue(guard.record("tool", "{}") is LoopDecision.Stop)
    }
}
