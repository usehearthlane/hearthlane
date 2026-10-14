# Hearthlane — Backlog

Version-controlled inventory of historical proposals, deferred work, known
defects, technical debt, validation gaps and future ideas for the Hearthlane
monorepo.

This document is the reconciled continuation of the read-only backlog audit
performed against release `v0.2.0`. It is documentation only: it does not
approve, schedule or implement any item.

---

## 1. Purpose and scope

- Reconcile the recovered backlog audit with the verified `v0.2.0`
  implementation and deployment status.
- Preserve every recovered item with a stable ID and full traceability.
- Separate what is implemented, tested, physically validated, deployed to UAT,
  deployed to production, released, and confirmed installed by the user.
- Provide a milestone proposal for `v0.3.0` and later, without approving it.

Out of scope: implementing features, deploying or restarting services, changing
application or deployment configuration, installing Android builds, or
modifying the relay HTTP/SSE contract.

### Item identifiers

| Prefix | Category |
|---|---|
| `BG` | Confirmed backlog (from the audit) |
| `HP` | Historical proposal |
| `DF` | Deferred improvement |
| `KB` | Known bug / defect |
| `TD` | Technical debt |
| `VA` | Validation gap |
| `FU` | Future idea |
| `RJ` | Rejected or superseded |
| `UC` | Unclear item |
| `INC` | Operational incident |
| `OBS` | Observability |
| `SEC` | Security and privacy |
| `PR` | Power and reliability investigation |
| `OPS` | Development and operations |

IDs `BG`–`UC` are preserved from the original audit and are never renumbered.
Some original audit entries had merged several distinct proposals under one ID;
these are expanded here into suffixed IDs (`HP-04a`, `DF-05b`, …) marked as
*split from the original audit entry for traceability* — they are not new
requirements.

### Count reconciliation

The original audit described "41 historical items" across the seven productive
categories (confirmed backlog, historical proposals, deferred, known bugs,
technical debt, validation gaps, future ideas = 6+8+5+4+8+7+3 = **41**). The
audit additionally recorded **6** rejected/superseded items and **5** unclear
items, for **52** recovered IDs in total. All 52 are preserved here, plus
genuinely new items added during reconciliation. Nothing was discarded, merged
away, or closed silently.

---

## 2. Current release baseline

- **Current release:** `v0.2.0` (`versionCode 7`, `versionName 0.2.0`).
- **Release commit:** `635b5e11a18d6a4af081d7723b3a9a163d6ece40`
  (`chore: prepare Hearthlane 0.2.0 release`).
- **GitHub Release:** `Hearthlane 0.2.0` published; signed production APK
  uploaded and verified against its SHA-256 checksum. Production installation on
  the user's device was **not** performed during release publication.
- **Relay production:** migrated to the monorepo and deployed on Proxmox
  **CT 113** at commit `635b5e1`. Includes location timestamp ordering, HTTP
  `409` rejection of stale updates, SSE, device presence, `presence.updated`
  events, and `presence`/`lastSeenAtEpochMs` in `GET /devices`. Production
  state was preserved; a backup and rollback image were created; the service was
  verified healthy.
- **Android location:** movement-only publishing implemented (initial valid
  publish, adaptive movement threshold, minimum publish interval, retry after
  failed movement publish, independent presence heartbeat). Physical stationary
  testing confirmed publishing stops while presence heartbeats continue; real
  driving tests confirmed movement publishing.
- **Device presence:** implemented and physically tested; Online → Offline →
  Online transitions verified. Presence is ephemeral and independent of
  location.
- **Live View:** player lifecycle corrected so scrolling the event list does not
  reload/recreate/reconnect the stream; physically validated.
- **Supporting commits:** `d600e96` (device presence + movement-only location),
  `3dcdc80` (live player across fullscreen transitions), `7723944`
  (accuracy-adaptive publishing with 2 s rate limit), `13fbc42` (fail-fast
  patched Go toolchain and permanent UAT signing), `dbbce51` (map interactions),
  `892ec67` (network recovery, lifecycle diagnostics, historical locations,
  follow-device), `59550b9` (map polling replaced with relay SSE).

This baseline supersedes the earlier read-only audit statements that described
relay production deployment, movement validation and SSE validation as pending.

---

## 3. Classification methodology

Each item records independent dimensions. A single "implemented" flag never
implies the others.

| Dimension | Values |
|---|---|
| **Source** | `IMPLEMENTED`, `PARTIAL`, `NOT_IMPLEMENTED`, `N/A` |
| **Tests** | `YES`, `PARTIAL`, `NO`, `N/A` (automated coverage) |
| **Physical** | `YES`, `PARTIAL`, `NO`, `N/A` (validated on a physical device) |
| **UAT** | `DEPLOYED`, `NOT_DEPLOYED`, `N/A` |
| **Prod** | `DEPLOYED`, `NOT_DEPLOYED`, `N/A` |
| **Released** | `RELEASED`, `NOT_RELEASED`, `N/A` |
| **Installed** | `CONFIRMED`, `NOT_CONFIRMED`, `N/A` (confirmed installed by the user) |

**Origin** is one of: `CONFIRMED_BACKLOG`, `HISTORICAL_PROPOSAL`, `DEFERRED`,
`KNOWN_BUG`, `TECHNICAL_DEBT`, `VALIDATION_GAP`, `FUTURE_IDEA`,
`REJECTED_OR_SUPERSEDED`, `UNCLEAR`, `OPERATIONAL_INCIDENT`.

**Priority proposal:** `P0` (critical) … `P3` (low). **Complexity:** `S`, `M`,
`L`. Both are proposals for review, not commitments.

Facts and recommendations are labelled explicitly. Anything not evidenced is
marked `UNKNOWN`.

---

## 4. Backlog summary

| Category | Open | Completed / resolved | Total |
|---|---:|---:|---:|
| Confirmed backlog (`BG`) | 0 | 6 | 6 |
| Historical proposal (`HP`) | 9 | 1 | 10 |
| Deferred improvement (`DF`) | 7 | 0 | 7 |
| Known bug (`KB`) | 1 | 3 | 4 |
| Technical debt (`TD`) | 8 | 0 | 8 |
| Validation gap (`VA`) | 4 | 3 | 7 |
| Future idea (`FU`) | 6 | 0 | 6 |
| Rejected / superseded (`RJ`) | 6 (closed by decision) | — | 6 |
| Unclear (`UC`) | 2 | 3 | 5 |
| New — incident (`INC`) | 0 | 1 | 1 |
| New — observability (`OBS`) | 7 | 0 | 7 |
| New — security (`SEC`) | 1 | 0 | 1 |
| New — power/reliability (`PR`) | 11 | 0 | 11 |
| New — operations (`OPS`) | 2 | 0 | 2 |
| **Total** | **58** | **17** | **81** |

