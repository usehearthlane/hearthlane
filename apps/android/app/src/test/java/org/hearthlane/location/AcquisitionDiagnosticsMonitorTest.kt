package org.hearthlane.location

import android.location.LocationManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Callback-health observability: provider callbacks are bucketed (network
 * covers "network" and "fused"), recency/counts are tracked with
 * `elapsedRealtime`, and provider availability transitions are recorded.
 */
class AcquisitionDiagnosticsMonitorTest {

    @Before
    fun setUp() {
        AcquisitionDiagnosticsMonitor.resetForTest()
    }

    @Test
    fun `provider callbacks are bucketed and timestamped`() {
        AcquisitionDiagnosticsMonitor.onProviderCallback("network", 10L)
        AcquisitionDiagnosticsMonitor.onProviderCallback("fused", 20L)
        AcquisitionDiagnosticsMonitor.onProviderCallback("passive", 30L)
        AcquisitionDiagnosticsMonitor.onProviderCallback("gps", 40L)

        val state = AcquisitionDiagnosticsMonitor.state.value
        assertEquals(2, state.networkCallbackCount)
        assertEquals(1, state.passiveCallbackCount)
        assertEquals(1, state.gpsCallbackCount)
        assertEquals(20L, state.lastNetworkCallbackAtMs)
        assertEquals(30L, state.lastPassiveCallbackAtMs)
        assertEquals(40L, state.lastGpsCallbackAtMs)
    }

    @Test
    fun `provider availability changes are recorded`() {
        AcquisitionDiagnosticsMonitor.onProviderEnabledChanged(LocationManager.NETWORK_PROVIDER, true)
        AcquisitionDiagnosticsMonitor.onProviderEnabledChanged(LocationManager.GPS_PROVIDER, false)

        val state = AcquisitionDiagnosticsMonitor.state.value
        assertEquals(true, state.providerEnabled[LocationManager.NETWORK_PROVIDER])
        assertEquals(false, state.providerEnabled[LocationManager.GPS_PROVIDER])
    }

    @Test
    fun `registration and removal update the registered provider set`() {
        AcquisitionDiagnosticsMonitor.onProviderRegistered(LocationManager.PASSIVE_PROVIDER)
        AcquisitionDiagnosticsMonitor.onProviderRegistered(LocationManager.NETWORK_PROVIDER)
        assertEquals(
            listOf(LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER),
            AcquisitionDiagnosticsMonitor.state.value.registeredProviders,
        )

        AcquisitionDiagnosticsMonitor.onProviderUnregistered(LocationManager.NETWORK_PROVIDER)
        assertEquals(
            listOf(LocationManager.PASSIVE_PROVIDER),
            AcquisitionDiagnosticsMonitor.state.value.registeredProviders,
        )
    }

    @Test
    fun `registration failures are recorded without details`() {
        AcquisitionDiagnosticsMonitor.onProviderRegistrationFailed(LocationManager.NETWORK_PROVIDER)
        assertTrue(
            AcquisitionDiagnosticsMonitor.state.value.registrationFailures
                .contains(LocationManager.NETWORK_PROVIDER),
        )
    }
}
