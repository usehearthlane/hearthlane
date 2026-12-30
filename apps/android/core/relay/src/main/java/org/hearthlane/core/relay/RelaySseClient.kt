package org.hearthlane.core.relay

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.hearthlane.core.connectivity.HttpStream
import org.hearthlane.core.connectivity.HttpStreamGetter
import java.io.InputStream
import java.util.concurrent.atomic.AtomicLong

/**
 * Consumes the relay `GET /events` Server-Sent Events stream and exposes the
 * decoded [RelaySseEvent]s as a cold [Flow].
 *
 * Responsibilities:
 *
 * - opens the stream over the selected transport ([streamGetter]) and refuses
 *   any non-200 response with [RelaySseException];
 * - frames the stream line by line into contract events through
 *   [SseFrameParser] + [RelaySseDecoder];
 * - treats comments (including the initial `: connected` and `: keepalive`) and
 *   unknown/malformed frames as notifications, never as fatal;
 * - detects a stalled stream: if no bytes arrive within [inactivityTimeoutMs]
 *   the stream is closed, which ends the flow so the caller can reconnect;
 * - guarantees that a blocked read is interrupted on cancellation by closing
 *   the underlying stream.
 *
 * The flow never carries coordinates; SSE payloads only identify a device.
 */
class RelaySseClient(
    private val streamGetter: HttpStreamGetter,
    private val baseUrl: String,
    private val connectTimeoutMs: Long = DEFAULT_CONNECT_TIMEOUT_MS,
    private val inactivityTimeoutMs: Long = DEFAULT_INACTIVITY_TIMEOUT_MS,
    private val activityClockMs: () -> Long = { System.currentTimeMillis() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : RelayEventSource {

    override fun events(): Flow<RelaySseEvent> = flow {
        val url = baseUrl.trimEnd('/') + EVENTS_PATH
        val stream = streamGetter.open(url, connectTimeoutMs, emptyMap())
        try {
            if (stream.statusCode != HTTP_OK) {
                throw RelaySseException("events stream failed: HTTP ${stream.statusCode}")
            }
            val lastActivityMs = AtomicLong(activityClockMs())
            coroutineScope {
                // Cancellation must interrupt a blocked read: closing the stream
                // is the only portable way to do that for both HttpURLConnection
                // and tsnet. Start the closer undispatched so it enters its
                // try/finally before the blocking read starts; otherwise a
                // cancellation racing ahead of the closer's first dispatch can
                // prevent its finally from ever running and leave the read
                // blocked forever.
                val closer = launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        runCatching { stream.close() }
                    }
                }
                val watchdog = launch {
                    val checkInterval =
                        (inactivityTimeoutMs / 4).coerceAtLeast(MIN_CHECK_INTERVAL_MS)
                    while (isActive) {
                        delay(checkInterval)
                        if (activityClockMs() - lastActivityMs.get() >= inactivityTimeoutMs) {
                            // A silent stream: closing unblocks the pending read
                            // and ends the flow, so the caller reconnects.
                            runCatching { stream.close() }
                            return@launch
                        }
                    }
                }
                try {
                    val parser = SseFrameParser()
                    val reader = HttpStreamInputStream(stream).bufferedReader(Charsets.UTF_8)
                    while (currentCoroutineContext().isActive) {
                        val line = reader.readLine() ?: break
                        lastActivityMs.set(activityClockMs())
                        val item = parser.feed(line) ?: continue
                        RelaySseDecoder.decode(item)?.let { emit(it) }
                    }
                } finally {
                    watchdog.cancel()
                    closer.cancel()
                }
            }
        } finally {
            runCatching { stream.close() }
        }
    }.flowOn(dispatcher)

    companion object {
        const val EVENTS_PATH = "/events"
        const val DEFAULT_CONNECT_TIMEOUT_MS = 10_000L

        /**
         * The relay sends a keepalive comment roughly every 20 s; the timeout
         * leaves a wide margin for network delays before declaring the stream
         * dead.
         */
        const val DEFAULT_INACTIVITY_TIMEOUT_MS = 60_000L

        private const val HTTP_OK = 200
        private const val MIN_CHECK_INTERVAL_MS = 50L
    }
}

/** Adapts an [HttpStream] to an [InputStream] for `BufferedReader` framing. */
private class HttpStreamInputStream(private val stream: HttpStream) : InputStream() {

    override fun read(): Int {
        val single = ByteArray(1)
        val read = read(single, 0, 1)
        return if (read <= 0) -1 else single[0].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (true) {
            val read = stream.read(b, off, len)
            // A transport may report 0 for "no bytes yet"; never surface that
            // as EOF, which would silently end the stream.
            if (read != 0) return read
        }
    }

    override fun close() {
        runCatching { stream.close() }
    }
}
