package org.hearthlane.location

import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.PresenceFreshness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure tests for local aging and for the independence of the position and
 * presence dimensions. No sleeps: [resolvedAt] is called with an explicit
 * `now`, exactly what the UI ticker does while the Locations screen is open.
 */
class DeviceLocationAgingTest {

    private val minute = 60_000L
    private val t = 1_700_000_000_000L

    private fun knownState(recordedAt: Long, publishedAt: Long? = null) = DeviceLocationState(
        deviceId = "d1",
        label = "d1",
        position = PositionState.Known(
            latitude = 1.0,
            longitude = 2.0,
            accuracyMeters = 10f,
            recordedAtEpochMs = recordedAt,
            freshness = PositionFreshness.AVAILABLE,
        ),
        publishedAtEpochMs = publishedAt,
        presence = PresenceFreshness.RECENT,
    )

    private fun noneState(publishedAt: Long? = null) = DeviceLocationState(
        deviceId = "d1",
        label = "d1",
        position = PositionState.None,
        publishedAtEpochMs = publishedAt,
        presence = PresenceFreshness.UNKNOWN,
    )

    private fun DeviceLocationState.position(): PositionFreshness? =
        (position as? PositionState.Known)?.freshness

    // ---- Local aging without any new relay response ----

    @Test
    fun `position ages locally across all thresholds`() {
        val state = knownState(recordedAt = t)

        assertEquals(PositionFreshness.AVAILABLE, state.resolvedAt(t + 9 * minute + 59_000L).position())
        assertEquals(PositionFreshness.STALE, state.resolvedAt(t + 10 * minute + 1_000L).position())
        assertEquals(PositionFreshness.STALE, state.resolvedAt(t + 59 * minute + 59_000L).position())
        assertEquals(PositionFreshness.UNKNOWN, state.resolvedAt(t + 60 * minute + 1_000L).position())
    }

    @Test
    fun `presence ages locally across its threshold`() {
        val state = knownState(recordedAt = t, publishedAt = t)

        assertEquals(PresenceFreshness.RECENT, state.resolvedAt(t + 29 * minute + 59_000L).presence)
        assertEquals(PresenceFreshness.OLD, state.resolvedAt(t + 30 * minute + 1_000L).presence)
    }

    // ---- Combination matrix: presence never changes position ----

    private fun assertCombo(
        recordedAtAgeMs: Long,
        publishedAtAgeMs: Long?,
        expectedPosition: PositionFreshness,
        expectedPresence: PresenceFreshness,
    ) {
        val state = knownState(
            recordedAt = t,
            publishedAt = publishedAtAgeMs?.let { t + recordedAtAgeMs - it },
        )
        val resolved = state.resolvedAt(t + recordedAtAgeMs)
        assertEquals("position", expectedPosition, resolved.position())
        assertEquals("presence", expectedPresence, resolved.presence)
    }

    @Test
    fun `available position combinations`() {
        assertCombo(5 * minute, 2 * minute, PositionFreshness.AVAILABLE, PresenceFreshness.RECENT)
        assertCombo(5 * minute, 45 * minute, PositionFreshness.AVAILABLE, PresenceFreshness.OLD)
        assertCombo(5 * minute, null, PositionFreshness.AVAILABLE, PresenceFreshness.UNKNOWN)
    }

    @Test
    fun `stale position combinations`() {
        assertCombo(25 * minute, 2 * minute, PositionFreshness.STALE, PresenceFreshness.RECENT)
        assertCombo(25 * minute, 45 * minute, PositionFreshness.STALE, PresenceFreshness.OLD)
        assertCombo(25 * minute, null, PositionFreshness.STALE, PresenceFreshness.UNKNOWN)
    }

    @Test
    fun `unknown position combinations`() {
        assertCombo(2 * 60 * minute, 2 * minute, PositionFreshness.UNKNOWN, PresenceFreshness.RECENT)
        assertCombo(2 * 60 * minute, 45 * minute, PositionFreshness.UNKNOWN, PresenceFreshness.OLD)
        assertCombo(2 * 60 * minute, null, PositionFreshness.UNKNOWN, PresenceFreshness.UNKNOWN)
    }