Counts in later sections are authoritative; this table is a navigational
summary. `RJ` items are closed by decision (see section 14) and `UC` items are
being resolved by this reconciliation.

---

## 5. Open bugs

### KB-01 — Presence heartbeats can create devices / unknown IDs appear in `GET /devices`

- **Decision status:** **APPROVED** product decision (section 18) — presence
  heartbeats must never create devices; only registered devices may update
  presence; unknown IDs must receive HTTP `404`.
- **Description:** A synthetic heartbeat to `PUT /devices/<id>/presence` for an
  ID with no stored location caused that ID to appear in `GET /devices` with
  `hasLocation=false` (confirmed by `INC-01`), and expired presence entries are
  never removed. Under the approved model this is incorrect: presence is a
  separate responsibility and must not register devices or extend
  `GET /devices` membership. Android also currently treats any non-2xx (a future
  `404`) as a transport failure and applies backoff.
- **Component:** Relay / Android
- **Origin:** `KNOWN_BUG` + `APPROVED_DECISION` (confirmed by the deploy-check
  incident, `INC-01`)
- **Status:** Source: `NOT_IMPLEMENTED` (approved behavior; the current behavior
  is `IMPLEMENTED` but violates the decision) · Tests: `PARTIAL` · Physical:
  `N/A` · UAT: `DEPLOYED` (with the defect) · Prod: `DEPLOYED` (with the defect)
  · Released: `RELEASED` · Installed: `N/A`
- **Priority proposal:** P1
- **Complexity:** `M`
- **Suggested milestone:** `v0.3.0`
- **Dependencies:** `TD-01` (presence GC), `INC-01` (incident record);
  independent of `OBS-07` (Relay health).
- **Evidence:**
  - `services/relay/internal/server/server.go:201-213` — `handlePutPresence`
    calls `s.presence.Touch(deviceID)` unconditionally (no registration check)
    and returns `204 No Content`.
  - `services/relay/internal/server/server.go:258-283` — `handleListDevices`
    appends `presence.DeviceIDs()` IDs not present in state with
    `hasLocation=false`.
  - `services/relay/internal/server/presence.go:97-108` — `Touch` creates a
    `lastSeen` entry for any ID.
  - `services/relay/internal/state/state.go:126-141` — `BeginLocation` (and the
    legacy `PublishLocationIfNewer`) create the persistent device record on the
    first valid location publish (the preserved registration path).
  - Android: `core/relay/src/main/java/org/hearthlane/core/relay/RelayClient.kt:104-115`
    — `publishPresence` throws `RelayException` on any non-2xx (including a
    future `404`); `location/PresenceHeartbeat.kt:65-90` — an exception triggers
    `backoff.onFailure()`.
- **Resolution checklist (approved behavior):**
  - Presence heartbeats must never create devices.
  - Only registered devices may update presence.
  - Unknown device IDs must receive HTTP `404`.
  - Presence remains ephemeral (never persisted).
  - Expired presence entries must be cleaned up.
  - Presence expiry must not delete registered devices.
  - Preserve automatic device registration on first valid location; no manual
    enrollment or approval.
  - `GET /devices` membership must be registration-based, not presence-based.
  - Android must handle a pre-registration presence `404` without treating it as
    a network failure or causing excessive retries.
  - Tests for legitimate (registered) and synthetic (unregistered) device paths.
- **Notes:** This is the unresolved defect behind the resolved operational
  incident `INC-01`; `KB-01` and `TD-01` together are the open presence
  lifecycle problem and are not duplicates. The approved decision **does not**
  imply manual device enrollment.

### KB-04 — Conflicting statements about Phase 4.5E status

- **Description:** `docs/PLAN.md` (historical) stated Phase 4.5E physical
  movement validation was pending while a later entry stated it was physically
  validated and published (`dbbce51`).
- **Component:** Documentation
- **Origin:** `KNOWN_BUG`
- **Status:** **RESOLVED** by this reconciliation — verified facts confirm
  Phase 4.5E movement validation is complete. No code change required.
- **Notes:** Kept for traceability of the documentation inconsistency.

---

## 6. Product improvements

### HP-02 — Settings organization

- **Description:** Organize Settings around configuration, connectivity,
  diagnostics, privacy and future integrations; do not turn it into a homelab
  admin panel.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL`
- **Status:** Source: `PARTIAL` · Tests: `N/A` · Physical: `N/A` · UAT: `N/A` ·
  Prod: `N/A` · Released: `N/A` · Installed: `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.4.0`
- **Evidence:** `apps/android/app/src/main/java/org/hearthlane/ui/SettingsScreen.kt`;
  historical `apps/android/docs/PLAN.md`.

### HP-03 — Application update experience

- **Description:** Detect a new Hearthlane version, notify the user, expose
  release information, and guide the user to the update mechanism.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** `v0.4.0`
- **Evidence:** historical `apps/android/docs/PLAN.md` (Roadmap: Updates).

### HP-04a — Immich integration

- **Description:** Focused Photos experience backed by a self-hosted Immich
  instance through an adapter.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL` *(split from original audit entry `HP-04`
  for traceability)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** `v0.5.0+`
- **Evidence:** historical `apps/android/docs/PROJECT.md` §4.3, §5; `README.md`
  (Overview, future personal data).

### HP-04b — Nextcloud integration

