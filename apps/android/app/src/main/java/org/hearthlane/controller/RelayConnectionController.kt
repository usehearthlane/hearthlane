package org.hearthlane.controller

import android.os.SystemClock
import android.util.Log
import org.hearthlane.settings.AppSettings
import org.hearthlane.core.connectivity.TsnetGateway
import org.hearthlane.core.relay.LocalRelayTransport
import org.hearthlane.core.relay.RelayClient
import org.hearthlane.core.relay.RelayConfig
import org.hearthlane.core.relay.RelayConnection
import org.hearthlane.core.relay.RelayConnectionManager
import org.hearthlane.core.relay.RelaySseClient
import org.hearthlane.core.relay.RelayTransportKind
import org.hearthlane.core.relay.TailscaleRelayTransport
import org.hearthlane.core.relay.relayHttpTransportFor
import org.hearthlane.core.relay.relayStreamGetterFor
import org.hearthlane.core.relay.HttpRelayClient
import org.hearthlane.location.NetworkTransition
import org.hearthlane.location.NetworkTransitionMonitor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Why a relay probe was requested. Diagnostics only; never user-facing. */
enum class RelayProbeReason {
    SCREEN_ENTRY,
    MANUAL_REFRESH,
    NETWORK_RECOVERY,
}

/**
 * A completed successful probe. Consumers (the Locations screen) refresh the
 * map query when they receive one. Carries the winning [connection] so the
 * consumer can ignore a non-connected result.
 */
data class RelayProbeOutcome(
    val reason: RelayProbeReason,
    val connection: RelayConnection,
)

/**
 * Privacy-safe summary of one relay probe attempt, for Diagnostics/logcat.
 * Contains transport labels, a boolean and a duration only.
 */
data class RelayProbeDiagnostic(
    val reason: RelayProbeReason,
    val previousTransport: RelayTransportKind?,
    val selectedTransport: RelayTransportKind?,
    val success: Boolean,
    val transportChanged: Boolean,
    val elapsedMs: Long,
) {
    fun format(): String = buildString {
        append("event=relay-probe-result")
        append(" reason=").append(reason.name)
        append(" previousTransport=").append(previousTransport?.name ?: "NONE")
        append(" selectedTransport=").append(selectedTransport?.name ?: "NONE")
        append(" transportChanged=").append(transportChanged)
        append(" success=").append(success)
        append(" elapsedMs=").append(elapsedMs)
    }
}

/**
 * Shared connection/session state for the location relay, mirroring
 * [FrigateConnectionController]. Owns the transparent probe strategy
 * (LOCAL -> Tailscale) and exposes the win configuration; the map screen only
 * consumes the exposed state flows and never drives the Tailscale node
 * lifecycle.
 *
 * Phase 4.5A: a REAL network transport transition (already detected and
 * filtered by [LocationForegroundService]) re-probes the relay while the
 * connection observer is started, and every successful probe is published as a
 * [RelayProbeOutcome] so the Locations query can be refreshed immediately
 * instead of waiting for the next 30 s poll.
 */
