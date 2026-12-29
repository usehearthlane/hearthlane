package org.hearthlane.core.relay

/**
 * Display freshness of a device's position, derived exclusively from
 * [DeviceLocation.recordedAtEpochMs] (when the fix was measured).
 *
 * The relay never deletes a location; the client classifies its age. The
 * thresholds are inclusive: exactly 10 minutes is still [AVAILABLE] and exactly
 * 60 minutes is still [STALE]. A value beyond 60 minutes is [UNKNOWN].
 *
 * This enum describes a KNOWN position payload. "No usable position at all" is
 * a separate concept modeled by the consuming UI model, never by [UNKNOWN].
 */
enum class PositionFreshness {
    AVAILABLE,
    STALE,
    UNKNOWN,
}

/**
 * Device presence freshness, derived exclusively from
 * [DeviceLocation.publishedAtEpochMs] (when the relay last received a publish,
 * including heartbeats that repeat an unchanged position).
 *
 * Presence is an independent dimension: a recent publish never makes an old
 * position fresh again.
 */
enum class PresenceFreshness {
    RECENT,
    OLD,
    UNKNOWN,
}

/**
 * Pure classification rules for position and presence freshness.
 *
 * No Android types and no side effects, so the boundaries are unit-testable and
 * the UI can re-evaluate them locally as time passes (live aging) without any
 * network request, location acquisition or publish.
 *
 * All comparisons use a single [nowEpochMs] captured per logical
 * classification. Timestamps in the future are treated conservatively as
 * UNKNOWN: a clock running ahead must never make a position look more current
 * than it is.
 */
object LocationFreshnessRules {

    /** A position measured at most this long ago is [PositionFreshness.AVAILABLE] (inclusive). */
    const val AVAILABLE_MAX_AGE_MS = 10 * 60_000L

    /** A position measured at most this long ago is [PositionFreshness.STALE] (inclusive). */
    const val STALE_MAX_AGE_MS = 60 * 60_000L

    /**
     * A device whose relay publish is at most this long ago is
     * [PresenceFreshness.RECENT] (inclusive). This is a presentation threshold,
     * deliberately independent from the internal publishing cadence.
     */
    const val PRESENCE_RECENT_MAX_AGE_MS = 30 * 60_000L

    /**
     * A device is considered offline once its last qualifying activity is
     * older than this. It MUST match the relay's presence TTL (300 s) so the
     * locally-aged status never contradicts the authoritative one.
     */
    const val PRESENCE_OFFLINE_AFTER_MS = 300_000L

    /**
     * Ages the relay-reported [presence] locally against [nowEpochMs] using the
     * server-received [lastSeenAtEpochMs]. Only an [DevicePresence.ONLINE]
     * device can age into [DevicePresence.OFFLINE]; UNKNOWN and OFFLINE are
     * never upgraded locally (only the relay can mark a device online). A
     * missing, non-positive or future last-seen is treated conservatively: the
     * status is left unchanged rather than invented.
     */
    fun devicePresence(
        presence: DevicePresence,
        lastSeenAtEpochMs: Long?,
        nowEpochMs: Long,
    ): DevicePresence {
        if (presence != DevicePresence.ONLINE) return presence
        val lastSeen = lastSeenAtEpochMs ?: return presence
        if (lastSeen <= 0L || lastSeen > nowEpochMs) return presence
        return if (nowEpochMs - lastSeen > PRESENCE_OFFLINE_AFTER_MS) {
            DevicePresence.OFFLINE
        } else {
            DevicePresence.ONLINE
        }
    }

    /**
     * Whether a location record carries a usable measurement timestamp. A
     * missing (null), zero or negative value is not usable and means the device
     * has no known position (NO_POSITION), which must never be confused with a
     * known position whose freshness is [PositionFreshness.UNKNOWN].
     */
    fun hasUsableRecordedAt(recordedAtEpochMs: Long?): Boolean =
        recordedAtEpochMs != null && recordedAtEpochMs > 0L

    /**
     * Classifies a position payload against [nowEpochMs]. Callers that need to
     * distinguish "no position at all" must check [hasUsableRecordedAt] first;
     * an unusable timestamp is reported as [PositionFreshness.UNKNOWN].
     */
    fun positionFreshness(recordedAtEpochMs: Long?, nowEpochMs: Long): PositionFreshness {
        if (recordedAtEpochMs == null || recordedAtEpochMs <= 0L) return PositionFreshness.UNKNOWN
        if (recordedAtEpochMs > nowEpochMs) return PositionFreshness.UNKNOWN
        val age = nowEpochMs - recordedAtEpochMs
        return when {
            age <= AVAILABLE_MAX_AGE_MS -> PositionFreshness.AVAILABLE
            age <= STALE_MAX_AGE_MS -> PositionFreshness.STALE
            else -> PositionFreshness.UNKNOWN
        }
    }

    /**
     * Classifies device presence from the relay publish timestamp. A missing,
     * zero, negative or future value is [PresenceFreshness.UNKNOWN].
     */
    fun presenceFreshness(publishedAtEpochMs: Long?, nowEpochMs: Long): PresenceFreshness {
        if (publishedAtEpochMs == null || publishedAtEpochMs <= 0L) return PresenceFreshness.UNKNOWN
        if (publishedAtEpochMs > nowEpochMs) return PresenceFreshness.UNKNOWN
        val age = nowEpochMs - publishedAtEpochMs
        return if (age <= PRESENCE_RECENT_MAX_AGE_MS) {
            PresenceFreshness.RECENT
        } else {
            PresenceFreshness.OLD
        }
    }
}
