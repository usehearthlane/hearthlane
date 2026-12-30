package org.hearthlane.core.relay

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.toList
import org.hearthlane.core.connectivity.HttpStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class RelaySseClientTest {

    private val streamText = buildString {
        append(": connected\n\n")
        append(": keepalive\n\n")
        append("event: location.updated\ndata: {\"deviceId\":\"d1\"}\n\n")
        append("event: unknown.thing\ndata: {}\n\n")
        append("event: location.updated\ndata: not-json\n\n")
    }

    private fun client(stream: HttpStream, inactivityTimeoutMs: Long = 60_000L) =
        RelaySseClient(
            streamGetter = { _, _, _ -> stream },
            baseUrl = "http://relay",
            inactivityTimeoutMs = inactivityTimeoutMs,
            dispatcher = Dispatchers.IO,
        )

    @Test
    fun `emits connected keepalive and contract events`() = runBlocking {
        val stream = ByteStream(200, streamText.toByteArray())
        val events = client(stream).events().toList()
        assertEquals(
            listOf(
                RelaySseEvent.Connected,
                RelaySseEvent.Keepalive,
                RelaySseEvent.LocationUpdated("d1"),
                RelaySseEvent.Unknown("unknown.thing"),
                RelaySseEvent.Malformed,
            ),
            events,
        )
    }

    @Test
    fun `partial network reads are reassembled into frames`() = runBlocking {
        // One byte at a time: the buffered reader must reassemble every line.
        val stream = ByteStream(200, streamText.toByteArray(), chunkSize = 1)
        val events = client(stream).events().toList()
        assertTrue(events.contains(RelaySseEvent.LocationUpdated("d1")))
        assertTrue(events.contains(RelaySseEvent.Connected))
    }

    @Test
    fun `connection closure after the body ends the flow without error`() = runBlocking {
        val stream = ByteStream(200, ": connected\n\n".toByteArray())
        val events = client(stream).events().toList()
        assertEquals(listOf(RelaySseEvent.Connected), events)
    }

    @Test
    fun `a non-200 status fails the stream`() = runBlocking {
        val stream = ByteStream(404, ByteArray(0))
        var thrown: Throwable? = null
        try {
            client(stream).events().toList()
        } catch (e: Throwable) {
            thrown = e
        }
        assertTrue("expected a RelaySseException, got $thrown", thrown is RelaySseException)
    }

    @Test
    fun `a stalled stream is closed after inactivity and the flow completes`() = runBlocking {
        val stream = BlockingStream()
        val events = withTimeout(5_000) {
            client(stream, inactivityTimeoutMs = 100).events().toList()
        }
        assertTrue("no events expected from a silent stream", events.isEmpty())
        assertTrue("the stalled stream must be closed", stream.closedFlag)
    }

    @Test
    fun `cancellation closes the stream and interrupts a blocked read`() = runBlocking {
        val stream = BlockingStream()
        val job = launch(Dispatchers.Default) {
            client(stream, inactivityTimeoutMs = 600_000).events().collect { }
        }
        try {
            assertTrue("the reader should have started", stream.awaitReadStarted())
            job.cancel()
            // Bound the regression: a regression must fail quickly instead of
            // hanging forever in job.join() while BlockingStream.read is stuck.
            withTimeout(5_000) { job.join() }
            assertTrue("cancellation must close the underlying stream", stream.closedFlag)
        } finally {
            // Always unblock the fake reader, even if the assertion or timeout
            // above fails, so the test worker cannot be left with a stuck read.
            job.cancel()
            stream.close()
        }
    }

    // ------------------------------------------------------------- fakes

    private class ByteStream(
        override val statusCode: Int,
        private val data: ByteArray,
        private val chunkSize: Int = 3,
    ) : HttpStream {
        override val contentType: String? = "text/event-stream"
        override val finalUrl: String = "http://relay/events"
        private var index = 0

        @Volatile
        private var closed = false

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (closed) return -1
            if (index >= data.size) return -1
            val n = minOf(length, chunkSize, data.size - index)
            System.arraycopy(data, index, buffer, offset, n)
            index += n
            return n
        }

        override fun close() {
            closed = true
        }
    }

    /** A stream whose read blocks until [close] is called. */
    private class BlockingStream : HttpStream {
        override val statusCode: Int = 200
        override val contentType: String? = "text/event-stream"
        override val finalUrl: String = "http://relay/events"

        private val lock = Object()
        private val readStarted = CountDownLatch(1)

        @Volatile
        var closedFlag: Boolean = false
            private set

        fun awaitReadStarted(): Boolean = readStarted.await(3, TimeUnit.SECONDS)

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            readStarted.countDown()
            synchronized(lock) {
                while (!closedFlag) {
                    try {
                        lock.wait(20)
                    } catch (_: InterruptedException) {
                        // Re-check the flag.
                    }
                }
            }
            return -1
        }

        override fun close() {
            synchronized(lock) {
                closedFlag = true
                lock.notifyAll()
            }
        }
    }
}
