package org.hearthlane.location

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Stationary-device protection tests: a device at rest receiving noisy GPS
 * coordinates must never start publishing because of drift, across a range of
 * realistic accuracies, alternating accuracy, repeated callbacks, small
 * oscillations, brief inaccurate outliers and long stationary periods. Presence
 * heartbeats keep functioning while the position stays locked.
 */
class StationaryDeviceMovementTest {

    private val base = 1.0

    /** Meters along the latitude axis converted to degrees. */
    private fun meters(m: Double) = m / 111_320.0

    private fun step(deltaMeters: Double, accuracy: Float, recordedAt: Long, nowMs: Long) =
        PublishSimulation.Step(
            latitude = base + meters(deltaMeters),
            accuracyMeters = accuracy,
            recordedAt = recordedAt,
            nowMs = nowMs,
        )

    /** Runs a first fix plus [jitter] fixes; returns all outcomes. */
    private fun runStationary(jitter: List<PublishSimulation.Step>): List<PublishSimulation.Outcome> {
        val first = PublishSimulation.Step(base, 0.0, 8f, recordedAt = 1L, nowMs = 0L)
        return PublishSimulation.run(steps = listOf(first) + jitter)
    }

    private fun assertExactOnePositionPublish(outcomes: List<PublishSimulation.Outcome>) {
        // The first fix published the base position.
        assertNotNull("the first fix must publish once", outcomes.first().published)
        assertEquals(base, outcomes.first().published!!.latitude, 0.0)
        // Every later outcome keeps the SAME published baseline: no drift publish.
        for ((i, outcome) in outcomes.withIndex()) {
            if (i == 0) continue
            assertEquals(
                "stationary drift at step $i must never advance the baseline",
                base,
                outcome.published!!.latitude,
                0.0,
            )
        }
    }

    @Test
    fun `accuracy 5 to 10 meters noise never publishes`() {
        val jitter = listOf(
            step(5.5, 5f, recordedAt = 2L, nowMs = 2_000L),
            step(-6.2, 8f, recordedAt = 3L, nowMs = 4_000L),
            step(9.8, 6f, recordedAt = 4L, nowMs = 6_000L),
            step(-10.0, 10f, recordedAt = 5L, nowMs = 8_000L),
            step(4.4, 7f, recordedAt = 6L, nowMs = 10_000L),
        )
        assertExactOnePositionPublish(runStationary(jitter))
    }

    @Test
    fun `accuracy 15 to 20 meters noise never publishes`() {
        val jitter = listOf(
            step(16.5, 15f, recordedAt = 2L, nowMs = 2_000L),
            step(-18.2, 20f, recordedAt = 3L, nowMs = 4_000L),
            step(12.8, 18f, recordedAt = 4L, nowMs = 6_000L),
            step(-20.0, 19f, recordedAt = 5L, nowMs = 8_000L),
        )
        assertExactOnePositionPublish(runStationary(jitter))
    }

    @Test
    fun `accuracy 30 to 40 meters noise never publishes`() {
        val jitter = listOf(
            step(30.5, 30f, recordedAt = 2L, nowMs = 2_000L),
            step(-34.2, 40f, recordedAt = 3L, nowMs = 4_000L),
            step(38.8, 33f, recordedAt = 4L, nowMs = 6_000L),
            step(-40.0, 40f, recordedAt = 5L, nowMs = 8_000L),
        )
        assertExactOnePositionPublish(runStationary(jitter))
    }

    @Test
    fun `alternating accuracy never publishes`() {
        val jitter = listOf(
            step(24.5, 8f, recordedAt = 2L, nowMs = 2_000L),
            step(-32.0, 40f, recordedAt = 3L, nowMs = 4_000L),
            step(12.0, 6f, recordedAt = 4L, nowMs = 6_000L),
            step(-36.5, 35f, recordedAt = 5L, nowMs = 8_000L),
        )
        assertExactOnePositionPublish(runStationary(jitter))
    }

