package org.hearthlane.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/**
 * Deterministic tests for [PresenceHeartbeat]: the target cadence, bounded
 * backoff with reset on success, and the single-scheduler guarantee. The test
 * scheduler drives the coroutine delays; the heartbeat clock is the same
 * virtual clock, so no real time passes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PresenceHeartbeatTest {

    private fun heartbeat(
        scope: kotlinx.coroutines.CoroutineScope,
        nowMs: () -> Long,
        publish: suspend (String) -> Int,
        onBeat: (Long) -> Unit = {},
        onMiss: (Long) -> Unit = {},
        onFailure: () -> Unit = {},
    ) = PresenceHeartbeat(
        publishPresence = publish,
        deviceId = { "d1" },
        scope = scope,
        onFailure = onFailure,
        clockMs = nowMs,
        onBeat = onBeat,
        onMiss = onMiss,
    )

    @Test
    fun `heartbeats on the thirty second cadence`() = runTest {
        val beats = mutableListOf<Long>()
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { 204 },
            onBeat = { beats += it },
        )
        hb.start()

        advanceTimeBy(29_999L)
        runCurrent()
        assertTrue("no heartbeat before 30 s", beats.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(30_000L), beats)

        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(listOf(30_000L, 60_000L), beats)

        hb.stop()
    }

    @Test
    fun `failures back off and a success resets the cadence`() = runTest {
        val beats = mutableListOf<Long>()
        val misses = mutableListOf<Long>()
        var failing = true
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { if (failing) throw IOException("relay unreachable") else 204 },
            onBeat = { beats += it },
            onMiss = { misses += it },
        )
        hb.start()

        advanceTimeBy(30_000L); runCurrent() // attempt @30s fails -> backoff 60s
        advanceTimeBy(60_000L); runCurrent() // attempt @90s fails -> backoff 120s
        failing = false
        advanceTimeBy(120_000L); runCurrent() // attempt @210s succeeds -> reset 30s
        advanceTimeBy(30_000L); runCurrent() // attempt @240s succeeds

        assertEquals(listOf(30_000L, 90_000L), misses)
        assertEquals(listOf(210_000L, 240_000L), beats)
        hb.stop()
    }

    @Test
    fun `start is idempotent and never creates a duplicate scheduler`() = runTest {
        var attempts = 0
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { attempts++; 204 },
        )

        hb.start()
        hb.start()
        hb.start()

        advanceTimeBy(100_000L)
        runCurrent()

        // Three 30 s intervals fit in 100 s; duplicate schedulers would triple this.
        assertEquals(3, attempts)
        hb.stop()
    }

    @Test
    fun `failure notifies the re-probe callback`() = runTest {
        var failures = 0
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { throw IOException("down") },
            onFailure = { failures++ },
        )
        hb.start()
        advanceTimeBy(30_000L)
        runCurrent()
        assertEquals(1, failures)
        hb.stop()
    }

    @Test
    fun `stop cancels the loop`() = runTest {
        var attempts = 0
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { attempts++; 204 },
        )
        hb.start()
        advanceTimeBy(30_000L); runCurrent()
        assertEquals(1, attempts)
        hb.stop()
        advanceTimeBy(120_000L); runCurrent()
        assertEquals("a stopped heartbeat never fires again", 1, attempts)
    }

    @Test
    fun `heartbeat does not run until the first interval elapses`() = runTest {
        var attempts = 0
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { attempts++; 204 },
        )
        hb.start()
        advanceTimeBy(1L)
        runCurrent()
        assertEquals(0, attempts)
        hb.stop()
    }

    @Test
    fun `backoff is bounded at the maximum`() {
        val backoff = HeartbeatBackoff(baseMs = 30_000L, maxMs = 300_000L)
        assertEquals(30_000L, backoff.currentDelayMs())
        backoff.onFailure(); assertEquals(60_000L, backoff.currentDelayMs())
        backoff.onFailure(); assertEquals(120_000L, backoff.currentDelayMs())
        backoff.onFailure(); assertEquals(240_000L, backoff.currentDelayMs())
        backoff.onFailure(); assertEquals(300_000L, backoff.currentDelayMs())
        backoff.onFailure(); assertEquals("capped", 300_000L, backoff.currentDelayMs())
        backoff.onSuccess(); assertEquals(30_000L, backoff.currentDelayMs())
    }

    @Test
    fun `cancellation never counts as a failure`() = runTest {
        var failures = 0
        var attempts = 0
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { attempts++; delay(10_000L); 204 },
            onFailure = { failures++ },
        )
        hb.start()
        advanceTimeBy(30_000L); runCurrent() // starts the in-flight publish
        hb.stop() // cancels while suspended
        runCurrent()
        assertEquals("cancellation must not be a failure", 0, failures)
    }
}