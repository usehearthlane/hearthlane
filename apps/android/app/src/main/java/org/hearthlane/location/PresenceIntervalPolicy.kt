package org.hearthlane.location

/**
 * Pure, network-aware presence heartbeat interval policy (battery-first).
 *
 * The heartbeat is the only periodic relay operation while the location
 * foreground service runs, and each heartbeat wakes the radio. The cadence is
 * therefore chosen by the active transport: a metered cellular link uses a
 * longer interval, while Wi-Fi/LAN and unknown transports keep a tighter one.
 * The relay's presence TTL is sized to cover the cellular interval plus one
 * tolerated miss, so an online device is never reported offline between beats.
 *
 * The policy is a pure function of the current transport label: it is
 * re-evaluated on every cycle, holds no state, registers no callbacks and
 * schedules no timers. [LocationForegroundService] reads the active transport
 * per beat and feeds the result to [PresenceHeartbeat].
 *
 * Unknown or ambiguous transports fall back to the shorter interval (never the
 * longer one): an unrecognized network is treated as if it could be Wi-Fi, so a
 * misclassification only ever costs energy, never presence accuracy.
 *
 * This policy affects presence only. Location publishing remains movement-driven
 * and is never scheduled here.
 */
internal object PresenceIntervalPolicy {

    /** Transport label for Wi-Fi/LAN (see `LocationForegroundService`). */
    const val TRANSPORT_WIFI = "WIFI"

    /** Transport label for cellular (see `LocationForegroundService`). */
    const val TRANSPORT_CELLULAR = "CELLULAR"

    /** Healthy heartbeat interval on Wi-Fi/LAN. */
    const val WIFI_INTERVAL_MS = 60_000L

    /** Healthy heartbeat interval on cellular (battery-first, TTL-backed). */
    const val CELLULAR_INTERVAL_MS = 120_000L

    /** Safe fallback interval for unknown or non-cellular transports. */
    const val FALLBACK_INTERVAL_MS = 60_000L

    /**
     * Healthy heartbeat interval for the active [networkType] transport label
     * ("WIFI", "CELLULAR", "OTHER", or `null` when unknown).
     */
    fun intervalMsFor(networkType: String?): Long = when (networkType) {
        TRANSPORT_CELLULAR -> CELLULAR_INTERVAL_MS
        else -> FALLBACK_INTERVAL_MS
    }
}
