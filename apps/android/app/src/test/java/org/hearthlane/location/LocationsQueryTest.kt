package org.hearthlane.location

import org.hearthlane.core.relay.DeviceLocation
import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.DevicePresence
import org.hearthlane.test.FakeRelayClient
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the Locations query: last-known semantics, position freshness from
 * `recordedAt`, presence from `publishedAt` (independent dimensions) and the
 * distinct failure outcomes.
 */
class LocationsQueryTest {

    private val minute = 60_000L

    private fun queryFor(
        relay: FakeRelayClient,
        clockMs: Long = 1_000L,
    ) = LocationsQuery(
        client = { relay },
        clockMs = { clockMs },
    )

    private fun DeviceLocationState.known(): PositionState.Known =
        position as PositionState.Known

    @Test
    fun `empty relay resolves to OK with no devices`() = runTest {
        val result = queryFor(FakeRelayClient()).run()

        assertEquals(MapQueryStatus.OK, result.status)
        assertTrue(result.devices.isEmpty())
    }

    @Test
    fun `device with location gets a known position labelled by nickname`() = runTest {
        val relay = FakeRelayClient()
        relay.setNickname("d1", "Mom")
        relay.publishLocation(
            "d1",
            DeviceLocation(latitude = -23.5, longitude = -46.6, accuracy = 15f, recordedAtEpochMs = 500L),
        )

        val result = queryFor(relay, clockMs = 1_000L).run()

        assertEquals(MapQueryStatus.OK, result.status)
        val device = result.devices.single()
        assertEquals("d1", device.deviceId)
        assertEquals("Mom", device.label)
        assertEquals(-23.5, device.known().latitude, 0.0)
        assertEquals(15f, device.known().accuracyMeters, 0f)
    }

    @Test
    fun `device id is the label when no nickname is configured`() = runTest {
        val relay = FakeRelayClient()
        relay.publishLocation(
            "d1",
            DeviceLocation(latitude = -23.5, longitude = -46.6, accuracy = 15f, recordedAtEpochMs = 500L),
        )

        val result = queryFor(relay).run()

        assertEquals("d1", result.devices.single().label)
    }

    @Test
    fun `devices unknown to the relay are omitted`() = runTest {
        val relay = FakeRelayClient()
        relay.publishLocation(
            "d1",
            DeviceLocation(latitude = -23.5, longitude = -46.6, accuracy = 15f, recordedAtEpochMs = 500L),
        )
        // d2 was never published nor nicknamed: the relay does not know it.

        val result = queryFor(relay).run()

        assertEquals(listOf("d1"), result.devices.map { it.deviceId })
    }

    @Test
    fun `position freshness derives from recordedAt boundaries`() = runTest {
        val relay = FakeRelayClient()
        val recordedAt = 1_000_000L
        relay.publishLocation("d1", DeviceLocation(-1.0, 2.0, 10f, recordedAt))

        val available = queryFor(relay, clockMs = recordedAt + 10 * minute).run()
        val stale = queryFor(relay, clockMs = recordedAt + 10 * minute + 1_000L).run()
        val atLimit = queryFor(relay, clockMs = recordedAt + 60 * minute).run()
        val unknown = queryFor(relay, clockMs = recordedAt + 60 * minute + 1_000L).run()

        assertEquals(PositionFreshness.AVAILABLE, available.devices.single().known().freshness)
        assertEquals(PositionFreshness.STALE, stale.devices.single().known().freshness)
        assertEquals(PositionFreshness.STALE, atLimit.devices.single().known().freshness)
        assertEquals(PositionFreshness.UNKNOWN, unknown.devices.single().known().freshness)
    }

    @Test
    fun `position freshness ignores publishedAt`() = runTest {
        val relay = FakeRelayClient()
        val now = System.currentTimeMillis()
        // Measured two hours ago, but published just now by the fake.
        relay.publishLocation("d1", DeviceLocation(-1.0, 2.0, 10f, recordedAtEpochMs = now - 2 * 60 * minute))
        val publishedAt = relay.getLocation("d1")!!.publishedAtEpochMs!!

        val result = queryFor(relay, clockMs = publishedAt + 2 * minute).run()

        assertEquals(PositionFreshness.UNKNOWN, result.devices.single().known().freshness)
        assertEquals(DevicePresence.ONLINE, result.devices.single().presence)
        assertTrue(publishedAt > now - 2 * 60 * minute)
    }

