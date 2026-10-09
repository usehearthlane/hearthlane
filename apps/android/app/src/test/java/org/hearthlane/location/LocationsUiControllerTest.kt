package org.hearthlane.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for [LocationsUiController]: a single selection state shared by the
 * selector and the map markers, and focus requests emitted only for devices
 * that actually have coordinates.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LocationsUiControllerTest {

    @Test
    fun `selecting a device updates the selected id`() = runTest {
        val controller = LocationsUiController(backgroundScope)

        controller.selectDevice("d1", hasCoordinates = true)

        assertEquals("d1", controller.selectedDeviceId.value)
    }

    @Test
    fun `selecting another device replaces the selection`() = runTest {
        val controller = LocationsUiController(backgroundScope)

        controller.selectDevice("d1", hasCoordinates = true)
        controller.selectDevice("d2", hasCoordinates = true)

        assertEquals("d2", controller.selectedDeviceId.value)
    }

    @Test
    fun `selecting a device with coordinates requests a focus`() = runTest {
        val controller = LocationsUiController(backgroundScope)

        controller.selectDevice("d1", hasCoordinates = true)

        val request = controller.focusRequests.value
        assertEquals("d1", request?.deviceId)
        assertEquals(1L, request?.epoch)
    }

    @Test
    fun `selecting a device without coordinates does not request a focus`() = runTest {
        val controller = LocationsUiController(backgroundScope)

        controller.selectDevice("offline-device", hasCoordinates = false)

        assertNull("a fake position must never be requested", controller.focusRequests.value)
        assertEquals("offline-device", controller.selectedDeviceId.value)
    }

    @Test
    fun `re-selecting the same device re-emits a focus request`() = runTest {
        val controller = LocationsUiController(backgroundScope)

        controller.selectDevice("d1", hasCoordinates = true)
        val firstEpoch = controller.focusRequests.value?.epoch
        controller.selectDevice("d1", hasCoordinates = true)

        val request = controller.focusRequests.value
        assertEquals("d1", request?.deviceId)
        assertEquals("the epoch must advance on re-selection", firstEpoch!! + 1, request?.epoch)
    }

    @Test
    fun `selection is cleared when the selected device disappears`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.onMarkersChanged(setOf("d2", "d3"))

        assertNull("the selection must not linger on a gone device", controller.selectedDeviceId.value)
    }

    @Test
    fun `selection survives when the device stays present`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.onMarkersChanged(setOf("d1", "d2"))

        assertEquals("d1", controller.selectedDeviceId.value)
    }

    @Test
    fun `selecting a device opens the details panel`() = runTest {
        val controller = LocationsUiController(backgroundScope)

        controller.selectDevice("d1", hasCoordinates = true)

        assertTrue("a marker tap must open the details panel", controller.detailsVisible.value)
    }

    @Test
    fun `back while the panel is open closes only the details`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.hideDetails()

        assertTrue("Back must only close the details", !controller.detailsVisible.value)
    }

    @Test
    fun `closing the details panel keeps the selection`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.hideDetails()

        assertEquals("d1", controller.selectedDeviceId.value)
        assertFalse(controller.detailsVisible.value)
    }

    @Test
    fun `selecting another device with the panel open swaps its content`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.selectDevice("d2", hasCoordinates = true)

        assertTrue("the panel must stay open", controller.detailsVisible.value)
        assertEquals("the panel content must switch to the new device", "d2", controller.selectedDeviceId.value)
    }

    @Test
    fun `clearSelection clears selection and details`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.clearSelection()

        assertNull(controller.selectedDeviceId.value)
        assertFalse(controller.detailsVisible.value)
    }

    @Test
    fun `selection cleared on a gone device also closes details`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.onMarkersChanged(setOf("d2", "d3"))

        assertNull(controller.selectedDeviceId.value)
        assertFalse(controller.detailsVisible.value)
    }

    @Test
    fun `clearSelection drops the selection`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.clearSelection()

        assertNull(controller.selectedDeviceId.value)
    }

    @Test
    fun `selecting an unknown device with coordinates requests a focus`() = runTest {
        val controller = LocationsUiController(backgroundScope)

        controller.selectDevice("unknown-with-coords", hasCoordinates = true)

        val request = controller.focusRequests.value
        assertEquals("unknown-with-coords", request?.deviceId)
        assertEquals(1L, request?.epoch)
        assertTrue(controller.detailsVisible.value)
    }

    // ---- Camera follow mode ----

    @Test
    fun `chip selection activates following`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)
        assertEquals("d1", controller.followDeviceId.value)
    }

    @Test
    fun `marker selection activates following`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)
        assertEquals("d1", controller.followDeviceId.value)
    }

    @Test
    fun `device selection after a pan restores selection and following`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)
        controller.clearSelection()
        assertNull(controller.selectedDeviceId.value)
        assertNull(controller.followDeviceId.value)

        controller.selectDevice("d1", hasCoordinates = true)

        assertEquals("d1", controller.selectedDeviceId.value)
        assertEquals("d1", controller.followDeviceId.value)
        assertTrue("a device tap must open the details again", controller.detailsVisible.value)
    }

    @Test
    fun `switching devices switches the follow target`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)
        controller.selectDevice("d2", hasCoordinates = true)

        assertEquals("d2", controller.followDeviceId.value)
    }

    @Test
    fun `selecting a no-position device does not activate following`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("offline", hasCoordinates = false)

        assertNull(controller.followDeviceId.value)
        assertNull("a fake position must never be requested", controller.focusRequests.value)
        assertEquals("offline", controller.selectedDeviceId.value)
    }

    @Test
    fun `selecting a no-position device keeps an existing follow target`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)
        controller.selectDevice("offline", hasCoordinates = false)

        assertEquals("following must not be cleared by a no-position selection", "d1", controller.followDeviceId.value)
    }

    @Test
    fun `an empty map tap or a pan clears selection following details and pending focus`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.clearSelection()

        assertNull("the selection must be cleared", controller.selectedDeviceId.value)
        assertNull("following must stop", controller.followDeviceId.value)
        assertFalse("the details panel must close", controller.detailsVisible.value)
        assertNull("the pending focus request must be invalidated", controller.focusRequests.value)
    }

    @Test
    fun `a periodic marker refresh does not restore a cleared selection`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)
        controller.clearSelection()

        controller.onMarkersChanged(setOf("d1", "d2"))

        assertNull("a poll must not restore the selection", controller.selectedDeviceId.value)
        assertNull("a poll must not restore following", controller.followDeviceId.value)
        assertFalse(controller.detailsVisible.value)
    }

    @Test
    fun `clearSelection clears selection and following`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.clearSelection()

        assertNull(controller.selectedDeviceId.value)
        assertNull(controller.followDeviceId.value)
    }

    @Test
    fun `a gone followed device clears following`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("d1", hasCoordinates = true)

        controller.onMarkersChanged(setOf("d2", "d3"))

        assertNull(controller.followDeviceId.value)
    }

    @Test
    fun `following an historical device is supported`() = runTest {
        val controller = LocationsUiController(backgroundScope)
        controller.selectDevice("historical", hasCoordinates = true)

        assertEquals("historical", controller.followDeviceId.value)
        assertTrue(detailRequested(controller))
    }

    private fun detailRequested(controller: LocationsUiController): Boolean =
        controller.detailsVisible.value
}