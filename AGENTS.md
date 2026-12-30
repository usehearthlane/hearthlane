# AGENTS.md

Guidance for coding agents working in the Hearthlane monorepo.

All repository artifacts (code, comments, documentation, commit messages, test
names, release notes) are written in English. Conversational explanations to the
user are provided in Brazilian Portuguese unless requested otherwise.

This is the single canonical agent document for the repository. It replaces the
former component `AGENTS.md` files under `apps/android/` and `services/relay/`.

## 1. Scope

Hearthlane is a private platform for accessing personal data hosted on
infrastructure controlled by the user. The monorepo contains two independently
buildable components:

| Component | Path | Type | Build entry point |
|---|---|---|---|
| Android application | `apps/android/` | Gradle / Kotlin | `apps/android/gradlew` |
| Location relay | `services/relay/` | Go module (`hearthlane-relay`) | `services/relay/go.mod` |

The root `README.md` describes the system. This file defines enforceable
instructions. Do not duplicate prose between them.

## 2. Repository structure

- Keep the two components independent. Do not add shared build coupling, shared
  workflows that build both components for unrelated changes, or premature
  abstractions between them.
- Do not rename the Go module `hearthlane-relay`.
- Do not reorganize internal project code without a concrete requirement.
- The only boundary between the components is the HTTP/SSE contract. Never copy
  code between them; the contract is the boundary, not a shared library.
- There is no `contracts/` directory and none should be created. The contract is
  documented in the root `README.md`.

## 3. Development principles

- Inspect the current implementation before changing architecture; prefer
  extending a proven pattern over introducing a new generic layer.
- Do not build generic discovery, plugin, service-registry, or
  homelab-management abstractions without a demonstrated requirement.
- Preserve existing behavior unless the task explicitly changes it.
- Distinguish no-data, unavailable-service, unavailable-network, and
  expired/missing-resource states instead of collapsing them.
- Do not add identity, authentication, or authorization to the relay until a
  concrete requirement exists.

## 4. Git workflow

- Never commit, stage, push, tag, or release without explicit user approval.
- **commit = push**: when the user explicitly authorizes a commit, that
  authorization also includes pushing the approved commit to the corresponding
  remote branch.
- That authorization does **not** include: creating commits without approval,
  force-push, tags, releases, deployments, production changes, or destructive
  operations.
- Never rewrite the history of the source repositories.
- Never create release tags automatically.
- When closing a version, update `README.md` and `docs/BACKLOG.md` to reflect the
  included scope and the actual tag, release/publication, deployment, and
  installation status as applicable. Update them as each separate step
  completes so they never present a source tag as a published APK or release,
  or claim a deployment or installation that has not occurred.
- Keep unrelated pending working-tree changes unstaged unless explicitly asked
  otherwise.

## 5. Security and privacy

- Never commit secrets, credentials, tokens, private keys, keystores, signing
  material, `.env` files, databases, or local device captures.
- Never commit local diagnostic captures, UAT backups/archives, or device logs
  (`artifacts/`, `hearthlane-*.log`, `hearthlane-*.txt`, `adb-logcat.txt`).
- Use environment variables or neutral configuration instead of hardcoded
  private endpoints; do not print secret values, private endpoints, or private
  infrastructure coordinates in logs, reports, or commits.
- Location is sensitive personal data. Never log coordinates, full location
  payloads, tokens, or the `Authorization` header, in either component.

## 6. Android rules

- Do not change application IDs, version codes, product flavors, or signing
  configuration without explicit approval.
- Keep PROD (`org.hearthlane`) and UAT (`org.hearthlane.uat`) as fully isolated
  applications; never mix their state.
- Preserve the transparent LOCAL -> Tailscale behavior.
- **Tailscale identity preservation**: the UAT sandbox is not disposable. It may
  contain the persistent tsnet node identity (`files/tailscale/tailscaled.state`),
  settings, and validation state. Never uninstall UAT preemptively; a migration
  (signing-key change) is allowed only with explicit approval and a verified
  backup/restore (see README.md, UAT deployment).
- **Permanent UAT signing**: UAT is signed with `apps/android/signing/
  hearthlane-uat.keystore` (+ `uat-signing.properties`), tracked in the private
  repository and never used for PROD. There is no fallback to `debug.keystore`;
  `:app:verifyUatSigning` runs after every UAT build and the build fails if the
  APK certificate differs. Never regenerate the keystore.
- **Installation flow**: build the requested APK, verify the device, inspect the
  installed package, attempt an in-place update, and only use
  backup -> uninstall -> reinstall -> restore when a signing-key incompatibility
  requires it. Android installation/migration on physical devices requires
  explicit approval, as does a data backup (debuggable-app method:
  `run-as` + `tar`) and permission re-grant after restore.
- Never install or uninstall Android applications unilaterally.
- Keep the privacy-safe Diagnostics contract (counts, timestamps, enums only).
- The embedded Tailscale state must remain excluded from cloud backup and device
  transfer.
- Device builds require the patched Go toolchain (CL 507415 netlink fallback) in
  `<repo>/go-patched` or via `-PgoToolchainRoot`; provision it explicitly with
  `apps/android/native/tailscale/go/bootstrap-patched-go.sh` — Gradle never
  downloads it. The build fails fast without it
  (`:native:tailscale:validateTailscaleToolchain`) and re-verifies that
  `libgojni.so` contains `net.interfaceTableAndroid` on every build
  (`:native:tailscale:verifyTailscaleNetlinkFallback`); never ship an unpatched
  native AAR and never silently fall back to the stock Go toolchain.

