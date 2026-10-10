package org.hearthlane.test

import org.hearthlane.core.relay.DeviceInfo
import org.hearthlane.core.relay.DeviceLocation
import org.hearthlane.core.relay.DevicePresence
import org.hearthlane.core.relay.RelayClient
import org.hearthlane.core.relay.RelayOrderingRejectedException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Test double for [RelayClient]. Stores only the last location per device and
 * one nickname per device (last-known semantics, never a history). Publish
 * failures can be injected via [failPublish].
 */
class FakeRelayClient : RelayClient {

    private val mutex = Mutex()
    private val locations = mutableMapOf<String, DeviceLocation>()
    private val nicknames = mutableMapOf<String, String>()
    /** Relay-reported presence per device; unknown when absent. */
    private val presence = mutableMapOf<String, DevicePresence>()
    /** Server-received last-seen per device (ms). */
    private val lastSeen = mutableMapOf<String, Long>()

    /** When true, [publishLocation] throws, mimicking a relay outage. */
    var failPublish = false

    /** When true, [publishPresence] throws, mimicking a relay outage. */
    var failPresence = false

    /** Number of presence heartbeats received. */
    var presenceAttempts = 0
        private set

    /** Status returned by [publishPresence] on success. */
    var presenceStatus: Int = 204

    /**
     * Mimics the relay ordering guard: when set, a publish whose
     * `recordedAtEpochMs` is at or below this value is rejected with the
     * permanent ordering rejection (as if the relay already stored a newer
     * position). Null disables the guard.
     */
    var orderingRejectAtOrBelowEpochMs: Long? = null

    /** Number of publish attempts received (including rejected ones). */
    var publishAttempts = 0
        private set

    /** Status returned by [publishLocation] on success. */
    var publishStatus: Int = 204

    /** When true, [listDevices]/[getLocation] throw, mimicking a query failure. */
    var failReads = false

    private fun failIfReadFailing() {
        if (failReads) throw java.io.IOException("relay query failed")
    }

    override suspend fun publishLocation(deviceId: String, location: DeviceLocation): Int =
        mutex.withLock {
            publishAttempts++
            if (failPublish) {
                throw java.io.IOException("relay unreachable")
            }
            val recordedAt = location.recordedAtEpochMs
            val threshold = orderingRejectAtOrBelowEpochMs
            if (recordedAt != null && threshold != null && recordedAt <= threshold) {
                throw RelayOrderingRejectedException("recordedAtEpochMs_out_of_order")
            }
            locations[deviceId] = location.copy(publishedAtEpochMs = System.currentTimeMillis())
            // An accepted location publish is qualifying activity: it refreshes
            // presence exactly like the real relay.
            presence[deviceId] = DevicePresence.ONLINE
            lastSeen[deviceId] = System.currentTimeMillis()
            publishStatus
        }

    override suspend fun listDevices(): List<DeviceInfo> = mutex.withLock {
        failIfReadFailing()
        val ids = (locations.keys + nicknames.keys + presence.keys).distinct().sorted()
        ids.map { id ->
            DeviceInfo(
                deviceId = id,
                nickname = nicknames[id],
                presence = presence[id] ?: DevicePresence.UNKNOWN,
                lastSeenAtEpochMs = lastSeen[id],
            )
        }
    }

    override suspend fun getLocation(deviceId: String): DeviceLocation? {
        failIfReadFailing()
        return mutex.withLock { locations[deviceId] }
    }

    override suspend fun setNickname(deviceId: String, nickname: String) =
        mutex.withLock { nicknames[deviceId] = nickname }

    override suspend fun publishPresence(deviceId: String): Int = mutex.withLock {
        presenceAttempts++
        if (failPresence) {
            throw java.io.IOException("relay unreachable")
        }
        val now = System.currentTimeMillis()
        presence[deviceId] = DevicePresence.ONLINE
        lastSeen[deviceId] = now
        presenceStatus
    }

    /** Test accessor: forces a device offline while keeping its last-seen. */
    suspend fun markOffline(deviceId: String) = mutex.withLock {
        presence[deviceId] = DevicePresence.OFFLINE
    }

    /** Nickname currently stored for [deviceId], or null. Test accessor. */
    suspend fun nickname(deviceId: String): String? = mutex.withLock { nicknames[deviceId] }

    /** All stored nicknames. Test accessor. */
    suspend fun nicknames(): Map<String, String> = mutex.withLock { nicknames.toMap() }
}