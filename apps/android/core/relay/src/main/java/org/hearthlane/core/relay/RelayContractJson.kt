package org.hearthlane.core.relay

/**
 * Domain models and JSON parsing for the relay HTTP contract.
 *
 * This module only consumes the contract; the relay is the separate service in
 * services/relay/. The contract is documented in README.md (HTTP API). Nothing
 * here is a server.
 *
 * The model is last-known only: publishing replaces the previous location.
 * There is no history anywhere.
 */

/** A device's last known location, as stored and served by the relay. */
data class DeviceLocation(
    val latitude: Double,
    val longitude: Double,
    /** Horizontal accuracy in meters. */
    val accuracy: Float,
    /**
     * Device wall clock from [android.location.Location.getTime], in epoch ms.
     * Null when the relay response carries no usable measurement timestamp, so
     * "absent" stays distinguishable from epoch 0. The write path always sends
     * a concrete value.
     */
    val recordedAtEpochMs: Long? = null,
    /** Assigned by the relay at publish time; null before the first publish. */
    val publishedAtEpochMs: Long? = null,
)

/** A device known to the relay, with its single nickname (optional). */
data class DeviceInfo(
    val deviceId: String,
    val nickname: String? = null,
    /** Device connectivity as reported by the relay (authoritative). */
    val presence: DevicePresence = DevicePresence.OFFLINE,
    /** Server-received time of the last qualifying activity, when known. */
    val lastSeenAtEpochMs: Long? = null,
)

/**
 * Device presence as reported by the relay's `GET /devices` list. It is an
 * independent dimension from location freshness: an online device may have no
 * recent (or any) GPS position, and a device with a fresh position may be
 * offline.
 *
 * Presence is two-state. Legacy relays may send `"unknown"` or omit presence;
 * both are handled as [OFFLINE] (a registered device without fresh qualifying
 * activity is offline).
 */
enum class DevicePresence {
    /** Qualifying activity within the relay's TTL. */
    ONLINE,

    /** No qualifying activity within the relay's TTL (or legacy unknown/missing). */
    OFFLINE;

    companion object {
        /** Parses the contract string; anything other than "online" is [OFFLINE]. */
        fun fromWire(raw: String?): DevicePresence = when (raw) {
            "online" -> ONLINE
            else -> OFFLINE
        }
    }
}

/** Contract JSON: parses the relay response shapes and builds request bodies. */
object RelayContractJson {

    /** GET /devices/{id}/location response body. */
    fun parseLocation(json: String): DeviceLocation? {
        val latitude = numberField(json, "latitude") ?: return null
        val longitude = numberField(json, "longitude") ?: return null
        return DeviceLocation(
            latitude = latitude,
            longitude = longitude,
            accuracy = numberField(json, "accuracy")?.toFloat() ?: 0f,
            recordedAtEpochMs = numberField(json, "recordedAtEpochMs")?.toLong(),
            publishedAtEpochMs = numberField(json, "publishedAtEpochMs")?.toLong(),
        )
    }

    /** GET /devices response body. */
    fun parseDeviceList(json: String): List<DeviceInfo> =
        arrayElements(json, "devices").mapNotNull(::parseDevice)

    /**
     * The `deviceId` carried by a `GET /events` `location.updated` payload
     * (`{"deviceId":"..."}`), or null when the payload is malformed or has no
     * device identifier. The SSE payload never carries coordinates.
     */
    fun parseEventDeviceId(json: String): String? = stringField(json, "deviceId")

    /**
     * Error body returned by the relay on a non-2xx response
     * (`{"error":"..."}`), or null when the body is absent or unparseable.
     * Used to distinguish a permanent ordering rejection from any other error.
     */
    fun parseError(json: String): String? = stringField(json, "error")

