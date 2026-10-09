package org.hearthlane.integration

import org.hearthlane.core.relay.DeviceLocation
import org.hearthlane.core.relay.HttpRelayClient
import org.hearthlane.core.relay.RelayException
import org.hearthlane.core.relay.RelayHttpTransport
import org.hearthlane.core.relay.RelayOrderingRejectedException
import org.hearthlane.core.relay.RelaySseClient
import org.hearthlane.core.relay.RelaySseEvent
import org.hearthlane.core.relay.localRelayHttpTransport
import org.hearthlane.core.connectivity.HttpBytesResult
import org.hearthlane.core.connectivity.HttpUrlConnectionStreamGetter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import org.hearthlane.location.BackgroundLocationPublisher
import org.hearthlane.location.LocationEvent
import org.hearthlane.location.LocationEventLog
import org.hearthlane.location.LocationSample
import org.hearthlane.location.PublisherMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/**
 * Cross-component integration: the REAL Android relay client (and the REAL
 * background publisher) exercised over real HTTP against a REAL, isolated
 * Hearthlane Relay process (the Go binary), with disposable state.
 *
 * This test is opt-in so the normal hermetic unit-test run stays independent of
 * the Go toolchain: it is skipped unless `HEARTHLANE_RELAY_BIN` points to a
 * built relay binary. It never contacts a production relay: the process binds
 * to `127.0.0.1` on a random free port with a temporary state file under
 * `java.io.tmpdir`.
 *
 * Build the binary and run:
 *   cd services/relay && go build -o /tmp/hearthlane-relay .
 *   HEARTHLANE_RELAY_BIN=/tmp/hearthlane-relay \
 *     ./gradlew :app:testProdDebugUnitTest
 *
 * Only synthetic devices and coordinates are used.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RelayCrossComponentIntegrationTest {

    // ------------------------------------------------------------ harness

    private fun assumeRelayBinary(): String {
        val path = System.getenv("HEARTHLANE_RELAY_BIN")
        assumeTrue(
            "set HEARTHLANE_RELAY_BIN to a built relay binary to run this integration test",
            !path.isNullOrBlank(),
        )
        val file = File(path!!)
        check(file.canExecute()) { "HEARTHLANE_RELAY_BIN is not executable: $path" }
        return file.absolutePath
    }

    private fun client(baseUrl: String) = HttpRelayClient(
        transport = localRelayHttpTransport(),
        baseUrl = baseUrl,
        timeoutMs = 5_000L,
    )

    /**
     * A JVM transport with NO suspension points (a blocking `HttpURLConnection`),
     * so it can be driven deterministically inside `runTest`/`runCurrent`. It
     * mirrors the production LOCAL transport but without `Dispatchers.IO`.
     */
    private class InlineJvmRelayTransport : RelayHttpTransport {
        override suspend fun request(
            method: String,
            url: String,
            contentType: String?,
            body: String?,
            headers: Map<String, String>,
            timeoutMs: Long,
        ): HttpBytesResult {
            val connection = URL(url).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = method
                connection.connectTimeout = timeoutMs.toInt()
                connection.readTimeout = timeoutMs.toInt()
                headers.forEach { (name, value) -> connection.setRequestProperty(name, value) }
                if (contentType != null) connection.setRequestProperty("Content-Type", contentType)
                if (body != null) {
                    connection.doOutput = true
                    connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val bytes = stream?.use { it.readBytes() } ?: ByteArray(0)
                return HttpBytesResult(
                    statusCode = code,
                    contentType = connection.getHeaderField("Content-Type"),
                    finalUrl = connection.url.toString(),
                    body = bytes,
                )
            } finally {
                connection.disconnect()
            }
        }
    }

    /**
     * A minimal raw HTTP/1.1 server (java.net/java.io only) that always answers
     * `409 Conflict` with a body chosen from the request path. Used to prove the
     * Android client does not classify arbitrary 409 responses as ordering
     * rejections. No external dependency.
     */
    private class MiniConflictServer(
        private val bodyForPath: (String) -> String,
    ) : AutoCloseable {
        private val serverSocket = ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1"))
        val port: Int get() = serverSocket.localPort

        private val thread = Thread {
            while (!serverSocket.isClosed) {
                val socket = try {
                    serverSocket.accept()
                } catch (_: Exception) {
                    break
                }
                runCatching { serve(socket) }
            }
        }.apply {
            isDaemon = true
            start()
        }

        private fun serve(socket: java.net.Socket) {
            socket.use { s ->
                val reader = s.getInputStream().bufferedReader()
                val requestLine = reader.readLine() ?: return
                val path = requestLine.split(' ').getOrNull(1) ?: "/"
                var contentLength = 0
                while (true) {
                    val line = reader.readLine() ?: break
                    if (line.isEmpty()) break
                    if (line.lowercase().startsWith("content-length:")) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: 0
                    }
                }
                var remaining = contentLength
                val buffer = CharArray(1024)
                while (remaining > 0) {
                    val read = reader.read(buffer, 0, minOf(buffer.size, remaining))
                    if (read < 0) break
                    remaining -= read
                }
                val bytes = bodyForPath(path).toByteArray(Charsets.UTF_8)
                val header = "HTTP/1.1 409 Conflict\r\n" +
                    "Content-Type: application/json\r\n" +
                    "Content-Length: ${bytes.size}\r\n" +
                    "Connection: close\r\n\r\n"
                val out = s.getOutputStream()
                out.write(header.toByteArray(Charsets.US_ASCII))
                out.write(bytes)
                out.flush()
            }
        }

        override fun close() {
            serverSocket.close()
        }
    }

    /** An isolated relay process with disposable state under a temp dir. */
    private class RelayInstance(private val binary: String) : AutoCloseable {
        private val workDir: File = Files.createTempDirectory("hearthlane-relay-it-").toFile()
        private val dataDir: File = File(workDir, "data").apply { mkdirs() }
        private val stateFile: File = File(dataDir, "state.json")
        private val logFile: File = File(workDir, "relay.log")
        private var process: Process? = null

        var baseUrl: String = ""
            private set

        init {
            try {
                startProcess()
            } catch (t: Throwable) {
                // Never leak the process or the temp dir if startup fails.
                close()
                throw t
            }
        }

        fun restart() {
            stopProcess()
            startProcess()
        }

        /** Makes the atomic temp-file write impossible (works regardless of uid). */
        fun breakPersistence() {
            stateFile.delete()
            dataDir.delete()
            dataDir.createNewFile()
        }

        fun restorePersistence() {
            dataDir.delete()
            dataDir.mkdirs()
        }

        private fun freePort(): Int = ServerSocket(0).use { it.localPort }

        private fun startProcess() {
            val port = freePort()
            val pb = ProcessBuilder(binary)
            pb.environment()["RELAY_BIND"] = "127.0.0.1"
            pb.environment()["RELAY_PORT"] = port.toString()
            pb.environment()["RELAY_DATA_FILE"] = stateFile.absolutePath
            pb.redirectErrorStream(true)
            pb.redirectOutput(logFile)
            process = pb.start()
            baseUrl = "http://127.0.0.1:$port"
            awaitReady()
        }

        private fun awaitReady() {
            val deadline = System.nanoTime() + 10_000_000_000L
            while (System.nanoTime() < deadline) {
                try {
                    val connection = URL("$baseUrl/devices").openConnection() as HttpURLConnection
                    connection.connectTimeout = 300
                    connection.readTimeout = 300
                    val code = connection.responseCode
                    connection.disconnect()
                    if (code == 200) return
                } catch (_: Exception) {
                    // not ready yet
                }
                Thread.sleep(25)
            }
            val log = logFile.takeIf { it.exists() }?.readText().orEmpty()
            throw IllegalStateException("relay did not become ready at $baseUrl; log:\n$log")
        }

        private fun stopProcess() {
            val p = process ?: return
            p.destroy()
            if (!p.waitFor(5, TimeUnit.SECONDS)) {
                p.destroyForcibly()
                p.waitFor(5, TimeUnit.SECONDS)
            }
            process = null
        }

        override fun close() {
            stopProcess()
            workDir.deleteRecursively()
        }
    }

    // ------------------------------------------------------- client (HTTP)

    @Test
    fun `first location is accepted and stored over real HTTP`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val client = client(relay.baseUrl)
            assertEquals(204, client.publishLocation("it-first", DeviceLocation(10.0, 20.0, 15f, 1_000L)))

            val stored = client.getLocation("it-first")
            assertNotNull(stored)
            assertEquals(10.0, stored!!.latitude, 0.0)
            assertEquals(20.0, stored.longitude, 0.0)
            assertEquals(1_000L, stored.recordedAtEpochMs)
            assertTrue("the relay assigns publishedAtEpochMs", (stored.publishedAtEpochMs ?: 0L) > 0L)
        } finally {
            relay.close()
        }
    }

    @Test
    fun `newer location replaces the stored one`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val client = client(relay.baseUrl)
            val id = "it-newer"
            assertEquals(204, client.publishLocation(id, DeviceLocation(10.0, 20.0, 15f, 1_000L)))
            assertEquals(204, client.publishLocation(id, DeviceLocation(11.0, 21.0, 15f, 2_000L)))

            val stored = client.getLocation(id)!!
            assertEquals(11.0, stored.latitude, 0.0)
            assertEquals(2_000L, stored.recordedAtEpochMs)
        } finally {
            relay.close()
        }
    }

    @Test
    fun `the relay returns the exact 409 body and the Android client classifies it`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val client = client(relay.baseUrl)
            val id = "it-409"
            assertEquals(204, client.publishLocation(id, DeviceLocation(1.0, 1.0, 5f, 5_000L)))

            // Assert the exact wire contract using the production LOCAL transport.
            val response = localRelayHttpTransport().request(
                method = "PUT",
                url = "${relay.baseUrl}/devices/$id/location",
                contentType = "application/json",
                body = """{"latitude":1.0,"longitude":1.0,"accuracy":5.0,"recordedAtEpochMs":4000}""",
                headers = emptyMap(),
                timeoutMs = 5_000L,
            )
            assertEquals(409, response.statusCode)
            assertEquals(
                """{"error":"recordedAtEpochMs_out_of_order"}""",
                response.body.toString(Charsets.UTF_8).trim(),
            )

            // The real Android client turns it into the permanent rejection.
            var rejected: RelayOrderingRejectedException? = null
            try {
                client.publishLocation(id, DeviceLocation(1.0, 1.0, 5f, 4_000L))
            } catch (e: RelayOrderingRejectedException) {
                rejected = e
            }
            assertNotNull("Android must recognize the ordering rejection", rejected)

            // The stored position is untouched.
            assertEquals(5_000L, client.getLocation(id)!!.recordedAtEpochMs)
        } finally {
            relay.close()
        }
    }

    @Test
    fun `a non ordering 409 over real HTTP stays an ordinary failure`() = runTest {
        val server = MiniConflictServer { path ->
            when {
                path.contains("other409") -> """{"error":"something_else"}"""
                path.contains("malformed409") -> "not-json"
                else -> ""
            }
        }
        try {
            for (id in listOf("other409", "malformed409", "empty409")) {
                val client = client("http://127.0.0.1:${server.port}")
                var thrown: RelayException? = null
                try {
                    client.publishLocation(id, DeviceLocation(1.0, 1.0, 5f, 1L))
                } catch (e: RelayException) {
                    thrown = e
                }
                assertNotNull("$id: a 409 must remain a failure", thrown)
                assertTrue(
                    "$id: must NOT be classified as an ordering rejection",
                    thrown !is RelayOrderingRejectedException,
                )
                assertTrue(thrown!!.message!!.contains("HTTP 409"))
            }
        } finally {
            server.close()
        }
    }

    @Test
    fun `equal timestamp is a heartbeat that preserves coordinates and refreshes publishedAt`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val client = client(relay.baseUrl)
            val id = "it-heartbeat"
            assertEquals(204, client.publishLocation(id, DeviceLocation(13.0, 23.0, 5f, 4_000L)))
            val first = client.getLocation(id)!!

            Thread.sleep(20)
            assertEquals(204, client.publishLocation(id, DeviceLocation(14.0, 24.0, 5f, 4_000L)))
            val second = client.getLocation(id)!!

            assertEquals("coordinates are preserved on an equal-timestamp heartbeat", 13.0, second.latitude, 0.0)
            assertEquals(23.0, second.longitude, 0.0)
            assertEquals(4_000L, second.recordedAtEpochMs)
            assertTrue(
                "publishedAtEpochMs must refresh on the heartbeat",
                second.publishedAtEpochMs!! > first.publishedAtEpochMs!!,
            )
        } finally {
            relay.close()
        }
    }

    @Test
    fun `failed persistence does not advance the ordering watermark`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val client = client(relay.baseUrl)
            val id = "it-persist"
            assertEquals(204, client.publishLocation(id, DeviceLocation(1.0, 1.0, 5f, 5_000L)))

            relay.breakPersistence()

            var failed: RelayException? = null
            try {
                client.publishLocation(id, DeviceLocation(2.0, 2.0, 5f, 9_999L))
            } catch (e: RelayException) {
                failed = e
            }
            assertNotNull("a persistence failure must surface", failed)
            assertTrue("expected HTTP 500: ${failed!!.message}", failed!!.message!!.contains("HTTP 500"))
            assertTrue("not an ordering rejection", failed !is RelayOrderingRejectedException)

            relay.restorePersistence()

            // If the failed newer write had advanced the watermark, this
            // timestamp (between the stored and the failed one) would be a 409.
            assertEquals(204, client.publishLocation(id, DeviceLocation(3.0, 3.0, 5f, 5_001L)))
            assertEquals(5_001L, client.getLocation(id)!!.recordedAtEpochMs)
        } finally {
            relay.close()
        }
    }

    @Test
    fun `restart preserves the newest durable location and the ordering watermark`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            var client = client(relay.baseUrl)
            val id = "it-restart"
            assertEquals(204, client.publishLocation(id, DeviceLocation(7.0, 8.0, 5f, 6_000L)))
            val before = client.getLocation(id)!!

            relay.restart()
            client = client(relay.baseUrl)

            val after = client.getLocation(id)!!
            assertEquals(7.0, after.latitude, 0.0)
            assertEquals(8.0, after.longitude, 0.0)
            assertEquals(6_000L, after.recordedAtEpochMs)
            assertEquals("publishedAtEpochMs is durable", before.publishedAtEpochMs, after.publishedAtEpochMs)

            var rejected = false
            try {
                client.publishLocation(id, DeviceLocation(1.0, 1.0, 5f, 5_500L))
            } catch (e: RelayOrderingRejectedException) {
                rejected = true
            }
            assertTrue("the ordering watermark survives a restart", rejected)
        } finally {
            relay.close()
        }
    }

    // ----------------------------------------------- publisher (full path)

    private fun sample(lat: Double, recordedAt: Long, lon: Double = 0.0, accuracy: Float = 20f) =
        LocationSample(
            provider = "network",
            latitude = lat,
            longitude = lon,
            accuracyMeters = accuracy,
            recordedAtWallClockMs = recordedAt,
            recordedAtElapsedNanos = 0L,
            ageMs = 0L,
            acquisitionMs = 0L,
            fromLastKnown = false,
        )

    private fun distance(a: org.hearthlane.location.PositionFix, b: org.hearthlane.location.PositionFix) =
        abs(a.latitude - b.latitude) * 111_320.0

    @Test
    fun `the real publisher handles a real 409 without backoff and recovers`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val transport = InlineJvmRelayTransport()
            val client = HttpRelayClient(transport, relay.baseUrl, timeoutMs = 5_000L)
            val deviceId = "it-publisher"

            // The relay already holds a newer position (as after an app restart).
            assertEquals(204, client.publishLocation(deviceId, DeviceLocation(1.0, 1.0, 10f, 10_000L)))

            val clock = longArrayOf(0L)
            var attempts = 0
            val events = mutableListOf<LocationEvent>()
            val publisher = BackgroundLocationPublisher(
                publish = { id, loc -> attempts++; client.publishLocation(id, loc) },
                deviceId = { deviceId },
                scope = backgroundScope,
                distanceMeters = ::distance,
                clockMs = { clock[0] },
                wallClockMs = { System.currentTimeMillis() },
                emitEvent = { events += it },
                mode = PublisherMode.BACKGROUND,
                tickIntervalMs = { 60_000L },
            )
            publisher.start()
            runCurrent()

            // An obsolete fix reaches the relay and is rejected.
            publisher.submitFix(sample(0.5, recordedAt = 9_000L))
            runCurrent()

            assertEquals("the obsolete fix was sent exactly once", 1, attempts)
            assertEquals("nothing was published", 0, publisher.state.value.publishCount)
            assertFalse("an ordering rejection is not a transport backoff", publisher.state.value.backoffActive)
            assertNull("no failure error is recorded", publisher.state.value.lastError)
            assertEquals(1, publisher.state.value.orderingRejectedCount)
            assertEquals("POSITION", publisher.state.value.lastOrderingRejectedKind)
            assertTrue(events.any { it.name == LocationEventLog.EVENT_PUBLISH_ORDERING_REJECTED })

            // The same stale fix is never re-sent (local ordering floor).
            publisher.submitFix(sample(0.5, recordedAt = 9_000L))
            runCurrent()
            assertEquals("the stale fix is not retried", 1, attempts)

            // A newer eligible fix publishes normally and recovers the pipeline.
            publisher.submitFix(sample(2.0, recordedAt = 20_000L))
            runCurrent()
            assertEquals("a newer fix is published", 1, publisher.state.value.publishCount)
            assertEquals(2, attempts)
            assertEquals(2.0, client.getLocation(deviceId)!!.latitude, 0.0)

            publisher.stop()
        } finally {
            relay.close()
        }
    }

    @Test
    fun `the real publisher suppresses a rejected heartbeat and never resends it`() = runTest {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val transport = InlineJvmRelayTransport()
            val client = HttpRelayClient(transport, relay.baseUrl, timeoutMs = 5_000L)
            val deviceId = "it-heartbeat-pub"

            val clock = longArrayOf(0L)
            var attempts = 0
            val publisher = BackgroundLocationPublisher(
                publish = { id, loc -> attempts++; client.publishLocation(id, loc) },
                deviceId = { deviceId },
                scope = backgroundScope,
                distanceMeters = ::distance,
                clockMs = { clock[0] },
                wallClockMs = { System.currentTimeMillis() },
                tickIntervalMs = { 60_000L },
            )
            publisher.start()
            runCurrent()
            publisher.submitFix(sample(1.0, recordedAt = 100L))
            runCurrent()
            assertEquals(1, publisher.state.value.publishCount)
            assertEquals(1, attempts)

            // Another writer moves the relay ahead of the publisher's position.
            assertEquals(204, client.publishLocation(deviceId, DeviceLocation(1.0, 1.0, 10f, 999_999L)))

            // Drive the monotonic clock to make presence due (15 min interval),
            // keeping the virtual scheduler and the machine clock aligned.
            var elapsed = 0L
            while (elapsed < 900_000L) {
                val step = minOf(30_000L, 900_000L - elapsed)
                advanceTimeBy(step)
                clock[0] = testScheduler.currentTime
                runCurrent()
                elapsed += step
            }
            runCurrent()

            assertEquals("the heartbeat was attempted once", 2, attempts)
            assertEquals("no presence success was recorded", 0, publisher.state.value.presenceCount)
            assertEquals(1, publisher.state.value.orderingRejectedCount)
            assertEquals("PRESENCE", publisher.state.value.lastOrderingRejectedKind)
            assertFalse(publisher.state.value.backoffActive)

            // Far past the presence interval: still never resent.
            elapsed = 0L
            while (elapsed < 3_600_000L) {
                val step = minOf(30_000L, 3_600_000L - elapsed)
                advanceTimeBy(step)
                clock[0] = testScheduler.currentTime
                runCurrent()
                elapsed += step
            }
            runCurrent()
            assertEquals("the stale heartbeat is never resent", 2, attempts)
            assertEquals(0, publisher.state.value.presenceCount)

            publisher.stop()
        } finally {
            relay.close()
        }
    }

    // ---------------------------------------------------------- SSE (/events)

    private fun sseClient(baseUrl: String) = RelaySseClient(
        streamGetter = HttpUrlConnectionStreamGetter(),
        baseUrl = baseUrl,
        connectTimeoutMs = 5_000L,
        inactivityTimeoutMs = 30_000L,
        dispatcher = Dispatchers.IO,
    )

    @Test
    fun `the real relay streams location updated events and the client resyncs`() = runBlocking {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val http = client(relay.baseUrl)
            val events = Channel<RelaySseEvent>(Channel.UNLIMITED)
            val collector = launch(Dispatchers.IO) {
                sseClient(relay.baseUrl).events().collect { events.send(it) }
            }
            try {
                val ready = withTimeout(10_000) { events.receive() }
                assertTrue("expected the connected comment, got $ready", ready is RelaySseEvent.Connected)

                val id = "it-sse"
                assertEquals(204, http.publishLocation(id, DeviceLocation(1.0, 2.0, 5f, 1_000L)))

                val update = withTimeout(10_000) {
                    var found: RelaySseEvent.LocationUpdated? = null
                    while (found == null) {
                        when (val event = events.receive()) {
                            is RelaySseEvent.LocationUpdated -> found = event
                            else -> Unit
                        }
                    }
                    found
                }
                assertEquals(id, update!!.deviceId)

                // The event is only a notification: the client refreshes via GET.
                val stored = http.getLocation(id)!!
                assertEquals(1.0, stored.latitude, 0.0)
                assertEquals(2.0, stored.longitude, 0.0)
            } finally {
                collector.cancel()
            }
        } finally {
            relay.close()
        }
    }

    @Test
    fun `a heartbeat only update does not emit an SSE event`() = runBlocking {
        val relay = RelayInstance(assumeRelayBinary())
        try {
            val http = client(relay.baseUrl)
            val events = Channel<RelaySseEvent>(Channel.UNLIMITED)
            val collector = launch(Dispatchers.IO) {
                sseClient(relay.baseUrl).events().collect { events.send(it) }
            }
            try {
                val ready = withTimeout(10_000) { events.receive() }
                assertTrue(ready is RelaySseEvent.Connected)

                val id = "it-sse-heartbeat"
                assertEquals(204, http.publishLocation(id, DeviceLocation(1.0, 2.0, 5f, 1_000L)))
                // Consume the accepted-update notification.
                withTimeout(10_000) {
                    var received = false
                    while (!received) {
                        if (events.receive() is RelaySseEvent.LocationUpdated) received = true
                    }
                }

                // Equal timestamp: accepted as a heartbeat, no event emitted.
                assertEquals(204, http.publishLocation(id, DeviceLocation(3.0, 4.0, 5f, 1_000L)))
                val unexpected = withTimeoutOrNull(1_000) { events.receive() }
                assertNull("a heartbeat-only update must not emit an event", unexpected)
            } finally {
                collector.cancel()
            }
        } finally {
            relay.close()
        }
    }
}
