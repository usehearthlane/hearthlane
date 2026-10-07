package org.hearthlane.ui.locations

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure matrix for the map empty-overlay decision. The whole point is that
 * "only UNKNOWN last-known positions exist" is never conflated with "nothing
 * was ever shared", and that a revealed historical marker is never obscured by
 * an overlay.
 */
class LocationsMapMessageTest {

    @Test
    fun `no devices shows the never-shared message`() {
        assertEquals(
            LocationsMapMessage.NO_DEVICES,
            locationsMapMessage(deviceCount = 0, normalMarkerCount = 0, lastKnownCount = 0, historicalRevealed = false),
        )
    }

    @Test
    fun `devices with no usable position keep the never-shared message`() {
        assertEquals(
            LocationsMapMessage.NO_POSITION,
            locationsMapMessage(deviceCount = 3, normalMarkerCount = 0, lastKnownCount = 0, historicalRevealed = false),
        )
    }

    @Test
    fun `only unknown last-known positions get the last-known message`() {
        assertEquals(
            LocationsMapMessage.LAST_KNOWN_ONLY,
            locationsMapMessage(deviceCount = 2, normalMarkerCount = 0, lastKnownCount = 2, historicalRevealed = false),
        )
    }

    @Test
    fun `normal markers on the map show no overlay`() {
        assertEquals(
            LocationsMapMessage.NONE,
            locationsMapMessage(deviceCount = 2, normalMarkerCount = 1, lastKnownCount = 1, historicalRevealed = false),
        )
    }

    @Test
    fun `a revealed historical marker suppresses the overlay`() {
        assertEquals(
            LocationsMapMessage.NONE,
            locationsMapMessage(deviceCount = 2, normalMarkerCount = 0, lastKnownCount = 2, historicalRevealed = true),
        )
    }

    @Test
    fun `no devices always wins even if reveal state lingers`() {
        assertEquals(
            LocationsMapMessage.NO_DEVICES,
            locationsMapMessage(deviceCount = 0, normalMarkerCount = 0, lastKnownCount = 0, historicalRevealed = true),
        )
    }
}
