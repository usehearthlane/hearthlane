package org.hearthlane.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Deterministic vehicle-movement tests (30 / 60 / 100 km/h): movement below
 * and above the 50 m base threshold, the accuracy-adaptive threshold, the 2 s
 * rate limit, GPS callback delays, network failures/recovery, pending
 * replacement, out-of-order fixes and baseline advancement after success. All
 * run against the pure publish machine with a Haversine distance — no GPS
 * hardware required.
 */
class VehicleMovementTest {

    private val base = 1.0
    private val speeds = listOf(30.0, 60.0, 100.0)

    private fun step(
        latitude: Double,
        recordedAt: Long,
        nowMs: Long,
        accuracy: Float = 10f,
    ) = PublishSimulation.Step(latitude, 0.0, accuracy, recordedAt, nowMs)

    /** Simulates a drive: an initial fix plus fixes every [intervalMs]. */
    private fun drive(
        speedKmh: Double,
        accuracyMeters: Float = 10f,
        intervalMs: Long = 2_000L,
        durationMs: Long = 120_000L,
    ): List<PublishSimulation.Outcome> {
        val steps = mutableListOf(
            PublishSimulation.Step(base, 0.0, accuracyMeters, recordedAt = 1L, nowMs = 0L),
        )
        var lat = base
        var t = 0L
        while (t + intervalMs <= durationMs) {
            t += intervalMs
            lat = PublishSimulation.advance(lat, speedKmh, intervalMs)
            steps += PublishSimulation.Step(lat, 0.0, accuracyMeters, recordedAt = t + 1L, nowMs = t)
        }
        return PublishSimulation.run(steps = steps)
    }

    /** Monotonic times of each successful position publish. */
    private fun publishTimes(outcomes: List<PublishSimulation.Outcome>): List<Long> =
        outcomes.mapNotNull { it.publishAtMs }

    /** Published baseline right after each successful position publish. */
    private fun publishedPositions(outcomes: List<PublishSimulation.Outcome>): List<PublishedPosition> =
        outcomes.filter { it.publishAtMs != null }.map { it.published!! }

    // ------------------------------------------- BELOW / ABOVE THRESHOLD

    @Test
    fun `movement below fifty meters is skipped at every speed`() {
        // The interval is already satisfied (last success long ago); only the
        // movement magnitude decides. Deltas stay below the 50 m base.
        val cases = listOf(
            30.0 to 5_000L, // 41.7 m
            60.0 to 2_000L, // 33.3 m
            100.0 to 1_000L, // 27.8 m
        )
        for ((speed, dtMs) in cases) {
            val lat = PublishSimulation.advance(base, speed, dtMs)
            val outcomes = PublishSimulation.run(
                initial = PublishSimulation.stateWithBaseline(
                    PublishSimulation.publishedBaseline(base, accuracyMeters = 10f, recordedAt = 1L),
                ),
                steps = listOf(step(lat, recordedAt = 2L, nowMs = 60_000L)),
            )
            assertEquals("$speed km/h below 50 m", PublishDecisionReason.BELOW_MOVEMENT_THRESHOLD, outcomes[0].decision)
            assertEquals("the baseline must not advance", base, outcomes[0].published!!.latitude, 0.0)
        }
    }

    @Test
    fun `movement above fifty meters publishes at every speed`() {
        val cases = listOf(
            30.0 to 7_000L, // 58.3 m
            60.0 to 4_000L, // 66.7 m
            100.0 to 2_000L, // 55.6 m
        )
        for ((speed, dtMs) in cases) {
            val lat = PublishSimulation.advance(base, speed, dtMs)
            val outcomes = PublishSimulation.run(
                initial = PublishSimulation.stateWithBaseline(
                    PublishSimulation.publishedBaseline(base, accuracyMeters = 10f, recordedAt = 1L),
                ),
                steps = listOf(step(lat, recordedAt = 2L, nowMs = 60_000L)),
            )
            assertEquals("$speed km/h above 50 m", PublishDecisionReason.MOVEMENT, outcomes[0].decision)
            assertEquals("the new position was published", lat, outcomes[0].published!!.latitude, 0.0)
        }
    }

    // -------------------------------------------------- SPEED DRIVES

    @Test
    fun `30 km per hour drive republishes movement responsively within the rate limit`() =
        assertResponsiveDrive(30.0)

    @Test
    fun `60 km per hour drive republishes movement responsively within the rate limit`() =
        assertResponsiveDrive(60.0)

    @Test
    fun `100 km per hour drive republishes movement responsively within the rate limit`() =
        assertResponsiveDrive(100.0)

