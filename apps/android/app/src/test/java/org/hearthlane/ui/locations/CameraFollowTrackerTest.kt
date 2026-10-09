package org.hearthlane.ui.locations

import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.location.DeviceMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * Camera follow decisions: the camera moves only when coordinates genuinely
 * change; heartbeats, presence/freshness-only and metadata changes never do;
 * the latest position wins; activation seeding avoids redundant animations.
 */
class CameraFollowTrackerTest {

    private fun marker(
        lat: Double,
        lon: Double,
        freshness: PositionFreshness = PositionFreshness.AVAILABLE,
        accuracy: Float = 15f,
    ) = DeviceMarker(
        deviceId = "d1",
        label = "D1",
        latitude = lat,
        longitude = lon,
        accuracyMeters = accuracy,
        freshness = freshness,
    )

    // ~111 km per degree of latitude; deterministic without Android Location.
    private val seamDistance: (DeviceMarker, DeviceMarker) -> Double = { a, b ->
        abs(a.latitude - b.latitude) * 111_320.0 + abs(a.longitude - b.longitude) * 111_320.0
    }

    private fun tracker() = CameraFollowTracker(minMoveMeters = 1.0, distanceMeters = seamDistance)

    @Test
    fun `new coordinates trigger a follow target`() {
        val t = tracker()
        val first = marker(0.0, 0.0)
        val second = marker(0.0001, 0.0)

        assertEquals(first, t.targetFor(first))
        assertEquals(second, t.targetFor(second))
    }

    @Test
    fun `unchanged coordinates do not move the camera`() {
        val t = tracker()
        val position = marker(0.0, 0.0)

        assertTrue(t.targetFor(position) != null)
        assertNull(t.targetFor(marker(0.0, 0.0)))
    }

    @Test
    fun `presence and freshness only changes do not move the camera`() {
        val t = tracker()
        val current = marker(0.0, 0.0, PositionFreshness.AVAILABLE, accuracy = 10f)

        assertTrue(t.targetFor(current) != null)
        // Same coordinates: different freshness, accuracy and accuracy-style
        // metadata are never reasons to move the camera.
        assertNull(t.targetFor(marker(0.0, 0.0, PositionFreshness.STALE, accuracy = 5f)))
        assertNull(t.targetFor(marker(0.0, 0.0, PositionFreshness.UNKNOWN, accuracy = 90f)))
    }

    @Test
    fun `latest position wins during overlapping updates`() {
        val t = tracker()
        t.targetFor(marker(0.0, 0.0))
        val second = marker(0.0002, 0.0)
        val third = marker(0.0004, 0.0)

        assertEquals(second, t.targetFor(second))
        assertEquals(third, t.targetFor(third))
    }

    @Test
    fun `sub threshold movement does not animate`() {
        val t = tracker()
        t.targetFor(marker(0.0, 0.0))

        // ~0.1 m of apparent jitter must not drift the camera.
        assertNull(t.targetFor(marker(0.000001, 0.0)))
    }

    @Test
    fun `activating follow via seed suppresses the immediate redundant animation`() {
        val t = tracker()
        val current = marker(0.0, 0.0)
        t.seed(current)

        assertNull(t.targetFor(current))
    }

    @Test
    fun `historical device is followed and tracked`() {
        val t = tracker()
        val past = marker(0.0, 0.0, PositionFreshness.UNKNOWN)
        val moved = marker(0.0003, 0.0, PositionFreshness.UNKNOWN)

        assertEquals(past, t.targetFor(past))
        assertEquals(moved, t.targetFor(moved))
    }
}