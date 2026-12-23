package ir.shopmanager.agent

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Round-robin rules of [KeyRotator]: a key is only skipped for 401/403/429, the cursor stops at
 * the last key and [KeyRotator.reset] returns to the first one.
 */
class KeyRotatorTest {

    @Test
    fun `advances only on auth quota and rate-limit statuses`() {
        for (status in listOf(401, 403, 429)) {
            val rotator = KeyRotator(listOf("k1", "k2"))
            assertEquals("k1", rotator.current())
            assertTrue("status $status must advance", rotator.onFailure(status))
            assertEquals("k2", rotator.current())
        }
    }

    @Test
    fun `keeps the current key on other failures`() {
        for (status in listOf(null, 400, 404, 500, 502, 200)) {
            val rotator = KeyRotator(listOf("k1", "k2", "k3"))
            assertFalse("status $status must not advance", rotator.onFailure(status))
            assertEquals("k1", rotator.current())
            assertEquals(0, rotator.position)
        }
    }

    @Test
    fun `returns false and stays on the last key when exhausted`() {
        val rotator = KeyRotator(listOf("k1", "k2"))
        assertTrue(rotator.onFailure(401))
        assertEquals("k2", rotator.current())
        assertFalse(rotator.onFailure(401))
        assertEquals("k2", rotator.current())
        assertEquals(1, rotator.position)
    }

    @Test
    fun `single key never advances`() {
        val rotator = KeyRotator(listOf("only"))
        assertFalse(rotator.onFailure(429))
        assertEquals("only", rotator.current())
    }

    @Test
    fun `empty list has no current key`() {
        val rotator = KeyRotator(emptyList())
        assertNull(rotator.current())
        assertFalse(rotator.onFailure(401))
        assertEquals(0, rotator.size)
    }

    @Test
    fun `reset returns to the first key`() {
        val rotator = KeyRotator(listOf("k1", "k2", "k3"))
        rotator.onFailure(403)
        rotator.onFailure(403)
        assertEquals("k3", rotator.current())
        rotator.reset()
        assertEquals("k1", rotator.current())
        assertEquals(0, rotator.position)
    }

    @Test
    fun `position label contains the index but never the key`() {
        val rotator = KeyRotator(listOf("sk-secret-a", "sk-secret-b"))
        rotator.onFailure(401)
        val label = rotator.positionLabel()
        assertEquals("key index 2/2", label)
        assertFalse(label.contains("sk-secret"))
    }
}
