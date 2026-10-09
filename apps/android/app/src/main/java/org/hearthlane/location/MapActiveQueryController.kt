package org.hearthlane.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Why a query cycle ran. Diagnostics and observable refresh semantics. */
enum class MapQueryReason {
    INITIAL,
    PERIODIC,
    MANUAL_REFRESH,
    NETWORK_RECOVERY,
}

/**
 * The map-active update loop: while [start] is active, one immediate query
 * runs and then repeats every [intervalMs]. [refresh] requests one extra
 * immediate query on top of the periodic cadence (manual Refresh, network
 * recovery) without starting a second loop. [stop] cancels the loop and any
 * in-flight query (best-effort; no further query ever starts). The previous
 * result stays in memory so a transient failure does not blank the map.
 */
class MapActiveQueryController(
    private val query: suspend () -> MapQueryResult,
    private val intervalMs: () -> Long,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val emitEvent: (LocationEvent) -> Unit = { LocationEventLog.emit(it) },
) {

    data class State(
        val running: Boolean = false,
        val updateCount: Int = 0,
        val devices: List<DeviceLocationState> = emptyList(),
        /** Null until the first cycle completes; then [MapQueryStatus]. */
        val status: MapQueryStatus? = null,
        val lastError: String? = null,
        val lastQueryAtMs: Long? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    private var job: Job? = null

    /**
     * Conflated refresh requests: however many refreshes arrive before the
     * next cycle, exactly one extra immediate query runs. A conflated channel
     * never leaks an unbounded backlog.
     */
    private val refreshRequests = Channel<MapQueryReason>(Channel.CONFLATED)

    fun start() {
        if (job?.isActive == true) return
        _state.update { it.copy(running = true) }
        emitEvent(LocationEvent(LocationEventLog.EVENT_QUERY_LOOP_START))
        job = scope.launch {
            var reason = MapQueryReason.INITIAL
            while (isActive) {
                runQuery(reason)
                if (!isActive) break
                reason = withRefreshOrDelay()
            }
        }
    }

    /**
     * Requests one immediate query without disturbing the periodic loop or
     * starting a second one. Safe to call repeatedly (coalesced) and safe
     * before a scheduled tick. A no-op after [stop].
     */
    fun refresh(reason: MapQueryReason = MapQueryReason.MANUAL_REFRESH) {
        if (job?.isActive != true) return
        refreshRequests.trySend(reason)
    }

    fun stop() {
        job?.cancel()
        job = null
        emitEvent(LocationEvent(LocationEventLog.EVENT_QUERY_LOOP_STOP))
        _state.update { it.copy(running = false) }
    }

    private suspend fun CoroutineScope.runQuery(reason: MapQueryReason) {
        emitEvent(
            LocationEvent(
                LocationEventLog.EVENT_QUERY_START,
                listOf("reason" to reason.name),
            ),
        )
        val startedAt = clockMs()
        val result = query()
        val elapsedMs = (clockMs() - startedAt).coerceAtLeast(0L)
        if (!isActive) return
        _state.update {
            // Only a successful cycle replaces the markers: a transient
            // failure must never blank the map the user is looking at.
            it.copy(
                updateCount = it.updateCount + 1,
                devices = if (result.status == MapQueryStatus.OK) result.devices else it.devices,
                status = result.status,
                lastError = result.errorMessage,
                lastQueryAtMs = System.currentTimeMillis(),
            )
        }
        emitEvent(
            LocationEvent(
                LocationEventLog.EVENT_QUERY_END,
                listOf(
                    "reason" to reason.name,
                    "status" to result.status.name,
                    "deviceCount" to result.devices.size,
                    "elapsedMs" to elapsedMs,
                    "observedRecordedAtAgeMs" to newestObservedRecordedAtAgeMs(result.devices, clockMs()),
                ),
            ),
        )
    }

    /** Waits for the periodic interval or a conflated refresh request. */
    private suspend fun withRefreshOrDelay(): MapQueryReason {
        val requested = withTimeoutOrNull(intervalMs()) {
            refreshRequests.receive()
        }
        return requested ?: MapQueryReason.PERIODIC
    }
}

/**
 * Age of the newest observed fix across [devices], derived from `recordedAt`
 * only. Null when no device carries a usable measurement timestamp. This is a
 * privacy-safe observability value: a delta, never a coordinate.
 */
internal fun newestObservedRecordedAtAgeMs(devices: List<DeviceLocationState>, nowEpochMs: Long): Long? {
    val newest = devices
        .mapNotNull { (it.position as? PositionState.Known)?.recordedAtEpochMs }
        .filter { it > 0L }
        .maxOrNull()
        ?: return null
    return (nowEpochMs - newest).coerceAtLeast(0L)
}
