package org.hearthlane.ui.locations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure camera bookkeeping for the map overlay: a genuine manual map interaction
 * (empty-map tap or pan) must cancel any pending focus (a late marker can never
 * recenter over the user's view) and permanently suppress the one-time auto-fit,
 * while a selection focus or the initial fit claims the camera.
 */
class MapCameraStateTest {

    @Test
    fun `a fresh camera auto-fits on the first markers`() {
        val camera = MapCameraState()

        assertTrue(camera.shouldAutoFit(targetCount = 1))
        assertNull(camera.pendingFocusDeviceId)
        assertFalse(camera.centered)
    }

    @Test
    fun `a claimed camera never auto-fits again`() {
        val camera = MapCameraState()
        camera.markCentered()

        assertTrue(camera.centered)
        assertFalse("later polls must not move the camera", camera.shouldAutoFit(targetCount = 5))
    }

    @Test
    fun `a pending focus is stored and cleared`() {
        val camera = MapCameraState()

        camera.requestPendingFocus("d1")
        assertEquals("d1", camera.pendingFocusDeviceId)
        camera.clearPendingFocus()
        assertNull(camera.pendingFocusDeviceId)
    }

    @Test
    fun `a manual map interaction cancels the pending focus`() {
        val camera = MapCameraState()
        camera.requestPendingFocus("d1")

        camera.onUserInteraction()

        assertNull("a late marker must never recenter over a manual tap or pan", camera.pendingFocusDeviceId)
    }

    @Test
    fun `a manual map interaction permanently suppresses the initial auto-fit`() {
        val camera = MapCameraState()

        camera.onUserInteraction()

        assertTrue("the camera stays where the user left it", camera.centered)
        assertFalse("the tap or pan must not trigger an auto-fit", camera.shouldAutoFit(targetCount = 3))
    }

    @Test
    fun `a map interaction after a selection keeps the camera claimed`() {
        val camera = MapCameraState()
        camera.markCentered()

        camera.onUserInteraction()

        assertTrue(camera.centered)
        assertFalse(camera.shouldAutoFit(targetCount = 3))
    }
}
