package org.hearthlane.location

import kotlinx.coroutines.CoroutineScope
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
 * Deterministic tests for [PresenceHeartbeat]: the network-aware healthy
 * cadence, decoupled retry backoff with reset on success, per-cycle interval
 * re-evaluation and the single-scheduler guarantee. The test scheduler drives
 * the coroutine delays; the heartbeat clock is the same virtual clock, so no
 * real time passes.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PresenceHeartbeatTest {

    private fun heartbeat(
        scope: CoroutineScope,
        nowMs: () -> Long,
        publish: suspend (String) -> Int,
        intervalMs: () -> Long = { PresenceHeartbeat.DEFAULT_INTERVAL_MS },
        backoff: HeartbeatBackoff = HeartbeatBackoff(),
        onBeat: (Long) -> Unit = {},
        onMiss: (Long) -> Unit = {},
        onFailure: () -> Unit = {},
    ) = PresenceHeartbeat(
        publishPresence = publish,
        deviceId = { "d1" },
        scope = scope,
        onFailure = onFailure,
        intervalMs = intervalMs,
        backoff = backoff,
        clockMs = nowMs,
        onBeat = onBeat,
        onMiss = onMiss,
    )

    @Test
    fun `heartbeats on the default sixty second cadence`() = runTest {
        val beats = mutableListOf<Long>()
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { 204 },
            onBeat = { beats += it },
        )
        hb.start()

        advanceTimeBy(59_999L)
        runCurrent()
        assertTrue("no heartbeat before 60 s", beats.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(60_000L), beats)

        advanceTimeBy(60_000L)
        runCurrent()
        assertEquals(listOf(60_000L, 120_000L), beats)

        hb.stop()
    }

    @Test
    fun `a cellular interval delays the next healthy heartbeat`() = runTest {
        val beats = mutableListOf<Long>()
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { 204 },
            intervalMs = { PresenceIntervalPolicy.CELLULAR_INTERVAL_MS },
            onBeat = { beats += it },
        )
        hb.start()

        advanceTimeBy(119_999L)
        runCurrent()
        assertTrue("no heartbeat before the cellular interval", beats.isEmpty())

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(listOf(120_000L), beats)

        hb.stop()
    }

    @Test
    fun `a pre-registration 404 keeps the healthy cadence without success or failure events`() = runTest {
        val attempts = mutableListOf<Long>()
        val beats = mutableListOf<Long>()
        val misses = mutableListOf<Long>()
        var failures = 0
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { attempts += testScheduler.currentTime; 404 },
            intervalMs = { PresenceIntervalPolicy.CELLULAR_INTERVAL_MS },
            onBeat = { beats += it },
            onMiss = { misses += it },
            onFailure = { failures++ },
        )
        hb.start()

        advanceTimeBy(120_000L); runCurrent()
        advanceTimeBy(120_000L); runCurrent()

        assertEquals(listOf(120_000L, 240_000L), attempts)
        assertTrue("a pre-registration 404 is not a success event", beats.isEmpty())
        assertTrue("a pre-registration 404 is not a failure event", misses.isEmpty())
        assertEquals("a pre-registration 404 must not trigger onFailure", 0, failures)
        hb.stop()
    }

    @Test
    fun `a pre-registration 404 after a failure restores the healthy cadence`() = runTest {
        val attempts = mutableListOf<Long>()
        val beats = mutableListOf<Long>()
        val misses = mutableListOf<Long>()
        var failures = 0
        var failing = true
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = {
                attempts += testScheduler.currentTime
                if (failing) throw IOException("relay unreachable") else 404
            },
            intervalMs = { PresenceIntervalPolicy.CELLULAR_INTERVAL_MS },
            onBeat = { beats += it },
            onMiss = { misses += it },
            onFailure = { failures++ },
        )
        hb.start()

        advanceTimeBy(120_000L); runCurrent() // failure -> retry in 60 s
        failing = false
        advanceTimeBy(60_000L); runCurrent()  // pre-registration 404 -> healthy 120 s
        advanceTimeBy(120_000L); runCurrent() // next normal heartbeat

        assertEquals(listOf(120_000L, 180_000L, 300_000L), attempts)
        assertEquals(listOf(120_000L), misses)
        assertTrue("a pre-registration 404 is not a success event", beats.isEmpty())
        assertEquals("only the real failure triggers onFailure", 1, failures)
        hb.stop()
    }

    @Test
    fun `a failure retries from the backoff, not another healthy interval`() = runTest {
        val misses = mutableListOf<Long>()
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { throw IOException("relay unreachable") },
            intervalMs = { PresenceIntervalPolicy.CELLULAR_INTERVAL_MS },
            onMiss = { misses += it },
        )
        hb.start()

        // First attempt at the healthy 120 s, then bounded retries at 30 s, 60 s.
        advanceTimeBy(120_000L); runCurrent()
        advanceTimeBy(60_000L); runCurrent()
        advanceTimeBy(120_000L); runCurrent()

        assertEquals(listOf(120_000L, 180_000L, 300_000L), misses)
        hb.stop()
    }

    @Test
    fun `a success resets the backoff and restores the healthy interval`() = runTest {
        val beats = mutableListOf<Long>()
        val misses = mutableListOf<Long>()
        var failing = true
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { if (failing) throw IOException("relay unreachable") else 204 },
            intervalMs = { PresenceIntervalPolicy.CELLULAR_INTERVAL_MS },
            onBeat = { beats += it },
            onMiss = { misses += it },
        )
        hb.start()

        advanceTimeBy(120_000L); runCurrent() // fails -> retry in 30 s
        advanceTimeBy(60_000L); runCurrent()  // fails -> retry in 60 s
        failing = false
        advanceTimeBy(120_000L); runCurrent() // succeeds @300 s -> healthy 120 s
        advanceTimeBy(120_000L); runCurrent() // succeeds @420 s

        assertEquals(listOf(120_000L, 180_000L), misses)
        assertEquals(listOf(300_000L, 420_000L), beats)
        hb.stop()
    }

    @Test
    fun `network transitions re-evaluate the healthy interval each cycle`() = runTest {
        val beats = mutableListOf<Long>()
        var label: String? = PresenceIntervalPolicy.TRANSPORT_WIFI
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { 204 },
            intervalMs = { PresenceIntervalPolicy.intervalMsFor(label) },
            onBeat = { beats += it },
        )
        hb.start()

        // The label is sampled when the next delay is scheduled (right after
        // each beat), so a transport change applies from the following interval.
        advanceTimeBy(60_000L); runCurrent()  // Wi-Fi beat @60 s -> next 60 s
        label = PresenceIntervalPolicy.TRANSPORT_CELLULAR
        advanceTimeBy(60_000L); runCurrent()  // beat @120 s -> next cellular 120 s
        advanceTimeBy(120_000L); runCurrent() // beat @240 s -> next cellular 120 s
        label = PresenceIntervalPolicy.TRANSPORT_WIFI
        advanceTimeBy(120_000L); runCurrent() // beat @360 s -> next Wi-Fi 60 s
        advanceTimeBy(60_000L); runCurrent()  // beat @420 s

        assertEquals(listOf(60_000L, 120_000L, 240_000L, 360_000L, 420_000L), beats)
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

        advanceTimeBy(180_000L)
        runCurrent()

        // Three 60 s intervals fit in 180 s; duplicate schedulers would triple this.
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
            intervalMs = { 60_000L },
            onFailure = { failures++ },
        )
        hb.start()
        advanceTimeBy(60_000L)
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
            intervalMs = { 60_000L },
        )
        hb.start()
        advanceTimeBy(60_000L); runCurrent()
        assertEquals(1, attempts)
        hb.stop()
        advanceTimeBy(240_000L); runCurrent()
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
    fun `prolonged failures stay bounded by the maximum backoff`() = runTest {
        val misses = mutableListOf<Long>()
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { throw IOException("relay unreachable") },
            intervalMs = { 60_000L },
            backoff = HeartbeatBackoff(baseMs = 30_000L, maxMs = 120_000L),
            onMiss = { misses += it },
        )
        hb.start()

        advanceTimeBy(60_000L); runCurrent()
        advanceTimeBy(60_000L); runCurrent()
        advanceTimeBy(120_000L); runCurrent()
        advanceTimeBy(120_000L); runCurrent()

        // 60 s healthy, then 60 s, 120 s, 120 s retries (capped at maxMs).
        assertEquals(listOf(60_000L, 120_000L, 240_000L, 360_000L), misses)
        hb.stop()
    }

    @Test
    fun `cancellation never counts as a failure`() = runTest {
        var failures = 0
        var attempts = 0
        val hb = heartbeat(
            scope = backgroundScope,
            nowMs = { testScheduler.currentTime },
            publish = { attempts++; delay(10_000L); 204 },
            intervalMs = { 60_000L },
            onFailure = { failures++ },
        )
        hb.start()
        advanceTimeBy(60_000L); runCurrent() // starts the in-flight publish
        hb.stop() // cancels while suspended
        runCurrent()
        assertEquals("cancellation must not be a failure", 0, failures)
    }
}
