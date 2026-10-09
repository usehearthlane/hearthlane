# Hearthlane — Location V2 Implementation

Implementation reference for the Relay-backed, private family-location feature
("Location V2"). This document describes how the Android app publishes and shows
last-known device locations. It complements `docs/PROJECT.md` (product vision)
and `docs/PLAN.md` (project/technical history).

## Status

- Implemented and covered by unit tests.
- Phase 4.5E map interactions (tap-to-select, empty-map/pan deselect,
  pinch-preserved selection, follow-device camera) are physically validated and
  published (commit `dbbce51`); do not regress them.
- Phase 6B: real-time map updates are now driven by Relay Server-Sent Events
  (`GET /events`). The 30-second periodic map polling has been removed. SSE is
  implemented and unit/integration tested on loopback, but has **not** been
  physically validated over Tailscale or Nginx Proxy Manager; do not claim it is
  validated on those paths.
- The Relay `GET /events` endpoint is **not deployed**. The current production
  Relay does not serve `/events`, so the SSE-only Android map updates are
  **incompatible** with the deployed Relay until it is updated and deployed.

## Components

```text
LocationForegroundService (FGS, type location)
  ├── AcquisitionController + AcquisitionPolicy   (adaptive fix acquisition)
  ├── BackgroundLocationPublisher + LocationPublisherMachine
  │       └── RelayPublishSession                 (LOCAL -> Tailscale publish)
  └── LocationDiagnosticsMonitor                  (sanitized state -> Diagnostics)

LocationsScreen / LocationsMapView
  ├── LocationsQuery                (relay last-known query + freshness)
  ├── MapActiveQueryController      (event-driven GET, no periodic polling)
  ├── SseLocationRefreshController  (SSE session, reconnect/backoff, sync signals)
  │       └── RelaySseClient        (core/relay GET /events parser + stream)
  ├── LocationsActiveSession        (STARTED-lifecycle active/inactive)
  ├── RelayConnectionController     (relay probe + network recovery)
  ├── CameraFollowTracker           (follow-device camera)
  └── PanGestureDetector            (a user pan cancels following)

Diagnostics
  └── LocationDiagnostics / DiagnosticsReport
```

## Location pipeline

The feature is assembled from a foreground service, an adaptive acquisition
policy and a publish-policy machine:

- `LocationForegroundService` (`app/src/main/java/org/hearthlane/location/LocationForegroundService.kt`)
  runs as an Android foreground service of type `location` with a low-importance
  notification. It owns acquisition and publishing and keeps sharing alive while
  the app is closed, subject to platform background limits.
- `AcquisitionController` + `AcquisitionPolicy`
  (`location/AcquisitionPolicy.kt`) acquire fixes adaptively: a NETWORK listener
  (30 s / 100 m delivery floor) plus a one-shot GPS refinement triggered only by
  real evidence (startup, separated accuracy circles, a fresh poor fix, or map
  activation), guarded by a cooldown, an in-flight guard and a startup-failure
  cap. A stationary device never enters a GPS-every-minute loop.
- `BackgroundLocationPublisher` + `LocationPublisherMachine` apply the publish
  policy. Movement, accuracy improvements and minimum intervals decide whether a
  fix is published; a stationary presence heartbeat re-publishes the last
  position with the **same** `recordedAtEpochMs`.
- `RelayPublishSession` publishes to the relay over the transparent
  LOCAL -> Tailscale strategy; `RelayConnectionController`
  (`app/src/main/java/org/hearthlane/controller/RelayConnectionController.kt`)
  owns the probe and exposes the winning transport to the map screen.
- `LocationPolicy` (`.../location/LocationPolicy.kt`) holds the tunable numbers:
  50 m map-active / 100 m background movement thresholds, a 30 s minimum publish
  interval, a material-accuracy rule (<= 50 m and at least twice as accurate),
  and exponential backoff (60 s, 2 m, 4 min, 8 min, capped at 15 min).

## Network recovery

- `LocationForegroundService` registers a `NetworkCallback` and emits a
  "network regained" signal only for a real transition: an `onAvailable` after
  `onLost`, or a real `WIFI <-> CELLULAR` change
  (`LocationForegroundService.kt:253`). Repeated capability callbacks never
  trigger a reset.
- The filtered transition is fanned out process-wide through
  `NetworkTransitionMonitor` (`location/NetworkTransitionMonitor.kt`) and
  consumed by `RelayConnectionController`, which re-probes the relay
  LOCAL-first/Tailscale-fallback; a successful probe restarts the SSE session on
  the winning transport, which resynchronizes the map instead of waiting for a
  periodic poll.
