package org.hearthlane.location

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-process observability for the Locations screen Server-Sent Events session.
 *
 * Only safe metadata lives here: connection state labels, monotonic/wall
 * timestamps, counts and transport labels. Coordinates, payloads, private URLs
 * and Tailscale secrets are never part of the shape.
 */
object SseDiagnosticsMonitor {

    /** Connection state label (enum name, stable for logcat analysis). */
    const val STATE_DISCONNECTED = "DISCONNECTED"
    const val STATE_CONNECTING = "CONNECTING"
    const val STATE_STREAMING = "STREAMING"
    const val STATE_WAITING_RETRY = "WAITING_RETRY"

    data class State(
        val connectionState: String = STATE_DISCONNECTED,
        val activeTransport: String? = null,
        val lastConnectedAtMs: Long? = null,
        val lastKeepaliveAtMs: Long? = null,
        val lastEventAtMs: Long? = null,
        val reconnectCount: Int = 0,
        val lastReconnectReason: String? = null,
        /** Full GET synchronizations requested by the SSE session. */
        val syncCount: Int = 0,
        val syncErrorCount: Int = 0,
        val lastSyncAtMs: Long? = null,
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    internal fun update(transform: (State) -> State) {
        _state.update(transform)
    }

    /** Test seam: resets the shared state. */
    internal fun resetForTest() {
        _state.value = State()
    }
}