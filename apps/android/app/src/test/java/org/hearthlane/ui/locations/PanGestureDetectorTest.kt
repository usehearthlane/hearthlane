package org.hearthlane.ui.locations

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Manual gesture classification: a single-pointer drag past the slop is a user
 * pan (cancels following); pinch-zoom is not a pan so the camera keeps the
 * follow target; programmatic moves never flow through touch.
 */
class PanGestureDetectorTest {

    @Test
    fun `single finger drag beyond the slop fires once`() {
        var pans = 0
        val detector = PanGestureDetector(slopPx = 24f, onPan = { pans++ })

        detector.onTouchDown()
        detector.onMove(60f, 0f)
        assertEquals(1, pans)
        detector.onMove(60f, 0f)
        assertEquals("a pan fires exactly once per gesture", 1, pans)
    }

    @Test
    fun `small movement below the slop is not a pan`() {
        var pans = 0
        val detector = PanGestureDetector(slopPx = 24f, onPan = { pans++ })

        detector.onTouchDown()
        detector.onMove(8f, 5f)
        detector.onMove(8f, 1f)
        assertEquals(0, pans)
    }

    @Test
    fun `two pointers pinch is not a pan`() {
        var pans = 0
        val detector = PanGestureDetector(slopPx = 24f, onPan = { pans++ })

        detector.onTouchDown()
        detector.onExtraPointerDown()
        detector.onMove(80f, 0f)
        assertEquals(0, pans)
    }

    @Test
    fun `a new touch down resets the tracking state`() {
        var pans = 0
        val detector = PanGestureDetector(slopPx = 24f, onPan = { pans++ })

        detector.onTouchDown()
        detector.onMove(60f, 0f)
        assertEquals(1, pans)
        detector.onTouchEnd()

        detector.onTouchDown()
        detector.onMove(60f, 0f)
        assertEquals(2, pans)
    }

    @Test
    fun `tracking state is exposed for diagnostics`() {
        val detector = PanGestureDetector(slopPx = 24f, onPan = {})
        assertFalse(detector.tracking)
        detector.onTouchDown()
        assertTrue(detector.tracking)
        assertEquals(1, detector.pointerCount)
        detector.onExtraPointerDown()
        assertEquals(2, detector.pointerCount)
        detector.onTouchEnd()
        assertFalse(detector.tracking)
    }
}