- `probeInFlight` coalesces concurrent re-probes, so duplicate callbacks never
  double-start the embedded node. A cancelled probe (foreground teardown) is
  never reported as a failure.
- Diagnostics record a privacy-safe probe summary (reason, previous/selected
  transport, success, elapsed, transport-changed) only.

## Real-time map updates (Server-Sent Events)

The Locations map is refreshed by a Relay Server-Sent Events session instead of
a 30-second periodic network poll.

- **Endpoint**: `GET /events`, `text/event-stream`, consumed by
  `core/relay/RelaySseClient`. The event contract is
  `event: location.updated` / `data: {"deviceId":"..."}`; **no coordinates**,
  accuracy, provider or timestamps travel over the stream — an event is only a
  notification to refresh through the existing GET contract.
- **Synchronization order**: the session opens the stream, waits for the Relay's
  `: connected` comment (the subscription is active), then performs the initial
  full GET (`MapQueryReason.INITIAL`). Subsequent `location.updated` events
  request conflated refreshes (`MapQueryReason.SSE_EVENT`). Events that arrive
  while a GET is running are never lost: they collapse into exactly one
  follow-up GET, so the client always eventually observes the latest committed
  Relay state.
- **No periodic polling**: `MapActiveQueryController` runs one serialized GET
  per request and never runs GETs concurrently or on a timer. The local
  AVAILABLE / STALE / UNKNOWN freshness aging ticker is independent and kept.
- **Reconnection**: `SseLocationRefreshController` reconnects automatically with
  bounded exponential backoff + jitter when the stream ends, when no transport
  is available yet, or when a relay probe reports a transport change/recovery.
  Every successful reconnection performs a full GET resync (there is no
  `Last-Event-ID` replay).
- **Keepalive and stall detection**: the Relay sends a `: keepalive` comment
  about every 20 s. `RelaySseClient` treats any byte (including keepalives) as
  activity and closes/restarts a stream that stays silent beyond the inactivity
  timeout (default 60 s). A normal quiet interval without `location.updated`
  events is **not** a failure.
- **Lifecycle**: the session exists only while Locations is STARTED. Leaving the
  screen cancels the stream (closing the underlying HTTP response, which
  interrupts a blocked read on both `HttpURLConnection` and tsnet), pending
  retries and the query loop. Background location publishing is unaffected.
- **Transport**: the stream reuses the same LOCAL / Tailscale routing as the GET
  and PUT paths (`relayStreamGetterFor`); it never falls back to a different
  network path. `HttpURLConnection.close()` and the tsnet stream `close()` both
  interrupt a blocked read, so cancellation is honored on both paths.
- **Diagnostics**: `SseDiagnosticsMonitor` records connection state, active
  transport, last connect/keepalive/event times, reconnect count and reason,
  and sync/error counts (see `diagnostics/LocationDiagnostics.kt`).

## Acquisition diagnostics

- `AcquisitionDiagnosticsMonitor`
  (`app/src/main/java/org/hearthlane/location/AcquisitionDiagnosticsMonitor.kt`)
  tracks registered providers, GPS in-flight, request reasons/counts/failures,
  per-provider callback counts and ages, provider availability and registration
  failures.
- `LocationDiagnostics`
  (`app/src/main/java/org/hearthlane/diagnostics/LocationDiagnostics.kt`)
  projects the sanitized state for the Diagnostics screen: publisher
  state/mode, last publish result and decision, movement threshold, presence
  interval, backoff, GPS/acquisition counters and tsnet node lifecycle.
- Diagnostics carry timestamps, enum names, counts and booleans only — never
  coordinates or payloads.

## Foreground/background lifecycle

- The publisher runs in one of two cadence modes: `BACKGROUND`, or `MAP_ACTIVE`
  while the local map is visible. Only the cadence changes; the service and
  acquisition are not restarted.
- `LocationsActiveSession`
  (`app/src/main/java/org/hearthlane/ui/locations/LocationsActiveSession.kt`)
  collapses the Android STARTED lifecycle into one active/inactive edge: active
  requests the query loop and `MAP_ACTIVE`; inactive requests `BACKGROUND`.
  Location sharing itself is never stopped by leaving the screen (pressing Home
  keeps the composition alive, so composition disposal alone is not sufficient).
- `LocationBootReceiver` restores the service after boot when sharing is
  enabled.
- Diagnostics expose the service running state, cadence mode and tsnet node
  lifecycle.

## Historical markers

- Freshness is two independent dimensions (`core/relay/LocationFreshness`,
  `location/LocationsQuery.kt`): **position** is classified from
  `recordedAtEpochMs` and **presence** from `publishedAtEpochMs`. A device with
  an old position is not the same as a device that is not reporting presence.
