package org.hearthlane.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.hearthlane.controller.RelayProbeOutcome
import org.hearthlane.controller.RelayProbeReason
import org.hearthlane.core.relay.RelayConnection

/** Maps a relay probe reason to the query reason it justifies. */
internal fun RelayProbeReason.toMapQueryReason(): MapQueryReason = when (this) {
    RelayProbeReason.SCREEN_ENTRY -> MapQueryReason.INITIAL
    RelayProbeReason.MANUAL_REFRESH -> MapQueryReason.MANUAL_REFRESH
    RelayProbeReason.NETWORK_RECOVERY -> MapQueryReason.NETWORK_RECOVERY
}

/**
 * Bridges successful relay probes to the map query loop.
 *
 * A `Connected` probe result — regardless of whether the previous connection
 * was already `Connected` and regardless of the selected transport — requests
 * one immediate query. A failed probe requests nothing, so the cached map and
 * its stale/unreachable state are preserved.
 *
 * This deliberately does not depend on the UI-level `connected` boolean
 * changing: `Connected(LOCAL) -> Connected(TAILSCALE)` and
 * `Connected(TAILSCALE) -> Connected(TAILSCALE)` both refresh.
 */
internal class QueryRefreshBridge(
    private val probeOutcomes: Flow<RelayProbeOutcome>,
    private val refreshQuery: (MapQueryReason) -> Unit,
    private val scope: CoroutineScope,
) {

    private var job: Job? = null

    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            probeOutcomes.collect { outcome ->
                if (outcome.connection is RelayConnection.Connected) {
                    refreshQuery(outcome.reason.toMapQueryReason())
                }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
    }
}
