package ir.shopmanager.agent.loop

import kotlin.math.pow
import kotlin.random.Random

/**
 * Exponential backoff for transient provider failures.
 *
 * Retryable: HTTP 429 (rate limit) and 5xx (server), plus network failures (null status code).
 * Not retryable: 401/403/404 and other 4xx, because retrying cannot fix auth, permission,
 * missing model or a bad URL. Attempts are 1-based: attempt 1 is the first try.
 */
data class RetryPolicy(
    val maxAttempts: Int = 3,
    val initialDelayMs: Long = 800,
    val maxDelayMs: Long = 8_000,
    val jitter: Boolean = true,
) {
    /** True when [attempt] failed with [statusCode] and another attempt is still allowed. */
    fun shouldRetry(attempt: Int, statusCode: Int?): Boolean {
        if (attempt >= maxAttempts) return false
        return when {
            statusCode == null -> true
            statusCode == 429 -> true
            statusCode in 500..599 -> true
            else -> false
        }
    }

    /**
     * Delay before the next attempt. Grows exponentially from [initialDelayMs] and is
     * capped at [maxDelayMs]; with jitter enabled it is randomized in [0.5x, 1.0x] of that.
     */
    fun delayMs(attempt: Int, random: Random = Random.Default): Long {
        val safeAttempt = attempt.coerceAtLeast(1)
        val exponent = (safeAttempt - 1).toDouble()
        val exponential = initialDelayMs.toDouble() * 2.0.pow(exponent)
        val capped = exponential.coerceAtMost(maxDelayMs.coerceAtLeast(0).toDouble()).toLong()
        if (!jitter || capped <= 0L) return capped
        // Uniform in [0.5, 1.0] of the capped delay, always at least 1 ms so retries keep spacing.
        val factor = 0.5 + random.nextDouble() * 0.5
        return (capped * factor).toLong().coerceIn(1L, capped)
    }
}
