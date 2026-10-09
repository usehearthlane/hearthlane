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
    fun `a pinch never invokes the pan callback so selection and following survive`() {
        var pans = 0
        val detector = PanGestureDetector(slopPx = 24f, onPan = { pans++ })

        // Two-finger gestures (pinch-zoom) must not clear the selection/follow.
        detector.onTouchDown()
        detector.onExtraPointerDown()
        detector.onMove(120f, 90f)
        detector.onMove(120f, 90f)
        detector.onExtraPointerUp()
        detector.onTouchEnd()

        assertEquals("only a single-pointer drag may cancel following", 0, pans)
    }

    @Test
    fun `a tap without movement never fires the pan callback`() {
        var pans = 0
        val detector = PanGestureDetector(slopPx = 24f, onPan = { pans++ })

        // A tap on an empty map area goes through the map overlay handler, not
        // the pan gesture, so it must never route through the pan callback.
        detector.onTouchDown()
        detector.onTouchEnd()

        assertEquals(0, pans)
    }

    @Test
    fun `movement without an active touch sequence never fires`() {
        var pans = 0
        val detector = PanGestureDetector(slopPx = 24f, onPan = { pans++ })

        // Programmatic camera animation never flows through touch: a stray move
        // without a preceding ACTION_DOWN must not deselect.
        detector.onMove(200f, 100f)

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