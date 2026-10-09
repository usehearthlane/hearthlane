package org.hearthlane.location

import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/**
 * Process-wide, privacy-safe signal for a REAL network transport transition
 * detected by [LocationForegroundService]: an onAvailable-after-onLost regain
 * or a real WIFI <-> CELLULAR change.
 *
 * The location publisher consumes the transition through its own callback
 * (unchanged); this monitor only fans the same already-filtered event out to
 * other foreground consumers (the relay connection) so they can reconcile
 * transport without registering another Android NetworkCallback.
 *
 * The payload is a coarse transport label only ("WIFI"/"CELLULAR"/"OTHER" or
 * null) — never addresses, tokens or payloads.
 */
object NetworkTransitionMonitor {

    private val _transitions = MutableSharedFlow<NetworkTransition>(
        replay = 0,
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    val transitions: SharedFlow<NetworkTransition> = _transitions.asSharedFlow()

    /** Emits one real transport transition. Never blocks and never throws. */
    fun notify(transport: String?) {
        _transitions.tryEmit(NetworkTransition(transport))
    }
}

/** One real network transport transition; [transport] is a coarse label only. */
data class NetworkTransition(val transport: String?)