    private fun assertResponsiveDrive(speedKmh: Double) {
        val outcomes = drive(speedKmh)
        val times = publishTimes(outcomes)

        assertTrue("the first fix publishes", times.isNotEmpty())
        assertTrue("a moving vehicle must publish again", times.size > 1)
        assertTrue(
            "the first re-publish must happen far before the old 30 s restriction",
            times[1] <= 10_000L,
        )
        // 2 s minimum interval is a floor, never a periodic cadence.
        times.zipWithNext().forEach { (a, b) ->
            assertTrue("publish rate limited to 2 s", b - a >= 2_000L - 1L)
        }
        // Every republished position advanced past the 50 m base from the
        // previous published baseline.
        val positions = publishedPositions(outcomes)
        positions.zipWithNext().forEach { (a, b) ->
            val moved = kotlin.math.abs(
                PublishSimulation.haversine(a.latitude, a.longitude, b.latitude, b.longitude),
            )
            assertTrue("each re-publish advances beyond 50 m", moved >= 49.9)
        }
    }

    @Test
    fun `the movement reference stays on the latest published position`() {
        // The published baseline is ~55.6 m from the origin and was published
        // 58 s ago (rate limit satisfied). A fix at ~83.3 m from the ORIGIN is
        // only ~27.8 m from the published baseline: displacement must be
        // measured against the last published position, not the origin.
        val baselineLat = PublishSimulation.advance(base, 100.0, 2_000L)
        val lat83 = PublishSimulation.advance(base, 100.0, 3_000L)
        val outcomes = PublishSimulation.run(
            initial = PublishSimulation.stateWithBaseline(
                PublishSimulation.publishedBaseline(baselineLat, accuracyMeters = 10f, recordedAt = 2L)
                    .copy(publishedAtMs = 58_000L),
            ),
            steps = listOf(step(lat83, recordedAt = 3L, nowMs = 60_000L)),
        )
        assertEquals(PublishDecisionReason.BELOW_MOVEMENT_THRESHOLD, outcomes[0].decision)
        assertEquals(
            "no re-publish: the reference is the last published position",
            baselineLat,
            outcomes[0].published!!.latitude,
            0.0,
        )
    }

    // ------------------------------------------------- ACCURACY ADAPTIVE

    @Test
    fun `higher vehicle accuracy widens the effective threshold`() {
        // 30 m accuracy -> effective threshold 60 m. 55.6 m moved at 100 km/h
        // is inside the two error circles, so it must not publish...
        val lat55 = PublishSimulation.advance(base, 100.0, 2_000L)
        val below = PublishSimulation.run(
            initial = PublishSimulation.stateWithBaseline(published(accuracy = 30f)),
            steps = listOf(step(lat55, recordedAt = 2L, nowMs = 3_000L, accuracy = 30f)),
        )
        assertEquals("55.6 m with a 30 m accuracy stays below 60 m", PublishDecisionReason.BELOW_MOVEMENT_THRESHOLD, below[0].decision)

        // ...and 69.4 m moved does clear the 60 m effective threshold.
        val lat69 = PublishSimulation.advance(base, 100.0, 2_500L)
        val over = PublishSimulation.run(
            initial = PublishSimulation.stateWithBaseline(published(accuracy = 30f)),
            steps = listOf(step(lat69, recordedAt = 2L, nowMs = 3_000L, accuracy = 30f)),
        )
        assertEquals("69.4 m clears the 60 m effective threshold", PublishDecisionReason.MOVEMENT, over[0].decision)
    }

    private fun published(accuracy: Float) = PublishSimulation.publishedBaseline(base, accuracyMeters = accuracy)

    // ------------------------------------------------- GPS CALLBACK DELAY

    @Test
    fun `delayed gps callbacks publish when movement exceeds the threshold`() {
        // Baseline at t=0; a 5 s gap (no intermediate callbacks), then another.
        val outcomes = PublishSimulation.run(
            steps = listOf(
                PublishSimulation.Step(base, 0.0, 10f, recordedAt = 1L, nowMs = 0L),
                step(PublishSimulation.advance(base, 100.0, 5_000L), recordedAt = 2L, nowMs = 5_000L),
                step(
                    PublishSimulation.advance(PublishSimulation.advance(base, 100.0, 5_000L), 100.0, 5_000L),
                    recordedAt = 3L,
                    nowMs = 10_000L,
                ),
            ),
        )
        assertEquals("two delayed callbacks both publish", listOf(0L, 5_000L, 10_000L), publishTimes(outcomes))
    }

    // ------------------------------------------- 2 S MINIMUM INTERVAL