class RelayConnectionController internal constructor(
    val gateway: TsnetGateway,
    private val settings: AppSettings,
    private val scope: CoroutineScope,
    private val connector: suspend (baseUrl: String) -> RelayConnection,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val networkTransitions: Flow<NetworkTransition> = NetworkTransitionMonitor.transitions,
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
) {

    /** Production constructor. Builds the proven transparent probe strategy
     *  from the injected [gateway]. */
    constructor(
        gateway: TsnetGateway,
        settings: AppSettings,
        scope: CoroutineScope,
    ) : this(
        gateway = gateway,
        settings = settings,
        scope = scope,
        connector = { baseUrl -> defaultConnect(baseUrl, gateway) },
        ioDispatcher = Dispatchers.IO,
    )

    /** Last probe result; null until the first attempt completes. */
    private val _connection = MutableStateFlow<RelayConnection?>(null)
    val connection: StateFlow<RelayConnection?> = _connection.asStateFlow()

    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    /** Which transport the winning probe used; the map never shows it. */
    private val _lastProbedTransport = MutableStateFlow<RelayTransportKind?>(null)
    val lastProbedTransport: StateFlow<RelayTransportKind?> = _lastProbedTransport.asStateFlow()

    /** Last failure message, for diagnostics. */
    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    /** Successful probe completions; consumers refresh on each emission. */
    private val _probeOutcomes = MutableSharedFlow<RelayProbeOutcome>(
        replay = 0,
        extraBufferCapacity = 16,
    )
    val probeOutcomes: SharedFlow<RelayProbeOutcome> = _probeOutcomes.asSharedFlow()

    /** Last privacy-safe probe diagnostic, for Diagnostics. */
    private val _lastProbeDiagnostic = MutableStateFlow<RelayProbeDiagnostic?>(null)
    val lastProbeDiagnostic: StateFlow<RelayProbeDiagnostic?> = _lastProbeDiagnostic.asStateFlow()

    private var probeInFlight = false
    private var probeJob: Job? = null
    private var networkJob: Job? = null

    /**
     * Starts observing real network transport transitions while the process is
     * in the foreground. Idempotent. A transition triggers a normal
     * LOCAL-first/Tailscale-fallback probe; concurrent probes are coalesced by
     * [probeInFlight], so duplicate callbacks never cause repeated expensive
     * probes.
     */
    fun start() {
        if (networkJob?.isActive == true) return
        networkJob = scope.launch {
            networkTransitions.collect { probe(RelayProbeReason.NETWORK_RECOVERY) }
        }
    }

    /** Stops observing network transitions (process leaving the foreground). */
    fun stop() {
        networkJob?.cancel()
        networkJob = null
    }

    /**
     * Probes the relay with the current settings and refreshes the shared
     * state. Concurrent calls are ignored: an overlapping network re-probe can
     * never double-start the embedded node. A successful probe publishes a
     * [RelayProbeOutcome] for foreground consumers.
     */
    fun probe(reason: RelayProbeReason = RelayProbeReason.SCREEN_ENTRY) {
        if (probeInFlight) return
        probeInFlight = true
        _connecting.value = true
        val baseUrl = settings.relayBaseUrl.value
        Log.i(TAG, "relay probe requested (reason=${reason.name}, baseUrl=$baseUrl)")
        probeJob?.cancel()
        probeJob = scope.launch {
            val startedAt = clockMs()
            val previousTransport = (_connection.value as? RelayConnection.Connected)?.transport
            var result: RelayConnection? = null
            try {
                result = withContext(ioDispatcher) { connector(baseUrl) }
                if (result is RelayConnection.Connected) {
                    _lastProbedTransport.value = result.transport
                    _lastError.value = null
                    Log.i(TAG, "relay transport selected: ${result.transport}")
                } else {
                    (result as? RelayConnection.Failed)?.let {
                        _lastError.value = it.error
                        Log.w(TAG, "relay probe failed: ${it.error}")
                    }
                }
                _connection.value = result
                if (result is RelayConnection.Connected) {
                    _probeOutcomes.tryEmit(RelayProbeOutcome(reason, result))
                }
            } finally {
                // A cancelled probe (foreground teardown) leaves `result` null
                // and must not be reported as a transport failure.
                if (result != null) {
                    val selected = (result as? RelayConnection.Connected)?.transport
                    val diagnostic = RelayProbeDiagnostic(
                        reason = reason,
                        previousTransport = previousTransport,
                        selectedTransport = selected,
                        success = result is RelayConnection.Connected,
                        transportChanged = selected != null && selected != previousTransport,
                        elapsedMs = (clockMs() - startedAt).coerceAtLeast(0L),
                    )
                    _lastProbeDiagnostic.value = diagnostic
                    Log.i(TAG, diagnostic.format())
                }
                _connecting.value = false
                probeInFlight = false
            }
        }
    }

    /**
     * Cancels any in-flight probe when the process leaves the foreground and
     * stops network-transition observation, so a probe that was already
     * launched cannot acquire a tsnet lease after the foreground lease is
     * released (I7/I6). The map screen probes again on the next foreground;
     * this never tears down a cached LOCAL/Tailscale result.
     */
    fun stopForBackground() {
        stop()
        probeJob?.cancel()
        probeJob = null
        // The cancelled probe's `finally` runs asynchronously on the next
        // dispatch; reset synchronously so a foreground return can probe again.
        _connecting.value = false
        probeInFlight = false
    }

    /** Clears the embedded node identity (administrator Settings reset). */
    fun resetTailscale() {
        scope.launch {
            runCatching { gateway.reset() }
                .onFailure { Log.w(TAG, "tailscale identity reset failed", it) }
            _connection.value = null
            _lastProbedTransport.value = null
            _lastError.value = null
        }
    }

    /**
     * Returns a relay client bound to the winning transport, or null when the
     * relay was never reached. The map screen queries through this and treats
     * a null client as a disconnected/offline state.
     */
    suspend fun client(): RelayClient? {
        val connection = _connection.value as? RelayConnection.Connected ?: return null
        val baseUrl = settings.relayBaseUrl.value
        return HttpRelayClient(
            transport = relayHttpTransportFor(connection.transport, gateway),
            baseUrl = baseUrl,
        )
    }

    /**
     * Returns a Server-Sent Events client bound to the winning transport, or
     * null when the relay was never reached. Mirrors [client]: the SSE stream
     * uses the same LOCAL / Tailscale routing and the same base URL, so it can
     * never escape to the wrong network path. The caller owns the returned
     * client's stream lifecycle (the stream is opened when collected and closed
     * on cancellation).
     */
    suspend fun sseClient(): RelaySseClient? {
        val connection = _connection.value as? RelayConnection.Connected ?: return null
        val baseUrl = settings.relayBaseUrl.value
        return RelaySseClient(
            streamGetter = relayStreamGetterFor(connection.transport, gateway),
            baseUrl = baseUrl,
        )
    }

    private companion object {
        const val TAG = "RelayConnection"

        private suspend fun defaultConnect(
            baseUrl: String,
            gateway: TsnetGateway,
        ): RelayConnection {
            val config = RelayConfig(
                localBaseUrl = baseUrl,
                tailscaleBaseUrl = baseUrl,
            )
            val manager = RelayConnectionManager(
                config = config,
                localTransport = LocalRelayTransport(config),
                tailscaleTransport = TailscaleRelayTransport(gateway, config),
                tailscaleGateway = gateway,
            )
            return manager.connect()
        }
    }
}
