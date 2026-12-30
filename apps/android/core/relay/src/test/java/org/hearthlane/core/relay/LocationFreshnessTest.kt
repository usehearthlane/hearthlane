package org.hearthlane.core.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Exact boundary tests for the pure position/presence freshness rules. All
 * boundaries are inclusive and future timestamps are conservatively UNKNOWN.
 */
class LocationFreshnessTest {

    private val now = 1_700_000_000_000L
    private val minute = 60_000L

    private fun position(ageMs: Long) =
        LocationFreshnessRules.positionFreshness(now - ageMs, now)

    private fun presence(ageMs: Long) =
        LocationFreshnessRules.presenceFreshness(now - ageMs, now)

    // ---- Position ----

    @Test
    fun position_boundaries() {
        assertEquals(PositionFreshness.AVAILABLE, position(0))
        assertEquals(PositionFreshness.AVAILABLE, position(9 * minute + 59_000L))
        assertEquals(PositionFreshness.AVAILABLE, position(10 * minute))
        assertEquals(PositionFreshness.STALE, position(10 * minute + 1_000L))
        assertEquals(PositionFreshness.STALE, position(59 * minute + 59_000L))
        assertEquals(PositionFreshness.STALE, position(60 * minute))
        assertEquals(PositionFreshness.UNKNOWN, position(60 * minute + 1_000L))
    }

    @Test
    fun position_future_isUnknown() {
        assertEquals(PositionFreshness.UNKNOWN, LocationFreshnessRules.positionFreshness(now + 1L, now))
        assertEquals(PositionFreshness.UNKNOWN, LocationFreshnessRules.positionFreshness(now + 10 * minute, now))
    }

    @Test
    fun position_null_zero_and_negative_areUnknown() {
        assertEquals(PositionFreshness.UNKNOWN, LocationFreshnessRules.positionFreshness(null, now))
        assertEquals(PositionFreshness.UNKNOWN, LocationFreshnessRules.positionFreshness(0L, now))
        assertEquals(PositionFreshness.UNKNOWN, LocationFreshnessRules.positionFreshness(-1L, now))
    }

    @Test
    fun hasUsableRecordedAt_only_accepts_positive_values() {
        assertFalse(LocationFreshnessRules.hasUsableRecordedAt(null))
        assertFalse(LocationFreshnessRules.hasUsableRecordedAt(0L))
        assertFalse(LocationFreshnessRules.hasUsableRecordedAt(-5L))
        assertTrue(LocationFreshnessRules.hasUsableRecordedAt(1L))
        assertTrue(LocationFreshnessRules.hasUsableRecordedAt(now + minute))
    }

    // ---- Presence ----

    @Test
    fun presence_boundaries() {
        assertEquals(PresenceFreshness.RECENT, presence(0))
        assertEquals(PresenceFreshness.RECENT, presence(29 * minute + 59_000L))
        assertEquals(PresenceFreshness.RECENT, presence(30 * minute))
        assertEquals(PresenceFreshness.OLD, presence(30 * minute + 1_000L))
        assertEquals(PresenceFreshness.OLD, presence(2 * 60 * minute))
    }

    @Test
    fun presence_future_null_zero_and_negative_areUnknown() {
        assertEquals(PresenceFreshness.UNKNOWN, LocationFreshnessRules.presenceFreshness(now + 1L, now))
        assertEquals(PresenceFreshness.UNKNOWN, LocationFreshnessRules.presenceFreshness(null, now))
        assertEquals(PresenceFreshness.UNKNOWN, LocationFreshnessRules.presenceFreshness(0L, now))
        assertEquals(PresenceFreshness.UNKNOWN, LocationFreshnessRules.presenceFreshness(-1L, now))
    }

    @Test
    fun two_state_presence_only_online_with_fresh_last_seen_is_online() {
        assertEquals(
            DevicePresence.ONLINE,
            LocationFreshnessRules.devicePresence(DevicePresence.ONLINE, now - 30_000L, now),
        )
        assertEquals(
            DevicePresence.ONLINE,
            LocationFreshnessRules.devicePresence(DevicePresence.ONLINE, now - 300_000L, now),
        )
        assertEquals(
            DevicePresence.OFFLINE,
            LocationFreshnessRules.devicePresence(DevicePresence.ONLINE, now - 300_001L, now),
        )
        assertEquals(
            DevicePresence.OFFLINE,
            LocationFreshnessRules.devicePresence(DevicePresence.OFFLINE, now - 30_000L, now),
        )
        assertEquals(
            DevicePresence.OFFLINE,
            LocationFreshnessRules.devicePresence(DevicePresence.ONLINE, null, now),
        )
        assertEquals(
            DevicePresence.OFFLINE,
            LocationFreshnessRules.devicePresence(DevicePresence.ONLINE, 0L, now),
        )
        assertEquals(
            DevicePresence.OFFLINE,
            LocationFreshnessRules.devicePresence(DevicePresence.ONLINE, now + 1L, now),
        )
    }

    @Test
    fun thresholds_match_the_approved_contract() {
        assertEquals(10 * minute, LocationFreshnessRules.AVAILABLE_MAX_AGE_MS)
        assertEquals(60 * minute, LocationFreshnessRules.STALE_MAX_AGE_MS)
        assertEquals(30 * minute, LocationFreshnessRules.PRESENCE_RECENT_MAX_AGE_MS)
    }
}
