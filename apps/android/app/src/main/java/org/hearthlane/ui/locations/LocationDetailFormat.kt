package org.hearthlane.ui.locations

import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.PresenceFreshness
import org.hearthlane.location.DeviceLocationState
import org.hearthlane.location.DeviceMarker
import org.hearthlane.location.PositionState
import java.util.Locale

/**
 * Pure presentation formatting for the Locations detail experience: coordinate
 * text, accuracy label, the accuracy-circle decision and the clipboard text.
 * Kept free of Android/Compose types so the rules are unit-testable. The raw
 * domain values (latitude/longitude/accuracy) are never altered here.
 */

/**
 * Formats a coordinate pair as "lat,lon" with exactly six decimal places
 * (for example "-23.550520,-46.633308"), always using a dot decimal
 * separator regardless of the device locale.
 */
fun formatCoordinates(latitude: Double, longitude: Double): String =
    String.format(Locale.US, "%.6f,%.6f", latitude, longitude)

/**
 * Accuracy label "±18 m" for display, or null when the accuracy is missing or
 * not a usable value (zero, negative, NaN/Infinite). The UI shows "Unavailable"
 * in that case rather than inventing a precision.
 */
fun formatAccuracy(accuracy: Float?): String? {
    if (accuracy == null || !accuracy.isFinite() || accuracy <= 0f) return null
    return "±${Math.round(accuracy)} m"
}

/**
 * Only a finite, positive accuracy yields a meaningful radius circle. Zero,
 * negative, NaN/Infinite or absent accuracy means no circle and no invented
 * value.
 */
fun shouldShowAccuracyCircle(accuracy: Float?): Boolean =
    accuracy != null && accuracy.isFinite() && accuracy > 0f

/** Clipboard text for a location: exactly "<latitude>,<longitude>" (6 decimals,
 *  no device id, no timestamp, no JSON, no trailing space). */
fun copyCoordinatesText(latitude: Double, longitude: Double): String =
    formatCoordinates(latitude, longitude)

/**
 * Every plotted marker (AVAILABLE or STALE) with a usable accuracy warrants an
 * accuracy circle, permanently — independent of selection and of the details
 * panel. Devices with no current position are never passed here (UNKNOWN and
 * NO_POSITION have no normal marker); a STALE device keeps the circle for its
 * last known accuracy.
 */
fun devicesWithAccuracyCircle(devices: List<DeviceMarker>): List<DeviceMarker> =
    devices.filter { shouldShowAccuracyCircle(it.accuracyMeters) }

/**
 * Reconciliation plan for the accuracy circles between two polls. The overlay
 * keeps one polygon per device and applies only the deltas: create new ones,
 * update existing centers/radii in place, remove polygons for devices that no
 * longer warrant one. Successive identical polls produce an empty create/remove
 * plan, so overlays never accumulate.
 */
data class AccuracyCirclePlan(
    val toCreate: List<DeviceMarker>,
    val toUpdate: List<DeviceMarker>,
    val toRemove: Set<String>,
)

fun planAccuracyCircles(previousWanted: Set<String>, devices: List<DeviceMarker>): AccuracyCirclePlan {
    val wanted = devicesWithAccuracyCircle(devices)
    val wantedIds = wanted.map { it.deviceId }.toSet()
    return AccuracyCirclePlan(
        toCreate = wanted.filter { it.deviceId !in previousWanted },
        toUpdate = wanted.filter { it.deviceId in previousWanted },
        toRemove = previousWanted - wantedIds,
    )
}

/**
 * Pure content for the compact detail panel of the selected device.
 *
 * A device with a known position exposes its (last-known) coordinates, accuracy
 * and copy action even when the position is STALE or UNKNOWN; [positionFreshness]
 * is null only for NO_POSITION (no usable location at all), which offers no
 * coordinates and no copy. Accuracy never upgrades a stale/unknown state.
 *
 * Presence is carried separately and never influences the position fields.
 */
data class DeviceDetailUiState(
    val deviceId: String,
    val label: String,
    /** Null when the device has no usable position (NO_POSITION). */
    val positionFreshness: PositionFreshness?,
    val presence: PresenceFreshness,
    val accuracyLabel: String?,
    val coordinates: String?,
    val canCopy: Boolean,
    val showAccuracyCircle: Boolean,
    /** Raw last-known coordinates, for the external navigation destination. */
    val latitude: Double? = null,
    val longitude: Double? = null,
) {
    /**
     * Whether the selected device has valid coordinates that a navigation app
     * can open (finite and within the geographic ranges). A NO_POSITION device
     * with null coordinates never offers navigation.
     */
    val canNavigate: Boolean
        get() = isValidNavigationLatitude(latitude) && isValidNavigationLongitude(longitude)
}

/** Derives the detail state from a device's position/presence dimensions. */
fun buildDeviceDetail(device: DeviceLocationState): DeviceDetailUiState {
    val known = device.position as? PositionState.Known
    return DeviceDetailUiState(
        deviceId = device.deviceId,
        label = device.label,
        positionFreshness = known?.freshness,
        presence = device.presence,
        accuracyLabel = known?.let { formatAccuracy(it.accuracyMeters) },
        coordinates = known?.let { formatCoordinates(it.latitude, it.longitude) },
        canCopy = known != null,
        showAccuracyCircle = known != null &&
            known.freshness != PositionFreshness.UNKNOWN &&
            shouldShowAccuracyCircle(known.accuracyMeters),
        latitude = known?.latitude,
        longitude = known?.longitude,
    )
}

/** A finite value within a valid latitude range. */
fun isValidNavigationLatitude(value: Double?): Boolean =
    value != null && value.isFinite() && value in -90.0..90.0

/** A finite value within a valid longitude range. */
fun isValidNavigationLongitude(value: Double?): Boolean =
    value != null && value.isFinite() && value in -180.0..180.0

/**
 * The `geo:` destination URI opened by the native navigation chooser. The
 * `?q=` parameter carries the same coordinates so Map/Waze-style apps treat it
 * as a destination rather than a bare point. Never logged.
 */
fun navigationUriString(latitude: Double, longitude: Double): String =
    "geo:$latitude,$longitude?q=$latitude,$longitude"

/**
 * The message to overlay on the map when nothing is plotted normally. The
 * classifier is pure (counts/booleans only) so the whole matrix is testable and
 * never conflates "no location was ever shared" with "only a last-known
 * position exists".
 */
enum class LocationsMapMessage {
    NONE,
    NO_DEVICES,
    NO_POSITION,
    LAST_KNOWN_ONLY,
}

/**
 * Normal markers always win. A device list whose only positions are UNKNOWN
 * last-known positions still classifies as [LAST_KNOWN_ONLY] — the presenter
 * shows a compact "historical positions" indication there instead of a
 * full-screen empty-map message. A list with no usable position at all keeps
 * the truthful "never shared" wording.
 */
fun locationsMapMessage(
    deviceCount: Int,
    normalMarkerCount: Int,
    lastKnownCount: Int,
): LocationsMapMessage = when {
    normalMarkerCount > 0 -> LocationsMapMessage.NONE
    deviceCount == 0 -> LocationsMapMessage.NO_DEVICES
    lastKnownCount > 0 -> LocationsMapMessage.LAST_KNOWN_ONLY
    else -> LocationsMapMessage.NO_POSITION
}