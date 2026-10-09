package org.hearthlane.location

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.PresenceFreshness
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Tests for the SSE-driven map query loop: no query until a refresh is
 * requested, one query per conflated burst, no overlapping GETs, and stop
 * semantics. The last snapshot keeps aging locally after a relay failure.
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
    fun `start does not query until a refresh is requested`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = { counter++; MapQueryResult(MapQueryStatus.OK) },
            scope = backgroundScope,
        )
        controller.start()
        runCurrent()
        assertEquals("no periodic polling: no query without a refresh", 0, counter)
        assertTrue(controller.state.value.running)
    }

    @Test
    fun `a refresh runs exactly one immediate query`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = {
                counter++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d$counter")))
            },
            scope = backgroundScope,
        )
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        runCurrent()
        assertEquals(1, counter)
        assertEquals("d1", controller.state.value.devices.single().deviceId)
        assertEquals(MapQueryStatus.OK, controller.state.value.status)
        assertNull(controller.state.value.lastError)
    }

    @Test
    fun `a burst of refreshes is coalesced into a single query`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = { counter++; MapQueryResult(MapQueryStatus.OK) },
            scope = backgroundScope,
        )
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        controller.refresh(MapQueryReason.SSE_EVENT)
        controller.refresh(MapQueryReason.SSE_EVENT)
        runCurrent()
        assertEquals(1, counter)
    }

    @Test
    fun `an event during a running query is not lost and triggers one follow-up`() = runTest {
        var counter = 0
        val firstQuery = CompletableDeferred<Unit>()
        val controller = MapActiveQueryController(
            query = {
                counter++
                if (counter == 1) firstQuery.await()
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d$counter")))
            },
            scope = backgroundScope,
        )
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        runCurrent()
        assertEquals("the initial query is in flight", 1, counter)

        // Several events race with the running GET: they must be condensed into
        // one follow-up, never dropped.
        controller.refresh(MapQueryReason.SSE_EVENT)
        controller.refresh(MapQueryReason.SSE_EVENT)
        controller.refresh(MapQueryReason.SSE_EVENT)
        runCurrent()
        assertEquals("no overlapping GET", 1, counter)

        firstQuery.complete(Unit)
        runCurrent()
        assertEquals("exactly one coalesced follow-up GET", 2, counter)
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
            scope = backgroundScope,
        )
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        runCurrent()
        assertEquals(1, controller.state.value.devices.size)

        failNext = true
        controller.refresh(MapQueryReason.SSE_EVENT)
        runCurrent()
        assertEquals(1, controller.state.value.devices.size)
        assertEquals(MapQueryStatus.ERROR, controller.state.value.status)
        assertTrue(controller.state.value.lastError != null)
    }

    @Test
    fun `preserved snapshot keeps aging locally after a relay failure`() = runTest {
        val recordedAt = 1_000L
        val controller = MapActiveQueryController(
            query = { MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d1", recordedAt))) },
            scope = backgroundScope,
        )
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        runCurrent()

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
            query = { counter++; MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("$counter"))) },
            scope = backgroundScope,
        )
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        runCurrent()
        val countAfterFirst = controller.state.value.updateCount

        controller.stop()
        runCurrent()
        assertFalse(controller.state.value.running)

        controller.refresh(MapQueryReason.SSE_EVENT)
        runCurrent()
        assertEquals(countAfterFirst, controller.state.value.updateCount)
    }

    @Test
    fun `start while already running is a no-op`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = { counter++; MapQueryResult(MapQueryStatus.OK) },
            scope = backgroundScope,
        )
        controller.start()
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        runCurrent()
        assertEquals(1, counter)
    }

    @Test
    fun `refresh after stop is a no-op`() = runTest {
        var counter = 0
        val controller = MapActiveQueryController(
            query = { counter++; MapQueryResult(MapQueryStatus.OK) },
            scope = backgroundScope,
        )
        controller.start()
        controller.refresh(MapQueryReason.INITIAL)
        runCurrent()
        controller.stop()
        runCurrent()
        controller.refresh(MapQueryReason.SSE_EVENT)
        runCurrent()
        assertEquals(1, counter)
    }

    @Test
    fun `onResult reports the reason and outcome`() = runTest {
        val seen = mutableListOf<Pair<MapQueryReason, MapQueryStatus>>()
        val controller = MapActiveQueryController(
            query = { MapQueryResult(MapQueryStatus.OK) },
            scope = backgroundScope,
            onResult = { reason, result -> seen += reason to result.status },
        )
        controller.start()
        controller.refresh(MapQueryReason.SSE_EVENT)
        runCurrent()
        assertEquals(listOf(MapQueryReason.SSE_EVENT to MapQueryStatus.OK), seen)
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