    @Test
    fun `no position combinations keep presence independent`() {
        assertEquals(PresenceFreshness.RECENT, noneState(publishedAt = t).resolvedAt(t + 2 * minute).presence)
        assertEquals(PresenceFreshness.OLD, noneState(publishedAt = t).resolvedAt(t + 45 * minute).presence)
        assertEquals(PresenceFreshness.UNKNOWN, noneState(publishedAt = null).resolvedAt(t + 2 * minute).presence)
        assertNull(noneState(publishedAt = t).resolvedAt(t + 2 * minute).position())
    }

    @Test
    fun `presence never alters position freshness`() {
        val recordedAt = t
        val now = t + 25 * minute
        val withRecentPresence = knownState(recordedAt, publishedAt = now - 2 * minute).resolvedAt(now)
        val withOldPresence = knownState(recordedAt, publishedAt = t - 45 * minute).resolvedAt(now)
        val withNoPresence = knownState(recordedAt, publishedAt = null).resolvedAt(now)

        assertEquals(PositionFreshness.STALE, withRecentPresence.position())
        assertEquals(PositionFreshness.STALE, withOldPresence.position())
        assertEquals(PositionFreshness.STALE, withNoPresence.position())
    }

    // ---- Marker projection: UNKNOWN and NO_POSITION never plot ----

    @Test
    fun `marker is plotted for available and stale only`() {
        val available = knownState(recordedAt = t).resolvedAt(t + 5 * minute)
        val stale = knownState(recordedAt = t).resolvedAt(t + 25 * minute)
        val unknown = knownState(recordedAt = t).resolvedAt(t + 2 * 60 * minute)

        assertNotNull(available.toMarker())
        assertEquals(PositionFreshness.AVAILABLE, available.toMarker()!!.freshness)
        assertNotNull(stale.toMarker())
        assertEquals(PositionFreshness.STALE, stale.toMarker()!!.freshness)
        assertNull("an UNKNOWN position must not plot a normal marker", unknown.toMarker())
        assertNull("NO_POSITION must never invent a marker", noneState().toMarker())
    }

    // ---- Historical (last-known) projection: UI-only, separate from toMarker ----

    @Test
    fun `last-known projection exists only for an unknown known position`() {
        val available = knownState(recordedAt = t).resolvedAt(t + 5 * minute)
        val stale = knownState(recordedAt = t).resolvedAt(t + 25 * minute)
        val unknown = knownState(recordedAt = t).resolvedAt(t + 2 * 60 * minute)

        assertNull("AVAILABLE already has a normal marker", available.toLastKnownMarker())
        assertNull("STALE already has a normal marker", stale.toLastKnownMarker())
        assertNotNull(unknown.toLastKnownMarker())
        assertEquals("the historical projection keeps the coordinates", 1.0, unknown.toLastKnownMarker()!!.latitude, 0.0)
        assertEquals(2.0, unknown.toLastKnownMarker()!!.longitude, 0.0)
        assertNull("NO_POSITION has nothing to reveal", noneState().toLastKnownMarker())
    }

    @Test
    fun `unknown stays out of the normal list but is reveal-able historically`() {
        val unknown = knownState(recordedAt = t).resolvedAt(t + 2 * 60 * minute)

        assertNull(unknown.toMarker())
        assertNotNull(unknown.toLastKnownMarker())
        assertEquals(PositionFreshness.UNKNOWN, unknown.toLastKnownMarker()!!.freshness)
    }

    @Test
    fun `a freshness upgrade swaps the historical projection for a normal marker`() {
        val recordedAt = t
        val unknown = knownState(recordedAt).resolvedAt(t + 2 * 60 * minute)
        val available = knownState(recordedAt).resolvedAt(t + 5 * minute)

        assertNotNull(unknown.toLastKnownMarker())
        assertNull(unknown.toMarker())
        assertNull(available.toLastKnownMarker())
        assertNotNull(available.toMarker())
    }

    @Test
    fun `cached position counts known exactly when a usable position exists`() {
        val unknown = knownState(recordedAt = t).resolvedAt(t + 2 * 60 * minute)
        val available = knownState(recordedAt = t).resolvedAt(t + 5 * minute)

        assertTrue("an UNKNOWN last-known is still cached data", hasCachedPosition(listOf(unknown)))
        assertTrue(hasCachedPosition(listOf(available)))
        assertFalse("NO_POSITION is not cached data", hasCachedPosition(listOf(noneState())))
        assertFalse(hasCachedPosition(emptyList()))
    }
}
