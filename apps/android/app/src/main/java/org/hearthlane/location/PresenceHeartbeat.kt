package org.hearthlane.location

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Bounded exponential backoff for presence heartbeats. The first heartbeat
 * uses [baseMs]; each failure doubles the delay up to [maxMs]; a success
 * resets it. This keeps a failed network from being hammered with a heartbeat
 * every 30 s while still recovering promptly once connectivity returns.
 */
internal class HeartbeatBackoff(
    private val baseMs: Long = PresenceHeartbeat.DEFAULT_INTERVAL_MS,
    private val maxMs: Long = PresenceHeartbeat.MAX_BACKOFF_MS,
) {
    private var delayMs = baseMs

    fun currentDelayMs(): Long = delayMs

    fun onSuccess() {
        delayMs = baseMs
    }

    fun onFailure() {
        delayMs = (delayMs * 2).coerceAtMost(maxMs)
    }
}

/**
 * Independent, lightweight device-presence heartbeat.
 *
 * It sends a coordinate-free `PUT /devices/{id}/presence` on a fixed target
 * cadence (30 s) while the location foreground service is running. It NEVER
 * touches location acquisition, the 50 m/2 s movement policy or GPS: it is a
 * network-only signal whose only effect is refreshing the relay's last-seen
 * time. Exactly one scheduler exists per instance (start is idempotent), the
 * cadence is lifecycle-aware (tied to the caller's scope) and retries are
 * bounded by [HeartbeatBackoff].
 *
 * A 30 s cadence is a target, not a guarantee: Android background execution and
 * network conditions (or the backoff after a failure) can stretch it.
 */
internal class PresenceHeartbeat(
    private val publishPresence: suspend (String) -> Int,
    private val deviceId: () -> String,
    private val scope: CoroutineScope,
    private val onFailure: (() -> Unit)? = null,
    private val intervalMs: () -> Long = { DEFAULT_INTERVAL_MS },
    private val backoff: HeartbeatBackoff = HeartbeatBackoff(),
    private val clockMs: () -> Long = { SystemClock.elapsedRealtime() },
    /** Test seam: invoked after each successful heartbeat. */
    private val onBeat: ((atMs: Long) -> Unit)? = null,
    /** Test seam: invoked after each failed heartbeat. */
    private val onMiss: ((atMs: Long) -> Unit)? = null,
) {

    private var job: Job? = null

    /** Starts the heartbeat loop. Idempotent: a second call is a no-op. */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            while (isActive) {
                delay(backoff.currentDelayMs().coerceAtLeast(intervalMs()))
                val ok = try {
                    publishPresence(deviceId())
                    backoff.onSuccess()
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    backoff.onFailure()
                    onFailure?.invoke()
                    false
                }
                if (ok) onBeat?.invoke(clockMs()) else onMiss?.invoke(clockMs())
            }
        }
    }

    /** Stops the loop and cancels any pending delay. */
    fun stop() {
        job?.cancel()
        job = null
    }

    internal companion object {
        /** Target heartbeat cadence. */
        const val DEFAULT_INTERVAL_MS = 30_000L

        /** Upper bound for the failure backoff (bounded retries). */
        const val MAX_BACKOFF_MS = 5 * 60_000L
    }
}