- **Description:** Focused documents/files experience backed by self-hosted
  Nextcloud through an adapter.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL` *(split from original audit entry `HP-04`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** `v0.5.0+`
- **Evidence:** historical `apps/android/docs/PROJECT.md` §4.3, §5.

### HP-05a — Family location history

- **Description:** Optional historical location view. Note: the relay is
  contractually forbidden from storing location history; any history would have
  to be client-side or a separate, explicitly approved design.
- **Component:** Android / Relay (scope decision)
- **Origin:** `HISTORICAL_PROPOSAL` *(split from original audit entry `HP-05`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** future
- **Dependencies:** open product decision (section 19)
- **Evidence:** historical `apps/android/docs/PROJECT.md` §4.1;
  `services/relay/AGENTS.md` (out of scope: history).

### HP-05b — Family notifications

- **Description:** Location/family notifications.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL` *(split from original audit entry `HP-05`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** future
- **Evidence:** historical `apps/android/docs/PROJECT.md` §4.1.

### HP-06 — WebRTC migration for live view

- **Description:** Migrate live view to WebRTC if integration cost becomes
  reasonable.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** future
- **Evidence:** historical `apps/android/docs/V1.md` §17.

### HP-07 — `VpnService` migration

- **Description:** Migrate connectivity from the embedded tsnet path to an
  Android `VpnService` if required by media frameworks.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** future
- **Evidence:** historical `apps/android/docs/REQUIREMENTS.md` RISK-002,
  `apps/android/docs/V1.md` §17.

### HP-08 — Play Store distribution

- **Description:** Publish via Google Play using AAB, Google Play App Signing
  and the store listing/privacy inventory.
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL`
- **Status:** Source: `NOT_IMPLEMENTED` (current release is a direct APK) ·
  others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** future
- **Evidence:** historical `apps/android/docs/RELEASE.md`;
  `dist/hearthlane-0.2.0/SOURCE.md`.

### DF-01 — Live View landscape clipping (UI/polish debt)

- **Description:** Rotating Live View to landscape clips part of the content;
  no scroll/adaptive layout for the shorter height. Playback is unaffected.
- **Component:** Android
- **Origin:** `DEFERRED`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.3.0`
  (polish)
- **Evidence:** historical `apps/android/docs/V1.md` §16.

### DF-02 — Themed/monochrome launcher icon (Android 13+)

- **Description:** Provide a themed/monochrome launcher icon.
- **Component:** Android
- **Origin:** `DEFERRED`
- **Status:** `UNCLEAR` — commits conflict (`f3a61cf` removed
  `ic_launcher_monochrome.xml`; `51246f4` added a monochrome layer). See
  `UC-01`.
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.3.0`
  (polish)
- **Evidence:** commits `f3a61cf`, `51246f4`; historical `apps/android/docs/`
  release notes ("post-1.0 polish debt").

### DF-03 — Secure device enrollment for production

- **Description:** Replace development-time interactive enrollment with a
  secure, non-self-service provisioning approach suitable for family devices.
- **Component:** Android
- **Origin:** `DEFERRED`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `L` · **Milestone:** `v0.4.0+`
- **Evidence:** historical `apps/android/docs/REQUIREMENTS.md` RISK-005;
  `apps/android/docs/V1.md` §12.

### DF-04 — Multiple simultaneous camera streams

- **Description:** Show more than one live stream at a time.
- **Component:** Android
- **Origin:** `DEFERRED`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** future
- **Evidence:** historical `apps/android/docs/V1.md` §17.

### DF-05a — Camera administration

- **Description:** Camera administration inside Hearthlane.
- **Component:** Android
- **Origin:** `DEFERRED` *(split from original audit entry `DF-05`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** future
- **Evidence:** historical `apps/android/docs/V1.md` §17.

### DF-05b — Object detection UI

- **Description:** Expose Frigate object-detection information in the UI.
- **Component:** Android
- **Origin:** `DEFERRED` *(split from original audit entry `DF-05`)*
- **Status:** Source: `PARTIAL` — object labels/event formatting exist; a
  dedicated detection UI is not implemented. See `EventFormat.kt`,
  `FrigateObjectLabels.kt`.
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** future
- **Evidence:** `apps/android/app/src/main/java/org/hearthlane/ui/EventFormat.kt`,
  `FrigateObjectLabels.kt`.

### DF-05c — Push notifications

- **Description:** Push notifications for camera/security events.
- **Component:** Android
- **Origin:** `DEFERRED` *(split from original audit entry `DF-05`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** future
- **Evidence:** historical `apps/android/docs/V1.md` §17.

---

## 7. Reliability and performance

### PR-01 — Doze-related background execution gaps

- **Description:** Determine whether Android Doze/app-standby interrupts the
  location foreground service or publishing cadence, and what recovery exists.
- **Component:** Android
- **Origin:** `VALIDATION_GAP` (recovered investigation candidate)
- **Status:** Source: `PARTIAL` (foreground service of type `location` exists) ·
  Tests: `NO` · Physical: `NO` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `M` · **Milestone:** `v0.3.0`
- **Evidence:** `apps/android/app/src/main/java/org/hearthlane/location/
  LocationForegroundService.kt`.
- **Notes:** Do not duplicate the completed movement/presence work.

### PR-02 — Alarm-based recovery

- **Description:** Evaluate whether an alarm-based wakeup is needed to recover
  publishing after aggressive OS background restrictions.
- **Component:** Android
- **Origin:** `FUTURE_IDEA` (recovered investigation candidate)
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** `v0.4.0`

### PR-03 — Battery and mobile-radio consumption measurement

- **Description:** Measure battery and mobile-radio cost of location publishing,
  presence heartbeats and the SSE session; the POC required measurements
  (NFR-005) that were not captured.
- **Component:** Android / Relay
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `N/A` · Tests: `N/A` · Physical: `NO` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `M` · **Milestone:** `v0.3.0`
- **Evidence:** historical `apps/android/docs/REQUIREMENTS.md` NFR-005.

### PR-04 — Tailscale session lifecycle efficiency

- **Description:** Confirm the embedded node is started only when needed and
  released promptly after LOCAL is re-confirmed, avoiding churn.
- **Component:** Android
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `IMPLEMENTED` · Tests: `PARTIAL` · Physical: `PARTIAL` ·
  others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** `FrigateConnectionManager` policy (historical `V1.md` §3.1,
  §9); `TxnetLifecycleMonitor`, `ForegroundTsnetLifecycle.kt`.

### PR-05 — Coarse-location behavior

- **Description:** Confirm behavior when only coarse (network) location is
  permitted, and how it interacts with the accuracy-adaptive policy.
- **Component:** Android
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `PARTIAL` · Physical: `NO` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** `AcquisitionPolicy.kt`, `LocationReadingStrategy.kt`.

### PR-06 — Low-accuracy fix handling

- **Description:** Confirm that low-accuracy fixes do not trigger spurious
  publishes or poor movement decisions.
- **Component:** Android
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `IMPLEMENTED` (accuracy-adaptive threshold) · Physical:
  `PARTIAL` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** `LocationPolicy.kt`, commit `7723944`.

### PR-07 — Clock skew

- **Description:** Behavior when device clock is skewed relative to the relay,
  given the `recordedAtEpochMs` ordering guard and `409` rejection.
- **Component:** Android / Relay
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `NOT_IMPLEMENTED` (no explicit handling) · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `M` · **Milestone:** `v0.3.0`
- **Evidence:** `LocationTime.kt`; relay ordering guard
  (`services/relay/internal/state/state.go`).
- **Notes:** A skewed clock could systematically cause `409` rejections; needs
  analysis, not assumption.

### PR-08 — Boot recovery

- **Description:** Validate that location sharing resumes after reboot.
- **Component:** Android
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `IMPLEMENTED` (`LocationBootReceiver`) · Tests:
  `PARTIAL` · Physical: `NO` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** `apps/android/app/src/main/java/org/hearthlane/location/
  LocationBootReceiver.kt`.

### PR-09 — Force-stop behavior

- **Description:** Document behavior after the user force-stops the app
  (foreground service is not restarted until the app is opened again).
- **Component:** Android
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `N/A` (OS-enforced) · Physical: `NO` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** platform behavior; requires documented expectation.

### PR-10 — Permission revocation

- **Description:** Behavior when location (or background location) permission is
  revoked while sharing is active.
- **Component:** Android
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `PARTIAL` (`LocationPermissionSnapshot`) · Physical: `NO`
  · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** `apps/android/app/src/main/java/org/hearthlane/location/
  LocationPermissionSnapshot.kt`.

### PR-11 — LAN/Tailscale transition diagnostics

- **Description:** Confirm transition diagnostics are privacy-safe and complete
  across LAN↔Tailscale and Wi-Fi↔cellular.
- **Component:** Android
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `IMPLEMENTED` · Tests: `PARTIAL` · Physical: `PARTIAL` ·
  others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** `NetworkTransitionMonitor.kt`, `SseDiagnosticsMonitor.kt`,
  `LocationDiagnostics.kt`, commit `892ec67`.

### TD-01 — Presence tracker retains expired device IDs indefinitely

- **Decision status:** **APPROVED** product decision (section 18) — expired
  presence entries must be cleaned up, and cleanup must not delete registered
  devices.
- **Description:** `Presence.lastSeen`/`emittedOnline` are never deleted;
  `Sweep()` only toggles the online flag; `DeviceIDs()` returns every ID ever
  seen, so memory grows and stale IDs can surface in `GET /devices`.
- **Component:** Relay
- **Origin:** `TECHNICAL_DEBT` + `APPROVED_DECISION`
- **Status:** Source: `NOT_IMPLEMENTED` (approved cleanup behavior; the current
  retention behavior is `IMPLEMENTED`) · Tests: `PARTIAL` · Prod: `DEPLOYED`
  (with the defect) · others `N/A`
- **Priority proposal:** P1 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Dependencies:** `KB-01`
- **Evidence:** `services/relay/internal/server/presence.go:114-133` — `Sweep`
  only sets `emittedOnline[id]=false`; it never deletes from `lastSeen`.
  `presence.go:137-145` — `DeviceIDs` returns every key of `lastSeen`.

### TD-05 — `HttpBytesDataSource` buffers whole responses

- **Description:** Whole-response buffering is acceptable for bounded HLS
  requests but not for progressive or long-lived streams.
- **Component:** Android
- **Origin:** `TECHNICAL_DEBT`
- **Status:** Source: `PARTIAL` (accepted) · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** future
- **Evidence:** `apps/android/.../HttpBytesDataSource.kt`; historical
  `apps/android/docs/V1.md` §16.

---

## 8. Security and privacy

### TD-02 — No TLS; cleartext HTTP on LAN/tailnet

- **Description:** `usesCleartextTraffic=true` because LAN and tailnet origins
  are plain HTTP. Moving to TLS or a private reverse proxy is required before
  widening distribution.
- **Component:** Android / Relay
- **Origin:** `TECHNICAL_DEBT`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `M` · **Milestone:** `v0.4.0`
- **Dependencies:** `SEC-01`
- **Evidence:** historical `apps/android/docs/V1.md` §16,
  `apps/android/docs/RELEASE.md` (Known release blockers).

### SEC-01 — Internal certificate authority support

- **Description:** Support trusted HTTPS using the user's internal CA:
  Android TLS trust configuration, embedded Go/tsnet compatibility, public CA
  certificate distribution, certificate rotation, domain-specific trust
  policies, failure handling, and migration from cleartext.
- **Component:** Android / Relay
- **Origin:** `HISTORICAL_PROPOSAL` (recovered; not approved)
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `L` · **Milestone:** `v0.4.0`
  (subject to review)
- **Dependencies:** `TD-02`
- **Evidence:** historical debt entries; no `X509TrustManager`/`SSLContext`/
  `tls.Config`/`RootCAs` usage found in the codebase.
- **Notes:** Must not embed private keys and must not disable certificate
  verification.

### TD-07 — Relay has no authentication (per-device credentials deferred)

- **Description:** The relay trusts the private network and ignores
  `Authorization`. Documented future evolution: per-device credentials, never a
  shared token.
- **Component:** Relay
- **Origin:** `TECHNICAL_DEBT` (deliberate MVP decision)
- **Status:** Source: `NOT_IMPLEMENTED` (by decision) · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** future
- **Evidence:** historical `services/relay/AGENTS.md` (trust boundary).

### DF-03 — Secure device enrollment

See section 6 (`DF-03`); listed here as a security-relevant item.

---

## 9. Observability

### OBS-01 — Netdata integration

- **Description:** Privacy-safe observability for Hearthlane components.
  Potential architecture: Android telemetry → Relay → Netdata, and Relay
  operational metrics → Netdata.
- **Component:** Relay / Android
- **Origin:** `HISTORICAL_PROPOSAL` (recovered; not approved for implementation)
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** `v0.3.0` or
  `v0.4.0` (subject to review)
- **Evidence:** recovered proposal from the planning discussion.
- **Investigations:**
  - Connectivity transitions.
  - LAN/Tailscale fallback.
  - Presence heartbeat health.
  - Location publish outcomes.
  - SSE connection health.
  - Relay errors and latency.
  - Bounded buffering and retries.
  - Avoiding unnecessary battery/network usage.
- **Privacy constraints:** no location coordinates; no enrollment tokens; no
  credentials; no sensitive URLs; no personal identifiers in metric labels.

### OBS-02 — Android telemetry pipeline to the relay

- **Description:** The Android→relay→Netdata telemetry leg of `OBS-01`, tracked
  separately because it may require contract or product review.
- **Component:** Android / Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** `v0.4.0`
- **Dependencies:** `OBS-01`, open product decision (section 19)

### OBS-03 — Relay operational metrics to Netdata

- **Description:** Relay-side metrics leg of `OBS-01`.
- **Component:** Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** `v0.4.0`
- **Dependencies:** `OBS-01`

### OBS-04 — Connectivity-transition metrics

- **Component:** Android / Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `PARTIAL` (local diagnostics exist; no metrics export) ·
  others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Dependencies:** `OBS-01`

### OBS-05 — Presence heartbeat and SSE health metrics

- **Component:** Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Dependencies:** `OBS-01`

### OBS-06 — Relay error and latency metrics

- **Component:** Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Dependencies:** `OBS-01`

### OBS-07 — Relay health endpoint (`GET /health`)

- **Decision status:** **APPROVED** product decision (section 18) — Relay health
  monitoring is independent of device presence.
- **Description:** Provide a read-only `GET /health` returning HTTP `200` with
  body `{"status":"ok"}` when healthy, and HTTP `503` when a critical unhealthy
  condition is detectable. It must not register devices, update presence, or
  generate SSE events, and must be suitable for Docker and Netdata health
  checks. Verified **not implemented** today.
- **Component:** Relay
- **Origin:** `APPROVED_DECISION` (new requirement; recovered/health monitoring)
- **Status:** Source: `NOT_IMPLEMENTED` · Tests: `NO` · Physical: `N/A` · UAT:
  `NOT_DEPLOYED` · Prod: `NOT_DEPLOYED` · Released: `N/A` · Installed: `N/A`
- **Priority proposal:** P1 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Dependencies:** none (deliberately independent of `KB-01`/`TD-01`); relates
  to the Netdata work (`OBS-01`).
- **Evidence:** `services/relay/internal/server/server.go:157-166` — `Handler`
  registers only the device/SSE routes (`PUT /devices/{id}/location`,
  `PUT /devices/{id}/presence`, `GET /devices`,
  `GET /devices/{id}/location`, `PUT /devices/{id}/nickname`, `GET /events`);
  no health route exists. `services/relay/deploy/Dockerfile` and
  `services/relay/deploy/compose.yml` — no `HEALTHCHECK`/`healthcheck`.
  `services/relay/main.go` — no health wiring.
- **Notes:** A health check must never become a presence/registration side
  channel.

### TD-03 — R8/ProGuard disabled

- **Description:** Minification is disabled; validate and enable only after
  device testing confirms the gomobile native bridge and reflection paths.
- **Component:** Android
- **Origin:** `TECHNICAL_DEBT`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** `v0.4.0`
- **Evidence:** historical `apps/android/docs/RELEASE.md`.

### TD-04 — Patched Go toolchain maintenance

- **Description:** tsnet on Android 11+ requires a Go toolchain patched with CL
  507415 (`go-patched/`). Watch for an upstream merged fix.
- **Component:** Android / Go
- **Origin:** `TECHNICAL_DEBT`
- **Status:** Source: `IMPLEMENTED` (workaround) · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `L` · **Milestone:** awaiting
  upstream
- **Evidence:** historical `apps/android/docs/TOOLCHAIN_PATCH.md`;
  `apps/android/native/tailscale/go/bootstrap-patched-go.sh`; `AGENTS.md` §6.

### TD-06 — No device retirement / deletion

- **Description:** No `DELETE` route; a device with a stored location cannot be
  retired (clearing a nickname without a location removes it from state).
- **Component:** Relay
- **Origin:** `TECHNICAL_DEBT`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `M` · **Milestone:** `v0.4.0`
- **Dependencies:** contract change approval required (`AGENTS.md` §7)
- **Evidence:** `services/relay/internal/state/state.go` (nickname-clear path);
  absence of a route.

### TD-08 — Planning documentation removed from the repository

- **Description:** The monorepo consolidation (`ddab795`) deleted all planning
  documents (`apps/android/docs/*`, component READMEs/AGENTS.md); no `docs/`
  exists on the current tree. Planning information survives only in Git history.
- **Component:** Documentation
- **Origin:** `TECHNICAL_DEBT`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** commit `ddab795`; recovered sources in the section 20 references.
- **Notes:** `BACKLOG.md` preserves the useful planning information; restoring
  other historical documents is recommended separately (section 17).

### VA-03 — Cross-component integration test is opt-in

- **Description:** `RelayCrossComponentIntegrationTest` runs only with
  `HEARTHLANE_RELAY_BIN`; it is skipped in the normal unit-test run.
- **Component:** Android / Relay
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `IMPLEMENTED` · Tests: `PARTIAL` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** `apps/android/app/src/test/java/org/hearthlane/integration/
  RelayCrossComponentIntegrationTest.kt`.

### VA-04 — No CI/CD automation

- **Description:** No `.github/` workflows; `go vet`, `go test -race`,
  `./gradlew test lint` are not automated and there is no PR gate.
- **Component:** Repository
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P1 · **Complexity:** `M` · **Milestone:** `v0.3.0`
- **Evidence:** absence of `.github/`; `AGENTS.md` §11 test commands.

### VA-05 — Manual release process

- **Description:** Releases are produced manually; no release-notes automation.
- **Component:** Repository
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `PARTIAL` (manual, repeatable procedure) · Released:
  `RELEASED` (`v0.2.0`) · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `M` · **Milestone:** `v0.4.0`
- **Evidence:** `dist/hearthlane-0.2.0/`; historical
  `apps/android/docs/RELEASE.md`.

### VA-06 — Build reproducibility not verified

- **Description:** No reproducibility test for the Docker/dev build.
- **Component:** Infrastructure
- **Origin:** `VALIDATION_GAP`
- **Status:** Source: `PARTIAL` (`Dockerfile`/`compose.yaml` are dev-only) ·
  others `N/A`
- **Priority proposal:** P3 · **Complexity:** `S` · **Milestone:** `v0.4.0`
- **Evidence:** root `Dockerfile`, `compose.yaml`; `AGENTS.md` §12.

### OPS-01 — Git authentication for future CT 113 updates

- **Description:** Establish and document authenticated access for future relay
  updates on Proxmox CT 113 (mechanism not recorded in the repository).
- **Component:** Infrastructure
- **Origin:** `OPERATIONAL` (recovered from `UC-03`)
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Evidence:** not present in repository (`UNKNOWN`).
- **Notes:** Do not record secrets or private infrastructure coordinates in
  this document.

### OPS-02 — Shared ADB server network exposure

- **Description:** Assess exposure of the shared ADB server on the network and
  restrict it as appropriate.
- **Component:** Developer environment
- **Origin:** `OPERATIONAL`
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P2 · **Complexity:** `S` · **Milestone:** `v0.3.0`

### VA-07 — Relay state backup and rollback

- **Description:** Backup and rollback procedure for the relay persistent state
  before/after production changes.
- **Component:** Relay / Infrastructure
- **Origin:** `VALIDATION_GAP`
- **Status:** **COMPLETED for the `635b5e1` migration** — production state was
  preserved; a backup and rollback image were created. Retain as a standing
  procedure for future migrations.
- **Evidence:** verified deployment of `635b5e1`; historical
  `apps/android/docs/PLAN.md` (production prerequisites).

---

## 11. Future integrations

Future ideas (`FU`) and integration proposals are grouped here. All are
historical ideas, not approved requirements.

### FU-01 — Home Assistant integration

- **Component:** Android · **Origin:** `FUTURE_IDEA`
- **Status:** Source: `NOT_IMPLEMENTED` · **Priority:** P3 · **Complexity:** `L`
  · **Milestone:** future
- **Evidence:** historical `apps/android/docs/RELEASE.md` (project identity).

### FU-02 — Expanded family presence/history/notifications

- **Component:** Android · **Origin:** `FUTURE_IDEA`
- **Status:** Source: `NOT_IMPLEMENTED` · **Priority:** P3 · **Complexity:** `L`
  · **Milestone:** future
- **Evidence:** historical `apps/android/docs/PROJECT.md` §4.1.

### FU-03a — Tablet support

- **Component:** Android · **Origin:** `FUTURE_IDEA` *(split from `FU-03`)*
- **Status:** Source: `NOT_IMPLEMENTED` · **Priority:** P3 · **Complexity:** `M`
  · **Milestone:** future
- **Evidence:** historical `apps/android/docs/REQUIREMENTS.md` §8.

### FU-03b — iOS support

- **Component:** Android / platform · **Origin:** `FUTURE_IDEA` *(split from
  `FU-03`)*
- **Status:** Source: `NOT_IMPLEMENTED` · **Priority:** P3 · **Complexity:** `L`
  · **Milestone:** future

### FU-03c — Android TV support

- **Component:** Android · **Origin:** `FUTURE_IDEA` *(split from `FU-03`)*
- **Status:** Source: `NOT_IMPLEMENTED` · **Priority:** P3 · **Complexity:** `L`
  · **Milestone:** future

### FU-04 — Additional self-hosted integrations

- **Description:** Other adapters (monitoring, additional services) as
  architectural direction, not committed features.
- **Component:** Android · **Origin:** `FUTURE_IDEA`
- **Status:** Source: `NOT_IMPLEMENTED` · **Priority:** P3 · **Complexity:** `L`
  · **Milestone:** future
- **Evidence:** historical `apps/android/docs/RELEASE.md`.

Integration proposals already listed elsewhere: Immich (`HP-04a`), Nextcloud
(`HP-04b`), WebRTC (`HP-06`), VpnService (`HP-07`), Play Store (`HP-08`).

---

## 12. Validation gaps

The following validation gaps remain open (those resolved are consolidated in
section 15):

| ID | Title | Status | Priority | Milestone |
|---|---|---|---|---|
| PR-01 | Doze background execution gaps | OPEN | P2 | v0.3.0 |
| PR-03 | Battery/radio consumption | OPEN | P2 | v0.3.0 |
| PR-05 | Coarse-location behavior | OPEN | P2 | v0.3.0 |
| PR-07 | Clock skew vs ordering guard | OPEN | P2 | v0.3.0 |
| PR-08 | Boot recovery validation | OPEN | P3 | v0.3.0 |
| PR-09 | Force-stop behavior | OPEN | P3 | v0.3.0 |
| PR-10 | Permission revocation | OPEN | P2 | v0.3.0 |
| PR-11 | LAN/Tailscale diagnostics | PARTIAL | P3 | v0.3.0 |
| VA-03 | Cross-component integration test opt-in | PARTIAL | P2 | v0.3.0 |
| VA-04 | No CI/CD | OPEN | P1 | v0.3.0 |
| VA-05 | Manual release process | PARTIAL | P2 | v0.4.0 |
| VA-06 | Build reproducibility | PARTIAL | P3 | v0.4.0 |

Resolved validation gaps previously reported as pending: movement publishing
(Phase 4.5E), SSE physical validation over Tailscale/NPM, and Android device
presence (Online→Offline→Online). See section 15.

### Unclear items (`UC`)

| ID | Title | Status | Next step |
|---|---|---|---|
| UC-01 | Themed/monochrome icon actual state (`DF-02`) | OPEN | Inspect `res/mipmap-anydpi*`; validate on Android 13+ |
| UC-04 | Ambiguous "fallback still pending" note (`596cf61`) | OPEN | Review the Tailscale fallback history; clarify or close |
| UC-02 | Phase 4.5E status | RESOLVED | Validated (section 15) |
| UC-03 | CT 113 / deploy host / Git auth | RESOLVED (host) | Host confirmed; Git auth tracked as `OPS-01` |
| UC-05 | Presence documentation (`LOCATION.md`) | RESOLVED | Documented in `README.md` |

---

## 13. Historical proposals

Consolidated index of recovered historical proposals (details in sections 6,
8–11). All are ideas, not approved requirements.

| ID | Proposal | Milestone (proposal) |
|---|---|---|
| HP-02 | Settings organization | v0.4.0 |
| HP-03 | Application update experience | v0.4.0 |
| HP-04a | Immich integration | v0.5.0+ |
| HP-04b | Nextcloud integration | v0.5.0+ |
| HP-05a | Family location history | future |
| HP-05b | Family notifications | future |
| HP-06 | WebRTC migration | future |
| HP-07 | VpnService migration | future |
| HP-08 | Play Store distribution | future |
| DF-01 | Live View landscape polish | v0.3.0 |
| DF-02 | Monochrome icon | v0.3.0 |
| DF-03 | Secure device enrollment | v0.4.0+ |
| DF-04 | Multiple simultaneous streams | future |
| DF-05a | Camera administration | future |
| DF-05b | Object detection UI | future |
| DF-05c | Push notifications | future |
| FU-01 | Home Assistant integration | future |
| FU-02 | Family presence/history expansion | future |
| FU-03a | Tablet support | future |
| FU-03b | iOS support | future |
| FU-03c | Android TV support | future |
| FU-04 | Additional integrations | future |
| OBS-01..06 | Netdata observability | v0.3.0/v0.4.0 |
| SEC-01 | Internal CA support | v0.4.0 |

---

## 14. Rejected and superseded decisions

Preserved for the historical record. **Do not automatically reopen.**

| ID | Idea | Rationale / source |
|---|---|---|
| RJ-01 | Generic service discovery | Not a core product requirement; historical `PROJECT.md` §7 |
| RJ-02 | Generic homelab dashboard | Out of scope; historical `PLAN.md` §201–207 |
| RJ-03 | `EncryptedSharedPreferences` for configuration | Rejected as deprecated/heavyweight for non-secret config; `V1.md` §12 |
| RJ-04 | Direct camera RTSP shortcuts | Prohibited; `REQUIREMENTS.md` §6 |
| RJ-05 | Relay auth / JWT / OAuth / accounts in the MVP | Forbidden by scope; `services/relay/AGENTS.md` |
| RJ-06 | External database / Redis / external cache in the relay | Forbidden by scope; `services/relay/AGENTS.md` |

> Note: `RJ-05` rejects MVP authentication broadly; `TD-07` records the
> documented, still-deferred per-device credential evolution. These are
> consistent: authentication is out of scope for the MVP, with a documented,
> non-shared future path.

---

## 15. Completed items

Acknowledged as implemented/validated/deployed/released per the verified
`v0.2.0` baseline. Original IDs are preserved.

### Release and deployment

- **BG-01** — Relay presence publish/validate: **deployed to production**.
- **BG-03** — Relay PROD upgrade to monorepo (ordering, `409`, SSE, presence):
  **deployed on CT 113** at `635b5e1`; state preserved; backup/rollback created;
  verified healthy.
- **BG-05 / VA-02** — SSE physical validation over Tailscale/NPM: **validated**
  (Relay UAT SSE deployed and validated; Android UAT synchronization works).
- **BG-06** — Reliable `location.updated` on the deployed relay + resync after
  reconnection: **implemented and deployed**.
- **VA-07** — Relay state backup/rollback for the `635b5e1` migration:
  **completed** (retained as a standing procedure).
- **BG-04 / VA-01 / KB-04 / UC-02** — Phase 4.5E movement validation:
  **completed** (driving tests confirmed movement publishing; documentation
  conflict resolved).
- **BG-02** — Android presence deployment: source `IMPLEMENTED`, Physical
  `YES`; **Installed: `NOT_CONFIRMED`** (production installation is a user
  action and was not performed during release publication).
- **HP-01** — Frigate integration (live view, recent events, playback, error
  states): **implemented** (`EventDetailScreen`, `RecentEventsSection`,
  `EventFormat`).

### Android location and presence

- Movement-only publishing: initial valid publish, adaptive movement threshold
  (≤50 m accuracy rule; base 50 m map-active / 100 m background), 2 s minimum
  publish interval, retry-after-failure, independent presence heartbeat.
- Physical stationary test: publishing stops while presence heartbeats continue.
- Real driving tests: movement publishing confirmed.
- Device presence: Online → Offline → Online verified; ephemeral, independent of
  location.
- Live View player lifecycle fix (`3dcdc80`): scrolling events no longer reloads
  the stream; physically validated.

### Defects resolved

- **KB-02** — Sensitive URLs in logcat: **fixed** (V1.0).
- **KB-03** — Enrollment-during-network-switch bug: **fixed** (V1.3).
- **KB-04** — Phase 4.5E documentation conflict: **resolved** here.

### Unclear items resolved

- **UC-02** — Phase 4.5E status: resolved (validated).
- **UC-03** — CT 113 recognized as the production deploy host; the remaining
  Git-authentication question is tracked as `OPS-01`.
- **UC-05** — Presence vs `LOCATION.md`: resolved (current status is documented
  in `README.md`).

### Operational incident (resolved)

See `INC-01` in section 16.

### Release

- **v0.2.0** — GitHub Release published; signed APK uploaded and verified
  against its SHA-256 checksum; production install not performed.

---

## 16. Operational incidents

### INC-01 — Deploy-check synthetic heartbeat (RESOLVED)

- **Description:** During a production deploy check a synthetic presence
  heartbeat was sent to `PUT /devices/deploy-check/presence`. This inserted an
  unknown device ID into `GET /devices`.
- **Component:** Relay
- **Origin:** `OPERATIONAL_INCIDENT`
- **Status:** **RESOLVED.** Confirmed: presence is ephemeral; the synthetic
  device was not persisted to `state.json`; expired presence entries remain in
  the in-memory tracker; expiry changes online status but does not remove the
  ID; the synthetic entry was removed through a controlled relay restart; all
  three legitimate persisted devices were preserved; production recovered
  normally.
- **Priority proposal:** none (closed) · **Complexity:** N/A
- **Evidence:** verified incident report.
- **Notes:** This is the **resolved operational incident**. Its **root cause
  remains open** as `KB-01` (+ `TD-01`) and must not be marked resolved with the
  incident.

---

## 17. Proposed release milestones

Proposals only; subject to review and approval.

### v0.3.0 — Rollout, presence lifecycle and reliability

- **Approved decisions (section 18):** Relay device lifecycle — `KB-01`
  (registration/presence separation; `TD-01`), `OBS-07` (`GET /health`).
- **Bugs:** `KB-01` (presence lifecycle; `TD-01`), `UC-01` (icon status).
- **Reliability/validation:** `PR-01`, `PR-03`, `PR-05`, `PR-07`, `PR-08`,
  `PR-10`, `PR-11`.
- **Infrastructure:** `VA-03`, `VA-04`, `TD-08`, `OPS-01`, `OPS-02`.
- **Polish:** `DF-01`, `DF-02`.
- **Optional (subject to review):** `OBS-01`/`OBS-02`/`OBS-03`.

### v0.4.0 — Hardening and operations

- `TD-02` (TLS), `SEC-01` (internal CA), `TD-03` (R8), `TD-06` (device
  retirement), `VA-05` (release automation), `VA-06` (reproducible builds),
  `HP-02`, `HP-03`, `DF-03`, `OBS-04`/`OBS-05`/`OBS-06`.

### v0.5.0+ / future

- `HP-04a`, `HP-04b`, `HP-05a`, `HP-05b`, `HP-06`, `HP-07`, `HP-08`, `DF-04`,
  `DF-05a`/`DF-05b`/`DF-05c`, `FU-01`–`FU-04`, `PR-02`.

### Awaiting upstream

- `TD-04` (Go/netlink patch).

---

## 18. Approved product decisions — Relay device lifecycle

**Status: APPROVED** for `v0.3.0`. These decisions separate three independent
Relay responsibilities: device registration, device presence, and Relay health
monitoring. Implementation is `NOT_IMPLEMENTED` wherever the current code does
not satisfy them (tracked as `KB-01`, `TD-01`, `OBS-07`).

### 18.1 Device registration (independent of presence)

- Preserve automatic device registration.
- A device may be registered when it publishes its first valid location.
- No manual enrollment or approval process is required for this workflow.
- Registration creates a persistent device record.

**Current implementation (matches the decision):**
`PUT /devices/{id}/location` → `state.BeginLocation` + `Commit` creates the
persistent `Device` record on the first valid publish
(`services/relay/internal/state/state.go:126-141`, `46-62`).
Observation: `PUT /devices/{id}/nickname` (`BeginNickname`,
`state.go:145-165`) can also create a persistent device record without a
location; whether nickname-only creation should count as registration remains an
open sub-question (section 19).

### 18.2 Device presence (never creates devices)

- Presence heartbeats must never create devices.
- Only registered devices may update their presence.
- Unknown device IDs must receive HTTP `404`.
- Presence remains ephemeral.
- Expired presence entries must be cleaned up.
- Presence expiry must not delete registered devices.
- Android must handle a pre-registration presence `404` without treating it as a
  network failure or causing excessive retries.

**Current implementation (PENDING):**
`PUT /devices/{id}/presence` calls `Presence.Touch` for any syntactically valid
ID, returns `204`, and can add unknown IDs to `GET /devices`
(`services/relay/internal/server/server.go:201-213`, `258-283`;
`internal/server/presence.go:97-108`); `Sweep` never frees expired entries
(`presence.go:114-133`); Android treats any non-2xx as a failure
(`core/relay/src/main/java/org/hearthlane/core/relay/RelayClient.kt:104-115`).
Tracked as `KB-01` and `TD-01`.

### 18.3 Relay health monitoring (independent of presence)

- Provide a read-only `GET /health`.
- Healthy: HTTP `200`, body `{"status":"ok"}`.
- Return HTTP `503` when a critical unhealthy condition is detectable.
- Health checks must not register devices, update presence, or generate SSE
  events.
- Suitable for Docker and Netdata.

**Current implementation (PENDING):** no route and no Docker `HEALTHCHECK`
(`services/relay/internal/server/server.go:157-166`;
`services/relay/deploy/Dockerfile`; `services/relay/deploy/compose.yml`).
Tracked as `OBS-07`.

---

## 19. Open product decisions

1. **Location history** (`HP-05a`): acceptable client-side only, or does it
   require an explicitly approved relay contract change? (Currently forbidden by
   relay scope.)
2. **Internal CA vs public TLS** (`SEC-01`/`TD-02`): which trust model for
   production Android↔relay/Frigate traffic?
3. **Netdata scope** (`OBS-01`): is the Android→relay→Netdata telemetry leg
   acceptable under the privacy model?
4. **Documentation recovery**: which historical planning documents (if any)
   beyond this `BACKLOG.md` should be restored into `docs/`?
5. **Play Store vs sustained direct APK distribution** (`HP-08`).
6. **Nickname-only device creation** (`KB-01`; section 18.1): should setting a
   nickname without a location register a device?

**Resolved by section 18:** the presence lifecycle semantics (unknown IDs →
`404`; heartbeats never create devices) and whether registration becomes an
explicit concept (automatic registration is preserved; no manual enrollment).

---

## 20. Source references and historical traceability

### Verified reconciliation sources

- GitHub Release `v0.2.0` metadata and assets.
- `dist/hearthlane-0.2.0/SOURCE.md`, `SHA256SUMS.txt`.
- Deployment commit `635b5e11a18d6a4af081d7723b3a9a163d6ece40`.
- Repository commit history (branch `main`, HEAD `635b5e1`).

### Historical planning documents (removed in `ddab795`; recovered from `ddab795^` / `8ec8ff8`)

| Historical path | Content |
|---|---|
| `apps/android/docs/PLAN.md` | Product direction, Frigate phases, decision log |
| `apps/android/docs/REQUIREMENTS.md` | POC requirements, risks, acceptance |
| `apps/android/docs/PROJECT.md` | Product vision and boundaries |
| `apps/android/docs/V1.md` | V1 plan, milestones, tech debt, out-of-scope |
| `apps/android/docs/LOCATION.md` | Location V2 implementation reference |
| `apps/android/docs/NPM.md` | Nginx Proxy Manager endpoint border |
| `apps/android/docs/RELEASE.md` | Release engineering / Play Store readiness |
| `apps/android/docs/TOOLCHAIN_PATCH.md` | Patched Go toolchain (CL 507415) |
| `services/relay/README.md` | Relay contract and deployment |
| `services/relay/AGENTS.md` | Relay scope, invariants, prohibitions |
| `apps/android/README.md` | Android app overview |
| `apps/android/AGENTS.md` | Android rules, roadmap, UAT deployment |

### Relevant commits

| Commit | Subject |
|---|---|
| `635b5e1` | chore: prepare Hearthlane 0.2.0 release |
| `d600e96` | feat: add device presence and movement-only location updates |
| `3dcdc80` | fix(android): keep the live player across fullscreen transitions |
| `7723944` | android: accuracy-adaptive location publishing with 2 s rate limit |
| `13fbc42` | build: fail-fast patched Go toolchain and permanent UAT signing |
| `ddab795` | docs: consolidate monorepo documentation |
| `8ec8ff8` | docs: document SSE integration and deployment requirements |
| `59550b9` | android: replace map polling with relay SSE |
| `892ec67` | feat: add network recovery, lifecycle diagnostics, historical locations and follow-device |
| `dbbce51` | fix(android): clear device selection on map tap and pan |

### Source code references

- Relay: `services/relay/internal/server/server.go`,
  `internal/server/presence.go`, `internal/broker/broker.go`,
  `internal/state/state.go`, `internal/store/store.go`, `main.go`.
- Android: `apps/android/app/src/main/java/org/hearthlane/location/**`,
  `ui/**`, `diagnostics/**`, `core/**`.

---

## 21. Files changed

- `docs/BACKLOG.md` (new).

No source code, configuration, or deployment file was modified.
