package org.hearthlane.location

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Why a query cycle ran. Diagnostics and observable refresh semantics. */
enum class MapQueryReason {
    /** The first full synchronization after the SSE subscription is confirmed. */
    INITIAL,

    /** A `location.updated` SSE notification; the device state is re-fetched. */
    SSE_EVENT,

    /** A full resynchronization after an SSE reconnection. */
    RECONNECT,
}

/**
 * The map-active update loop. While [start] is active the controller waits for
 * conflated refresh requests and runs exactly one query per request, serially,
 * so GET requests never overlap. [refresh] requests an immediate query without
 * starting a second loop; however many refreshes arrive before the next query,
 * exactly one runs (burst coalescing). [stop] cancels the loop and any
 * in-flight query.
 *
 * Since Phase 6B there is **no periodic network polling**: the only refresh
 * sources are the SSE session (initial sync after `: connected`, one refresh
 * per `location.updated`, and a full resync after every reconnection). The
 * previous result stays in memory so a transient failure does not blank the
 * map; freshness still ages locally through the UI aging ticker.
 */
class MapActiveQueryController(
    private val query: suspend () -> MapQueryResult,
    private val scope: CoroutineScope,
    private val clockMs: () -> Long = { System.currentTimeMillis() },
    private val emitEvent: (LocationEvent) -> Unit = { LocationEventLog.emit(it) },
    /** Called after every completed cycle, for diagnostics (sync errors). */
    private val onResult: (MapQueryReason, MapQueryResult) -> Unit = { _, _ -> },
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
     * Conflated refresh requests: however many refreshes arrive before the next
     * cycle, exactly one query runs and no unbounded backlog can build up.
     */
    private val refreshRequests = Channel<MapQueryReason>(Channel.CONFLATED)

    fun start() {
        if (job?.isActive == true) return
        _state.update { it.copy(running = true) }
        emitEvent(LocationEvent(LocationEventLog.EVENT_QUERY_LOOP_START))
        job = scope.launch {
            while (isActive) {
                // The first query runs only when the SSE session confirms the
                // subscription (`: connected`), preserving the synchronization
                // contract; there is no periodic tick to fall back on.
                val reason = refreshRequests.receive()
                runQuery(reason)
            }
        }
    }

    /**
     * Requests one immediate query without starting a second loop. Safe to call
     * repeatedly (coalesced). A no-op after [stop].
     */
    fun refresh(reason: MapQueryReason = MapQueryReason.SSE_EVENT) {
        if (job?.isActive != true) return
        refreshRequests.trySend(reason)
    }

    fun stop() {
        job?.cancel()
        job = null
        emitEvent(LocationEvent(LocationEventLog.EVENT_QUERY_LOOP_STOP))
        _state.update { it.copy(running = false) }
    }

    private suspend fun runQuery(reason: MapQueryReason) {
        emitEvent(
            LocationEvent(
                LocationEventLog.EVENT_QUERY_START,
                listOf("reason" to reason.name),
            ),
        )
        val startedAt = clockMs()
        val result = query()
        val elapsedMs = (clockMs() - startedAt).coerceAtLeast(0L)
        if (!currentCoroutineContext().isActive) return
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
        onResult(reason, result)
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
