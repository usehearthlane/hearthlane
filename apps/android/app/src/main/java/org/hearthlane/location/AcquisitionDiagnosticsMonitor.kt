package org.hearthlane.location

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * In-process observability for the adaptive location acquisition
 * ([AcquisitionController]): which providers are registered, GPS escalation
 * metadata and counts, and — since Phase 4.5C — per-provider callback health.
 *
 * Records ONLY sanitized metadata — provider names, reasons, monotonic
 * (`elapsedRealtime`) timestamps, counts, enabled flags — never coordinates,
 * payloads or private URLs. The callback recency fields let a physical test
 * tell "no callback because stationary" apart from "no callback while moving".
 */
object AcquisitionDiagnosticsMonitor {

    data class State(
        val running: Boolean = false,
        val registeredProviders: List<String> = emptyList(),
        val gpsInFlight: Boolean = false,
        val lastGpsRequestReason: String? = null,
        val lastGpsRequestAtMs: Long? = null,
        val lastGpsResult: String? = null,
        val gpsRequestCount: Int = 0,
        val gpsFailureCount: Int = 0,
        // Phase 4.5C callback health (all elapsedRealtime ms).
        val lastNetworkCallbackAtMs: Long? = null,
        val lastPassiveCallbackAtMs: Long? = null,
        val lastGpsCallbackAtMs: Long? = null,
        val networkCallbackCount: Int = 0,
        val passiveCallbackCount: Int = 0,
        val gpsCallbackCount: Int = 0,
        /** Provider enabled flag last observed by the controller, by provider. */
        val providerEnabled: Map<String, Boolean> = emptyMap(),
        /** Providers whose registration most recently failed. */
        val registrationFailures: List<String> = emptyList(),
    )

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state.asStateFlow()

    /** Called by the acquisition controller after start/stop. */
    internal fun onAcquisitionStarted(registeredProviders: List<String>) {
        _state.update { it.copy(running = true, registeredProviders = registeredProviders) }
    }

    /** Called by the acquisition controller on stop. */
    internal fun onAcquisitionStopped() {
        _state.update {
            it.copy(
                running = false,
                registeredProviders = emptyList(),
                gpsInFlight = false,
            )
        }
    }

    /** Called by the acquisition controller after each policy observation. */
    internal fun onPolicyObservability(observability: AcquisitionObservability) {
        _state.update {
            it.copy(
                gpsInFlight = observability.gpsInFlight,
                lastGpsRequestReason = observability.lastGpsRequestReason?.name,
                lastGpsRequestAtMs = observability.lastGpsRequestAtMs,
                lastGpsResult = observability.lastGpsResult?.name,
                gpsRequestCount = observability.gpsRequestCount,
                gpsFailureCount = observability.gpsFailureCount,
            )
        }
    }

    /** Records a delivered provider callback (a real fix received). */
    internal fun onProviderCallback(provider: String, nowMs: Long) {
        _state.update {
            when (providerBucket(provider)) {
                ProviderBucket.NETWORK -> it.copy(
                    lastNetworkCallbackAtMs = nowMs,
                    networkCallbackCount = it.networkCallbackCount + 1,
                )
                ProviderBucket.PASSIVE -> it.copy(
                    lastPassiveCallbackAtMs = nowMs,
                    passiveCallbackCount = it.passiveCallbackCount + 1,
                )
                ProviderBucket.GPS -> it.copy(
                    lastGpsCallbackAtMs = nowMs,
                    gpsCallbackCount = it.gpsCallbackCount + 1,
                )
            }
        }
    }

    /** Records a successful listener registration. */
    internal fun onProviderRegistered(provider: String) {
        _state.update {
            it.copy(registeredProviders = (it.registeredProviders + provider).distinct().sorted())
        }
    }

    /** Records a listener removal. */
    internal fun onProviderUnregistered(provider: String) {
        _state.update {
            it.copy(registeredProviders = it.registeredProviders.filterNot { p -> p == provider })
        }
    }

    /** Records a listener registration failure (no coordinates, no exception text). */
    internal fun onProviderRegistrationFailed(provider: String) {
        _state.update {
            it.copy(registrationFailures = (it.registrationFailures + provider).distinct().sorted())
        }
    }

    /** Records an observed provider enabled/disabled transition. */
    internal fun onProviderEnabledChanged(provider: String, enabled: Boolean) {
        _state.update { it.copy(providerEnabled = it.providerEnabled + (provider to enabled)) }
    }

    internal enum class ProviderBucket { NETWORK, PASSIVE, GPS }

    private fun providerBucket(provider: String): ProviderBucket = when {
        provider.contains("passive", ignoreCase = true) -> ProviderBucket.PASSIVE
        provider.contains("gps", ignoreCase = true) -> ProviderBucket.GPS
        else -> ProviderBucket.NETWORK
    }

    /** Test seam: resets the shared state. */
    internal fun resetForTest() {
        _state.value = State()
    }
}
