package org.hearthlane.location

import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.PresenceFreshness
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the map-active loop: immediate first query, fixed cadence and
 * stop semantics (the previous result is kept, no further query runs). The last
 * snapshot keeps aging locally after a relay failure.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MapActiveQueryControllerTest {

    private val minute = 60_000L

    private fun deviceState(id: String, recordedAt: Long = 1_000L) = DeviceLocationState(
        deviceId = id,
        label = id,
        position = PositionState.Known(
            latitude = 1.0,
            longitude = 2.0,
            accuracyMeters = 10f,
            recordedAtEpochMs = recordedAt,
            freshness = PositionFreshness.AVAILABLE,
        ),
        publishedAtEpochMs = recordedAt,
        presence = PresenceFreshness.RECENT,
    )

    @Test
    fun `start runs an immediate query then repeats at the interval`() = runTest {
        var counter = 0L
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(
                    MapQueryStatus.OK,
                    devices = listOf(deviceState("d$counter")),
                )
            },
            intervalMs = { 1_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        assertEquals(1, controller.state.value.updateCount)
        assertEquals("d1", controller.state.value.devices.single().deviceId)
        assertTrue(controller.state.value.status == MapQueryStatus.OK)
        assertNull(controller.state.value.lastError)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, controller.state.value.updateCount)
        assertEquals("d2", controller.state.value.devices.single().deviceId)
    }

    @Test
    fun `transient failure keeps the previous devices`() = runTest {
        var failNext = false
        val controller = MapActiveQueryController(
            query = {
                if (failNext) {
                    MapQueryResult(MapQueryStatus.ERROR, errorMessage = "boom")
                } else {
                    MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d1")))
                }
            },
            intervalMs = { 1_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        assertEquals(1, controller.state.value.devices.size)

        failNext = true
        advanceTimeBy(1_000L)
        runCurrent()

        // Devices survive; the failure is recorded so the UI can surface it.
        assertEquals(1, controller.state.value.devices.size)
        assertEquals(controller.state.value.status, MapQueryStatus.ERROR)
        assertTrue(controller.state.value.lastError != null)
    }

    @Test
    fun `preserved snapshot keeps aging locally after a relay failure`() = runTest {
        val recordedAt = 1_000L
        val controller = MapActiveQueryController(
            query = {
                // The only successful cycle: the device is AVAILABLE at query
                // time (recordedAt + 9 min).
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d1", recordedAt)))
            },
            intervalMs = { 1_000L },
            scope = backgroundScope,
        )
        controller.start()
        runCurrent()

        // No further relay response: the snapshot is frozen but local aging
        // keeps advancing, so the same device turns STALE then UNKNOWN.
        val snapshot = controller.state.value.devices
        val atAvailable = snapshot.map { it.resolvedAt(recordedAt + 9 * minute) }.single()
        val atStale = snapshot.map { it.resolvedAt(recordedAt + 20 * minute) }.single()
        val atUnknown = snapshot.map { it.resolvedAt(recordedAt + 90 * minute) }.single()

        assertEquals(PositionFreshness.AVAILABLE, (atAvailable.position as PositionState.Known).freshness)
        assertEquals(PositionFreshness.STALE, (atStale.position as PositionState.Known).freshness)
        assertEquals(PositionFreshness.UNKNOWN, (atUnknown.position as PositionState.Known).freshness)
    }

    @Test
    fun `stop cancels the loop and no further queries run`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("$counter")))
            },
            intervalMs = { 1_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        val countAfterFirst = controller.state.value.updateCount

        controller.stop()
        runCurrent()
        assertFalse(controller.state.value.running)

        advanceTimeBy(10_000L)
        runCurrent()
        assertEquals(countAfterFirst, controller.state.value.updateCount)
    }

    @Test
    fun `start while already running is a no-op`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("$counter")))
            },
            intervalMs = { 1_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        controller.start()
        runCurrent()

        assertEquals(1, controller.state.value.updateCount)
    }

    @Test
    fun `refresh runs an immediate query without waiting for the interval`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d$counter")))
            },
            intervalMs = { 30_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        assertEquals(1, counter)

        controller.refresh(MapQueryReason.MANUAL_REFRESH)
        runCurrent()
        assertEquals(2, counter)
        assertEquals(2, controller.state.value.updateCount)
    }

    @Test
    fun `refresh near a periodic tick keeps a single loop`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d$counter")))
            },
            intervalMs = { 1_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        assertEquals(1, counter)

        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(2, counter)

        controller.refresh()
        runCurrent()
        assertEquals(3, counter)

        // The loop keeps running at its normal cadence: no duplicate loop.
        advanceTimeBy(1_000L)
        runCurrent()
        assertEquals(4, counter)
        assertTrue(controller.state.value.running)
    }

    @Test
    fun `refresh after stop is a no-op`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d$counter")))
            },
            intervalMs = { 1_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        val afterFirst = counter

        controller.stop()
        runCurrent()
        controller.refresh()
        advanceTimeBy(10_000L)
        runCurrent()

        assertEquals(afterFirst, counter)
        assertFalse(controller.state.value.running)
    }

    @Test
    fun `periodic polling remains on the configured interval`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(MapQueryStatus.OK)
            },
            intervalMs = { 30_000L },
            scope = backgroundScope,
        )

        controller.start()
        runCurrent()
        assertEquals(1, counter)

        advanceTimeBy(29_999L)
        runCurrent()
        assertEquals(1, counter)

        advanceTimeBy(1L)
        runCurrent()
        assertEquals(2, counter)
    }

    @Test
    fun `observed recordedAt age uses the newest known position`() {
        val devices = listOf(
            deviceState("a", recordedAt = 90_000L),
            deviceState("b", recordedAt = 95_000L),
        )
        assertEquals(5_000L, newestObservedRecordedAtAgeMs(devices, 100_000L))
    }

    @Test
    fun `observed recordedAt age is null without a known position`() {
        assertEquals(null, newestObservedRecordedAtAgeMs(emptyList(), 100_000L))
    }
}
