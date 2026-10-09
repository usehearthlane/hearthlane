package org.hearthlane.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

class SseBackoffTest {

    @Test
    fun `delay grows exponentially until the cap`() {
        val backoff = SseBackoff(baseDelayMs = 1_000, maxDelayMs = 30_000, jitterMs = { it })
        assertEquals(1_000, backoff.delayFor(0))
        assertEquals(2_000, backoff.delayFor(1))
        assertEquals(4_000, backoff.delayFor(2))
        assertEquals(8_000, backoff.delayFor(3))
        assertEquals(16_000, backoff.delayFor(4))
        assertEquals(30_000, backoff.delayFor(5))
        assertEquals(30_000, backoff.delayFor(50))
    }

    @Test
    fun `delay is always bounded by the maximum`() {
        val backoff = SseBackoff(baseDelayMs = 1_000, maxDelayMs = 5_000)
        repeat(100) { attempt ->
            val delay = backoff.delayFor(attempt)
            assertTrue("attempt $attempt gave $delay", delay in 0..5_000)
        }
    }

    @Test
    fun `jitter is applied within bounds`() {
        // Base 1000, jitter adds [125, 250].
        val backoff = SseBackoff(
            baseDelayMs = 1_000,
            maxDelayMs = 30_000,
            jitterMs = { base -> base + Random.nextLong(base / 8, base / 4 + 1) },
        )
        repeat(200) {
            val delay = backoff.delayFor(0)
            assertTrue("delay $delay out of jittered range", delay in 1_125..1_250)
        }
    }
}