    @Test
    fun `device without a usable recordedAt is NO_POSITION but keeps presence`() = runTest {
        val relay = FakeRelayClient()
        relay.publishLocation("d1", DeviceLocation(1.0, 2.0, 10f, recordedAtEpochMs = null))
        val publishedAt = relay.getLocation("d1")!!.publishedAtEpochMs!!

        val result = queryFor(relay, clockMs = publishedAt + minute).run()

        val device = result.devices.single()
        assertTrue(device.position is PositionState.None)
        assertEquals(DevicePresence.ONLINE, device.presence)
    }

    @Test
    fun `device presence is carried independently from the position`() = runTest {
        val relay = FakeRelayClient()
        relay.publishPresence("onlineOnly")
        relay.publishLocation("offlineWithLocation", DeviceLocation(1.0, 2.0, 5f, recordedAtEpochMs = 1_000L))
        relay.markOffline("offlineWithLocation")

        val result = queryFor(relay).run()

        val byId = result.devices.associateBy { it.deviceId }
        assertEquals(DevicePresence.ONLINE, byId["onlineOnly"]!!.presence)
        assertTrue("an online device may have no position", byId["onlineOnly"]!!.position is PositionState.None)
        assertEquals(DevicePresence.OFFLINE, byId["offlineWithLocation"]!!.presence)
        assertTrue(
            "an offline device keeps its last known position",
            byId["offlineWithLocation"]!!.position is PositionState.Known,
        )
    }

    @Test
    fun `no presence evidence maps to offline`() = runTest {
        val relay = FakeRelayClient()
        relay.setNickname("d1", "Car")

        val result = queryFor(relay).run()

        assertEquals(DevicePresence.OFFLINE, result.devices.single().presence)
        assertNull(result.devices.single().lastSeenAtEpochMs)
    }

    @Test
    fun `relay unavailable resolves to RELAY_UNREACHABLE`() = runTest {
        val result = LocationsQuery(client = { null }).run()

        assertEquals(MapQueryStatus.RELAY_UNREACHABLE, result.status)
        assertTrue(result.devices.isEmpty())
    }

    @Test
    fun `relay request failure resolves to ERROR with message`() = runTest {
        val failing = FakeRelayClient().apply { failReads = true }
        val result = queryFor(failing).run()

        assertEquals(MapQueryStatus.ERROR, result.status)
        assertTrue(!result.errorMessage.isNullOrBlank())
    }

    @Test
    fun `all unknown devices with coordinates project to historical markers simultaneously`() {
        val minute = 60_000L
        val now = 1_000_000L
        val available = knownState("a", PositionFreshness.AVAILABLE, now - 1 * minute)
        val unknownB = knownState("b", PositionFreshness.UNKNOWN, now - 90 * minute)
        val unknownC = knownState("c", PositionFreshness.UNKNOWN, now - 120 * minute)
        val noPosition = DeviceLocationState("d", "D", PositionState.None, DevicePresence.OFFLINE, null)

        // AVAILABLE projects a normal marker and never a historical one.
        assertTrue(available.toMarker()?.deviceId == "a")
        assertTrue(available.toLastKnownMarker() == null)

        // Every UNKNOWN device with valid coordinates projects a historical marker.
        val historical = listOf(unknownB, unknownC).mapNotNull { it.toLastKnownMarker() }
        assertEquals(listOf("b", "c"), historical.map { it.deviceId })
        assertTrue(unknownB.toMarker() == null)
        assertTrue(unknownC.toMarker() == null)

        // NO_POSITION never invents a marker.
        assertTrue(noPosition.toMarker() == null)
        assertTrue(noPosition.toLastKnownMarker() == null)
    }

    @Test
    fun `mixed available stale and unknown devices render their own marker kinds`() {
        val minute = 60_000L
        val now = 1_000_000L
        val devices = listOf(
            knownState("a", PositionFreshness.AVAILABLE, now - 1 * minute),
            knownState("b", PositionFreshness.STALE, now - 20 * minute),
            knownState("c", PositionFreshness.UNKNOWN, now - 90 * minute),
            DeviceLocationState("d", "D", PositionState.None, DevicePresence.OFFLINE, null),
        )

        assertEquals(listOf("a", "b"), devices.mapNotNull { it.toMarker() }.map { it.deviceId })
        assertEquals(listOf("c"), devices.mapNotNull { it.toLastKnownMarker() }.map { it.deviceId })
    }

    private fun knownState(deviceId: String, freshness: PositionFreshness, recordedAt: Long) =
        DeviceLocationState(
            deviceId = deviceId,
            label = deviceId,
            position = PositionState.Known(
                latitude = -23.0,
                longitude = -46.0,
                accuracyMeters = 10f,
                recordedAtEpochMs = recordedAt,
                freshness = freshness,
            ),
            presence = DevicePresence.ONLINE,
            lastSeenAtEpochMs = recordedAt,
        )
}
