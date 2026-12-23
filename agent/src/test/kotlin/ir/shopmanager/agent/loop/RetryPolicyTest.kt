package ir.shopmanager.agent.loop

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RetryPolicyTest {

    @Test
    fun `rate limit and server errors are retryable`() {
        val policy = RetryPolicy(maxAttempts = 3)

        assertTrue(policy.shouldRetry(1, 429))
        assertTrue(policy.shouldRetry(1, 500))
        assertTrue(policy.shouldRetry(1, 502))
        assertTrue(policy.shouldRetry(1, 503))
        assertTrue(policy.shouldRetry(1, 599))
    }

    @Test
    fun `network failure with null status is retryable`() {
        val policy = RetryPolicy(maxAttempts = 3)

        assertTrue(policy.shouldRetry(1, null))
        assertTrue(policy.shouldRetry(2, null))
    }

    @Test
    fun `auth and not found errors are not retryable`() {
        val policy = RetryPolicy(maxAttempts = 3)

        assertFalse(policy.shouldRetry(1, 401))
        assertFalse(policy.shouldRetry(1, 403))
        assertFalse(policy.shouldRetry(1, 404))
        assertFalse(policy.shouldRetry(1, 400))
        assertFalse(policy.shouldRetry(1, 422))
    }

    @Test
    fun `attempts are exhausted at maxAttempts`() {
        val policy = RetryPolicy(maxAttempts = 3)

        assertTrue(policy.shouldRetry(1, 500))
        assertTrue(policy.shouldRetry(2, 500))
        assertFalse(policy.shouldRetry(3, 500))
        assertFalse(policy.shouldRetry(4, 500))
        assertFalse(policy.shouldRetry(3, null))
    }

    @Test
    fun `delay grows exponentially without jitter`() {
        val policy = RetryPolicy(maxAttempts = 6, initialDelayMs = 800, maxDelayMs = 8_000, jitter = false)

        assertEquals(800L, policy.delayMs(1))
        assertEquals(1_600L, policy.delayMs(2))
        assertEquals(3_200L, policy.delayMs(3))
        assertEquals(6_400L, policy.delayMs(4))
    }

    @Test
    fun `delay is capped at maxDelayMs`() {
        val policy = RetryPolicy(maxAttempts = 10, initialDelayMs = 800, maxDelayMs = 8_000, jitter = false)

        assertEquals(8_000L, policy.delayMs(5))
        assertEquals(8_000L, policy.delayMs(9))
        assertEquals(8_000L, policy.delayMs(50))
    }

    @Test
    fun `attempt below one is treated as the first attempt`() {
        val policy = RetryPolicy(initialDelayMs = 800, maxDelayMs = 8_000, jitter = false)

        assertEquals(800L, policy.delayMs(0))
        assertEquals(800L, policy.delayMs(-3))
    }

    @Test
    fun `jitter stays within half and full delay with a seeded random`() {
        val policy = RetryPolicy(maxAttempts = 5, initialDelayMs = 1_000, maxDelayMs = 8_000, jitter = true)
        val random = Random(42)

        repeat(100) {
            for (attempt in 1..5) {
                val delay = policy.delayMs(attempt, random)
                val unjittered = RetryPolicy(initialDelayMs = 1_000, maxDelayMs = 8_000, jitter = false).delayMs(attempt)
                assertTrue("delay $delay below half of $unjittered", delay >= unjittered / 2)
                assertTrue("delay $delay above $unjittered", delay <= unjittered)
            }
        }
    }

    @Test
    fun `seeded random is deterministic`() {
        val policy = RetryPolicy(jitter = true)

        assertEquals(policy.delayMs(2, Random(7)), policy.delayMs(2, Random(7)))
    }

    @Test
    fun `jitter can be disabled for deterministic delays`() {
        val policy = RetryPolicy(initialDelayMs = 500, maxDelayMs = 1_000, jitter = false)

        assertEquals(policy.delayMs(2, Random(1)), policy.delayMs(2, Random(99)))
    }
}
