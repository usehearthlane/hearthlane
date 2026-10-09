package org.hearthlane.core.relay

import org.hearthlane.core.connectivity.HttpStreamGetter
import org.hearthlane.core.connectivity.HttpUrlConnectionStreamGetter
import org.hearthlane.core.connectivity.TsnetGateway

/**
 * Selects the [HttpStreamGetter] used to consume the relay SSE stream for the
 * given [RelayTransportKind].
 *
 * Mirrors [relayHttpTransportFor]: [RelayTransportKind.TAILSCALE] always
 * resolves to the embedded tsnet network and never the normal Android network,
 * while [RelayTransportKind.LOCAL] uses the shared `HttpURLConnection`
 * streaming getter. This keeps the LOCAL / Tailscale routing model intact for
 * the streaming path.
 */
fun relayStreamGetterFor(
    transport: RelayTransportKind,
    gateway: TsnetGateway,
): HttpStreamGetter = when (transport) {
    RelayTransportKind.LOCAL -> HttpUrlConnectionStreamGetter()
    RelayTransportKind.TAILSCALE -> HttpStreamGetter { url, connectTimeoutMs, headers ->
        gateway.httpOpenStream(url, connectTimeoutMs, headers)
    }
}
