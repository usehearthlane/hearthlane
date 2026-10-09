package org.hearthlane.ui.locations

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Pure matrix for the map empty-overlay decision. "Only UNKNOWN last-known
 * positions exist" is never conflated with "nothing was ever shared"; when
 * last-known markers are plotted the presenter shows a compact hint instead of
 * a full-screen message, and normal markers always win the overlay decision.
 */
class LocationsMapMessageTest {

    @Test
    fun `no devices shows the never-shared message`() {
        assertEquals(
            LocationsMapMessage.NO_DEVICES,
            locationsMapMessage(deviceCount = 0, normalMarkerCount = 0, lastKnownCount = 0),
        )
    }

    @Test
    fun `devices with no usable position keep the never-shared message`() {
        assertEquals(
            LocationsMapMessage.NO_POSITION,
            locationsMapMessage(deviceCount = 3, normalMarkerCount = 0, lastKnownCount = 0),
        )
    }

    @Test
    fun `only unknown last-known positions get the last-known message`() {
        assertEquals(
            LocationsMapMessage.LAST_KNOWN_ONLY,
            locationsMapMessage(deviceCount = 2, normalMarkerCount = 0, lastKnownCount = 2),
        )
    }

    @Test
    fun `normal markers on the map show no overlay even with last-known markers`() {
        assertEquals(
            LocationsMapMessage.NONE,
            locationsMapMessage(deviceCount = 2, normalMarkerCount = 1, lastKnownCount = 1),
        )
    }

    @Test
    fun `no devices always wins`() {
        assertEquals(
            LocationsMapMessage.NO_DEVICES,
            locationsMapMessage(deviceCount = 0, normalMarkerCount = 0, lastKnownCount = 0),
        )
    }
}
