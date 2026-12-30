package org.hearthlane.location

import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Bounded exponential backoff for presence heartbeats. The first retry uses
 * [baseMs]; each failure doubles the delay up to [maxMs]; a success resets it.
 * The backoff is independent of the healthy cadence: a failed heartbeat retries
 * from [baseMs] (30 s) instead of waiting another full [PresenceIntervalPolicy]
 * interval, while bounded retries keep a dead network from being hammered.
 */
internal class HeartbeatBackoff(
    private val baseMs: Long = PresenceHeartbeat.RETRY_BASE_MS,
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
 * It sends a coordinate-free `PUT /devices/{id}/presence` while the location
 * foreground service is running. It NEVER touches location acquisition, the
 * movement policy or GPS: it is a network-only signal whose only effect is
 * refreshing the relay's last-seen time. Exactly one scheduler exists per
 * instance (start is idempotent) and the cadence is lifecycle-aware (tied to
 * the caller's scope).
 *
 * The healthy cadence is chosen per cycle by [intervalMs] (network-aware: see
 * [PresenceIntervalPolicy]); failures retry from the bounded [HeartbeatBackoff]
 * and a success restores the healthy cadence. A `404` pre-registration response
 * is not a failure: it resumes the healthy cadence without a success or failure
 * event. The supplied cadence is a target, not a guarantee: Android background
 * execution and network conditions (or the backoff after a failure) can stretch
 * it.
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
            // The next delay is re-decided after every attempt: a success
            // resumes the healthy (network-aware) cadence, a failure retries
            // from the bounded backoff instead of adding another full interval.
            var nextDelayMs = intervalMs()
            while (isActive) {
                delay(nextDelayMs)
                var preRegistration = false
                val ok = try {
                    val status = publishPresence(deviceId())
                    backoff.onSuccess()
                    if (status == HTTP_NOT_FOUND) {
                        preRegistration = true
                    }
                    true
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    backoff.onFailure()
                    onFailure?.invoke()
                    false
                }
                nextDelayMs = if (ok) intervalMs() else backoff.currentDelayMs()
                when {
                    // The relay is reachable but this device is not registered
                    // yet: keep the healthy cadence without success/failure events.
                    preRegistration -> Unit
                    ok -> onBeat?.invoke(clockMs())
                    else -> onMiss?.invoke(clockMs())
                }
            }
        }
    }

    /** Stops the loop and cancels any pending delay. */
    fun stop() {
        job?.cancel()
        job = null
    }

    internal companion object {
        /**
         * Healthy cadence used when no network-aware supplier is provided.
         * Production wiring always supplies [PresenceIntervalPolicy]; this keeps
         * the default consistent with the Wi-Fi/fallback interval.
         */
        const val DEFAULT_INTERVAL_MS = 60_000L

        /** Base (first) retry delay after a failed heartbeat attempt. */
        const val RETRY_BASE_MS = 30_000L

        /** Upper bound for the failure backoff (bounded retries). */
        const val MAX_BACKOFF_MS = 5 * 60_000L

        /** Relay response for a not-yet-registered device (pre-registration). */
        private const val HTTP_NOT_FOUND = 404
    }
}