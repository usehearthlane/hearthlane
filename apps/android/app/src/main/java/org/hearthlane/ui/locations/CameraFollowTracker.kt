package org.hearthlane.ui.locations

import org.hearthlane.location.DeviceMarker
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Decides when the camera must animate to a followed device's position.
 *
 * The tracker keeps the last animated coordinates and returns a follow target
 * only when the coordinates genuinely changed. Heartbeats re-publish the same
 * stored coordinates, presence-only and freshness-only re-classifications never
 * change them, so they never move the camera. If several positions arrive, the
 * most recent one simply becomes the next animation target (the map animation
 * supersedes the previous one — no queued replays).
 */
internal class CameraFollowTracker(
    private val minMoveMeters: Double = FOLLOW_MIN_MOVE_METERS,
    private val distanceMeters: (DeviceMarker, DeviceMarker) -> Double = ::haversineMeters,
) {

    private var lastAnimated: DeviceMarker? = null

    /** Seeds the tracker with the current position without animating (e.g. when
     *  the follow target is activated, so the selection's own centering is not
     *  repeated). */
    fun seed(current: DeviceMarker?) {
        lastAnimated = current
    }

    /**
     * Returns the latest marker to animate to, or null when the coordinates did
     * not move (or when there is no current marker).
     */
    fun targetFor(latest: DeviceMarker?): DeviceMarker? {
        if (latest == null) return null
        val previous = lastAnimated
        lastAnimated = latest
        if (previous == null) return latest
        return if (distanceMeters(previous, latest) >= minMoveMeters) latest else null
    }

    fun reset() {
        lastAnimated = null
    }

    private companion object {
        /** Smallest real displacement that justifies a camera move. */
        const val FOLLOW_MIN_MOVE_METERS = 1.0
    }
}

/** Great-circle distance in meters (pure Kotlin; deterministic in JVM tests). */
internal fun haversineMeters(a: DeviceMarker, b: DeviceMarker): Double {
    val earthRadiusM = 6_371_000.0
    val dLat = Math.toRadians(b.latitude - a.latitude)
    val dLon = Math.toRadians(b.longitude - a.longitude)
    val lat1 = Math.toRadians(a.latitude)
    val lat2 = Math.toRadians(b.longitude)
    val h = sin(dLat / 2) * sin(dLat / 2) +
        cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * earthRadiusM * asin(sqrt(h.coerceIn(0.0, 1.0)))
}