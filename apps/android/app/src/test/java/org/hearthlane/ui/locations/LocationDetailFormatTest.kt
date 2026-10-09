package org.hearthlane.ui.locations

import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.PresenceFreshness
import org.hearthlane.location.DeviceLocationState
import org.hearthlane.location.DeviceMarker
import org.hearthlane.location.PositionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the Locations detail formatting: the accuracy-circle decision, the
 * coordinate/accuracy labels and the clipboard text, all pure and locale-safe.
 * Position and presence are independent inputs.
 */
class LocationDetailFormatTest {

    private fun device(
        deviceId: String = "d1",
        freshness: PositionFreshness = PositionFreshness.AVAILABLE,
        accuracy: Float = 18.4f,
        latitude: Double = -23.550520,
        longitude: Double = -46.633308,
        presence: PresenceFreshness = PresenceFreshness.RECENT,
    ) = DeviceLocationState(
        deviceId = deviceId,
        label = "Hall",
        position = PositionState.Known(
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = accuracy,
            recordedAtEpochMs = 1_700_000_000_000L,
            freshness = freshness,
        ),
        publishedAtEpochMs = 1_700_000_000_500L,
        presence = presence,
    )

    private fun noPosition(presence: PresenceFreshness = PresenceFreshness.UNKNOWN) = DeviceLocationState(
        deviceId = "d1",
        label = "Hall",
        position = PositionState.None,
        publishedAtEpochMs = null,
        presence = presence,
    )

    private fun marker(
        deviceId: String = "d1",
        freshness: PositionFreshness = PositionFreshness.AVAILABLE,
        accuracy: Float = 18.4f,
    ) = DeviceMarker(
        deviceId = deviceId,
        label = "Hall",
        latitude = -23.550520,
        longitude = -46.633308,
        accuracyMeters = accuracy,
        freshness = freshness,
    )

    @Test
    fun `positive accuracy yields a circle`() {
        assertTrue(shouldShowAccuracyCircle(18.4f))
    }

    @Test
    fun `null accuracy yields no circle`() {
        assertFalse(shouldShowAccuracyCircle(null))
    }

    @Test
    fun `zero accuracy yields no circle`() {
        assertFalse(shouldShowAccuracyCircle(0f))
    }

    @Test
    fun `negative accuracy yields no circle`() {
        assertFalse(shouldShowAccuracyCircle(-5f))
    }

    @Test
    fun `NaN accuracy yields no circle`() {
        assertFalse(shouldShowAccuracyCircle(Float.NaN))
    }

    @Test
    fun `infinite accuracy yields no circle`() {
        assertFalse(shouldShowAccuracyCircle(Float.POSITIVE_INFINITY))
    }

    @Test
    fun `accuracy label rounds to whole meters`() {
        assertEquals("±18 m", formatAccuracy(18.4f))
        assertEquals("±31 m", formatAccuracy(30.6f))
    }

    @Test
    fun `accuracy label is null for missing or invalid accuracy`() {
        assertNull(formatAccuracy(null))
        assertNull(formatAccuracy(0f))
        assertNull(formatAccuracy(-1f))
        assertNull(formatAccuracy(Float.NaN))
    }

    @Test
    fun `coordinates are formatted with six decimals using a dot`() {
        assertEquals("-23.550520,-46.633308", formatCoordinates(-23.550520, -46.633308))
        assertEquals("0.000000,0.000000", formatCoordinates(0.0, 0.0))
    }

    @Test
    fun `clipboard text is exactly lat comma lon without extra space`() {
        val text = copyCoordinatesText(-23.550520, -46.633308)
        assertEquals("-23.550520,-46.633308", text)
        assertFalse(text.contains(' '))
    }

    @Test
    fun `available device exposes coordinates accuracy and copy`() {
        val detail = buildDeviceDetail(device(freshness = PositionFreshness.AVAILABLE))

        assertEquals(PositionFreshness.AVAILABLE, detail.positionFreshness)
        assertEquals("-23.550520,-46.633308", detail.coordinates)
        assertEquals("±18 m", detail.accuracyLabel)
        assertTrue(detail.canCopy)
        assertTrue(detail.showAccuracyCircle)
    }

