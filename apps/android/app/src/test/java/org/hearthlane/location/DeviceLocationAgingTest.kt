package org.hearthlane.location

import org.hearthlane.core.relay.DevicePresence
import org.hearthlane.core.relay.PositionFreshness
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

    private fun knownState(recordedAt: Long, lastSeen: Long? = null) = DeviceLocationState(
        deviceId = "d1",
        label = "d1",
        position = PositionState.Known(
            latitude = 1.0,
            longitude = 2.0,
            accuracyMeters = 10f,
            recordedAtEpochMs = recordedAt,
            freshness = PositionFreshness.AVAILABLE,
        ),
        presence = if (lastSeen != null) DevicePresence.ONLINE else DevicePresence.OFFLINE,
        lastSeenAtEpochMs = lastSeen,
    )

    private fun noneState(lastSeen: Long? = null) = DeviceLocationState(
        deviceId = "d1",
        label = "d1",
        position = PositionState.None,
        presence = if (lastSeen != null) DevicePresence.ONLINE else DevicePresence.OFFLINE,
        lastSeenAtEpochMs = lastSeen,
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
    fun `presence ages locally across the five minute threshold`() {
        val state = knownState(recordedAt = t, lastSeen = t)

        assertEquals(DevicePresence.ONLINE, state.resolvedAt(t + 90_000L).presence)
        assertEquals(DevicePresence.ONLINE, state.resolvedAt(t + 120_000L).presence)
        // The threshold is inclusive: exactly 300 s is still online.
        assertEquals(DevicePresence.ONLINE, state.resolvedAt(t + 300_000L).presence)
        assertEquals(DevicePresence.OFFLINE, state.resolvedAt(t + 300_001L).presence)
    }

    @Test
    fun `missing presence evidence stays offline locally`() {
        val state = knownState(recordedAt = t, lastSeen = null)
        assertEquals(DevicePresence.OFFLINE, state.resolvedAt(t + 5 * minute).presence)
    }

    @Test
    fun `offline presence stays offline locally`() {
        val state = DeviceLocationState(
            deviceId = "d1",
            label = "d1",
            position = PositionState.None,
            presence = DevicePresence.OFFLINE,
            lastSeenAtEpochMs = t,
        )
        assertEquals(DevicePresence.OFFLINE, state.resolvedAt(t + minute).presence)
    }

    // ---- Combination matrix: presence never changes position ----

    private fun assertCombo(
        recordedAtAgeMs: Long,
        lastSeenAgeMs: Long?,
        expectedPosition: PositionFreshness,
        expectedPresence: DevicePresence,
    ) {
        val state = knownState(
            recordedAt = t,
            lastSeen = lastSeenAgeMs?.let { t + recordedAtAgeMs - it },
        )
        val resolved = state.resolvedAt(t + recordedAtAgeMs)
        assertEquals("position", expectedPosition, resolved.position())
        assertEquals("presence", expectedPresence, resolved.presence)
    }

    @Test
    fun `available position combinations`() {
        assertCombo(5 * minute, 30_000L, PositionFreshness.AVAILABLE, DevicePresence.ONLINE)
        assertCombo(5 * minute, 5 * minute + 1_000L, PositionFreshness.AVAILABLE, DevicePresence.OFFLINE)
        assertCombo(5 * minute, null, PositionFreshness.AVAILABLE, DevicePresence.OFFLINE)
    }

    @Test
    fun `stale position combinations`() {
        assertCombo(25 * minute, 30_000L, PositionFreshness.STALE, DevicePresence.ONLINE)
        assertCombo(25 * minute, 5 * minute + 1_000L, PositionFreshness.STALE, DevicePresence.OFFLINE)
        assertCombo(25 * minute, null, PositionFreshness.STALE, DevicePresence.OFFLINE)
    }

    @Test
    fun `unknown position combinations`() {
        assertCombo(2 * 60 * minute, 30_000L, PositionFreshness.UNKNOWN, DevicePresence.ONLINE)
        assertCombo(2 * 60 * minute, 5 * minute + 1_000L, PositionFreshness.UNKNOWN, DevicePresence.OFFLINE)
        assertCombo(2 * 60 * minute, null, PositionFreshness.UNKNOWN, DevicePresence.OFFLINE)
    }

    @Test
    fun `no position combinations keep presence independent`() {
        assertEquals(DevicePresence.ONLINE, noneState(lastSeen = t).resolvedAt(t + 30_000L).presence)
        assertEquals(DevicePresence.OFFLINE, noneState(lastSeen = t).resolvedAt(t + 5 * minute + 1_000L).presence)
        assertEquals(DevicePresence.OFFLINE, noneState(lastSeen = null).resolvedAt(t + 30_000L).presence)
        assertNull(noneState(lastSeen = t).resolvedAt(t + 30_000L).position())
    }

    @Test
    fun `presence never alters position freshness`() {
        val recordedAt = t
        val now = t + 25 * minute
        val withOnlinePresence = knownState(recordedAt, lastSeen = now - 30_000L).resolvedAt(now)
        val withOfflinePresence = knownState(recordedAt, lastSeen = t - 45 * minute).resolvedAt(now)
        val withNoPresence = knownState(recordedAt, lastSeen = null).resolvedAt(now)

        assertEquals(PositionFreshness.STALE, withOnlinePresence.position())
        assertEquals(PositionFreshness.STALE, withOfflinePresence.position())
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
