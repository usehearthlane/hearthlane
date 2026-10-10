package org.hearthlane.core.relay

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SseProtocolTest {

    private fun parse(vararg lines: String): List<SseItem> {
        val parser = SseFrameParser()
        return lines.mapNotNull { parser.feed(it) }
    }

    @Test
    fun `connected comment is decoded`() {
        val items = parse(": connected", "")
        assertEquals(listOf(SseItem.Comment("connected")), items)
        assertEquals(RelaySseEvent.Connected, RelaySseDecoder.decode(items.single()))
    }

    @Test
    fun `keepalive comment is decoded`() {
        val items = parse(": keepalive", "")
        assertEquals(RelaySseEvent.Keepalive, RelaySseDecoder.decode(items.single()))
    }

    @Test
    fun `unknown comments are ignored without crashing`() {
        val items = parse(": whatever", "")
        assertNull(RelaySseDecoder.decode(items.single()))
    }

    @Test
    fun `location updated event frames name and data`() {
        val items = parse("event: location.updated", "data: {\"deviceId\":\"d1\"}", "")
        assertEquals(1, items.size)
        val event = RelaySseDecoder.decode(items.single())
        assertEquals(RelaySseEvent.LocationUpdated("d1"), event)
    }

    @Test
    fun `presence updated event frames name and data`() {
        val items = parse("event: presence.updated", "data: {\"deviceId\":\"d1\"}", "")
        assertEquals(1, items.size)
        val event = RelaySseDecoder.decode(items.single())
        assertEquals(RelaySseEvent.PresenceUpdated("d1"), event)
    }

    @Test
    fun `malformed presence event decodes to Malformed`() {
        val items = parse("event: presence.updated", "data: {}", "")
        assertEquals(RelaySseEvent.Malformed, RelaySseDecoder.decode(items.single()))
    }

    @Test
    fun `multi-line data is joined with newline`() {
        val items = parse("data: line1", "data: line2", "")
        val event = items.single() as SseItem.Event
        assertEquals("line1\nline2", event.data)
    }

    @Test
    fun `unknown event names decode to Unknown and never crash`() {
        val items = parse("event: something.else", "data: {}", "")
        assertEquals(RelaySseEvent.Unknown("something.else"), RelaySseDecoder.decode(items.single()))
    }

    @Test
    fun `malformed JSON decodes to Malformed`() {
        val items = parse("event: location.updated", "data: not-json", "")
        assertEquals(RelaySseEvent.Malformed, RelaySseDecoder.decode(items.single()))
    }

    @Test
    fun `missing deviceId decodes to Malformed`() {
        val items = parse("event: location.updated", "data: {\"other\":1}", "")
        assertEquals(RelaySseEvent.Malformed, RelaySseDecoder.decode(items.single()))
    }

    @Test
    fun `blank lines between frames are ignored`() {
        val items = parse("", "event: location.updated", "data: {\"deviceId\":\"d1\"}", "", "", "")
        assertEquals(1, items.size)
    }

    @Test
    fun `field without colon is treated as empty value`() {
        val parser = SseFrameParser()
        assertNull(parser.feed("data"))
        val item = parser.feed("") as SseItem.Event
        assertEquals("", item.data)
    }

    @Test
    fun `reset clears a partial frame`() {
        val parser = SseFrameParser()
        parser.feed("event: location.updated")
        parser.feed("data: {\"deviceId\":\"d1\"}")
        parser.reset()
        // The next blank line produces nothing because the frame was dropped.
        assertNull(parser.feed(""))
    }

    @Test
    fun `id and retry fields are ignored`() {
        val items = parse("id: 42", "retry: 1000", "event: location.updated", "data: {\"deviceId\":\"x\"}", "")
        assertTrue(RelaySseDecoder.decode(items.single()) is RelaySseEvent.LocationUpdated)
    }
}
