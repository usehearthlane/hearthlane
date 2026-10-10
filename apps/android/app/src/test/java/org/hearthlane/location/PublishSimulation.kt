package org.hearthlane.location

import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Deterministic machine-level simulation harness for movement-policy tests.
 *
 * Fixes are pushed through the pure [LocationPublisherMachine] on a test clock
 * and publish results are fed back, so the harness exercises exactly the same
 * decision path as the production actor: fix acceptance, pending replacement,
 * adaptive movement threshold, the 2 s rate limit and baseline advancement.
 *
 * The great-circle distance is a pure Haversine implementation, so no Android
 * location stack or GPS hardware is required.
 */
internal object PublishSimulation {

    internal data class Step(
        val latitude: Double,
        val longitude: Double = 0.0,
        val accuracyMeters: Float = 20f,
        val recordedAt: Long,
        val nowMs: Long,
    )

    internal data class Outcome(
        val decision: PublishDecisionReason?,
        val published: PublishedPosition? = null,
        val distanceMeters: Double? = null,
        val effectiveThresholdMeters: Double? = null,
        val fixDecision: FixDecisionReason? = null,
        val pending: PendingFix? = null,
        val publishAtMs: Long? = null,
    )

    /** Runs [steps] through one machine instance, feeding success on publish. */
    fun run(
        initial: MachineState = MachineState(),
        steps: List<Step>,
    ): List<Outcome> {
        val machine = LocationPublisherMachine(::haversineMeters)
        var state = initial
        val outcomes = mutableListOf<Outcome>()
        for (step in steps) {
            val fix = PositionFix(
                latitude = step.latitude,
                longitude = step.longitude,
                accuracyMeters = step.accuracyMeters,
                recordedAtEpochMs = step.recordedAt,
                ageAtReadMs = 0L,
            )
            val transition = machine.step(state, MachineCommand.Fix(fix), step.nowMs)
            state = transition.state
            val published = transition.actions
                .filterIsInstance<MachineAction.PublishPosition>()
                .singleOrNull()
            if (published != null) {
                state = machine.step(
                    state,
                    MachineCommand.PublishResult(PublishOutcome.SUCCESS, PublishKind.POSITION),
                    step.nowMs,
                ).state
            }
            outcomes += Outcome(
                decision = transition.decision?.reason,
                published = state.lastPublished,
                distanceMeters = transition.decision?.distanceMeters,
                effectiveThresholdMeters = transition.decision?.effectiveThresholdMeters,
                fixDecision = state.lastFixDecision,
                pending = state.pending,
                publishAtMs = if (published != null) step.nowMs else null,
            )
        }
        return outcomes
    }

    /** Runs [steps] but routes every position decision through [route]. */
    fun runWithOutcome(
        initial: MachineState = MachineState(),
        steps: List<Step>,
        route: (PublishDecisionReason) -> PublishOutcome,
    ): List<Outcome> {
        val machine = LocationPublisherMachine(::haversineMeters)
        var state = initial
        val outcomes = mutableListOf<Outcome>()
        for (step in steps) {
            val fix = PositionFix(
                latitude = step.latitude,
                longitude = step.longitude,
                accuracyMeters = step.accuracyMeters,
                recordedAtEpochMs = step.recordedAt,
                ageAtReadMs = 0L,
            )
            val transition = machine.step(state, MachineCommand.Fix(fix), step.nowMs)
            state = transition.state
            var outcome: PublishOutcome? = null
            val published = transition.actions
                .filterIsInstance<MachineAction.PublishPosition>()
                .singleOrNull()
            if (published != null) {
                outcome = route(transition.decision!!.reason)
                state = machine.step(
                    state,
                    MachineCommand.PublishResult(outcome, PublishKind.POSITION),
                    step.nowMs,
                ).state
            }
            outcomes += Outcome(
                decision = transition.decision?.reason,
                published = state.lastPublished,
                distanceMeters = transition.decision?.distanceMeters,
                effectiveThresholdMeters = transition.decision?.effectiveThresholdMeters,
                fixDecision = state.lastFixDecision,
                pending = state.pending,
                publishAtMs = if (outcome == PublishOutcome.SUCCESS) step.nowMs else null,
            )
        }
        return outcomes
    }

    /** Meters advanced at [speedKmh] over [dtMs], along the latitude axis. */
    fun advance(latitude: Double, speedKmh: Double, dtMs: Long): Double =
        latitude + (speedKmh / 3.6) * (dtMs / 1_000.0) / 111_320.0

    /** Published baseline at a fixed position with the given accuracy. */
    fun publishedBaseline(
        latitude: Double,
        longitude: Double = 0.0,
        accuracyMeters: Float = 20f,
        publishedAtMs: Long = 0L,
        recordedAt: Long = 1L,
    ): PublishedPosition = PublishedPosition(
        latitude = latitude,
        longitude = longitude,
        accuracyMeters = accuracyMeters,
        recordedAtEpochMs = recordedAt,
        publishedAtMs = publishedAtMs,
    )

    /** Machine state carrying a published baseline. */
    fun stateWithBaseline(
        baseline: PublishedPosition,
        mode: PublisherMode = PublisherMode.BACKGROUND,
    ): MachineState = MachineState(mode = mode, lastPublished = baseline)

    /** Pure Haversine great-circle distance in meters. */
    fun haversineMeters(a: PositionFix, b: PositionFix): Double =
        abs(haversine(a.latitude, a.longitude, b.latitude, b.longitude))

    internal fun haversine(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val earthRadiusMeters = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val h = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * earthRadiusMeters * asin(sqrt(h))
    }
}