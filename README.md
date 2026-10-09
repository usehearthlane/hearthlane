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
| `GET` | `/devices` | `200` | List known devices (no coordinates) |
| `GET` | `/devices/{deviceId}/location` | `200` / `404` | Last known location, or `404` |
| `PUT` | `/devices/{deviceId}/nickname` | `204` | Set or clear the device nickname |
| `GET` | `/events` | `200` (stream) | Server-Sent Events notifications |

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

`GET /devices` returns `{"devices":[{"deviceId","nickname?","hasLocation",
"publishedAtEpochMs?","accuracy?"}]}` sorted by `deviceId`, never with
coordinates. `GET /devices/{deviceId}/location` returns the location view
(`deviceId`, `latitude`, `longitude`, `accuracy?`, `provider?`,
`recordedAtEpochMs?`, `publishedAtEpochMs`).

## Server-Sent Events

`GET /events` is a **notification-only** stream so clients can react instead of
polling. It never carries coordinates.

Headers: `Content-Type: text/event-stream`, `Cache-Control: no-cache`,
`Connection: keep-alive`, `X-Accel-Buffering: no`.

Event:

```text
event: location.updated
data: {"deviceId":"<device-id>"}
```

An event is emitted only after, in order: validation, ordering acceptance,
durable persistence, and in-memory commit. No event is emitted for an ordering
rejection (`409`), invalid request (`400`), persistence failure (`500`), or a
heartbeat-only update.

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
guarded by a cooldown and in-flight/startup limits. Movement, accuracy
improvement, and a minimum interval decide whether a fix is published; a
stationary device re-publishes the last position with the **same**
`recordedAtEpochMs` (a presence heartbeat). Publication uses the LOCAL ->
Tailscale transport.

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

**Map synchronization (Android).** The map is refreshed by the SSE stream, not
by periodic polling. The client subscribes, waits for `: connected`, performs an
initial full GET, then processes `location.updated` events (conflated into a
single follow-up GET). After every reconnection it repeats a full GET. The
stream exists only while the map screen is active; leaving cancels the stream and
pending retries. A stall detector restarts a stream that stays silent beyond the
inactivity timeout; keepalives count as activity.

**Freshness and markers.** Position freshness (from `recordedAtEpochMs`) and
presence freshness (from `publishedAtEpochMs`) are independent. A normal marker
is plotted only for a current position; an old position is preserved as a "last
known" (historical) marker. Freshness is re-classified locally over time without
another relay request.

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
`netlinkrib: permission denied`. As of Go 1.26.5 there is no upstream fix. An
isolated, experimental patched Go toolchain (upstream CL 507415, ioctl
fallback) is required for physical-device validation:

```text
# Build the patched toolchain (see git history / patch file in native/tailscale)
./gradlew -PgoToolchainRoot=/workspace/go-patched :app:assembleDebug
# or the standalone AAR:
PATCHED_GOROOT=/workspace/go-patched ./native/tailscale/go/build-android.sh
```

The patch lives at
`apps/android/native/tailscale/go/patches/cl507415-android-netlink.patch`; the
patched toolchain is git-ignored (`go-patched/`) and never used implicitly by
the normal build. The normal build does not use the patch.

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
properties described in [Release procedures](#release-procedures).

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

The UAT sandbox is **not disposable**. It can hold the persistent tsnet node
identity (`files/tailscale/tailscaled.state`), settings, preferences, and
validation state. Never uninstall UAT preemptively.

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

## Production safety

Authorization contexts — do not confuse them:

- **Local development**: the root `Dockerfile`/`compose.yaml`; may be used
  within an authorized task and never deploys anything.
- **UAT**: the Android `uat` flavor and the UAT relay; deployment or update
  requires explicit authorization.
- **Production**: Android PROD and Relay PROD; deployment or modification
  requires a separate, explicit authorization.

- Android PROD (`org.hearthlane`) is an existing production application and must
  not be modified or reinstalled without authorization.
- Relay PROD has **not** been upgraded to the SSE (Phase 6) build. It must not be
  modified without authorization, and its persistent `state.json` must be
  protected.
- Do not run `docker compose up`, `docker compose down`, or
  `docker compose down -v`. Do not connect to Proxmox or any production host.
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
- **Signing**: credentials are read from Gradle properties or environment
  variables (`RELEASE_STORE_FILE`, `RELEASE_STORE_PASSWORD`, `RELEASE_KEY_ALIAS`,
  `RELEASE_KEY_PASSWORD`); no keystore or secret is committed. Google Play App
  Signing uses the local key as the upload key. Missing credentials fail release
  tasks with an explicit message.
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

- **Relay SSE unavailable in production**: the current production Relay does not
  serve `GET /events`. The SSE-only Android map is compatible only with the
  updated (UAT) relay; do not restore periodic polling as a workaround.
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

- **Android PROD**: existing production application, unchanged.
- **Android UAT**: Phase 6 SSE installed and functioning; map synchronization
  validated. Physical movement / Follow Mode validation is still pending.
- **Relay UAT**: Phase 6 SSE deployed and validated (`GET /events`, keepalives,
  and `location.updated` verified; Android UAT SSE synchronization works).
- **Relay PROD**: not yet upgraded to Phase 6.

UAT validation is not production deployment. Do not confuse the two.

## License

Hearthlane is licensed under the GNU General Public License v3.0
(GPL-3.0-only). See `apps/android/LICENSE`. Third-party notices are in
`apps/android/THIRD_PARTY_NOTICES.md`.