    @Test
    fun `a movement fix inside the two second window is rate limited then published`() {
        val lat55 = PublishSimulation.advance(base, 100.0, 2_000L)
        val lat111 = PublishSimulation.advance(base, 100.0, 4_000L)
        val baseline = PublishSimulation.stateWithBaseline(published(accuracy = 10f).copy(publishedAtMs = 59_000L))
        val outcomes = PublishSimulation.run(
            initial = baseline,
            steps = listOf(
                step(lat55, recordedAt = 2L, nowMs = 60_000L),
                step(lat111, recordedAt = 3L, nowMs = 62_000L),
            ),
        )
        assertEquals("55.6 m within 1 s of the last publish is rate limited", PublishDecisionReason.MIN_INTERVAL, outcomes[0].decision)
        assertEquals("the pending fix is republished once the window passed", PublishDecisionReason.MOVEMENT, outcomes[1].decision)
        assertEquals("the second fix became the new baseline", lat111, outcomes[1].published!!.latitude, 0.0)
    }

    // ----------------------------------------------- NETWORK FAILURE

    @Test
    fun `a failed network request never advances the published baseline`() {
        val lat = PublishSimulation.advance(base, 60.0, 4_000L)
        val outcomes = PublishSimulation.runWithOutcome(
            initial = PublishSimulation.stateWithBaseline(published(accuracy = 10f)),
            steps = listOf(step(lat, recordedAt = 2L, nowMs = 4_000L)),
            route = { PublishOutcome.FAILURE },
        )
        assertEquals(PublishDecisionReason.MOVEMENT, outcomes[0].decision)
        assertEquals("failure must not advance the baseline", base, outcomes[0].published!!.latitude, 0.0)
        assertNotNull("the failed fix stays pending for the retry", outcomes[0].pending)
    }

    @Test
    fun `recovery republishes only the newest pending after the backoff expires`() {
        val machine = LocationPublisherMachine(PublishSimulation::haversineMeters)
        var state = PublishSimulation.stateWithBaseline(published(accuracy = 10f))

        // Fix A at t=4 s (60 km/h, ~67 m) publishes -> FAILURE.
        val latA = PublishSimulation.advance(base, 60.0, 4_000L)
        val fail = machine.step(
            state,
            MachineCommand.Fix(PositionFix(latA, 0.0, 10f, recordedAtEpochMs = 2L, ageAtReadMs = 0L)),
            nowMs = 4_000L,
        )
        assertEquals(PublishDecisionReason.MOVEMENT, fail.decision?.reason)
        state = machine.step(
            fail.state,
            MachineCommand.PublishResult(PublishOutcome.FAILURE, PublishKind.POSITION),
            nowMs = 4_000L,
        ).state

        // A newer fix B during the backoff replaces the pending (never a retry,
        // never a duplicate).
        val latB = PublishSimulation.advance(base, 60.0, 10_000L)
        val during = machine.step(
            state,
            MachineCommand.Fix(PositionFix(latB, 0.0, 10f, recordedAtEpochMs = 3L, ageAtReadMs = 0L)),
            nowMs = 10_000L,
        )
        assertEquals("still inside the backoff window", PublishDecisionReason.BACKOFF, during.decision?.reason)
        assertEquals("the newest fix replaced the pending", latB, during.state.pending!!.fix.latitude, 0.0)

        // Backoff expiry (t=64 s): the newest pending is republished ONCE.
        val retry = machine.step(during.state, MachineCommand.Tick, nowMs = 64_000L)
        assertEquals(PublishDecisionReason.MOVEMENT, retry.decision?.reason)
        val actions = retry.actions.filterIsInstance<MachineAction.PublishPosition>()
        assertEquals("exactly one position publish on recovery", 1, actions.size)

        state = machine.step(
            retry.state,
            MachineCommand.PublishResult(PublishOutcome.SUCCESS, PublishKind.POSITION),
            nowMs = 64_000L,
        ).state
        assertEquals("only the newest fix is stored", latB, state.lastPublished!!.latitude, 0.0)
        assertEquals(3L, state.lastPublished!!.recordedAtEpochMs)
        assertNull("the pending is cleared after success", state.pending)
        assertEquals(0, state.consecutiveFailures)
        assertNull(state.backoffUntilMs)
    }

    // ------------------------------------------------- OUT-OF-ORDER

    @Test
    fun `an out of order fix is rejected locally and never published`() {
        val baseline = PublishSimulation.publishedBaseline(base, recordedAt = 100L)
        val outcomes = PublishSimulation.run(
            initial = PublishSimulation.stateWithBaseline(baseline),
            steps = listOf(
                step(PublishSimulation.advance(base, 100.0, 6_000L), recordedAt = 50L, nowMs = 60_000L),
            ),
        )
        assertEquals(FixDecisionReason.REJECTED_ORDERING, outcomes[0].fixDecision)
        assertNull("an out-of-order fix never becomes pending", outcomes[0].pending)
        assertNull("an out-of-order fix never publishes", outcomes[0].publishAtMs)
        assertEquals("the published baseline is untouched", base, outcomes[0].published!!.latitude, 0.0)
    }
}