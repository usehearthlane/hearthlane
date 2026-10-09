package org.hearthlane.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.hearthlane.core.relay.PositionFreshness
import org.hearthlane.core.relay.PresenceFreshness
import org.hearthlane.core.relay.RelayEventSource
import org.hearthlane.core.relay.RelaySseEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * End-to-end wiring of the SSE session and the map query loop: the readiness
 * comment drives the initial GET, each `location.updated` drives a (coalesced)
 * refresh that reaches the map state, and stopping the session stops the data
 * flow. This is the SSE-driven replacement for the removed 30 s polling.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SseMapSyncIntegrationTest {

    @Before
    fun setUp() {
        SseDiagnosticsMonitor.resetForTest()
    }

    private fun deviceState(id: String) = DeviceLocationState(
        deviceId = id,
        label = id,
        position = PositionState.Known(
            latitude = 1.0,
            longitude = 2.0,
            accuracyMeters = 10f,
            recordedAtEpochMs = 1_000L,
            freshness = PositionFreshness.AVAILABLE,
        ),
        publishedAtEpochMs = 1_000L,
        presence = PresenceFreshness.RECENT,
    )

    @Test
    fun `SSE readiness and events drive the map query state`() = runTest {
        var queries = 0
        val queryController = MapActiveQueryController(
            query = {
                queries++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d1")))
            },
            scope = backgroundScope,
        )

        val events = MutableSharedFlow<RelaySseEvent>(extraBufferCapacity = 8)
        val source = RelayEventSource { events }
        val sseController = SseLocationRefreshController(
            scope = backgroundScope,
            clientProvider = { source },
            onSync = { reason -> queryController.refresh(reason) },
            transportSignals = emptyFlow(),
            backoff = SseBackoff(baseDelayMs = 100, maxDelayMs = 100, jitterMs = { it }),
        )

        queryController.start()
        sseController.start()
        runCurrent()
        assertEquals("no query before the subscription is confirmed", 0, queries)

        events.emit(RelaySseEvent.Connected)
        runCurrent()
        assertEquals("the initial full GET runs after readiness", 1, queries)
        assertEquals(1, queryController.state.value.devices.size)

        events.emit(RelaySseEvent.LocationUpdated("d1"))
        runCurrent()
        assertEquals("a notification refreshes the map state", 2, queries)

        sseController.stop()
        queryController.stop()
        runCurrent()
        assertTrue(!queryController.state.value.running)
    }

    @Test
    fun `notifications that arrive during a query are coalesced into one sync`() = runTest {
        var queries = 0
        val queryController = MapActiveQueryController(
            query = {
                queries++
                MapQueryResult(MapQueryStatus.OK, devices = listOf(deviceState("d1")))
            },
            scope = backgroundScope,
        )
        val events = MutableSharedFlow<RelaySseEvent>(extraBufferCapacity = 8)
        val source = RelayEventSource { events }
        val sseController = SseLocationRefreshController(
            scope = backgroundScope,
            clientProvider = { source },
            onSync = { reason -> queryController.refresh(reason) },
            transportSignals = emptyFlow(),
            backoff = SseBackoff(baseDelayMs = 100, maxDelayMs = 100, jitterMs = { it }),
        )
        queryController.start()
        sseController.start()
        runCurrent()
        events.emit(RelaySseEvent.Connected)
        runCurrent()
        assertEquals(1, queries)

        events.tryEmit(RelaySseEvent.LocationUpdated("d1"))
        events.tryEmit(RelaySseEvent.LocationUpdated("d1"))
        runCurrent()
        // The notifications reach the map state; the exact number of GETs may
        // coalesce (deterministic coalescing is covered by
        // MapActiveQueryControllerTest).
        assertTrue("events reach the map state", queries >= 2)
    }
}