- A normal marker is plotted only for a current position. A position that is
  `UNKNOWN` is preserved as a "last known" (historical) marker instead of being
  dropped (`LocationsQuery.kt:95`; `LocationDetailFormat.kt:155`).
- When only historical positions exist, the map shows a compact historical
  indication rather than the "never shared" empty state (`locationsMapMessage`).
- Freshness is re-classified locally as time passes (`resolvedAt`), without
  another relay request.

## Follow-device camera

- Selecting a device sets a follow target; `CameraFollowTracker`
  (`app/src/main/java/org/hearthlane/ui/locations/CameraFollowTracker.kt`)
  animates the camera only when the position actually moves beyond a small
  threshold. Heartbeats, presence-only and freshness-only changes never move the
  camera.
- A single-pointer drag (`PanGestureDetector`) cancels following; a pinch-zoom
  does not, so zooming keeps the target. Programmatic animations never cancel
  following.

## Native Navigate chooser

- The device detail panel offers **Navigate** only when the last-known
  coordinates are valid (`canNavigate`).
- It builds a standard `geo:` URI (`LocationDetailFormat.kt:147`) and launches
  `Intent.createChooser` with `ACTION_VIEW`, so any installed navigation app can
  handle it (`LocationsScreen.kt:409`). When nothing can handle the intent, a
  snackbar reports "No navigation app available".
- Copy-location copies only the coordinates.

## Relay contract usage

- The app publishes its own location, queries last-known locations and
  nicknames, and subscribes to `GET /events` through the Relay HTTP contract
  (see `services/relay/README.md` and `contracts/relay/`).
- The Relay rejects a publish whose `recordedAtEpochMs` is strictly older than
  the stored one with `409 Conflict` (`recordedAtEpochMs_out_of_order`); equal
  timestamps are accepted as heartbeats that preserve the stored position.
- The app recognizes exactly that response (status `409` **and** the contract
  error body) as a permanent ordering rejection. It discards the stale fix,
  applies no transport backoff, does not count it as a failure, and raises a
  local ordering floor so the same recordedAt is never re-sent. A newer eligible
  fix resumes normal publishing; presence is deferred until a newer position is
  published (the Relay already holds a newer position). Any other `409`, a
  malformed/empty body, or any other non-2xx keeps the existing failure
  behavior.

## Privacy

- Diagnostics, logs and events never contain coordinates or payloads.
- The Relay keeps only the last known location; the app does not build a local
  location history.
- Tailscale/tsnet state stays under the app's private storage and is excluded
  from cloud backup.

## Build and test commands

```text
cd apps/android
./gradlew test lint :app:assembleDebug
./gradlew :app:assembleUatDebug
```

Relevant unit tests live under `app/src/test/java/org/hearthlane/`:
`location/AcquisitionPolicyTest`, `location/LocationPublisherMachineTest`,
`location/LocationsQueryTest`, `ui/locations/CameraFollowTrackerTest`,
`ui/locations/LocationDetailFormatTest`, `diagnostics/LocationDiagnosticsTest`.
SSE tests: `core/relay/.../SseProtocolTest`, `core/relay/.../RelaySseClientTest`
(parsing, partial reads, closure, status, stall, cancellation),
`location/SseBackoffTest`, `location/SseLocationRefreshControllerTest`
(initial sync, reconnect/backoff, transport reset, no duplicate sessions),
`location/MapActiveQueryControllerTest` (event-driven, coalescing, no periodic
polling) and `location/SseMapSyncIntegrationTest` (session + query wiring).

## Cross-component integration test

`app/src/test/java/org/hearthlane/integration/RelayCrossComponentIntegrationTest.kt`
exercises the real Android relay client (and the real
`BackgroundLocationPublisher`) over real HTTP against a real, isolated
Hearthlane Relay process with disposable state. It covers the ordering guard,
the exact `409` contract error, heartbeat semantics, transaction/persistence
failure, restart durability, and the publisher's no-backoff/stale-suppression
behavior. It also opens the real `GET /events` SSE stream with the real Android
client, publishes a location, observes the `location.updated` notification,
resyncs through GET, and asserts that a heartbeat-only update emits no event.

It is opt-in so the normal unit-test run stays independent of the Go toolchain:
without `HEARTHLANE_RELAY_BIN` the relay-dependent tests are skipped by JUnit
`assume` (the self-contained non-ordering-`409` test still runs). To run it:

```text
cd services/relay && go build -o /tmp/hearthlane-relay .
cd apps/android
HEARTHLANE_RELAY_BIN=/tmp/hearthlane-relay ./gradlew test
```

It never contacts a production relay: the process binds to `127.0.0.1` on a
random free port with a temporary state file, and only synthetic devices and
coordinates are used.
