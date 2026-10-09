# Hearthlane

**Your private way home.**

Hearthlane is a private platform for accessing personal data and resources
hosted on infrastructure controlled by the user. This repository is a monorepo
that consolidates the previously independent Android application and location
relay repositories under one history.

## Architecture

Hearthlane keeps the user's personal data in infrastructure the user controls
and exposes it through a private, user-facing experience. Remote access does not
require exposing private services to the public Internet.

```text
        Android app (client)                Location relay (service)
        apps/android/                       services/relay/
              |                                      |
              |  HTTP: /devices, /devices/{id}/location, /devices/{id}/nickname
              +--------------------------------------+
                              (private network: LAN / Tailscale)
```

| Component | Path | Type | Role |
|---|---|---|---|
| Android application | `apps/android/` | Gradle / Kotlin | User-facing client (Frigate cameras, family location, future personal data) |
| Location relay | `services/relay/` | Go module (`hearthlane-relay`) | Minimal last-known-location store for devices |

The two components are independently buildable and deployable. The only
boundary between them is the HTTP contract documented in `contracts/relay/`
and in `services/relay/README.md`.

## Monorepo layout

```text
hearthlane/
├── apps/
│   └── android/            # Android application (Gradle project root)
│       └── docs/           # Android project documentation
├── services/
│   └── relay/              # Location relay (Go module `hearthlane-relay`)
│       └── deploy/         # Relay production Docker/Compose files
├── contracts/
│   └── relay/              # Shared Relay API contract (reserved; not populated yet)
├── Dockerfile              # Unified development environment
├── compose.yaml            # Development-only Compose (never production)
├── .opencode/              # Consolidated OpenCode configuration
├── AGENTS.md
└── README.md
```

## Independent components

Each component is independently buildable and deployable. The monorepo
structure does not couple their builds.

### Android application

Project root: `apps/android/`

Project-specific documentation lives inside the project, under
`apps/android/docs/`.

```text
cd apps/android
./gradlew test lint :app:assembleDebug
./gradlew :app:assembleUatDebug
```

The Android application keeps its own `prod` and `uat` flavors, application
IDs, version codes, and signing configuration unchanged.

### Location relay

Project root: `services/relay/`

Project-specific documentation lives inside the project, under
`services/relay/README.md` and `services/relay/AGENTS.md`.

```text
cd services/relay
go build ./...
go test ./...
go vet ./...
```

The Go module path (`hearthlane-relay`) is unchanged by the monorepo layout.

## Shared API contract

`contracts/relay/` is reserved for the shared Relay API contract (specification,
JSON examples, compatibility fixtures, documentation). It is intentionally not
populated yet; no code generation is introduced.

The relay is the source of truth for the HTTP contract, and the Android client
is its consumer. The contract is a compatibility boundary:

- Changing the Relay API requires explicit approval and must keep the Android
  client working, or be documented as an agreed breaking change.
- Agents may inspect and modify `contracts/relay/**`, but must not introduce
  code generation or change the Relay API without explicit approval.
- Never copy Android/Hearthlane code into the relay or vice versa; the only
  shared boundary is the HTTP contract.

## Unified development environment

A single unified development environment lives at the monorepo root:

- `Dockerfile` — based on the former Android environment (Java 21, Android
  SDK/NDK, Go 1.25, gomobile, OpenCode tooling). It is a superset of the former
  Relay environment and supports both components.
- `compose.yaml` — development only; mounts the monorepo at `/workspace`.
- `.opencode/` — consolidated OpenCode configuration (private endpoints come
  from environment variables only).
- `.dockerignore`

Inside the container the monorepo is available at `/workspace`:

```text
/workspace/apps/android
/workspace/services/relay
```

## UAT/PROD separation

Android and Relay separate user-facing production from internal validation.

- Android keeps two independent build flavors:
  - `prod` — production flavor.
  - `uat` — validation flavor, package `org.hearthlane.uat`, default artifact
    `app/build/outputs/apk/uat/debug/app-uat-debug.apk`.
  - The UAT application sandbox is not disposable; it can hold persistent
    Tailscale/tsnet node identity and validation state. Preserve it; never
    uninstall UAT preemptively (see `apps/android/AGENTS.md`).
- Relay production state (`state.json`) lives in the `relay-data` volume and
  must be treated as important data before any deployment migration.

## Development vs production Docker Compose

Two different Compose files exist and must not be confused:

| File | Purpose | Must never be used to |
|---|---|---|
| `compose.yaml` (root) | Unified development environment; mounts the monorepo at `/workspace` | Deploy or run production |
| `services/relay/deploy/compose.yml` | Relay production deployment | Build the Android app or the dev environment |

Never deploy from the root `compose.yaml`.

## Relay production deployment

The Relay production deployment files are kept in place:

```text
services/relay/deploy/Dockerfile
services/relay/deploy/compose.yml
```

The existing production deployment command is preserved:

```text
cd services/relay/deploy
docker compose up -d --build
```

Compose project name (`hearthlane-relay`), container name, volume names
(`relay-data`), port mappings, environment variables, and persistent storage
configuration are intentionally unchanged during the migration.

Before any deployment migration is attempted, the operator must:

1. confirm the existing Compose project, container and volume identity against
   the running production deployment;
2. back up `state.json` from the persistent volume;
3. run the migration as a separate, explicitly approved operation.

Production still uses the original deployment. No deployment is authorized or
performed from this repository automatically.



## Current implementation and deployment status

- Android — Frigate integration V1 (cameras, live view, event playback,
  diagnostics) implemented; final family-device validation in progress.
- Android — Location V2 (network recovery, acquisition diagnostics,
  foreground/background lifecycle, historical markers, follow-device camera,
  native Navigate chooser, and Relay `409` out-of-order handling) implemented
  and covered by unit tests. Phase 4.5E map interactions are physically
  validated and published.
- Android — Phase 6B real-time map updates now use Relay Server-Sent Events
  (`GET /events`); the 30-second periodic map polling was removed. The SSE path
  is not physically validated over Tailscale/Nginx Proxy Manager.
- Relay — Phase 5/5.1 (strict location ordering, heartbeat-only equal
  timestamps, HTTP 409 rejection, transactional JSON persistence) implemented
  and tested locally. Not yet deployed.
- Relay — Phase 6A SSE (`GET /events`) implemented and tested locally. Not yet
  deployed; the current production Relay does not serve `/events`, so the
  SSE-only Android map updates are incompatible with it until the Relay is
  updated.
- Relay — production deployment migration to Proxmox is pending and not
  authorized.

## No automatic deployment

Creating or cloning this monorepo does not deploy anything. No CI/CD workflow
is defined yet. Building the Android application or the relay never triggers a
deployment, a release, or any interaction with production infrastructure.

## Contracts

`contracts/relay/` is reserved for the shared Relay API contract and compatibility
fixtures. It is intentionally empty at this stage; no code generation is
introduced.

## License

See `apps/android/LICENSE`. License handling is unchanged by the migration.
