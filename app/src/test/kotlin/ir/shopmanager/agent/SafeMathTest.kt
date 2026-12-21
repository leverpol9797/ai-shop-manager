package ir.shopmanager.agent

import ir.shopmanager.core.common.AppLogger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SafeMathTest {
    @Test
    fun `evaluates arithmetic with precedence`() {
        assertEquals(360000.0, SafeMath.evaluate("120000*3"))
        assertEquals(30000.0, SafeMath.evaluate("(45000+15000)/2"))
        assertEquals(7.5, SafeMath.evaluate("2.5 + 5"))
        assertEquals(-4.0, SafeMath.evaluate("-(2+2)"))
        assertEquals(1.0, SafeMath.evaluate("10 % 3"))
    }

    @Test
    fun `rejects invalid expressions`() {
        assertNull(SafeMath.evaluate("1/0"))
        assertNull(SafeMath.evaluate("2+"))
        assertNull(SafeMath.evaluate("abc"))
        assertNull(SafeMath.evaluate("(1+2"))
        assertNull(SafeMath.evaluate("1;2"))
    }
}

class RedactionTest {
    @Test
    fun `redacts keys and auth headers`() {
        val out = AppLogger.redact(
            "Authorization: Bearer sk-abc123456789 key ck_1234abcd cs_ffffeeee api_key=mysecret consumer_secret=zzz",
        )
        assertFalse(out.contains("sk-abc123456789"))
        assertFalse(out.contains("ck_1234abcd"))
        assertFalse(out.contains("cs_ffffeeee"))
        assertFalse(out.contains("mysecret"))
        assertFalse(out.contains("zzz"))
        assertTrue(out.contains("[REDACTED"))
    }

    @Test
    fun `redacts json fields`() {
        val out = AppLogger.redact("""{"api_key":"secret-value","model":"gpt"}""")
        assertFalse(out.contains("secret-value"))
        assertTrue(out.contains("gpt"))
    }
}
