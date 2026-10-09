package org.hearthlane.ui.locations

import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.location.DeviceMarker
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Initial camera behavior: historical (UNKNOWN) markers are included in the
 * first auto-fit alongside normal markers, single/zero-marker cases are safe,
 * and the auto-fit never runs again after the first frame so periodic polls
 * cannot override user gestures.
 */
class LocationsMapTargetsTest {

    private fun marker(id: String, freshness: PositionFreshness = PositionFreshness.AVAILABLE) =
        DeviceMarker(
            deviceId = id,
            label = id,
            latitude = 1.0,
            longitude = 2.0,
            accuracyMeters = 10f,
            freshness = freshness,
        )

    @Test
    fun `initial bounds include normal and historical markers combined`() {
        val targets = initialCameraTargets(
            devices = listOf(marker("a")),
            lastKnownMarkers = listOf(
                marker("b", PositionFreshness.UNKNOWN),
                marker("c", PositionFreshness.UNKNOWN),
            ),
        )

        assertEquals(listOf("a", "b", "c"), targets.map { it.deviceId })
    }

    @Test
    fun `historical-only maps still produce an initial fit`() {
        val targets = initialCameraTargets(emptyList(), listOf(marker("h", PositionFreshness.UNKNOWN)))

        assertEquals(listOf("h"), targets.map { it.deviceId })
    }

    @Test
    fun `a device is never double-counted in the initial fit`() {
        val targets = initialCameraTargets(
            devices = listOf(marker("a")),
            lastKnownMarkers = listOf(marker("a")),
        )

        assertEquals(listOf("a"), targets.map { it.deviceId })
    }

    @Test
    fun `auto-fit runs once for the first markers`() {
        assertTrue(shouldAutoFit(alreadyCentered = false, targetCount = 1))
        assertTrue(shouldAutoFit(alreadyCentered = false, targetCount = 3))
        assertFalse("after the first fit the camera must stay put", shouldAutoFit(alreadyCentered = true, targetCount = 3))
    }

    @Test
    fun `auto-fit never runs with no markers`() {
        assertFalse(shouldAutoFit(alreadyCentered = false, targetCount = 0))
    }
}