    @Test
    fun `stale device keeps its last known location but stays stale`() {
        val detail = buildDeviceDetail(device(freshness = PositionFreshness.STALE))

        assertEquals("a stale position must not be upgraded by accuracy", PositionFreshness.STALE, detail.positionFreshness)
        assertEquals("-23.550520,-46.633308", detail.coordinates)
        assertTrue(detail.canCopy)
        assertTrue(detail.showAccuracyCircle)
    }

    @Test
    fun `unknown device preserves the last known location but no circle`() {
        val detail = buildDeviceDetail(device(freshness = PositionFreshness.UNKNOWN))

        assertEquals(PositionFreshness.UNKNOWN, detail.positionFreshness)
        assertEquals("an UNKNOWN position keeps the last known coordinates", "-23.550520,-46.633308", detail.coordinates)
        assertTrue(detail.canCopy)
        assertFalse("an UNKNOWN position must not draw a current accuracy circle", detail.showAccuracyCircle)
    }

    @Test
    fun `no-position device offers no coordinates and no copy`() {
        val detail = buildDeviceDetail(noPosition(presence = PresenceFreshness.RECENT))

        assertNull(detail.positionFreshness)
        assertNull("a device with no position must not invent coordinates", detail.coordinates)
        assertFalse("copy must be disabled without a location", detail.canCopy)
        assertEquals(PresenceFreshness.RECENT, detail.presence)
    }

    @Test
    fun `presence is carried independently of the position`() {
        val detail = buildDeviceDetail(
            device(freshness = PositionFreshness.UNKNOWN, presence = PresenceFreshness.OLD),
        )

        assertEquals(PositionFreshness.UNKNOWN, detail.positionFreshness)
        assertEquals(PresenceFreshness.OLD, detail.presence)
    }

    @Test
    fun `invalid accuracy on a marker yields unavailable precision and no circle`() {
        val detail = buildDeviceDetail(device(accuracy = Float.NaN))

        assertNull(detail.accuracyLabel)
        assertFalse(detail.showAccuracyCircle)
        assertEquals("-23.550520,-46.633308", detail.coordinates)
    }

    // ---- Accuracy circle planning (independent of selection/details) ----

    @Test
    fun `available device with valid accuracy warrants a circle`() {
        val devices = listOf(marker(accuracy = 18.4f))

        assertEquals(listOf("d1"), devicesWithAccuracyCircle(devices).map { it.deviceId })
    }

    @Test
    fun `a circle is planned regardless of selection`() {
        val devices = listOf(marker(deviceId = "d1", accuracy = 12f), marker(deviceId = "d2", accuracy = 30f))

        assertEquals(setOf("d1", "d2"), devicesWithAccuracyCircle(devices).map { it.deviceId }.toSet())
    }

    @Test
    fun `closing details never removes a circle`() {
        val devices = listOf(marker(accuracy = 18.4f))

        val first = planAccuracyCircles(previousWanted = emptySet(), devices = devices)
        assertEquals(listOf("d1"), first.toCreate.map { it.deviceId })
        val afterClosingDetails = planAccuracyCircles(previousWanted = first.toCreate.map { it.deviceId }.toSet(), devices = devices)
        assertEquals("a repeated poll after closing details must not recreate circles", emptyList<DeviceMarker>(), afterClosingDetails.toCreate)
    }

    @Test
    fun `switching selection keeps both devices circles`() {
        val devices = listOf(marker(deviceId = "d1", accuracy = 12f), marker(deviceId = "d2", accuracy = 30f))

        val plan = planAccuracyCircles(emptySet(), devices)

        assertEquals("both devices keep their circles regardless of selection", setOf("d1", "d2"), (plan.toCreate.map { it.deviceId }).toSet())
    }