## 7. Relay rules

- Use the Go standard library only. Do not add dependencies without a
  documented, concrete need.
- Do not add a database, Redis, or any external cache; no users, accounts,
  roles, OAuth, JWT, or sessions.
- Do not add history, trails, tracking, event storage, or coordinate audits. The
  relay keeps the last known location only.
- Do not couple the relay to Android or import client code.
- **Contract stability**: do not change HTTP/SSE routes, request/response fields,
  or status codes without explicit approval and a documented justification. Any
  change must keep the Android client compatible or be recorded as an agreed
  breaking change; update the root `README.md` when the contract changes.

## 8. Location invariants

- The relay keeps the last known location only; never build a local history.
- Preserve the server-side ordering guard: a publish strictly older than the
  stored `recordedAtEpochMs` is rejected with `409 Conflict`; a newer location is
  never overwritten by an older one.
- Equal timestamps are accepted as a heartbeat: preserve the stored position and
  refresh only `publishedAtEpochMs`.
- Location updates from Android are movement-driven, never time-driven: the
  initial valid fix is published on sharing start and a new position is
  published only when the adaptive movement/accuracy policy requires it. There
  is no periodic location republish; a failed movement publish is retried at
  backoff expiry without requiring new movement.
- Absent timestamps are accepted for legacy compatibility. `publishedAtEpochMs`
  is owned by the relay and never sent by the client.
- The Android client treats exactly `409` +
  `recordedAtEpochMs_out_of_order` as a permanent per-fix ordering rejection: it
  discards the stale fix, applies no transport backoff, does not count it as a
  failure, and waits for a newer eligible fix. Never reclassify other `409`
  responses, and never change the contract unilaterally.
- Device presence is a separate dimension from location freshness. The relay's
  last-seen time is server-received qualifying activity only (an accepted
  location publish or a `PUT /devices/{id}/presence` heartbeat). Viewer activity
  (`GET`s, the SSE subscription, nickname writes) never refreshes it.
- A heartbeat (`PUT /devices/{id}/presence`) must never change the stored
  location, coordinates, accuracy, provider or location timestamps.
- Presence is ephemeral and never persisted: after a relay restart a device is
  online only once fresh qualifying activity arrives; online/offline is derived
  from server time and the 90 s TTL, never from a client timestamp.

## 9. SSE invariants

- `GET /events` is notification-only. Events are `location.updated` and
  `presence.updated`, each with payload `{"deviceId":"<id>"}`. Never send
  coordinates, accuracy, provider, timestamps, or status over the stream; the
  relay stays authoritative and subscribers read state through `GET /devices`.
- Publish a `location.updated` event only after validation, ordering acceptance,
  durable persistence, and in-memory commit, in that order. Never emit an event
  for a `409`, an invalid request, a persistence failure, or a location
  heartbeat-only update. Emit `presence.updated` only on a status transition
  (never redundantly), including the sweeper-driven online→offline expiry.
- The broker is in-memory and ephemeral: no durable queue, no replay, no
  `Last-Event-ID`. Per-subscriber queues are bounded and publication is
  non-blocking; a slow subscriber is disconnected and must reconnect and resync.
- Send an initial `: connected` comment and `: keepalive` comments about every
  20 seconds. Use the standard library (`http.Flusher`).
- The Android session must subscribe, confirm `: connected`, perform a full GET,
  then process `location.updated` and `presence.updated`; resync after every
  reconnection. Never keep a periodic network poll as a silent fallback.
- Disconnect subscribers on graceful shutdown; keep all broker operations
  race-free.

## 10. Persistence invariants

- In-memory state is the source of truth for reads; the JSON file is persistence
  only and represents the current state only.
- A write is a transaction: build a candidate state, persist it atomically
  (temporary file + `fsync` + rename, plus a directory sync), and only then
  commit it to memory. Never mutate visible state before a successful persist.
- A failed persist must not expose the update, advance the ordering watermark,
  or leave a partially written file.
- Serialize the ordering check, persist, and commit under a single writer lock so
  a stale snapshot can never overwrite a newer one.
- A corrupt or invalid state file at startup must make the relay fail with an
  explicit error; never silently reset or discard data.

## 11. Testing requirements

Run the relevant commands before considering a change complete.

Relay (from `services/relay/`):

```text
go build ./...
go vet ./...
go test -race -count=1 ./...
```

Android (from `apps/android/`):

```text
./gradlew test lint :app:assembleDebug :app:assembleUatDebug
```

- `go test -race` is mandatory for relay changes.
- Keep the existing tests green and add tests for new behavior.
- The Android↔relay cross-component integration test is opt-in via
  `HEARTHLANE_RELAY_BIN`; build the relay first when running it.
- Never assume a test framework or script beyond the commands above.

## 12. Deployment restrictions

- Relay production deployment files live in `services/relay/deploy/`. Do not
  change the Compose project name, container name, volume names, port mappings,
  environment variables, or persistent storage configuration without explicit
  approval.
- Do not run `docker compose up`, `docker compose down`, or
  `docker compose down -v`.
- Do not connect to Proxmox or any production host, and do not access, inspect,
  or modify production relay data or volumes.
- The root `Dockerfile` and `compose.yaml` are development-only. Never deploy
  from them.
- Before any authorized migration, back up `state.json` from the persistent
  volume and confirm the existing Compose project, container, and volume
  identity. Production migration is a separate, explicitly approved operation.
- Do not modify Android PROD or reinstall it; do not upgrade Relay PROD to the
  SSE build without authorization.
