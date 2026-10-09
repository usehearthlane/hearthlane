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
 * selector and the map markers (normal AND historical last-known): tapping a
 * chip or a marker both route through [selectDevice], so there is never a
 * second, independent selection state.
 *
 * Selection and "details panel open" are deliberately different concepts:
 * [detailsVisible] is a separate presentation flag. Tapping a marker (or chip)
 * selects the device AND opens the details; tapping empty map or pressing Back
 * closes only the details while keeping the device selected (the highlighted
 * marker stays). Selecting another device while the panel is open swaps its
 * content without closing it.
 *
 * Focusing the map is a separate concern: [focusRequests] only carries devices
 * that actually have coordinates (AVAILABLE/STALE normal markers or UNKNOWN
 * last-known markers), so an unavailable device is selectable but never
 * produces a fake camera move. A manual pan or an empty-map tap clears the
 * pending request ([clearSelection]).
 */
class LocationsUiController(private val scope: CoroutineScope) {

    private val _selectedDeviceId = MutableStateFlow<String?>(null)
    val selectedDeviceId: StateFlow<String?> = _selectedDeviceId.asStateFlow()

    private val _detailsVisible = MutableStateFlow(false)
    val detailsVisible: StateFlow<Boolean> = _detailsVisible.asStateFlow()

    private val _focusRequests = MutableStateFlow<FocusRequest?>(null)
    val focusRequests: StateFlow<FocusRequest?> = _focusRequests.asStateFlow()

    /**
     * The camera follow target, or null when FREE. Following is activated by
     * selecting a device that has coordinates (chip or marker), and cancelled
     * only by a manual map gesture (or by the selection being dropped). It is
     * deliberately separate from the selection and from the initial auto-fit.
     */
    private val _followDeviceId = MutableStateFlow<String?>(null)
    val followDeviceId: StateFlow<String?> = _followDeviceId.asStateFlow()

    private var epoch = 0L

    /**
     * Selects [deviceId], opens the details panel, and — only when
     * [hasCoordinates] — centers the camera and activates FOLLOWING(deviceId).
     * A NO_POSITION device stays selected with details but never activates
     * following nor moves the camera to invented coordinates. Selecting a
     * different device switches the follow target; re-selecting the current one
     * reactivates following after a pan or empty-map tap cleared the selection.
     */
    fun selectDevice(deviceId: String, hasCoordinates: Boolean) {
        _selectedDeviceId.value = deviceId
        _detailsVisible.value = true
        if (hasCoordinates) {
            _followDeviceId.value = deviceId
            epoch += 1
            _focusRequests.value = FocusRequest(deviceId, epoch)
        }
    }

    /**
     * Single operation that returns the map to a fully unselected,
     * free-exploration state, shared by a manual pan and an empty-map tap:
     * the selection is cleared, the details panel closes, following stops, and
     * any pending camera focus is invalidated so a late marker update can never
     * recenter the map over the user's chosen view. Device markers are untouched
     * and the camera stays where it is; the initial auto-fit is never repeated.
     *
     * One coherent step: there is no intermediate "selected but not following"
     * or "details open on a cleared selection" state.
     */
    fun clearSelection() {
        _selectedDeviceId.value = null
        _detailsVisible.value = false
        _followDeviceId.value = null
        _focusRequests.value = null
    }

    /** Closes the details panel; the selection (highlighted marker) is kept. */
    fun hideDetails() {
        _detailsVisible.value = false
    }

    /** Drops the selection/follow when the relevant device is no longer present. */
    fun onMarkersChanged(deviceIds: Set<String>) {
        val selected = _selectedDeviceId.value
        if (selected != null && selected !in deviceIds) {
            _selectedDeviceId.value = null
            _detailsVisible.value = false
        }
        val followed = _followDeviceId.value
        if (followed != null && followed !in deviceIds) {
            _followDeviceId.value = null
        }
    }
}