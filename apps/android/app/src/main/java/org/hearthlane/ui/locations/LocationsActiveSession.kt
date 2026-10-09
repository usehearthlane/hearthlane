package org.hearthlane.ui.locations

/**
 * Owns the "Locations is active" contract, driven by the Android STARTED
 * lifecycle rather than by Compose composition disposal alone.
 *
 * Pressing Home stops the activity but keeps the composition alive, so an
 * `onDispose`-only effect keeps the map query loop running and the foreground
 * service stuck in MAP_ACTIVE. This session collapses the STARTED lifecycle
 * into one idempotent active/inactive edge:
 *
 * - active (ON_START / visible): query loop runs, MAP_ACTIVE requested;
 * - inactive (ON_STOP / disposed): query loop stops, BACKGROUND requested.
 *
 * Location sharing itself is never stopped here: only the cadence mode is
 * requested, so background acquisition/publishing continues.
 */
internal class LocationsActiveSession(
    private val onActive: () -> Unit,
    private val onInactive: () -> Unit,
) {

    var isActive: Boolean = false
        private set

    /** Applies the desired active state, invoking the callback only on a change. */
    fun setActive(active: Boolean) {
        if (active == isActive) return
        isActive = active
        if (active) onActive() else onInactive()
    }
}