    @Test
    fun `selection only affects visual emphasis not circle existence`() {
        val devices = listOf(marker(deviceId = "d1", accuracy = 12f), marker(deviceId = "d2", accuracy = 30f))
        val plan = planAccuracyCircles(emptySet(), devices)

        assertEquals(setOf("d1", "d2"), devicesWithAccuracyCircle(devices).map { it.deviceId }.toSet())
        assertTrue(plan.toRemove.isEmpty())
    }

    @Test
    fun `invalid accuracy yields no circle`() {
        val devices = listOf(marker(accuracy = 0f), marker(deviceId = "d2", accuracy = Float.NaN))

        assertTrue(devicesWithAccuracyCircle(devices).isEmpty())
    }

    @Test
    fun `stale device keeps its last accuracy circle`() {
        val devices = listOf(marker(freshness = PositionFreshness.STALE, accuracy = 18.4f))

        assertEquals(listOf("d1"), devicesWithAccuracyCircle(devices).map { it.deviceId })
    }

    // ---- Navigation (external app destination) ----

    @Test
    fun `navigation uri uses the selected coordinates as destination`() {
        assertEquals(
            "geo:-23.55052,-46.633308?q=-23.55052,-46.633308",
            navigationUriString(-23.55052, -46.633308),
        )
    }

    @Test
    fun `available coordinates support navigation`() {
        val detail = buildDeviceDetail(device(freshness = PositionFreshness.AVAILABLE))
        assertTrue(detail.canNavigate)
        assertEquals(-23.550520, detail.latitude ?: -1.0, 0.0)
        assertEquals(-46.633308, detail.longitude ?: -1.0, 0.0)
    }

    @Test
    fun `stale coordinates support navigation`() {
        val detail = buildDeviceDetail(device(freshness = PositionFreshness.STALE))
        assertTrue(detail.canNavigate)
    }

    @Test
    fun `unknown historical coordinates support navigation`() {
        val detail = buildDeviceDetail(device(freshness = PositionFreshness.UNKNOWN))
        assertTrue(detail.canNavigate)
    }

    @Test
    fun `no-position device does not support navigation`() {
        val detail = buildDeviceDetail(noPosition(presence = PresenceFreshness.RECENT))
        assertFalse(detail.canNavigate)
        assertNull(detail.latitude)
        assertNull(detail.longitude)
    }

    @Test
    fun `invalid coordinates are rejected for navigation`() {
        assertFalse(isValidNavigationLatitude(Double.NaN))
        assertFalse(isValidNavigationLatitude(null))
        assertFalse(isValidNavigationLatitude(91.0))
        assertFalse(isValidNavigationLatitude(-91.0))
        assertFalse(isValidNavigationLongitude(Double.NaN))
        assertFalse(isValidNavigationLongitude(null))
        assertFalse(isValidNavigationLongitude(181.0))
        assertTrue(isValidNavigationLatitude(0.0))
        assertTrue(isValidNavigationLongitude(-180.0))
    }

    @Test
    fun `removing a device removes its circle from the plan`() {
        val previous = setOf("d1", "d2")
        val devices = listOf(marker(deviceId = "d1", accuracy = 12f))

        val plan = planAccuracyCircles(previous, devices)

        assertEquals(setOf("d2"), plan.toRemove)
        assertEquals(listOf("d1"), plan.toUpdate.map { it.deviceId })
    }

    @Test
    fun `successive identical polls never accumulate circles`() {
        val devices = listOf(marker(deviceId = "d1", accuracy = 12f), marker(deviceId = "d2", accuracy = 30f))
        val first = planAccuracyCircles(emptySet(), devices)

        val second = planAccuracyCircles(first.toCreate.map { it.deviceId }.toSet(), devices)

        assertEquals("no new polygons on a repeated poll", emptyList<DeviceMarker>(), second.toCreate)
        assertEquals("no removals on a repeated poll", emptySet<String>(), second.toRemove)
        assertEquals(setOf("d1", "d2"), second.toUpdate.map { it.deviceId }.toSet())
    }
}
