package org.hearthlane.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One-shot camera focus request for the map. The [epoch] increases on every
 * selection, so re-selecting the same device re-triggers the focus even though
 * the [deviceId] is unchanged.
 */
data class FocusRequest(val deviceId: String, val epoch: Long)

/**
 * Selection state for the Locations screen.
 *
 * [selectedDeviceId] is the single source of truth shared by the device
 * selector and the map markers: tapping a chip or a marker both route through
 * [selectDevice], so there is never a second, independent selection state.
 *
 * Selection and "details panel open" are deliberately different concepts:
 * [detailsVisible] is a separate presentation flag. Tapping a marker (or chip)
 * selects the device AND opens the details; tapping empty map or pressing Back
 * closes only the details while keeping the device selected (the highlighted
 * marker stays). Selecting another device while the panel is open swaps its
 * content without closing it.
 *
 * Focusing the map is a separate concern: [focusRequests] only carries devices
 * that actually have coordinates, so an unavailable device (or one without a
 * plotted marker) is selectable but never produces a fake camera move.
 */
class LocationsUiController(private val scope: CoroutineScope) {

    private val _selectedDeviceId = MutableStateFlow<String?>(null)
    val selectedDeviceId: StateFlow<String?> = _selectedDeviceId.asStateFlow()

    private val _detailsVisible = MutableStateFlow(false)
    val detailsVisible: StateFlow<Boolean> = _detailsVisible.asStateFlow()

    private val _focusRequests = MutableStateFlow<FocusRequest?>(null)
    val focusRequests: StateFlow<FocusRequest?> = _focusRequests.asStateFlow()

    /**
     * The single device whose historical (last-known) marker is revealed, or
     * null. UI-only: it never affects position/presence freshness. At most one
     * device is revealed at a time.
     */
    private val _revealedLastKnownDeviceId = MutableStateFlow<String?>(null)
    val revealedLastKnownDeviceId: StateFlow<String?> = _revealedLastKnownDeviceId.asStateFlow()

    private var epoch = 0L

    /**
     * Selects [deviceId], opens the details panel and, only when
     * [hasCoordinates] is true, requests the map to center on it. A device
     * without coordinates stays selected (the selector highlights it) but never
     * moves the camera to a fake position. Selecting a different device clears
     * any historical reveal so it is never orphaned.
     */
    fun selectDevice(deviceId: String, hasCoordinates: Boolean) {
        _selectedDeviceId.value = deviceId
        _detailsVisible.value = true
        if (_revealedLastKnownDeviceId.value != null && _revealedLastKnownDeviceId.value != deviceId) {
            _revealedLastKnownDeviceId.value = null
        }
        if (hasCoordinates) {
            epoch += 1
            _focusRequests.value = FocusRequest(deviceId, epoch)
        }
    }

    /**
     * Selects [deviceId], opens the details panel and reveals its historical
     * (last-known) marker, centered. The reveal and the focus request are
     * emitted together, so the map can register the marker before/while it
     * focuses (see the map's pending-focus handling).
     */
    fun revealLastKnown(deviceId: String) {
        _selectedDeviceId.value = deviceId
        _detailsVisible.value = true
        _revealedLastKnownDeviceId.value = deviceId
        epoch += 1
        _focusRequests.value = FocusRequest(deviceId, epoch)
    }

    /** Closes the details panel; the selection (highlighted marker) is kept. */
    fun hideDetails() {
        _detailsVisible.value = false
    }

    /** Drops the current selection (e.g. when the device disappears). */
    fun clearSelection() {
        _selectedDeviceId.value = null
        _detailsVisible.value = false
        _revealedLastKnownDeviceId.value = null
    }

    /** Drops the selection when the selected device is no longer present. */
    fun onMarkersChanged(deviceIds: Set<String>) {
        val selected = _selectedDeviceId.value
        if (selected != null && selected !in deviceIds) {
            _selectedDeviceId.value = null
            _detailsVisible.value = false
            _revealedLastKnownDeviceId.value = null
        }
        if (_revealedLastKnownDeviceId.value != null && _revealedLastKnownDeviceId.value !in deviceIds) {
            _revealedLastKnownDeviceId.value = null
        }
    }

    /**
     * Clears the historical reveal when the revealed device no longer has a
     * last-known projection (it disappeared or its freshness upgraded to
     * STALE/AVAILABLE), so normal marker behavior takes over automatically.
     */
    fun reconcileLastKnown(revealableIds: Set<String>) {
        if (_revealedLastKnownDeviceId.value != null && _revealedLastKnownDeviceId.value !in revealableIds) {
            _revealedLastKnownDeviceId.value = null
        }
    }
}