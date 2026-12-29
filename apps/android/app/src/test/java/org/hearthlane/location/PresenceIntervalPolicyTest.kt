package org.hearthlane.location

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Tests for [PresenceIntervalPolicy]: the approved battery-first mapping of the
 * active transport to the healthy presence heartbeat interval.
 */
class PresenceIntervalPolicyTest {

    @Test
    fun `wi-fi uses the sixty second interval`() {
        assertEquals(
            PresenceIntervalPolicy.WIFI_INTERVAL_MS,
            PresenceIntervalPolicy.intervalMsFor(PresenceIntervalPolicy.TRANSPORT_WIFI),
        )
    }

    @Test
    fun `cellular uses the one hundred twenty second interval`() {
        assertEquals(
            PresenceIntervalPolicy.CELLULAR_INTERVAL_MS,
            PresenceIntervalPolicy.intervalMsFor(PresenceIntervalPolicy.TRANSPORT_CELLULAR),
        )
    }

    @Test
    fun `other and unknown transports use the safe fallback`() {
        assertEquals(
            PresenceIntervalPolicy.FALLBACK_INTERVAL_MS,
            PresenceIntervalPolicy.intervalMsFor("OTHER"),
        )
        assertEquals(
            PresenceIntervalPolicy.FALLBACK_INTERVAL_MS,
            PresenceIntervalPolicy.intervalMsFor(null),
        )
    }

    @Test
    fun `approved interval values are fixed`() {
        assertEquals(60_000L, PresenceIntervalPolicy.WIFI_INTERVAL_MS)
        assertEquals(120_000L, PresenceIntervalPolicy.CELLULAR_INTERVAL_MS)
        assertEquals(60_000L, PresenceIntervalPolicy.FALLBACK_INTERVAL_MS)
    }
}