    @Test
    fun `repeated callbacks over half an hour never publish`() {
        val jitter = (1..100).map { i ->
            val delta = if (i % 2 == 0) 7.5 else -9.0
            step(delta, 9f, recordedAt = (i + 1).toLong(), nowMs = i * 18_000L)
        }
        assertExactOnePositionPublish(runStationary(jitter))
    }

    @Test
    fun `small coordinate oscillations never publish`() {
        val jitter = listOf(
            step(2.0, 10f, recordedAt = 2L, nowMs = 2_000L),
            step(-3.0, 10f, recordedAt = 3L, nowMs = 4_000L),
            step(4.0, 10f, recordedAt = 4L, nowMs = 6_000L),
            step(-2.5, 10f, recordedAt = 5L, nowMs = 8_000L),
            step(1.5, 10f, recordedAt = 6L, nowMs = 10_000L),
        )
        assertExactOnePositionPublish(runStationary(jitter))
    }

    @Test
    fun `brief inaccurate outlier never replaces the baseline nor publishes`() {
        val outlierStep = step(150.0, 200f, recordedAt = 2L, nowMs = 2_000L)
        val goodFix = step(-8.0, 10f, recordedAt = 3L, nowMs = 4_000L)
        val outcomes = runStationary(listOf(outlierStep, goodFix))

        val outlier = outcomes[1]
        assertEquals(
            "a 150 m outlier with 200 m accuracy stays below the 400 m threshold",
            PublishDecisionReason.BELOW_MOVEMENT_THRESHOLD,
            outlier.decision,
        )
        assertEquals(400.0, outlier.effectiveThresholdMeters!!, 0.0)
        assertTrue("the outlier never reaches the relay", outlier.published!!.latitude == base)

        assertExactOnePositionPublish(outcomes)
    }

    @Test
    fun `long stationary period with a 300 meter outlier still publishes exactly once`() {
        // A single extreme cell handoff 45 minutes in must not disturb the lock.
        val early = (1..20).map { i -> step(-6.0, 12f, recordedAt = (i + 1).toLong(), nowMs = i * 60_000L) }
        val outlier = step(170.0, 250f, recordedAt = 22L, nowMs = 45 * 60_000L)
        val late = step(9.0, 12f, recordedAt = 23L, nowMs = 46 * 60_000L)
        assertExactOnePositionPublish(runStationary(early + outlier + late))
    }

    @Test
    fun `a stationary device never republishes its position after many ticks`() {
        // Location updates are movement-driven: even after hours of periodic
        // Tick evaluation with no movement, the machine must never produce a
        // time-driven position publish (the legacy 15-minute re-publish is gone).
        val machine = LocationPublisherMachine(PublishSimulation::haversineMeters)
        var state = MachineState()
        val first = machine.step(
            state,
            MachineCommand.Fix(
                PositionFix(base, 0.0, 8f, recordedAtEpochMs = 1L, ageAtReadMs = 0L),
            ),
            nowMs = 0L,
        )
        assertTrue(first.actions.singleOrNull() is MachineAction.PublishPosition)
        state = machine.step(
            first.state,
            MachineCommand.PublishResult(PublishOutcome.SUCCESS),
            nowMs = 0L,
        ).state
        assertEquals(1, state.publishCount)
        assertEquals(1L, state.lastPublished!!.recordedAtEpochMs)

        // Hours of silent Tick evaluation with no new fixes or movement.
        var now = 60_000L
        repeat(8) { i ->
            val tick = machine.step(state, MachineCommand.Tick, nowMs = now)
            assertTrue(
                "tick at ${now / 60_000} min must not republish a locked position",
                tick.actions.isEmpty(),
            )
            state = tick.state
            now += 60 * 60_000L
        }
        assertEquals("the publish count never advances without movement", 1, state.publishCount)
        assertNull("no position pending exists for a locked device", state.pending)
    }
}