package org.hearthlane.location

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import org.hearthlane.controller.RelayProbeOutcome
import org.hearthlane.core.relay.RelayConnection
import org.hearthlane.core.relay.RelayEventSource
import org.hearthlane.core.relay.RelaySseEvent
import kotlin.random.Random

/** Why the SSE session reconnected. Stable category name, diagnostics only. */
enum class SseReconnectReason(val label: String) {
    NO_TRANSPORT("no-transport"),
    STREAM_ENDED("stream-ended"),
    STALL("stall"),
    ERROR("error"),
    TRANSPORT_CHANGE("transport-change"),
}

/** Bounded exponential backoff with jitter for SSE reconnection. */
class SseBackoff(
    private val baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
    private val maxDelayMs: Long = DEFAULT_MAX_DELAY_MS,
    private val jitterMs: (Long) -> Long =
        { base -> base + Random.nextLong(base / 8, base / 4 + 1) },
) {
    /** Delay for the given failed-attempt count (0-based), bounded and jittered. */
    fun delayFor(attempt: Int): Long {
        val capped = attempt.coerceIn(0, MAX_EXPONENT)
        val exponential = minOf(maxDelayMs, baseDelayMs * (1L shl capped))
        return jitterMs(exponential).coerceIn(0L, maxDelayMs)
    }

    companion object {
        const val DEFAULT_BASE_DELAY_MS = 1_000L
        const val DEFAULT_MAX_DELAY_MS = 30_000L
        const val MAX_EXPONENT = 10
    }
}

/**
 * Drives the Locations screen's Server-Sent Events session.
 *
 * Responsibilities:
 *
 * - opens `GET /events` through [clientProvider] (which resolves the winning
 *   relay transport) and streams until the connection ends or fails;
 * - on the initial `: connected` confirmation requests the full GET
 *   synchronization ([MapQueryReason.INITIAL]);
 * - on every `location.updated` notification requests a refresh
 *   ([MapQueryReason.SSE_EVENT]); the query controller coalesces bursts and
 *   never runs overlapping GETs, so events that arrive while a GET runs are
 *   condensed into one follow-up GET and the latest state is eventually seen;
 * - reconnects automatically with bounded exponential backoff + jitter when the
 *   stream closes unexpectedly, when no transport is available yet, or when a
 *   relay probe ([transportSignals]) reports the transport changed or recovered;
 * - after reconnection the `: connected` confirmation triggers the full GET
 *   resync, which is the only allowed initial data source (SSE events are
 *   ephemeral; there is no Last-Event-ID replay).
 *
 * The controller owns no network bytes beyond event payloads (deviceId only),
 * updates [SseDiagnosticsMonitor] with privacy-safe metadata, and stops cleanly
 * when [stop] is called or the scope is cancelled.
 */
