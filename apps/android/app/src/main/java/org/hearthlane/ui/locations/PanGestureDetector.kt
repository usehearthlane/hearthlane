package org.hearthlane.ui.locations

import kotlin.math.abs

/**
 * Classifies raw touch input into "the user panned the map" (a single-pointer
 * drag past the touch slop). Pinch-zooming (two pointers) never counts as a
 * pan, so zoom adjustments keep the current follow target. Programmatic camera
 * animations do not flow through touch at all, so they never disable following.
 */
internal class PanGestureDetector(
    private val slopPx: Float,
    private val onPan: () -> Unit,
) {

    var tracking: Boolean = false
        private set
    var pointerCount: Int = 0
        private set
    private var traveled = 0f
    private var fired = false

    /** ACTION_DOWN: a new touch sequence starts tracking a possible pan. */
    fun onTouchDown() {
        tracking = true
        pointerCount = 1
        traveled = 0f
        fired = false
    }

    /**
     * ACTION_POINTER_DOWN: a second finger started a pinch — stop treating the
     * sequence as a pan until the fingers reset.
     */
    fun onExtraPointerDown() {
        pointerCount++
        tracking = false
    }

    /** ACTION_POINTER_UP: one finger of a multi-touch sequence lifted. */
    fun onExtraPointerUp() {
        pointerCount = (pointerCount - 1).coerceAtLeast(0)
    }

    /** ACTION_MOVE with the incremental finger movement; fires once per gesture. */
    fun onMove(dx: Float, dy: Float) {
        if (!tracking || pointerCount > 1 || fired) return
        traveled += abs(dx) + abs(dy)
        if (traveled >= slopPx) {
            fired = true
            tracking = false
            onPan()
        }
    }

    /** ACTION_UP / ACTION_CANCEL. */
    fun onTouchEnd() {
        tracking = false
        pointerCount = 0
        fired = false
    }
}