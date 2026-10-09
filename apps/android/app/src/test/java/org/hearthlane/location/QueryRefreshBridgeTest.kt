package org.hearthlane.location

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.hearthlane.controller.RelayProbeOutcome
import org.hearthlane.controller.RelayProbeReason
import org.hearthlane.core.relay.RelayConnection
import org.hearthlane.core.relay.RelayTransportKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The bridge must request an immediate query after ANY successful probe,
 * independent of the UI-level `connected` boolean and of the selected
 * transport, and must request nothing after a failed probe.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class QueryRefreshBridgeTest {

    private fun connected(kind: RelayTransportKind): RelayConnection =
        RelayConnection.Connected(kind)

    @Test
    fun `successful screen-entry probe requests an initial query`() = runTest {
        val outcomes = MutableSharedFlow<RelayProbeOutcome>(extraBufferCapacity = 8)
        val reasons = mutableListOf<MapQueryReason>()
        val bridge = QueryRefreshBridge(outcomes, { reasons += it }, backgroundScope)
        bridge.start()
        runCurrent()

        outcomes.tryEmit(RelayProbeOutcome(RelayProbeReason.SCREEN_ENTRY, connected(RelayTransportKind.LOCAL)))
        runCurrent()

        assertEquals(listOf(MapQueryReason.INITIAL), reasons)
        bridge.stop()
    }

    @Test
    fun `connected local to connected tailscale still requests a query`() = runTest {
        val outcomes = MutableSharedFlow<RelayProbeOutcome>(extraBufferCapacity = 8)
        val reasons = mutableListOf<MapQueryReason>()
        val bridge = QueryRefreshBridge(outcomes, { reasons += it }, backgroundScope)
        bridge.start()
        runCurrent()

        outcomes.tryEmit(RelayProbeOutcome(RelayProbeReason.MANUAL_REFRESH, connected(RelayTransportKind.LOCAL)))
        outcomes.tryEmit(RelayProbeOutcome(RelayProbeReason.MANUAL_REFRESH, connected(RelayTransportKind.TAILSCALE)))
        runCurrent()

        assertEquals(
            listOf(MapQueryReason.MANUAL_REFRESH, MapQueryReason.MANUAL_REFRESH),
            reasons,
        )
        bridge.stop()
    }

    @Test
    fun `connected tailscale to connected tailscale manual refresh requests a query`() = runTest {
        val outcomes = MutableSharedFlow<RelayProbeOutcome>(extraBufferCapacity = 8)
        val reasons = mutableListOf<MapQueryReason>()
        val bridge = QueryRefreshBridge(outcomes, { reasons += it }, backgroundScope)
        bridge.start()
        runCurrent()

        outcomes.tryEmit(RelayProbeOutcome(RelayProbeReason.MANUAL_REFRESH, connected(RelayTransportKind.TAILSCALE)))
        outcomes.tryEmit(RelayProbeOutcome(RelayProbeReason.MANUAL_REFRESH, connected(RelayTransportKind.TAILSCALE)))
        runCurrent()

        assertEquals(2, reasons.size)
        assertTrue(reasons.all { it == MapQueryReason.MANUAL_REFRESH })
        bridge.stop()
    }

    @Test
    fun `network recovery probe requests a query`() = runTest {
        val outcomes = MutableSharedFlow<RelayProbeOutcome>(extraBufferCapacity = 8)
        val reasons = mutableListOf<MapQueryReason>()
        val bridge = QueryRefreshBridge(outcomes, { reasons += it }, backgroundScope)
        bridge.start()
        runCurrent()

        outcomes.tryEmit(RelayProbeOutcome(RelayProbeReason.NETWORK_RECOVERY, connected(RelayTransportKind.TAILSCALE)))
        runCurrent()

        assertEquals(listOf(MapQueryReason.NETWORK_RECOVERY), reasons)
        bridge.stop()
    }

    @Test
    fun `failed probe requests no query`() = runTest {
        val outcomes = MutableSharedFlow<RelayProbeOutcome>(extraBufferCapacity = 8)
        val reasons = mutableListOf<MapQueryReason>()
        val bridge = QueryRefreshBridge(outcomes, { reasons += it }, backgroundScope)
        bridge.start()
        runCurrent()

        outcomes.tryEmit(
            RelayProbeOutcome(
                RelayProbeReason.MANUAL_REFRESH,
                RelayConnection.Failed(error = "unreachable"),
            ),
        )
        runCurrent()

        assertTrue(reasons.isEmpty())
        bridge.stop()
    }
}