    /** PUT /devices/{id}/location request body. The relay rejects out-of-range
     *  coordinates so the client never sends them. */
    fun locationBody(
        latitude: Double,
        longitude: Double,
        accuracy: Float,
        recordedAtEpochMs: Long,
    ): String = buildString {
        append('{')
        append("\"latitude\":").append(latitude)
        append(",\"longitude\":").append(longitude)
        append(",\"accuracy\":").append(accuracy)
        append(",\"recordedAtEpochMs\":").append(recordedAtEpochMs)
        append('}')
    }

    /** PUT /devices/{id}/nickname request body. */
    fun nicknameBody(nickname: String): String =
        "{\"nickname\":\"${jsonEscape(nickname)}\"}"

    private fun parseDevice(raw: String): DeviceInfo? {
        val deviceId = stringField(raw, "deviceId") ?: return null
        return DeviceInfo(
            deviceId = deviceId,
            nickname = stringField(raw, "nickname"),
            presence = DevicePresence.fromWire(stringField(raw, "presence")),
            lastSeenAtEpochMs = numberField(raw, "lastSeenAtEpochMs")?.toLong(),
        )
    }

    // Minimal JSON field readers. The relay response is a flat object (or a
    // flat array under a top-level key); hand-rolling keeps the module free of
    // a JSON dependency and is fully unit-testable.

    private fun numberField(json: String, name: String): Double? =
        fieldValue(json, name)?.toDoubleOrNull()

    private fun stringField(json: String, name: String): String? =
        fieldValue(json, name)?.let { unescape(it) }

    /** Returns the raw (non-escaped) value for the first `"name":` found. */
    private fun fieldValue(json: String, name: String): String? {
        val marker = "\"$name\":"
        val start = json.indexOf(marker)
        if (start < 0) return null
        val valueStart = start + marker.length
        var i = valueStart
        while (i < json.length && json[i].isWhitespace()) i++
        if (i >= json.length) return null
        return when (json[i]) {
            '"' -> {
                // Scan to the closing quote, honoring \" escapes and never
                // treating an escaped quote as the terminator.
                var j = i + 1
                while (j < json.length) {
                    val c = json[j]
                    if (c == '"' && json[j - 1] != '\\') break
                    j++
                }
                if (j >= json.length) null else json.substring(i + 1, j)
            }
            else -> {
                var end = i
                while (end < json.length && json[end] != ',' && json[end] != '}') end++
                json.substring(i, end).trim()
            }
        }
    }

    private fun arrayElements(json: String, name: String): List<String> {
        val marker = "\"$name\":["
        val start = json.indexOf(marker)
        if (start < 0) return emptyList()
        val contentStart = start + marker.length
        var end = contentStart
        var depth = 0
        var inString = false
        while (end < json.length) {
            val c = json[end]
            when {
                c == '"' && json.getOrNull(end - 1) != '\\' -> inString = !inString
                !inString && c == '{' -> depth++
                !inString && c == '}' -> if (depth > 0) depth--
                !inString && c == ']' && depth == 0 -> break
            }
            end++
        }
        if (end >= json.length) return emptyList()
        return splitTopLevel(json, contentStart, end)
    }

    /** Splits [json] on top-level commas (comma at depth 0, outside a string). */
    private fun splitTopLevel(json: String, start: Int, end: Int): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        var inString = false
        var i = start
        while (i < end) {
            val c = json[i]
            when {
                c == '"' && json.getOrNull(i - 1) != '\\' -> inString = !inString
                !inString && (c == '{' || c == '[') -> depth++
                !inString && (c == '}' || c == ']') -> if (depth > 0) depth--
                !inString && c == ',' && depth == 0 -> {
                    current.toString().trim().takeIf { it.isNotEmpty() }?.let(result::add)
                    current.clear()
                    i++
                    continue
                }
            }
            current.append(c)
            i++
        }
        current.toString().trim().takeIf { it.isNotEmpty() }?.let(result::add)
        return result
    }

    private fun unescape(s: String): String =
        s.replace("\\\"", "\"").replace("\\\\", "\\")

    private fun jsonEscape(s: String): String =
        s.replace("\\", "\\\\").replace("\"", "\\\"")
}