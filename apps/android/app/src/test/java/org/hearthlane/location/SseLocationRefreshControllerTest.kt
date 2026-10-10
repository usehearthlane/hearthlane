package org.hearthlane.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.hearthlane.controller.RelayProbeOutcome
import org.hearthlane.controller.RelayProbeReason
import org.hearthlane.core.relay.RelayConnection
import org.hearthlane.core.relay.RelayEventSource
import org.hearthlane.core.relay.RelaySseEvent
import org.hearthlane.core.relay.RelayTransportKind
import org.hearthlane.core.relay.RelaySseException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SseLocationRefreshControllerTest {

    private val reasons = mutableListOf<MapQueryReason>()

    @Before
    fun setUp() {
        reasons.clear()
        SseDiagnosticsMonitor.resetForTest()
    }

    private fun controller(
        scope: CoroutineScope,
        provider: suspend () -> RelayEventSource?,
        signals: Flow<RelayProbeOutcome> = emptyFlow(),
        transport: () -> String? = { null },
    ) = SseLocationRefreshController(
        scope = scope,
        clientProvider = provider,
        transportProvider = transport,
        onSync = { reasons += it },
        transportSignals = signals,
        backoff = SseBackoff(baseDelayMs = 100, maxDelayMs = 100, jitterMs = { it }),
        clockMs = { 0L },
    )

    private fun connectedSource(
        extra: List<RelaySseEvent> = emptyList(),
        stayOpen: Boolean = true,
    ) = FakeEventSource(listOf(RelaySseEvent.Connected) + extra, stayOpen = stayOpen)

    @Test
    fun `connected comment triggers the initial synchronization`() = runTest {
        val c = controller(backgroundScope, { connectedSource() })
        c.start()
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL), reasons)
        assertEquals(SseDiagnosticsMonitor.STATE_STREAMING, SseDiagnosticsMonitor.state.value.connectionState)
    }

    @Test
    fun `location updated triggers an SSE event synchronization`() = runTest {
        val c = controller(
            backgroundScope,
            { connectedSource(listOf(RelaySseEvent.LocationUpdated("d1"))) },
        )
        c.start()
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL, MapQueryReason.SSE_EVENT), reasons)
        assertEquals(2, SseDiagnosticsMonitor.state.value.syncCount)
    }

    @Test
    fun `presence updated triggers an SSE event synchronization`() = runTest {
        val c = controller(
            backgroundScope,
            { connectedSource(listOf(RelaySseEvent.PresenceUpdated("d1"))) },
        )
        c.start()
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL, MapQueryReason.SSE_EVENT), reasons)
        assertEquals(2, SseDiagnosticsMonitor.state.value.syncCount)
    }

    @Test
    fun `stream end triggers a reconnection and a full resync`() = runTest {
        var call = 0
        val provider: suspend () -> RelayEventSource = {
            if (call++ == 0) FakeEventSource(listOf(RelaySseEvent.Connected), stayOpen = false)
            else connectedSource()
        }
        val c = controller(backgroundScope, provider)
        c.start()
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL), reasons)

        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL, MapQueryReason.INITIAL), reasons)
        assertTrue(SseDiagnosticsMonitor.state.value.reconnectCount >= 1)
        assertEquals(SseReconnectReason.STREAM_ENDED.label, SseDiagnosticsMonitor.state.value.lastReconnectReason)
    }

    @Test
    fun `stream error triggers a reconnection classified as error`() = runTest {
        var call = 0
        val provider: suspend () -> RelayEventSource = {
            if (call++ == 0) {
                FakeEventSource(listOf(RelaySseEvent.Connected), failWith = RelaySseException("boom"))
            } else {
                connectedSource()
            }
        }
        val c = controller(backgroundScope, provider)
        c.start()
        runCurrent()
        assertEquals(SseReconnectReason.ERROR.label, SseDiagnosticsMonitor.state.value.lastReconnectReason)

        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL, MapQueryReason.INITIAL), reasons)
    }

    @Test
    fun `a probe outcome restarts the active stream`() = runTest {
        val signals = MutableSharedFlow<RelayProbeOutcome>(extraBufferCapacity = 1)
        val c = controller(backgroundScope, { connectedSource(listOf(RelaySseEvent.LocationUpdated("d"))) }, signals)
        c.start()
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL, MapQueryReason.SSE_EVENT), reasons)

        signals.tryEmit(
            RelayProbeOutcome(
                RelayProbeReason.SCREEN_ENTRY,
                RelayConnection.Connected(RelayTransportKind.TAILSCALE),
            ),
        )
        runCurrent()
        assertEquals(
            "restart resyncs on the new stream",
            listOf(
                MapQueryReason.INITIAL,
                MapQueryReason.SSE_EVENT,
                MapQueryReason.INITIAL,
                MapQueryReason.SSE_EVENT,
            ),
            reasons,
        )
        assertEquals("TAILSCALE", SseDiagnosticsMonitor.state.value.activeTransport)
        assertTrue(SseDiagnosticsMonitor.state.value.reconnectCount >= 1)
    }

    @Test
    fun `no transport waits and a later probe opens the stream`() = runTest {
        val signals = MutableSharedFlow<RelayProbeOutcome>(extraBufferCapacity = 1)
        var source: RelayEventSource? = null
        val c = controller(backgroundScope, { source }, signals, transport = { "LOCAL" })
        c.start()
        runCurrent()
        assertTrue("no sync without a transport", reasons.isEmpty())
        assertEquals(SseDiagnosticsMonitor.STATE_WAITING_RETRY, SseDiagnosticsMonitor.state.value.connectionState)

        source = connectedSource()
        signals.tryEmit(
            RelayProbeOutcome(
                RelayProbeReason.NETWORK_RECOVERY,
                RelayConnection.Connected(RelayTransportKind.LOCAL),
            ),
        )
        runCurrent()
        assertEquals(listOf(MapQueryReason.INITIAL), reasons)
    }

    @Test
    fun `start twice does not open a second session`() = runTest {
        var calls = 0
        val c = controller(backgroundScope, { calls++; connectedSource() })
        c.start()
        c.start()
        runCurrent()
        assertEquals(1, calls)
        assertEquals(listOf(MapQueryReason.INITIAL), reasons)
    }

    @Test
    fun `stop cancels the session and clears the state`() = runTest {
        val c = controller(backgroundScope, { connectedSource() })
        c.start()
        runCurrent()
        assertEquals(SseDiagnosticsMonitor.STATE_STREAMING, SseDiagnosticsMonitor.state.value.connectionState)

        c.stop()
        runCurrent()
        assertEquals(SseDiagnosticsMonitor.STATE_DISCONNECTED, SseDiagnosticsMonitor.state.value.connectionState)
    }

    private class FakeEventSource(
        private val events: List<RelaySseEvent>,
        private val failWith: Throwable? = null,
        private val stayOpen: Boolean = false,
    ) : RelayEventSource {
        override fun events(): Flow<RelaySseEvent> = flow {
            for (event in events) emit(event)
            if (failWith != null) throw failWith
            if (stayOpen) awaitCancellation()
        }
    }
}
