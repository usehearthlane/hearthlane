# Hearthlane

**Your private way home.**

Hearthlane is a private platform for accessing personal data and resources
hosted on infrastructure controlled by the user. It is a monorepo that
consolidates two independently buildable components under one history:

- an Android application (family location and Frigate camera experiences);
- a location relay service that stores the last known location of each device.

The user's data stays in infrastructure they control and is reached over a
private network, without exposing private services to the public Internet.

## Table of contents

1. [Overview](#overview)
2. [Architecture](#architecture)
3. [Repository structure](#repository-structure)
4. [Development environment](#development-environment)
5. [Android application](#android-application)
6. [Relay service](#relay-service)
7. [HTTP API](#http-api)
8. [Server-Sent Events](#server-sent-events)
9. [Location synchronization](#location-synchronization)
10. [Frigate integration](#frigate-integration)
11. [Tailscale networking](#tailscale-networking)
12. [Configuration](#configuration)
13. [Build and test](#build-and-test)
14. [UAT deployment](#uat-deployment)
15. [Production safety](#production-safety)
16. [Release procedures](#release-procedures)
17. [Troubleshooting](#troubleshooting)
18. [Current status](#current-status)

## Overview

Hearthlane provides the user-facing experience while the underlying
infrastructure (homelab, NAS, home server, private server) remains an
implementation detail. It is **not** a homelab administration dashboard: it does
not manage Proxmox, Docker, cameras, networking, or services.

The product supports focused experiences:

- **Family location** — private location sharing between authorized devices,
  backed by the Hearthlane Relay.
- **Home cameras** — a user-oriented Frigate experience (live view, recent
  events, playback).
- **Future personal data** — documents, photos, and videos through focused
  adapters (for example Immich, Nextcloud).

The only boundary between the Android app and the relay is the HTTP/SSE
contract. The two components are independent; no shared code or build coupling
is introduced.

## Architecture

```text
   Android app (client)                 Location relay (service)
   apps/android/                        services/relay/
        |                                       |
        |  HTTP: /devices, /devices/{id}/location,
        |        /devices/{id}/nickname, /events (SSE)
        +---------------------------------------+
                    private network (LAN / Tailscale)
                                |
                    Nginx Proxy Manager border
                    (subdomain -> internal service)
```

- The Android app is the HTTP client; the relay is the source of truth for the
  location contract.
- Connectivity is transparent: the app prefers the local network and falls back
  to embedded Tailscale, without exposing infrastructure details to the user.
- The relay does not know Tailscale. Private connectivity is the
  infrastructure's responsibility.

## Repository structure

```text
hearthlane/
├── AGENTS.md                 # Agent instructions (root, canonical)
├── README.md                 # This document (root, canonical)
├── Dockerfile                # Unified development environment
├── compose.yaml              # Development-only Compose (never production)
├── .opencode/                # Consolidated OpenCode configuration
├── .dockerignore
├── .gitignore
├── apps/
│   └── android/              # Android application (Gradle project root)
│       ├── app/              # Application module (UI, controllers, location)
│       ├── core/             # connectivity, frigate, playback, relay
│       ├── native/           # tailscale (Go/tsnet + Android bridge)
│       ├── assets/           # branding assets
│       ├── LICENSE
│       └── THIRD_PARTY_NOTICES.md
└── services/
    └── relay/                # Location relay (Go module `hearthlane-relay`)
        ├── internal/         # broker, server, state, store
        ├── main.go
        └── deploy/           # Production Docker/Compose files
```

There is no `contracts/` directory. The Relay HTTP/SSE contract is documented in
this README.

## Development environment

A single unified development environment lives at the monorepo root and supports
both components:

- `Dockerfile` — Java 21, Android SDK/NDK, Go 1.25, gomobile, OpenCode tooling.
- `compose.yaml` — development only; mounts the monorepo at `/workspace`.
- `.opencode/` — consolidated OpenCode configuration (private endpoints come
  from environment variables only).

```text
/workspace/apps/android
/workspace/services/relay
```

The root `compose.yaml` is exclusively for development and is unrelated to the
Relay production deployment. Never deploy from it. There is no CI/CD workflow;
building either component never triggers a deploy, release, or production
interaction.

## Android application

Project root: `apps/android/`. Built with Kotlin, Jetpack Compose, and Media3.

Module layout:

```text
app/                  UI (Compose), controllers, location, diagnostics
core/connectivity/    endpoint resolution and HTTP byte/stream getters
core/frigate/         Frigate discovery, API, transports
core/playback/        live/event playback (Media3)
core/relay/           relay HTTP client and SSE client
native/tailscale/     Go/tsnet integration via gomobile
```

Key behavior:

- **Connectivity**: LOCAL first; start the embedded Tailscale node only when the
  local path is unavailable; return to LOCAL and stop Tailscale when the local
  path is confirmed. Product UI never shows transport terms.
- **Camera discovery**: cameras are read from Frigate at runtime; disabled
  cameras are excluded; thumbnails are best-effort.
- **Live view / playback**: one stream at a time through Frigate/go2rtc over the
  selected transport; leaving the screen releases the player.
- **Location**: a foreground service (type `location`) acquires fixes adaptively,
  publishes them to the relay (LOCAL -> Tailscale), and a map screen shows
  last-known devices (see [Location synchronization](#location-synchronization)).
- **Diagnostics**: privacy-safe (timestamps, enums, counts only — never
  coordinates or payloads).

### App updates (PROD only)

`org.hearthlane` checks the latest stable public release from GitHub
(`https://api.github.com/repos/usehearthlane/hearthlane/releases/latest`) in a
nonblocking background call when the app opens. UAT (`org.hearthlane.uat`) is
isolated: it has no update check, prompt, installer receiver, or
`REQUEST_INSTALL_PACKAGES`/`UPDATE_PACKAGES_WITHOUT_USER_ACTION` declaration.

- **Default (opt-in off)**: a newer stable release produces one update prompt
  per app session with **Download and install**; **Not now** suppresses it
  until a later session.
- **Automatic updates (opt-in, off by default)**: when enabled in Settings,
  a newer stable release is downloaded and handed to PackageInstaller on app
  opening without the in-app prompt. On Android 12+ the app requests
  `USER_ACTION_NOT_REQUIRED` with the manifest
  `UPDATE_PACKAGES_WITHOUT_USER_ACTION` declaration; the system can still
  require confirmation, and pre-Android 12 or any system override falls back
  to `STATUS_PENDING_USER_ACTION`, which launches the system confirmation
  screen. A manual **Download and install** always requests user confirmation.
- **Asset and APK verification**: only the exact official asset
  `Hearthlane-<version>.apk` from
  `https://github.com/usehearthlane/hearthlane/releases/download/v<version>/...`
  is accepted for a newer stable `vMAJOR.MINOR.PATCH` release. The GitHub
  asset digest (when present) is verified, and the APK is always verified as
  package `org.hearthlane`, with a strictly greater `versionCode` than the
  installed app and the same signing certificate identity as the installed
  PROD app before PackageInstaller is invoked.
- **Permissions and confirmation**: installing an update requires the
  user-granted "install unknown apps" access for Hearthlane; when missing, the
  app opens the system settings page and resumes the pending install on
  return. Installer status is delivered through a PROD-only receiver; the
  system confirmation screen remains authoritative. Downloads use a private
  cache directory, temp files are cleaned on failure, and concurrent or
  duplicate installs are prevented.
- **First manual upgrade**: builds before this update flow (including the
  published `v0.3.0` app) do not contain the updater. The tagged `v0.3.1`
  source contains it, but no `v0.3.1` APK has been published yet. Upgrade once
  manually by downloading an official `Hearthlane-<version>.apk` from GitHub
  Releases and verifying it against `SHA256SUMS.txt`; after a signed APK of
  this flow is published, later PROD releases can use the in-app updater. UAT
  never self-updates.

## Relay service

Project root: `services/relay/`. Go module `hearthlane-relay`, standard library
only. The relay maintains the **last known location** per device and answers one
question: which location was last published by each device, and when did the
relay receive it? Target scale is roughly 4–10 devices.

- In-memory state is the source of truth for queries; a JSON file on disk
  provides persistence across restarts.
- No user accounts, no history, no trails, no analytics, and no cloud
  dependencies.
- No authentication of its own; it must run only on a trusted private network.

## HTTP API

All responses are JSON unless noted. Errors use `{"error":"<message>"}`.

| Method | Route | Success | Description |
|---|---|---|---|
| `PUT` | `/devices/{deviceId}/location` | `204` | Publish/replace the last known location |
| `PUT` | `/devices/{deviceId}/presence` | `204` / `404` | Heartbeat presence for a registered device (no coordinates); `404` if unregistered |
| `GET` | `/devices` | `200` | List registered devices (no coordinates) |
| `GET` | `/devices/{deviceId}/location` | `200` / `404` | Last known location, or `404` |
| `PUT` | `/devices/{deviceId}/nickname` | `204` | Set or clear the device nickname |
| `GET` | `/events` | `200` (stream) | Server-Sent Events notifications |
| `GET` | `/health` | `200` / `503` | Read-only relay health probe (`{"status":"ok"}`; `503` while shutting down) |

`PUT /devices/{deviceId}/location` body:

```json
{
  "latitude": -23.55,
  "longitude": -46.63,
  "accuracy": 50,
  "provider": "network",
  "recordedAtEpochMs": 1234567890000
}
```

- `latitude`/`longitude` required and range-validated; `accuracy` (>= 0),
  `provider`, and `recordedAtEpochMs` optional.
- `publishedAtEpochMs` is generated by the relay; a client value is ignored.
- A valid `deviceId` is non-empty, at most 128 bytes, has no `/`, and no control
  characters. Nicknames are at most 200 characters. Bodies are capped at 16 KiB.

`PUT /devices/{deviceId}/presence` is a coordinate-free heartbeat (empty body)
for a device already present in the persistent device registry: it refreshes
the relay's **last-seen** time only. It never changes the stored location,
location timestamps, or state file. An unregistered device ID returns `404`
(`{"error":"device not registered"}`) with no device creation, no presence
tracker update, and no SSE event. A device is registered by its first valid
location publish or by setting a non-empty nickname; existing nickname behavior
is preserved.

`GET /devices` returns `{"devices":[{"deviceId","nickname?","hasLocation",
"publishedAtEpochMs?","accuracy?","presence","lastSeenAtEpochMs?"}]}` sorted by
`deviceId`, never with coordinates. It lists only devices in the persistent
registry (presence never adds membership). `presence` is two-state:
`"online"` or `"offline"`. A registered device with no fresh qualifying
activity is `"offline"`, including immediately after a relay restart;
`lastSeenAtEpochMs` (server-received time) is present only while the device has
fresh qualifying activity and is omitted for offline devices / after the
ephemeral entry is swept. `GET /devices/{deviceId}/location` returns the location
view (`deviceId`, `latitude`, `longitude`, `accuracy?`, `provider?`,
`recordedAtEpochMs?`, `publishedAtEpochMs`).

`GET /health` is a read-only operational probe. It returns `200` with
`{"status":"ok"}` while the relay is serving, and `503` with
`{"status":"unhealthy"}` once graceful shutdown has begun (`Server.Close`,
triggered from the HTTP server's shutdown hook). It reflects only that server
lifecycle state: it does not check storage/disk health, device registration,
location freshness, or presence, and it never registers devices, updates
presence, or publishes SSE events. It is suitable for Docker/Netdata HTTP
health checks.

## Server-Sent Events

`GET /events` is a **notification-only** stream so clients can react instead of
polling. It never carries coordinates.

Headers: `Content-Type: text/event-stream`, `Cache-Control: no-cache`,
`Connection: keep-alive`, `X-Accel-Buffering: no`.

Events:

```text
event: location.updated
data: {"deviceId":"<device-id>"}

event: presence.updated
data: {"deviceId":"<device-id>"}
```

A `location.updated` event is emitted only after, in order: validation, ordering
acceptance, durable persistence, and in-memory commit. No event is emitted for an
ordering rejection (`409`), invalid request (`400`), persistence failure (`500`),
or a location heartbeat-only update. A `presence.updated` event is emitted only
on a device online/offline **transition** (never redundantly), from either a
qualifying heartbeat or the presence sweeper. Both events are notifications: the
relay remains the authoritative source and a viewer reads the current status
through `GET /devices` (no status is trusted from the stream alone).

Lifecycle: an initial `: connected` comment confirms the stream; `: keepalive`
comments are sent about every 20 seconds. The broker is in-memory and
ephemeral — no durable queue, no replay, no `Last-Event-ID`. Each subscriber has
a bounded queue (16 events) and publication is non-blocking; a slow subscriber is
disconnected and must reconnect and resync. Subscribers are disconnected on
graceful shutdown.

## Location synchronization

**Publishing (Android).** A foreground service acquires fixes adaptively: a
network listener plus one-shot GPS refinement triggered by real evidence
(startup, separated accuracy circles, a fresh poor fix, or map activation),
guarded by a cooldown and in-flight/startup limits. The initial valid fix is
published when sharing starts. After that, a position is published only when a
fresh, validated fix has moved past an **accuracy-adaptive movement threshold**
— `max(50 m, 2 × max(previous, current accuracy))` — since the last successfully
published position (or it is a material accuracy improvement), and at least a
**2 s minimum interval** (a rate limit, never a periodic timer) has passed since
that publication. Poor accuracy alone is never interpreted as movement: it only
widens the required distance. Location updates are **movement-driven, never
time-driven**: a stationary device never re-publishes its position. A failed
movement-triggered publication is retried at the backoff expiry without requiring
another 50 m of movement. Publication uses the LOCAL -> Tailscale transport.
Movement is measured from the last published position, never from transient
callbacks, and a failed network request never advances that baseline. The later
presence optimization does not change this acquisition/publishing policy; it
changes only the presence heartbeat cadence and the relay presence TTL.

**Ordering (relay).** The relay enforces a strict per-device rule based on
`recordedAtEpochMs`:

| Incoming vs. stored `recordedAtEpochMs` | Result |
|---|---|
| No stored location | accept and replace (`204`) |
| Incoming > stored | accept and replace (`204`) |
| Incoming == stored | heartbeat: keep the stored position, refresh only `publishedAtEpochMs` (`204`) |
| Incoming < stored | reject (`409 Conflict`) |

Rejection body: `{"error":"recordedAtEpochMs_out_of_order"}`. The Android client
treats exactly this response as a permanent, per-fix ordering rejection: it
discards the stale fix, applies no transport backoff, does not count it as a
failure, and waits for a newer eligible fix. Absent timestamps are accepted for
legacy compatibility.

**Device presence (Android + relay).** Presence is an independent dimension from
location freshness:
- **Location freshness** is derived from the accepted location's `recordedAtEpochMs`.
- **Last seen** is server-received time of the latest qualifying communication:
  an accepted location publish (including a heartbeat-only one) or a
  `/presence` heartbeat. Viewer activity (`GET`s, the SSE subscription, nickname
  writes) never refreshes it.
- **Online** = qualifying activity within the last **300 s**; **offline** = no
  fresh qualifying activity (including no activity yet in this relay process,
  for example after a relay restart). Presence is two-state: there is no
  `unknown` state in the contract. Legacy relays that send `"unknown"` or omit
  presence are handled by Android as offline.

While the location foreground service runs, the app sends a coordinate-free
`PUT /devices/{id}/presence` heartbeat whose healthy cadence is chosen by the
active transport (battery-first): **60 s** on Wi-Fi/LAN and on unknown/other
transports, **120 s** on cellular. The beat only wakes the radio, so the metered
transport uses the longer interval and the relay TTL is sized to cover it plus
one tolerated miss. The interval is re-read each cycle; there is no extra
connectivity callback. It never touches GPS or the location pipeline.

A heartbeat failure retries from a bounded exponential backoff independent of
the healthy cadence (**30 s → 60 s → 120 s → 240 s → 300 s**, capped at 5 min);
a success immediately restores the network-aware cadence. A failure never waits
another full 60 s/120 s healthy interval before retrying. The supplied cadence
is a target, not a guarantee under Android background limits or network loss. A
`heartbeat` must never change location freshness, coordinates, accuracy,
provider, speed or bearing.

The relay accepts `/presence` heartbeats only for registered devices; an
unregistered ID returns `404` without creating a device, updating the presence
tracker, or emitting SSE. Android treats **only** this presence `404` as
pre-registration: it keeps the normal network-aware cadence (resetting any retry
backoff) and records neither a publish success nor a transport failure event.
Other non-2xx responses remain failures with backoff.

Presence is **ephemeral** on the relay (never persisted): the 300 s TTL is a
tolerance window, not a guarantee, and after a restart a registered device is
reported offline until a fresh heartbeat or location publish arrives, so a
restart can never fabricate an online state from stale data. The relay ages
devices even without new requests (a sweeper every 10 s): it deletes expired
ephemeral tracker entries, emits exactly one `presence.updated` offline
transition per device that was online, and preserves the persistent registry and
stored location. The relay serves `presence`/`lastSeenAtEpochMs` in
`GET /devices`; the viewer refreshes through that GET and may age an online
device to offline locally using the 300 s TTL. A client disconnected from the
network is therefore reported offline after roughly 300–310 s. A later
heartbeat revives the device with a fresh entry and one online transition.

**Map synchronization (Android).** The map is refreshed by the SSE stream, not
by periodic polling. The client subscribes, waits for `: connected`, performs an
initial full GET, then processes `location.updated` and `presence.updated`
events (conflated into a single follow-up GET). After every reconnection it
repeats a full GET. The stream exists only while the map screen is active;
leaving cancels the stream and pending retries. A stall detector restarts a
stream that stays silent beyond the inactivity timeout; keepalives count as
activity.

**Freshness and markers.** Position freshness (from `recordedAtEpochMs`) and
device presence (the relay's two-state online/offline, aged locally from
`lastSeenAtEpochMs`) are independent. Android shows only Online/Offline for
presence; legacy `"unknown"` or missing presence is handled as offline, never as
a third badge. A normal marker is plotted only for a
current position; an old position is preserved as a "last known" (historical)
marker. Freshness is re-classified locally over time without another relay
request. The device card shows the location age and the presence status
separately; an online device is never implied to have a fresh GPS position.

**Follow Mode.** Selecting a device starts camera-following; the camera animates
only when the position actually moves. A single-pointer drag cancels following;
pinch-zoom does not. The device detail offers a native `geo:` Navigate chooser
when coordinates are valid.

**Cross-component integration test.** The Android test suite includes an opt-in
test that exercises the real client against an isolated relay process. Without
`HEARTHLANE_RELAY_BIN` (path to a built relay binary) the relay-dependent tests
are skipped.

## Frigate integration

Camera discovery reads from Frigate at runtime (no hardcoded cameras):

| Endpoint | Purpose |
|---|---|
| `GET /api/config` | Camera list under `cameras`, keyed by camera name |
| `GET /api/go2rtc/streams` | Resolve playable go2rtc streams |
| `GET /api/{camera}/latest.jpg` | Best-effort thumbnail |
| `GET /api/version` | Server version (Diagnostics) |

Rules:

- The camera **key** is the stable internal id and go2rtc stream name.
- The **display name** comes from the Frigate `friendly_name` field; when absent
  or empty, the camera key is used. Friendly names are re-resolved on every
  discovery and never persisted locally.
- `enabled: false` cameras are excluded. An enabled camera without a matching
  stream is shown as "Camera unavailable".
- `/api/config` may require Frigate authentication; anonymous access works only
  when Frigate auth is disabled.

## Tailscale networking

Tailscale is the private connectivity layer, treated as infrastructure rather
than product. The app embeds a Tailscale/tsnet node (Go via gomobile,
`libgojni.so`), so the official Tailscale app is not required. Enrollment is
interactive and admin-assisted; no reusable auth key is embedded in the APK.

The embedded node identity persists in the app's private storage
(`filesDir/tailscale`, including `tailscaled.state`) and is excluded from cloud
backup and device transfer. Preserve it.

### Toolchain requirement (Android 11+)

On Android 11+ (SDK 30), `net.Interfaces()` via netlink is denied for
`untrusted_app`, so `tsnet.Start()` fails with
`netlinkrib: permission denied` and the embedded node can never reach
Tailscale. As of Go 1.26.5 there is no upstream fix. The Android native build
therefore **requires** an isolated patched Go toolchain built from the official
Go 1.26.5 source with the upstream Android netlink fallback (CL 507415,
ioctl-based `interfaceTableAndroid`).

The patch is at
`apps/android/native/tailscale/go/patches/cl507415-android-netlink.patch`. The
patched toolchain lives at `<repo>/go-patched/` (git-ignored) or is passed
explicitly:

```text
# Build with the patched toolchain (default location <repo>/go-patched)
./gradlew :app:assembleUatDebug
# or point at a toolchain elsewhere:
./gradlew -PgoToolchainRoot=/workspace/go-patched :app:assembleUatDebug
# or the standalone AAR build:
PATCHED_GOROOT=/workspace/go-patched ./native/tailscale/go/build-android.sh
```

The build **fails fast** when no valid patched toolchain is available
(`:native:tailscale:validateTailscaleToolchain`): it never silently falls back
to the stock Go toolchain, which would produce a device-broken APK. Every build
also re-verifies the generated native library
(`:native:tailscale:verifyTailscaleNetlinkFallback`): `libgojni.so` must contain
`net.interfaceTableAndroid`, so an unpatched or stale native AAR can never be
packaged. As a consequence, `./gradlew test`, `lint`, `:app:assembleDebug` and
`:app:assembleUatDebug` all require the patched toolchain in the development
environment.

Reproducing the patched toolchain (from the official Go 1.26.5 source) is
automated by `apps/android/native/tailscale/go/bootstrap-patched-go.sh` —
idempotent (reuses a verified install), integrity-checked (pinned SHA-256 of
the official source tarball, or the Go module cache copy), and atomic (a fully
built, validated toolchain is moved into place). Gradle never downloads it:

```text
apps/android/native/tailscale/go/bootstrap-patched-go.sh
```

Manual equivalent (for reference):

```text
cp -a "$(go env GOMODCACHE)/golang.org/toolchain@v0.0.1-go1.26.5.linux-amd64" \
      /workspace/go-patched
chmod -R u+w /workspace/go-patched
cd /workspace/go-patched
patch -p1 < apps/android/native/tailscale/go/patches/cl507415-android-netlink.patch
cd src
GOROOT_BOOTSTRAP=/usr/local/go ./make.bash
```

## Configuration

Relay environment variables:

| Variable | Default | Description |
|---|---|---|
| `RELAY_BIND` | `0.0.0.0` | Listen address |
| `RELAY_PORT` | `8080` | HTTP port |
| `RELAY_DATA_FILE` | `state.json` | JSON persistence file path |

Android base domain: the app derives `http://frigate.<base-domain>` and
`http://relay[-uat].<base-domain>` from a single configured base domain. The
default is set at build time via `-Phearthlane.baseDomain=<domain>`.

### Reverse proxy (Nginx Proxy Manager)

NPM is the stable border between Hearthlane and the homelab. Two proxy hosts,
plain HTTP over the private network, no path rewriting:

- `frigate.<base-domain>` -> internal Frigate (WebSockets enabled).
- `relay.<base-domain>` -> internal relay (port 8080). The UAT flavor uses the
  `relay-uat` subdomain, so `relay-uat.<base-domain>`.

The base domain is the full registered domain configured in the app (for
example `hearthlane.example`), so the derived endpoints are
`frigate.hearthlane.example` and `relay.hearthlane.example`. Subdomains are used
instead of path prefixes so Frigate's native paths and the relay contract
(`/devices`, no `/v1`) pass through untouched. NPM adds no
authentication; the security boundary is the private network (LAN/Tailscale).
The subdomains must resolve to the NPM host on both the LAN and the tailnet.

## Build and test

Android (from `apps/android/`):

```text
# Quality gates
./gradlew test lint
# Debug builds (all variants, then per flavor)
./gradlew :app:assembleDebug
./gradlew :app:assembleProdDebug
./gradlew :app:assembleUatDebug
```

`test` runs unit tests for all variants; `lint` runs on the default variant.
`:app:assembleDebug` assembles all Debug variants; `:app:assembleProdDebug` and
`:app:assembleUatDebug` build a single flavor. Release builds require the signing
properties described in [Release procedures](#release-procedures). Every native
build (and therefore `test`, `lint` and both assemble tasks) requires the
patched Go toolchain described in
[Tailscale networking](#tailscale-networking).

Relay (from `services/relay/`):

```text
go build ./...
go test ./...
go test -race ./...
go vet ./...
```

Never build both components merely because they share a repository.

## UAT deployment

Android keeps two fully independent flavors:

| Flavor | Application ID | Artifact |
|---|---|---|
| `prod` | `org.hearthlane` | production app (do not modify without authorization) |
| `uat` | `org.hearthlane.uat` | `app/build/outputs/apk/uat/debug/app-uat-debug.apk` |

Last known UAT installation (owner-provided, not independently verified in this
repository): **2026-10-19**, `org.hearthlane.uat`, version `0.2.0-uat`
(`versionCode 7`), SHA-256
`1ba9b8bb42a66dadb75177a0ba24c240effa8b4255446da3eee4fe7a1f294e61`. That install
predates the `v0.3.0` release (see [Current status](#current-status)).
Treat it as the last known install, never as proof of the currently installed
one.

### Permanent UAT signing

UAT has a dedicated, permanent signing identity stored in the private
repository (never used for PROD):

- Keystore: `apps/android/signing/hearthlane-uat.keystore` (PKCS12, RSA 3072,
  ~100-year validity), credentials in `apps/android/signing/uat-signing.properties`.
- Every UAT variant (debug and release) is signed with this identity; there is
  **no fallback to `debug.keystore`**. A missing or invalid keystore fails the
  build, and it is never regenerated automatically.
- `:app:verifyUatSigning` runs after every `:app:assembleUatDebug` and fails the
  build unless the produced APK matches the permanent certificate.
- A fresh clone builds UAT unchanged (the keystore is part of the repository).

The UAT sandbox is **not disposable**. It can hold the persistent tsnet node
identity (`files/tailscale/tailscaled.state`), settings, preferences, and
validation state. Never uninstall UAT preemptively — except as part of an
explicitly authorized signing migration performed with a verified backup (see
below).

Safe installation flow (in-place update first):

1. Build the requested UAT APK:
   `./gradlew :app:assembleUatDebug`
   (artifact `app/build/outputs/apk/uat/debug/app-uat-debug.apk`).
2. Verify the connected device and confirm it is the intended test device
   (`adb devices`).
3. Inspect the installed UAT package if present, when available
   (`adb shell dumpsys package org.hearthlane.uat`).
4. Attempt an in-place update first (`adb install -r <apk>`); this preserves
   application data, including the Tailscale identity.
5. Only when the update fails due to a signing-key incompatibility, use the
   destructive fallback **in this order**:
   1. back up the application data, including
      `files/tailscale/tailscaled.state`;
   2. uninstall the package;
   3. reinstall the new APK;
   4. restore the backed-up application state;
   5. verify the restored state (settings and, when possible, the tsnet
      identity).
6. After an install or update, regrant runtime location permissions if the
   platform reset them, then verify location publishing (the device refreshes on
   the map and publishes without ordering errors).

### Signing-key change migration (UAT only)

Switching the UAT signing identity requires a signed-out replacement (Android
rejects an in-place update across certificates). Perform it only with explicit
authorization and a **verified** backup:

1. Build and validate the new UAT APK (certificate, application ID, signing
   verified by `verifyUatSigning`).
2. Back up the app sandbox with the proven debuggable-app method:
   `adb exec-out run-as org.hearthlane.uat tar -cf - .` (exclude `cache`,
   `code_cache`, and `files/tailscale/logs`), stored outside the sandbox;
   record SHA-256 of the tarball and of critical files
   (`files/datastore/*`, `shared_prefs/*`, `files/tailscale/tailscaled.state`).
   Verify the tarball and confirm the restore command is feasible before
   touching the install.
3. Stop the app, uninstall UAT (authorized), install the new APK, and **before
   first launch** restore the tarball (push to `/data/local/tmp`, pipe through
   `run-as ... tar -xf -`). Verify restored file hashes.
4. Re-grant runtime permissions (a reinstall resets them — check foreground AND
   background location separately), then launch.
5. Keep the backup and the previous APK/certificate as a rollback path.

Notes:
- `tailscaled.state` holds the tsnet enrollment; a sandbox that never enrolled
  contains none. Preserve it when present; if absent, the node will require an
  interactive enrollment after migration (no identity is lost).
- The restore never runs without a prior feasibility check, and never as a
  blind/unverified write.

## Production safety

Authorization contexts — do not confuse them:

- **Local development**: the root `Dockerfile`/`compose.yaml`; may be used
  within an authorized task and never deploys anything.
- **UAT**: the Android `uat` flavor and the UAT relay; deployment or update
  requires explicit authorization.
- **Production**: Android PROD and Relay PROD; deployment or modification
  requires a separate, explicit authorization.

- Android PROD (`org.hearthlane`) is an existing production application and must
  not be modified or reinstalled without authorization. The `v0.2.0` release was
  published but not installed there during release publication.
- Relay PROD runs the `v0.2.0` relay deployed at `635b5e1` (location ordering,
  `409` rejection, SSE, device presence with the **90 s** presence TTL). It must
  not be modified without authorization, and its persistent `state.json` must be
  protected. It was not changed during the later UAT presence work; the 300 s-TTL
  presence optimization is UAT-only and must not be assumed deployed to PROD.

**Production access is denied by default.** The rules below separate narrowly
scoped, explicitly authorized **read-only inspection** from production
**modification**. Read-only inspection never authorizes a change, and a change
never implies authorization to inspect.

- **Modification** requires separate, explicit authorization. Never, without it:
  deploy or replace a container; build an image; restart, stop, or remove a
  container or service; change configuration; modify files (including backups
  written on the host); modify the database or persistent state; run a
  production migration; install an application; commit, tag, push, or release;
  run `docker compose up`/`down`/`down -v`/`restart`/`build`, `docker stop`,
  `docker restart`, `docker rm`, `docker tag`, or a mutating `docker exec`.
- **Read-only inspection** is allowed only when the user explicitly authorizes,
  for the current task, the **target host or environment**, the **inspection
  purpose**, and the **permitted scope**. An inspection authorization is limited
  to that task, does not carry over to unrelated operations, and never
  authorizes the actions above. Any ambiguous or potentially mutating command
  requires stopping and requesting approval. When authorized, permitted
  operations are: read-only Docker metadata (`docker ps`, `docker inspect`,
  `docker images`, `docker volume inspect`, `docker compose ls`,
  `docker compose ps`), read-only HTTP `GET` health checks against relay
  endpoints, limited sanitized container logs, and read-only filesystem
  metadata (mount points, permissions).
- **Sensitive data.** Inspection must minimize exposure and never read or
  disclose credentials, tokens, private keys, Tailscale/tsnet secrets, precise
  location coordinates, device identifiers, or the contents of a production
  `state.json`. Report only counts, states, timestamps, and deployment
  identities.
- **Data protection.** Production data and volumes must never be modified during
  inspection.
- Before any authorized migration, confirm the existing Compose project,
  container and volume identity, and back up `state.json` from the persistent
  volume. Migration is a separate, explicitly approved operation.

Relay production deployment files live in `services/relay/deploy/`. The command
below is a **reference procedure only**: it must never be run without explicit
authorization.

```text
cd services/relay/deploy
docker compose up -d --build
```

The image builds a static Go binary and runs as non-root (UID 10001) on Alpine.
The named volume `relay-data` is mounted at `/data`
(`RELAY_DATA_FILE=/data/state.json`), container `hearthlane-relay`, published
port `8080:8080`, `restart: unless-stopped`. Never expose the relay directly to
the Internet.

## Release procedures

- **Identity**: application ID `org.hearthlane` (prod) and `org.hearthlane.uat`
  (UAT); app name `Hearthlane` / `Hearthlane UAT`.
- **Versioning**: `versionCode` is a strictly increasing positive integer;
  `versionName` follows semantic versioning.
- **Latest published release**: `v0.3.0` (`versionName 0.3.0`,
  `versionCode 8`; UAT `0.3.0-uat`), published 2026-12-29 as GitHub Release
  `v0.3.0` from tag `v0.3.0` (commit
  `039ff12bfc5873949ddea2636660f5b9261822c4`). The signed PROD APK is
  `Hearthlane-0.3.0.apk` (SHA-256
  `060c4625d5e765b068d8255d7a6bac831b40360e490e1612fd56475db58e5e9f`).
- **Tagged source release**: `v0.3.1` (`versionName 0.3.1`, `versionCode 9`;
  UAT `0.3.1-uat`). This is a source tag only: no GitHub Release, signed APK,
  or publication exists yet for `v0.3.1`. Publication does not deploy the Relay
  or install the app; those remain owner-operated, and Relay 0.3.0 (300 s TTL)
  is required before installing an Android 0.3.x client.
- **Signing**: PROD uses credentials read from Gradle properties or environment
  variables (`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
  `RELEASE_KEY_PASSWORD`); no PROD keystore or secret is committed. Google Play
  App Signing uses the local key as the upload key. UAT uses its own permanent
  in-repo keystore (see [UAT deployment](#uat-deployment)) and never the PROD
  key. Missing credentials fail the matching release tasks with an explicit
  message.
- **Build**: release tasks are per variant. `./gradlew :app:bundleRelease` builds
  the AAB for all release variants; `:app:bundleProdRelease` and
  `:app:bundleUatRelease` build a single flavor. `./gradlew
  :app:assembleRelease` builds the release APKs for all variants
  (`:app:assembleProdRelease`, `:app:assembleUatRelease`).
- **Native packaging**: `libgojni.so` is built for `arm64-v8a` and `x86_64`; keep
  both. Native libraries are linked with 16 KB ELF segment alignment
  (`-Wl,-z,max-page-size=16384`) for Android 15+.
- **Compliance**: GPL-3.0-only. Keep `apps/android/LICENSE` and
  `apps/android/THIRD_PARTY_NOTICES.md` current; re-audit runtime dependencies
  and regenerate notices before each release. Release notes are always in
  English.
- **Rollback**: publish a higher `versionCode` (Android does not allow
  downgrades) or use the retained artifact feature in Play Console.

## Troubleshooting

- **Relay SSE in production**: the production Relay at `635b5e1` serves
  `GET /events`, but the production Android app was not updated to the SSE
  build. Only the UAT/newer Android build uses the SSE-only map; do not restore
  periodic polling as a workaround.
- **`tsnet.Start()` fails with `netlinkrib: permission denied`**: use the patched
  Go toolchain described in [Tailscale networking](#tailscale-networking).
- **Cleartext HTTP**: the Android manifest allows cleartext because the LAN and
  tailnet endpoints are plain HTTP. This does not disable TLS validation for
  HTTPS. Moving to TLS is tracked as debt.
- **Release build fails on signing**: set the four `RELEASE_*` properties or
  environment variables.
- **Camera shown as unavailable**: verify the camera is enabled in Frigate and
  that a go2rtc stream exists whose name exactly matches the camera key.

## Current status

- **Android PROD**: existing production application, unchanged. Neither the
  `v0.2.0` nor the `v0.3.0` release was installed on the production device
  during release publication; `v0.3.1` has no published APK and was not
  installed. Android updates remain owner-operated.
- **Android UAT**: Phase 6 SSE installed and functioning; map synchronization
  validated. Physical movement publishing is validated (driving tests); Follow
  Mode physical validation remains pending. The device-presence optimization
  (network-aware heartbeat — 60 s on Wi-Fi/other, 120 s on cellular — 300 s
  online/offline TTL, SSE `presence.updated`, Online/Offline card) is included
  in the published `v0.3.0` release (`versionName 0.3.0`, `versionCode 8`; UAT
  `0.3.0-uat`). It is owner-reported as validated in UAT over the local
  DNS/relay path, with no Tailscale fallback observed; that result is
  owner-provided and not independently re-verified here. The last known UAT
  installation was 2026-10-19 (`org.hearthlane.uat`, version `0.2.0-uat`,
  versionCode 7, SHA-256
  `1ba9b8bb42a66dadb75177a0ba24c240effa8b4255446da3eee4fe7a1f294e61`); the
  current installed build is **not verified**, and the `v0.3.0` build must not
  be assumed present on the device. Deploying the `v0.3.0` relay change to an
  environment that still runs the 90 s presence TTL would flap the 120 s
  cellular cadence; the UAT relay was reported to run the 300 s TTL, while PROD
  does not.
- **Relay UAT**: Phase 6 SSE deployed and validated (`GET /events`, keepalives,
  and `location.updated` verified; Android UAT SSE synchronization works).
  Device-presence support (`PUT /devices/{id}/presence`, `presence.updated`,
  `presence`/`lastSeenAtEpochMs` in `GET /devices`) is deployed. The 300 s-TTL
  presence optimization used by the 60 s/120 s heartbeat cadence was deployed to
  UAT and validated by the owner (local DNS/relay behavior, no observed
  Tailscale fallback). This is owner-provided and **not independently verified**
  by the repository; do not infer it from source alone.
- **Relay PROD**: runs the `v0.2.0` relay deployed at `635b5e1` (ordering,
  `409`, SSE, presence with the 90 s TTL). It was not changed during the later
  UAT presence work, and the 300 s-TTL presence optimization was **not**
  deployed to PROD. Relay PROD deployment of `v0.3.0` remains owner-operated.
- **v0.3.0 release**: published 2026-12-29 as GitHub Release `v0.3.0` from tag
  `v0.3.0` (commit `039ff12bfc5873949ddea2636660f5b9261822c4`),
  `versionName 0.3.0`, `versionCode 8` (UAT `0.3.0-uat`), incorporating the
  presence cadence/TTL optimization, Android log redaction, and the existing
  development `Dockerfile`/`compose.yaml` changes as-is. The signed PROD APK
  `Hearthlane-0.3.0.apk` has SHA-256
  `060c4625d5e765b068d8255d7a6bac831b40360e490e1612fd56475db58e5e9f`; the
  release also includes `LICENSE`, `THIRD_PARTY_NOTICES.md`, `SOURCE.md`, and
  `SHA256SUMS.txt`. Relay UAT/PROD deployment and Android installation remain
  owner-operated; Relay 0.3.0 (300 s TTL) must be deployed before installing
  the Android 0.3.0 client.
- **v0.3.1 tagged source (APK not published)**: tag `v0.3.1` contains
  `versionName 0.3.1`, `versionCode 9` (UAT `0.3.1-uat`) with KB-01 registered
  presence, TD-01 two-state presence/cleanup, OBS-07 `GET /health`, the HP-03
  PROD-only update flow, and the SSE cancellation fix. No GitHub Release, signed
  APK, deployment, or installation has been produced for `v0.3.1`.

The `v0.2.0` Relay PROD rollout (`635b5e1`) predates the UAT presence
optimization; the timelines are distinct. UAT validation is not production
deployment, and owner-reported UAT validation is not independent verification.
Battery/radio measurement (including the 60-minute observation) remains pending
and is tracked as `PR-03` in `docs/BACKLOG.md`.

## License

Hearthlane is licensed under the GNU General Public License v3.0
(GPL-3.0-only). See `apps/android/LICENSE`. Third-party notices are in
`apps/android/THIRD_PARTY_NOTICES.md`.
