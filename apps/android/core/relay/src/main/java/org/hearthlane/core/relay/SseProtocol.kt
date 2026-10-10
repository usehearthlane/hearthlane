package org.hearthlane.core.relay

import kotlinx.coroutines.flow.Flow
import java.io.IOException

/** Raised by [RelaySseClient] when the stream cannot be consumed. */
class RelaySseException(message: String) : IOException(message)

/**
 * A source of [RelaySseEvent]s. [RelaySseClient] is the production
 * implementation; the interface exists so consumers (and tests) can feed a
 * scripted event flow without a real network stream.
 */
fun interface RelayEventSource {
    fun events(): Flow<RelaySseEvent>
}

/**
 * The subset of Server-Sent Events the relay emits. Unknown events, unknown
 * comments and malformed payloads are tolerated (surfaced as [Unknown] or
 * [Malformed]) so a single bad frame never tears down the stream.
 */
sealed interface RelaySseEvent {

    /**
     * The relay registered this subscriber and flushed its initial
     * `: connected` comment. It confirms the subscription is active, so the
     * client may perform its initial full GET synchronization.
     */
    data object Connected : RelaySseEvent

    /** A comment keepalive (`: keepalive`); proof the stream is still alive. */
    data object Keepalive : RelaySseEvent

    /** A `location.updated` notification carrying only the device identifier. */
    data class LocationUpdated(val deviceId: String) : RelaySseEvent

    /**
     * A `presence.updated` notification carrying only the device identifier.
     * It signals a device online/offline transition; the authoritative status
     * is read back through `GET /devices`. Like every SSE frame it never
     * carries coordinates.
     */
    data class PresenceUpdated(val deviceId: String) : RelaySseEvent

    /** A well-formed frame whose event name is not part of the contract. */
    data class Unknown(val event: String?) : RelaySseEvent

    /** A contract event whose data payload is absent or malformed. */
    data object Malformed : RelaySseEvent
}

/** One item produced by [SseFrameParser]: a comment or a completed event. */
sealed interface SseItem {
    data class Comment(val text: String) : SseItem
    data class Event(val name: String?, val data: String) : SseItem
}

/**
 * Incremental Server-Sent Events line parser.
 *
 * Feed it one line at a time (without the trailing newline) and it returns a
 * [SseItem.Comment] immediately for comment lines, or a [SseItem.Event] when a
 * blank line terminates a frame with an event name and/or data. This is a pure
 * state machine with no I/O, so partial network reads are handled by the caller
 * reassembling lines; the parser itself is trivially unit-testable.
 */
class SseFrameParser {

    private var eventName: String? = null
    private val data = StringBuilder()
    private var hasData = false

    fun feed(line: String): SseItem? {
        if (line.isEmpty()) {
            if (eventName == null && !hasData) return null
            val item = SseItem.Event(eventName, data.toString())
            eventName = null
            data.setLength(0)
            hasData = false
            return item
        }
        if (line.startsWith(":")) {
            return SseItem.Comment(line.substring(1).trim())
        }
        val colon = line.indexOf(':')
        val field = if (colon < 0) line else line.substring(0, colon)
        var value = if (colon < 0) "" else line.substring(colon + 1)
        if (value.startsWith(" ")) value = value.substring(1)
        when (field) {
            "event" -> eventName = value
            "data" -> {
                if (hasData) data.append('\n')
                data.append(value)
                hasData = true
            }
            // `id:` and `retry:` are intentionally ignored: the relay provides
            // no event replay and the client owns its own reconnect cadence.
        }
        return null
    }

    /** Resets the frame state (used when a stream restarts). */
    fun reset() {
        eventName = null
        data.setLength(0)
        hasData = false
    }
}

/** Maps parsed [SseItem]s to contract [RelaySseEvent]s. */
object RelaySseDecoder {

    const val EVENT_LOCATION_UPDATED = "location.updated"
    const val EVENT_PRESENCE_UPDATED = "presence.updated"
    const val COMMENT_CONNECTED = "connected"
    const val COMMENT_KEEPALIVE = "keepalive"

    fun decode(item: SseItem): RelaySseEvent? = when (item) {
        is SseItem.Comment -> when (item.text) {
            COMMENT_CONNECTED -> RelaySseEvent.Connected
            COMMENT_KEEPALIVE -> RelaySseEvent.Keepalive
            else -> null
        }
        is SseItem.Event -> when (item.name) {
            EVENT_LOCATION_UPDATED -> RelayContractJson.parseEventDeviceId(item.data)
                ?.let { RelaySseEvent.LocationUpdated(it) }
                ?: RelaySseEvent.Malformed
            EVENT_PRESENCE_UPDATED -> RelayContractJson.parseEventDeviceId(item.data)
                ?.let { RelaySseEvent.PresenceUpdated(it) }
                ?: RelaySseEvent.Malformed
            else -> RelaySseEvent.Unknown(item.name)
        }
    }
}
