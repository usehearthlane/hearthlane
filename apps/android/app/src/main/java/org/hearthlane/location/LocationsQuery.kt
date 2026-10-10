package org.hearthlane.location

import org.hearthlane.core.relay.DeviceInfo
import org.hearthlane.core.relay.DeviceLocation
import org.hearthlane.core.relay.DevicePresence
import org.hearthlane.core.relay.LocationFreshnessRules
import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.RelayClient
import kotlinx.coroutines.CancellationException

/**
 * A device's usable position, or the explicit absence of one.
 *
 * The sealed model keeps "no usable position" (NO_POSITION) strictly distinct
 * from a known position whose freshness is [PositionFreshness.UNKNOWN].
 */
sealed interface PositionState {

    /** No usable position is known for the device (never published or unusable timestamp). */
    data object None : PositionState

    /** A known position payload, with the raw measurement time for local re-aging. */
    data class Known(
        val latitude: Double,
        val longitude: Double,
        val accuracyMeters: Float,
        val recordedAtEpochMs: Long,
        val freshness: PositionFreshness,
    ) : PositionState
}

/**
 * One device on the Locations screen. Position and presence are independent
 * dimensions: [position] is classified from `recordedAt` only, [presence] is
 * the relay-reported connectivity (aged locally via [lastSeenAtEpochMs]).
 *
 * The raw [lastSeenAtEpochMs] is kept so the UI can re-classify presence (and
 * position, via [PositionState.Known.recordedAtEpochMs]) locally as time passes
 * without another relay request.
 */
data class DeviceLocationState(
    val deviceId: String,
    /** Nickname when configured, otherwise the device's own identifier. */
    val label: String,
    val position: PositionState,
    /** Relay-reported device connectivity. */
    val presence: DevicePresence,
    /** Server-received time of the last qualifying activity, when known. */
    val lastSeenAtEpochMs: Long?,
)

/** A device that should be plotted on the map (a current, plottable position). */
data class DeviceMarker(
    val deviceId: String,
    val label: String,
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val freshness: PositionFreshness,
)

/**
 * Re-classifies [this] against [nowEpochMs], aging both dimensions locally.
 * Pure: no network, no location acquisition, no publish. This is the single
 * source of truth for freshness used by the UI and by the aging ticker.
 */
fun DeviceLocationState.resolvedAt(nowEpochMs: Long): DeviceLocationState {
    val position = when (val current = position) {
        PositionState.None -> PositionState.None
        is PositionState.Known -> current.copy(
            freshness = LocationFreshnessRules.positionFreshness(current.recordedAtEpochMs, nowEpochMs),
        )
    }
    return copy(
        position = position,
        presence = LocationFreshnessRules.devicePresence(presence, lastSeenAtEpochMs, nowEpochMs),
    )
}

/**
 * The marker to plot, or null when the device has no position to show on the
 * map: NO_POSITION and [PositionFreshness.UNKNOWN] never produce a normal
 * marker (an UNKNOWN last position is preserved only in the details).
 */
fun DeviceLocationState.toMarker(): DeviceMarker? {
    val known = position as? PositionState.Known ?: return null
    if (known.freshness == PositionFreshness.UNKNOWN) return null
    return DeviceMarker(
        deviceId = deviceId,
        label = label,
        latitude = known.latitude,
        longitude = known.longitude,
        accuracyMeters = known.accuracyMeters,
        freshness = known.freshness,
    )
}

/**
 * The UI-only historical ("last known") marker projection, separate from
 * [toMarker] and never part of the normal marker list: exactly a known position
 * whose freshness is [PositionFreshness.UNKNOWN]. AVAILABLE/STALE already have
 * a normal marker and NO_POSITION has nothing to show, so both return null.
 * This never changes the freshness classification; it only projects what is
 * already known into a reveal-able historical marker.
 */
fun DeviceLocationState.toLastKnownMarker(): DeviceMarker? {
    val known = position as? PositionState.Known ?: return null
    if (known.freshness != PositionFreshness.UNKNOWN) return null
    return DeviceMarker(
        deviceId = deviceId,
        label = label,
        latitude = known.latitude,
        longitude = known.longitude,
        accuracyMeters = known.accuracyMeters,
        freshness = known.freshness,
    )
}

/**
 * Whether any device carries a cached known position (AVAILABLE, STALE or an
 * UNKNOWN last-known). Connectivity/banner decisions use this instead of the
 * normal marker list: cached last-known data is still data even though it is
 * not plotted normally.
 */
fun hasCachedPosition(devices: List<DeviceLocationState>): Boolean =
    devices.any { it.position is PositionState.Known }

/** Outcome of a single Locations query cycle. */
enum class MapQueryStatus {
    /** The relay answered; the device list may still be empty (never shared). */
    OK,

    /** The relay is not reachable on the current path. */
    RELAY_UNREACHABLE,

    /** The relay answered but the request failed; see [MapQueryResult.errorMessage]. */
    ERROR,
}

data class MapQueryResult(
    val status: MapQueryStatus,
    val devices: List<DeviceLocationState> = emptyList(),
    val errorMessage: String? = null,
)

/**
 * Executes one Locations query against the relay: lists the known devices and
 * fetches each one's last location (last-known semantics). Position freshness
 * is derived from `recordedAt` and presence from `publishedAt`, independently.
 * A device the relay knows but that has no usable location is still returned as
 * [PositionState.None] so the details can say "no location" honestly.
 */
class LocationsQuery(
    private val client: suspend () -> RelayClient?,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

    suspend fun run(): MapQueryResult {
        val relay = client() ?: return MapQueryResult(MapQueryStatus.RELAY_UNREACHABLE)
        val devices = try {
            relay.listDevices()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return MapQueryResult(
                MapQueryStatus.ERROR,
                errorMessage = e.message ?: "listing devices failed",
            )
        }
        val now = clockMs()
        val states = mutableListOf<DeviceLocationState>()
        for (device in devices) {
            val location = try {
                relay.getLocation(device.deviceId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                return MapQueryResult(
                    MapQueryStatus.ERROR,
                    errorMessage = e.message ?: "fetching location failed",
                )
            }
            states += stateFor(device, location, now)
        }
        return MapQueryResult(MapQueryStatus.OK, devices = states)
    }

    private fun stateFor(
        device: DeviceInfo,
        location: DeviceLocation?,
        nowEpochMs: Long,
    ): DeviceLocationState {
        val label = device.nickname ?: device.deviceId
        if (location == null) {
            return DeviceLocationState(
                deviceId = device.deviceId,
                label = label,
                position = PositionState.None,
                presence = device.presence,
                lastSeenAtEpochMs = device.lastSeenAtEpochMs,
            )
        }
        val position = if (LocationFreshnessRules.hasUsableRecordedAt(location.recordedAtEpochMs)) {
            val recordedAt = location.recordedAtEpochMs!!
            PositionState.Known(
                latitude = location.latitude,
                longitude = location.longitude,
                accuracyMeters = location.accuracy,
                recordedAtEpochMs = recordedAt,
                freshness = LocationFreshnessRules.positionFreshness(recordedAt, nowEpochMs),
            )
        } else {
            PositionState.None
        }
        return DeviceLocationState(
            deviceId = device.deviceId,
            label = label,
            position = position,
            presence = device.presence,
            lastSeenAtEpochMs = device.lastSeenAtEpochMs,
        )
    }
}