class SseLocationRefreshController(
    private val scope: CoroutineScope,
    private val clientProvider: suspend () -> RelayEventSource?,
    private val transportProvider: () -> String? = { null },
    private val onSync: (MapQueryReason) -> Unit,
    private val transportSignals: Flow<RelayProbeOutcome>,
    private val backoff: SseBackoff = SseBackoff(),
    private val diagnostics: SseDiagnosticsMonitor = SseDiagnosticsMonitor,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
) {

    private var job: Job? = null

    /** Conflated transport/probe wake-up: reconnect immediately on a new probe. */
    private val restart = Channel<Unit>(Channel.CONFLATED)

    /** Starts the SSE session. Idempotent. */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            val signals = launch {
                transportSignals.collect { outcome ->
                    (outcome.connection as? RelayConnection.Connected)?.let { connected ->
                        diagnostics.update {
                            it.copy(activeTransport = connected.transport.name)
                        }
                    }
                    restart.trySend(Unit)
                }
            }
            try {
                runLoop()
            } finally {
                signals.cancel()
            }
        }
    }

    /** Cancels the session, the in-flight stream and any pending retry. */
    fun stop() {
        job?.cancel()
        job = null
        diagnostics.update { it.copy(connectionState = SseDiagnosticsMonitor.STATE_DISCONNECTED) }
    }

    private suspend fun runLoop() = coroutineScope {
        var attempt = 0
        while (isActive) {
            val client = clientProvider()
            if (client == null) {
                diagnostics.update {
                    it.copy(connectionState = SseDiagnosticsMonitor.STATE_DISCONNECTED)
                }
                val woke = waitForRetry(backoff.delayFor(attempt), SseReconnectReason.NO_TRANSPORT)
                attempt = if (woke) 0 else (attempt + 1).coerceAtMost(SseBackoff.MAX_EXPONENT)
                continue
            }

            diagnostics.update {
                it.copy(
                    connectionState = SseDiagnosticsMonitor.STATE_CONNECTING,
                    activeTransport = transportProvider() ?: it.activeTransport,
                )
            }

            var endReason = SseReconnectReason.STREAM_ENDED
            val collect = launch {
                try {
                    client.events().collect { event -> handle(event, onConnected = { attempt = 0 }) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    endReason = SseReconnectReason.ERROR
                    diagnostics.update {
                        it.copy(lastReconnectReason = SseReconnectReason.ERROR.label)
                    }
                }
            }

            var restarted = false
            select<Unit> {
                restart.onReceive { restarted = true }
                collect.onJoin { restarted = false }
            }

            if (restarted) {
                collect.cancelAndJoin()
                attempt = 0
                diagnostics.update {
                    it.copy(
                        connectionState = SseDiagnosticsMonitor.STATE_CONNECTING,
                        reconnectCount = it.reconnectCount + 1,
                        lastReconnectReason = SseReconnectReason.TRANSPORT_CHANGE.label,
                    )
                }
                continue
            }

            // The stream ended on its own (server closed it, the transport died,
            // or it stalled). Back off, then reconnect; a probe wake-up retries
            // immediately.
            diagnostics.update {
                it.copy(
                    connectionState = SseDiagnosticsMonitor.STATE_WAITING_RETRY,
                    reconnectCount = it.reconnectCount + 1,
                    lastReconnectReason = endReason.label,
                )
            }
            val woke = waitForRetry(backoff.delayFor(attempt), endReason)
            attempt = if (woke) 0 else (attempt + 1).coerceAtMost(SseBackoff.MAX_EXPONENT)
        }
    }

    private fun handle(event: RelaySseEvent, onConnected: () -> Unit) {
        when (event) {
            RelaySseEvent.Connected -> {
                onConnected()
                diagnostics.update {
                    it.copy(
                        connectionState = SseDiagnosticsMonitor.STATE_STREAMING,
                        lastConnectedAtMs = clockMs(),
                    )
                }
                emit(LocationEvent(LocationEventLog.EVENT_SSE_CONNECTED))
                requestSync(MapQueryReason.INITIAL)
            }
            is RelaySseEvent.LocationUpdated -> {
                diagnostics.update { it.copy(lastEventAtMs = clockMs()) }
                emit(LocationEvent(LocationEventLog.EVENT_SSE_LOCATION_UPDATED))
                requestSync(MapQueryReason.SSE_EVENT)
            }
            is RelaySseEvent.PresenceUpdated -> {
                // A device online/offline transition: refresh the authoritative
                // state through the same conflated GET. The notification itself
                // is never treated as the source of truth.
                diagnostics.update { it.copy(lastEventAtMs = clockMs()) }
                emit(LocationEvent(LocationEventLog.EVENT_SSE_PRESENCE_UPDATED))
                requestSync(MapQueryReason.SSE_EVENT)
            }
            RelaySseEvent.Keepalive -> {
                diagnostics.update { it.copy(lastKeepaliveAtMs = clockMs()) }
            }
            is RelaySseEvent.Unknown, RelaySseEvent.Malformed -> Unit
        }
    }

    private fun requestSync(reason: MapQueryReason) {
        diagnostics.update { it.copy(syncCount = it.syncCount + 1, lastSyncAtMs = clockMs()) }
        emit(LocationEvent(LocationEventLog.EVENT_SSE_SYNC_REQUEST, listOf("reason" to reason.name)))
        onSync(reason)
    }

    /** Waits out a retry delay unless a probe wake-up (transport) arrives first. */
    private suspend fun waitForRetry(timeoutMs: Long, reason: SseReconnectReason): Boolean {
        diagnostics.update {
            it.copy(
                connectionState = SseDiagnosticsMonitor.STATE_WAITING_RETRY,
                lastReconnectReason = reason.label,
            )
        }
        emit(LocationEvent(LocationEventLog.EVENT_SSE_RECONNECT, listOf("reason" to reason.label)))
        val woke = withTimeoutOrNull(timeoutMs) { restart.receive() }
        return woke != null
    }

    private fun emit(event: LocationEvent) {
        LocationEventLog.emit(event)
    }
}