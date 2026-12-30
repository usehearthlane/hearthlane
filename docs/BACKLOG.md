# Hearthlane — Backlog

Version-controlled inventory of historical proposals, deferred work, known
defects, technical debt, validation gaps and future ideas for the Hearthlane
monorepo.

This document is the reconciled continuation of the read-only backlog audit
performed against release `v0.2.0`. It is documentation only: it does not
approve, schedule or implement any item.

---

## 1. Purpose and scope

- Reconcile the recovered backlog audit with the verified `v0.2.0` and
  published `v0.3.0` implementation and release status.
- Distinguish the released `v0.2.0` baseline from the `v0.3.0` release and from
  owner-reported UAT validation that is not independently verified in the
  repository.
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

- **Latest published release:** `v0.3.0` (`versionCode 8`, `versionName 0.3.0`;
  UAT `0.3.0-uat`), published 2026-12-29.
- **Tagged source release (APK not published):** `v0.3.1` (`versionCode 9`,
  `versionName 0.3.1`; UAT `0.3.1-uat`). Annotated tag `v0.3.1` targets the
  release commit on `main`; **no GitHub Release, signed APK, deployment, or
  installation exists yet**. It includes KB-01, TD-01, OBS-07, the SSE
  cancellation fix, and HP-03.
- **Release commit (`v0.3.0`):** `039ff12bfc5873949ddea2636660f5b9261822c4`
  (`chore: release Hearthlane 0.3.0`). Annotated tag `v0.3.0` points to this
  commit.
- **GitHub Release (`v0.3.0`):** `Hearthlane 0.3.0` published with the signed
  PROD APK `Hearthlane-0.3.0.apk` (SHA-256
  `060c4625d5e765b068d8255d7a6bac831b40360e490e1612fd56475db58e5e9f`), plus
  `LICENSE`, `THIRD_PARTY_NOTICES.md`, `SOURCE.md`, and `SHA256SUMS.txt`.
  Release publication did not deploy the Relay or install the Android app;
  Relay deployment and Android app updates remain owner-operated. `v0.3.1` has
  tagged source only; no GitHub Release or APK has been published.
- **Relay prerequisite:** Relay 0.3.0 (300 s presence TTL, from the same release
  commit) must be deployed before installing Android 0.3.0. The deployed PROD
  Relay is still the `v0.2.0` build with the 90 s TTL; its update remains
  owner-operated and pending.
- **Repository history:** `v0.3.1` builds on the `v0.3.0` release/docs history
  on `main` (`6be4063` docs record); `v0.3.0` builds on `f4b9c85` on `main`
  (`3e82f23` backlog, `f4b9c85` `.gitignore`), which followed the `v0.2.0`
  release commit `635b5e1`.
- **Presence optimization (released in v0.3.0):** 60 s heartbeats on
  Wi-Fi/other, 120 s on cellular, a 30/60/120/240/300 s retry backoff, and a
  300 s Relay/client offline TTL. These changes are **not** part of the
  `v0.2.0` baseline. Location acquisition and publishing policy are unchanged
  by this work.
- **Log redaction (released in v0.3.0):** Android connection logs no longer
  include base URLs, probe error text, or exception messages; they keep only
  transport/reason labels and exception class names. This does not change
  connectivity behavior or the location policy.
- **Owner-reported UAT validation:** the presence optimization above was
  implemented and validated in UAT over the local DNS/relay path, with no
  Tailscale fallback observed. This is owner-provided and was not independently
  reproduced for this reconciliation. Last known UAT install: **2026-10-19**,
  `org.hearthlane.uat`, version `0.2.0-uat` (`versionCode 7`), SHA-256
  `1ba9b8bb42a66dadb75177a0ba24c240effa8b4255446da3eee4fe7a1f294e61`; that
  install predates `v0.3.0`, and the current installed build is not verified.
- **Previous release commit (`v0.2.0`):**
  `635b5e11a18d6a4af081d7723b3a9a163d6ece40`
  (`chore: prepare Hearthlane 0.2.0 release`).
- **Previous GitHub Release (`v0.2.0`):** `Hearthlane 0.2.0` published; signed
  production APK uploaded and verified against its SHA-256 checksum. Production
  installation on the user's device was **not** performed during release
  publication.
- **Relay production:** migrated to the monorepo and deployed on Proxmox
  **CT 113** at commit `635b5e1` (the `v0.2.0` rollout). Includes location
  timestamp ordering, HTTP `409` rejection of stale updates, SSE, device
  presence, `presence.updated` events, and `presence`/`lastSeenAtEpochMs` in
  `GET /devices`; presence uses the **90 s TTL** in that build. Production state
  was preserved; a backup and rollback image were created; the service was
  verified healthy. **No production change occurred during the later UAT
  presence optimization**, and the 300 s-TTL relay was not deployed to PROD.
- **Android location:** movement-only publishing implemented (initial valid
  publish, adaptive movement threshold, minimum publish interval, retry after
  failed movement publish, independent presence heartbeat). Physical stationary
  testing confirmed publishing stops while presence heartbeats continue; real
  driving tests confirmed movement publishing. Follow Mode physical validation is
  not evidenced and remains pending.
- **Device presence (baseline build):** implemented and physically tested;
  Online → Offline → Online transitions verified. Presence is ephemeral and
  independent of location. The later 60 s/120 s cadence and 300 s TTL
  optimization is released in `v0.3.0` (described above), not part of this
  baseline.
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
being resolved by this reconciliation. `BG` completion is per-dimension:
`BG-02` is complete for source and physical validation on the baseline, but its
current installation is `NOT_CONFIRMED`; the presence optimization is released
in `v0.3.0` (`versionCode 8`) and is owner-reported rather than independently
verified (section 15). `KB-01`, `OBS-07`, `HP-03`, and `TD-01` are implemented
and tested in the tagged `v0.3.1` source but remain counted open until a GitHub
Release/APK is published and deployed.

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
- **Status:** Source: `IMPLEMENTED` (tagged `v0.3.1` source) · Tests: `YES` ·
  Physical: `N/A` · UAT: `NOT_DEPLOYED` (fix; earlier UAT build had the
  defect) · Prod: `NOT_DEPLOYED` (fix; released builds have the defect) ·
  Released: `NOT_RELEASED` (no GitHub Release/APK for `v0.3.1`) · Installed:
  `N/A`
- **Implementation (tagged `v0.3.1` source):**
  - Relay: `PUT /devices/{id}/presence` checks persistent registration
    (`state.HasDevice`) before touching the tracker; unknown IDs receive `404`
    (`{"error":"device not registered"}`) with no tracker or SSE side effects.
  - Relay: `GET /devices` lists only persistent-registry devices; presence never
    adds membership. Registration by first valid location and existing nickname
    behavior (including nickname-only registration) are preserved.
  - Android: `HttpRelayClient` classifies only a presence `404` as
    `RelayPresenceNotRegisteredException`; `RelayPublishSession` returns `404`
    without a publish success/failure event or lifecycle success/failure;
    `PresenceHeartbeat` keeps the healthy cadence (resetting retry backoff)
    without `onBeat`, `onMiss`, or `onFailure`. Other non-2xx responses remain
    failures with backoff.
  - Tests: focused Relay registration/404/no-side-effect/list tests and Android
    client/session/heartbeat regression tests added.
  - `TD-01` two-state presence and expired-entry cleanup are also included in
    the tagged `v0.3.1` source; neither has a published APK yet.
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
- **Notes:** This is the defect behind the resolved operational incident
  `INC-01`. The implementation is in the tagged `v0.3.1` source but has no
  GitHub Release/APK and is not deployed, so the bug remains open for released
  builds. `KB-01` and `TD-01` are related presence lifecycle items and are not
  duplicates; `TD-01` expired-entry cleanup is also included in the tagged
  `v0.3.1` source. The approved decision **does not** imply manual device
  enrollment.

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

- **Description:** PROD-only self-update for `org.hearthlane`: nonblocking check
  of the latest stable public GitHub release on app opening, one update prompt
  per session, Download and install action, and opt-in automatic updates
  (disabled by default in Settings). Only the official
  `Hearthlane-<version>.apk` asset for a newer stable release is accepted;
  GitHub digest (when present), package `org.hearthlane`, strictly greater
  versionCode, and signing identity matching the installed PROD app are
  verified before PackageInstaller. Manual installs request user confirmation;
  Android 12+ automatic installs request `USER_ACTION_NOT_REQUIRED` with the
  manifest `UPDATE_PACKAGES_WITHOUT_USER_ACTION` declaration, while
  `STATUS_PENDING_USER_ACTION` remains the system confirmation fallback. UAT
  is isolated (no update UI/check and no installer permission/receiver).
- **Component:** Android
- **Origin:** `HISTORICAL_PROPOSAL` (approved for `v0.3.1`, PROD only)
- **Status:** Source: `IMPLEMENTED` (tagged `v0.3.1` source) · Tests: `YES` ·
  Physical: `N/A` · UAT: `N/A` (isolated; no updater) · Prod: `NOT_DEPLOYED` ·
  Released: `NOT_RELEASED` (no GitHub Release/APK for `v0.3.1`) · Installed:
  `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** `v0.3.1`
- **Implementation (tagged `v0.3.1` source):**
  - `apps/android/app/src/main/java/org/hearthlane/updater/` —
    `UpdateRelease.kt` (official stable-release/asset parser), `UpdateHttp.kt`
    (HTTPS fetch/download + SHA-256), `ApkVerifier.kt` (package/versionCode/
    signer identity), `UpdateInstaller.kt` (PackageInstaller session,
    confirmation PendingIntent, status receiver/stream, permission settings),
    and `UpdateController.kt` (nonblocking check, session prompt, automatic
    opt-in, permission resume, session guard, cleanup).
  - `ui/UpdateDialog.kt` and `AppRoot.kt` — session-scoped prompt/status UI
    and lifecycle wiring; `settings/AppSettings.kt`, `SettingsController.kt`,
    and `SettingsScreen.kt` — opt-in automatic updates, default off.
  - PROD-only manifest (`src/prod/AndroidManifest.xml`) declares
    `REQUEST_INSTALL_PACKAGES`, `UPDATE_PACKAGES_WITHOUT_USER_ACTION`, and the
    install-result receiver; UAT has none of them.
  - First manual upgrade: builds before this flow (including published
    `v0.3.0`) do not contain the updater; upgrade once manually from the
    official GitHub Release asset verified against `SHA256SUMS.txt`.
  - Included in tagged `v0.3.1` source; no GitHub Release/APK, deployment, or
    installation yet. `HP-03` remains counted open until publication/deployment.
- **Evidence:** `apps/android/app/src/main/java/org/hearthlane/updater/**`,
  `apps/android/app/src/prod/AndroidManifest.xml`,
  `apps/android/app/src/test/java/org/hearthlane/updater/UpdaterTest.kt`,
  `apps/android/app/src/testDebug/java/org/hearthlane/ui/SettingsScreenTest.kt`;
  historical `apps/android/docs/PLAN.md` (Roadmap: Updates).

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
- **Notes:** **Still pending and not satisfied by the presence optimization.** A
  60-minute battery observation was discussed, but it is not known to have been
  completed and no measurement result is recorded. Do not describe the presence
  optimization as battery-validated. Battery use is one of the two observability
  priorities (section 9).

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
- **Description:** Historically `Presence.lastSeen`/`emittedOnline` were never
  deleted; `Sweep()` only toggled the online flag and `DeviceIDs()` returned
  every ID ever seen. TD-01 now implements two-state presence with expiry
  cleanup: `Sweep()` deletes expired ephemeral entries after announcing one
  offline transition, while the persistent registry and stored locations are
  untouched.
- **Component:** Relay / Android
- **Origin:** `TECHNICAL_DEBT` + `APPROVED_DECISION`
- **Status:** Source: `IMPLEMENTED` (tagged `v0.3.1` source) · Tests: `YES` ·
  Physical: `N/A` · UAT: `NOT_DEPLOYED` · Prod: `NOT_DEPLOYED` (released builds
  retain the defect) · Released: `NOT_RELEASED` (no GitHub Release/APK for
  `v0.3.1`) · Installed: `N/A`
- **Priority proposal:** P1 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Dependencies:** `KB-01`
- **Implementation (tagged `v0.3.1` source):**
  - Relay presence is two-state (`online`/`offline`): a registered device with
    no fresh qualifying activity is offline, including immediately after a
    restart. `Presence.Status`/`StatusAndLastSeen` return offline and no
    last-seen when no fresh entry exists.
  - `Sweep()` deletes expired `lastSeen` and `emittedOnline` entries, returns
    each online→offline transition once, and never deletes registered devices or
    locations. `Touch()` treats an expired-but-unswept entry as offline and
    announces online again.
  - Server `presenceMu` serializes sweep/touch transitions with their SSE
    publication so a sweep cannot publish offline after a concurrent revival
    already published online; location and location-freshness behavior remain
    unchanged.
  - Android parses legacy `"unknown"`/missing presence as `OFFLINE`; the map
    detail shows only Online/Offline for presence, while location freshness
    remains a separate dimension.
  - Tests cover expiry/removal, one offline SSE event, registry/location
    preservation, restart offline behavior, revival before/after sweep, and
    Android legacy unknown/missing handling.
- **Evidence:** `services/relay/internal/server/presence.go`,
  `internal/server/server.go`, `internal/server/presence_test.go`;
  `apps/android/core/relay/src/main/java/org/hearthlane/core/relay/
  RelayContractJson.kt` and `LocationFreshness.kt`;
  `apps/android/app/src/main/java/org/hearthlane/ui/locations/LocationsScreen.kt`;
  Android regression tests.
- **Notes:** Included in the tagged `v0.3.1` source; no GitHub Release/APK has
  been published and it is not deployed. Preserves the 300 s TTL and all
  persistent registry/location data.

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

**Scope (owner-provided priority):** observability is currently limited to
**battery use** (see `PR-03`) and **fatal, user-facing errors**. Broad
telemetry, an Android→relay metric pipeline, and Netdata integration are **not**
current priorities and remain unimplemented proposals. Nothing in this section
is approved by this scope note. There is no dedicated fatal-error observability
item yet; that is an identified gap for v0.3.0 scoping, not a completed feature.

### OBS-01 — Netdata integration

- **Description:** Privacy-safe observability for Hearthlane components.
  Potential architecture: Android telemetry → Relay → Netdata, and Relay
  operational metrics → Netdata.
- **Component:** Relay / Android
- **Origin:** `HISTORICAL_PROPOSAL` (recovered; not approved for implementation)
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** deferred —
  not a current priority (broad telemetry is out of scope)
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
- **Priority proposal:** P3 · **Complexity:** `L` · **Milestone:** deferred —
  not a current priority
- **Dependencies:** `OBS-01`, open product decision (section 19)

### OBS-03 — Relay operational metrics to Netdata

- **Description:** Relay-side metrics leg of `OBS-01`.
- **Component:** Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** deferred —
  not a current priority
- **Dependencies:** `OBS-01`

### OBS-04 — Connectivity-transition metrics

- **Component:** Android / Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `PARTIAL` (local diagnostics exist; no metrics export) ·
  others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** deferred —
  not a current priority · **Dependencies:** `OBS-01`

### OBS-05 — Presence heartbeat and SSE health metrics

- **Component:** Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** deferred —
  not a current priority · **Dependencies:** `OBS-01`

### OBS-06 — Relay error and latency metrics

- **Component:** Relay
- **Origin:** `HISTORICAL_PROPOSAL` *(derived from `OBS-01`)*
- **Status:** Source: `NOT_IMPLEMENTED` · others `N/A`
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** deferred —
  not a current priority · **Dependencies:** `OBS-01`

### OBS-07 — Relay health endpoint (`GET /health`)

- **Decision status:** **APPROVED** product decision (section 18) — Relay health
  monitoring is independent of device presence.
- **Description:** Provide a read-only `GET /health` returning HTTP `200` with
  body `{"status":"ok"}` when healthy, and HTTP `503` when a critical unhealthy
  condition is detectable. It must not register devices, update presence, or
  generate SSE events, and must be suitable for Docker and Netdata health
  checks.
- **Component:** Relay
- **Origin:** `APPROVED_DECISION` (new requirement; recovered/health monitoring)
- **Status:** Source: `IMPLEMENTED` (tagged `v0.3.1` source) · Tests: `YES` ·
  Physical: `N/A` · UAT: `NOT_DEPLOYED` · Prod: `NOT_DEPLOYED` · Released:
  `NOT_RELEASED` (no GitHub Release/APK for `v0.3.1`) · Installed: `N/A`
- **Implementation (tagged `v0.3.1` source):**
  - `GET /health` returns `200 {"status":"ok"}` while the relay is serving; once
    graceful shutdown begins (`Server.Close`, wired through
    `http.Server.RegisterOnShutdown`), it returns `503 {"status":"unhealthy"}`.
  - This is the only unhealthy condition currently reported: it reflects server
    lifecycle state only and does not check storage/disk health, device
    presence, registration, or network reachability.
  - The handler is read-only: it never registers devices, updates presence, or
    publishes SSE events. It is covered by `internal/server/health_test.go`
    (including no side effects on device list, presence, or broker events).
  - `services/relay/deploy/Dockerfile` and `compose.yml` are unchanged and still
    contain no `HEALTHCHECK`/`healthcheck`; the endpoint is suitable for such
    probes but no Compose change was made.
- **Priority proposal:** P1 · **Complexity:** `S` · **Milestone:** `v0.3.0`
- **Dependencies:** none (deliberately independent of `KB-01`/`TD-01`); relates
  to the Netdata work (`OBS-01`).
- **Evidence:** `services/relay/internal/server/server.go` — `GET /health`
  route, `handleHealth`, and `Server.Close` shutdown flag;
  `services/relay/internal/server/health_test.go` — read-only/200 and
  shutdown/503 regression tests.
- **Notes:** A health check must never become a presence/registration side
  channel. This is a lightweight operational probe, not telemetry; it is
  consistent with the narrowed observability scope and does not imply the
  Netdata/metrics proposals (`OBS-01`–`OBS-06`). Included in tagged `v0.3.1`
  source; no GitHub Release/APK, deployment, or installation yet.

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
- **Priority proposal:** P3 · **Complexity:** `M` · **Milestone:** `v0.4.0+`
  (owner: CI is **not** a current priority)
- **Evidence:** absence of `.github/`; `AGENTS.md` §11 test commands.
- **Notes:** Kept as debt, not v0.3.0 work. Deprioritized by the owner for the
  current cycle; do not plan it ahead of battery measurement
  (`PR-03`) or fatal-error observability.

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
| VA-04 | No CI/CD | OPEN | P3 | v0.4.0+ (not a current priority) |
| VA-05 | Manual release process | PARTIAL | P2 | v0.4.0 |
| VA-06 | Build reproducibility | PARTIAL | P3 | v0.4.0 |

Resolved validation gaps previously reported as pending: movement publishing
(Phase 4.5E), SSE physical validation over Tailscale/NPM, and Android device
presence (Online→Offline→Online). See section 15.

The later presence optimization (60 s/120 s cadence, 300 s TTL) is
owner-reported as UAT-validated over the local DNS/relay path, not independently
reproduced here. A 60-minute battery observation is not known to have been
completed; `PR-03` remains open.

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
| HP-03 | Application update experience (PROD self-update) | v0.3.1 |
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
| OBS-01..06 | Netdata observability | deferred (not a current priority) |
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
`v0.2.0` baseline. Original IDs are preserved. Dimensions remain independent: a
"completed" item is not necessarily deployed everywhere or installed.

### Confirmed backlog (`BG-01`–`BG-06`) — environment/status

| ID | Item | Source | UAT | Prod | Released | Installed |
|---|---|---|---|---|---|---|
| `BG-01` | Relay presence publish/validate | `IMPLEMENTED` | `DEPLOYED` (baseline; 300 s optimization owner-reported) | `DEPLOYED` at `635b5e1` with the 90 s TTL | `RELEASED` (baseline and v0.3.0) | `N/A` |
| `BG-02` | Android presence heartbeat/deployment | `IMPLEMENTED` (baseline committed; optimization released in v0.3.0) | `DEPLOYED`; owner-reported validation | `NOT_DEPLOYED` | `RELEASED` (v0.3.0, `versionCode 8`) | **last known 2026-10-19** (`0.2.0-uat`/7); current `NOT_CONFIRMED` |
| `BG-03` | Relay PROD upgrade to monorepo | `IMPLEMENTED` | `N/A` (separate host) | `DEPLOYED` at `635b5e1`; no recorded change since | `RELEASED` | `N/A` |
| `BG-04` | Movement publishing physical validation | `IMPLEMENTED` | `DEPLOYED` | Android PROD unchanged | `RELEASED` | `CONFIRMED` (UAT device); production `NOT_CONFIRMED` |
| `BG-05` | SSE physical validation over Tailscale/NPM | `IMPLEMENTED` | `DEPLOYED` and validated | Relay `DEPLOYED`; Android PROD not updated | `RELEASED` | `CONFIRMED` (UAT device); production `NOT_CONFIRMED` |
| `BG-06` | Reliable `location.updated` + resync | `IMPLEMENTED` | `DEPLOYED` | `DEPLOYED` at `635b5e1` | `RELEASED` | `CONFIRMED` (UAT device); production `NOT_CONFIRMED` |

Reconciliation notes:

- **Two timelines.** The `v0.2.0` Relay PROD rollout at `635b5e1` predates the
  later UAT presence optimization. No production change occurred during that
  UAT activity, and no production deployment is implied by it.
- **Owner-provided UAT facts.** The 300 s-TTL Relay UAT presence optimization
  and the Android UAT presence validation were reported by the owner, over the
  local DNS/relay path, with no observed Tailscale fallback. They were not
  independently reproduced for this reconciliation.
- **Installed identity.** The last known UAT install is **2026-10-19**:
  `org.hearthlane.uat`, version `0.2.0-uat` (`versionCode 7`), SHA-256
  `1ba9b8bb42a66dadb75177a0ba24c240effa8b4255446da3eee4fe7a1f294e61`. This is
  **last known, not current** — the installed build was not inspected. That
  install predates the `v0.3.0` release (`versionCode 8`); the recorded digest
  identifies only the 2026-10-19 artifact, not the released `v0.3.0` build or the
  current installation. The artifact validated in UAT is not tied to a commit,
  so the released `v0.3.0` build cannot be assumed byte-identical to it.
- **Release.** `v0.3.0` (`versionName 0.3.0`, `versionCode 8`; UAT
  `0.3.0-uat`) was published on 2026-12-29 as GitHub Release `v0.3.0` from tag
  `v0.3.0` at commit `039ff12bfc5873949ddea2636660f5b9261822c4`. The signed PROD
  APK is `Hearthlane-0.3.0.apk` (SHA-256
  `060c4625d5e765b068d8255d7a6bac831b40360e490e1612fd56475db58e5e9f`), with
  `LICENSE`, `THIRD_PARTY_NOTICES.md`, `SOURCE.md`, and `SHA256SUMS.txt`. The
  release includes the presence cadence/TTL optimization, Android log redaction,
  and the existing `Dockerfile`/`compose.yaml` development-environment diffs
  as-is. Relay deployment and Android installation remain owner-operated; Relay
  0.3.0 (300 s TTL) must be deployed before installing Android 0.3.0. The
  `.opencode/` working-tree changes are not part of the release.
- **Movement vs Follow Mode.** Physical movement publishing is validated. Follow
  Mode physical validation is **not** evidenced and remains pending.
- **Battery.** The 60-minute battery observation is not known to have been
  completed; `PR-03` remains open and no battery claim is made for the presence
  optimization.

### Other completed items

- **VA-07** — Relay state backup/rollback for the `635b5e1` migration:
  **completed** (retained as a standing procedure).
- **BG-04 / VA-01 / KB-04 / UC-02** — Phase 4.5E movement validation:
  **completed** (driving tests confirmed movement publishing; documentation
  conflict resolved). This covers movement publishing, not Follow Mode.
- **HP-01** — Frigate integration (live view, recent events, playback, error
  states): **implemented** (`EventDetailScreen`, `RecentEventsSection`,
  `EventFormat`).

### Android location and presence

- Movement-only publishing: initial valid publish, adaptive movement threshold
  (≤50 m accuracy rule; base 50 m map-active / 100 m background), 2 s minimum
  publish interval, retry-after-failure, independent presence heartbeat.
- Physical stationary test: publishing stops while presence heartbeats continue.
- Real driving tests: movement publishing confirmed. Follow Mode remains
  unvalidated on a physical device.
- Device presence (baseline build): Online → Offline → Online verified;
  ephemeral, independent of location.
- Presence optimization (released in v0.3.0): 60 s Wi-Fi/other, 120 s
  cellular, 30/60/120/240/300 s retry backoff, 300 s Relay/client TTL.
  Owner-reported UAT validation only (see notes above); released, not confirmed
  installed.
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

### v0.3.0 — Presence lifecycle, battery measurement and reliability

Owner priority: battery use and fatal user-facing errors. CI and broad telemetry
are **not** v0.3.0 priorities.

**Release note:** `v0.3.0` (published 2026-12-29, `versionCode 8`) packages the
presence cadence/TTL optimization, Android log redaction, and the existing
development `Dockerfile`/`compose.yaml` changes as-is. The items below remain
proposals/open and are not part of that release unless implemented separately.

- **Approved decisions (section 18):** Relay device lifecycle — `KB-01`
  (registration/presence separation; `TD-01`), `OBS-07` (`GET /health`, a
  lightweight health probe rather than telemetry).
- **Power/reliability:** `PR-03` (battery/radio measurement — **still pending**,
  including the 60-minute observation), `PR-01`, `PR-05`, `PR-07`, `PR-08`,
  `PR-10`, `PR-11`.
- **Bugs/validation:** `KB-01` (presence lifecycle; `TD-01`), `UC-01` (icon
  status), `VA-03` (cross-component test), `TD-08` (planning docs).
- **Observability:** targeted handling of fatal, user-facing errors only (no
  broad metrics pipeline; see section 9).
- **Polish:** `DF-01`, `DF-02`.
- **Deferred out of v0.3.0:** `VA-04` (CI), `OPS-01`, `OPS-02`, and
  `OBS-01`–`OBS-06` (broad telemetry).

### v0.3.1 — Android PROD self-update and two-state presence

- `HP-03` — PROD-only update check/prompt/Download and install/opt-in automatic
  updates; UAT isolated. Included in tagged `v0.3.1` source; no APK/GitHub
  Release published.
- `TD-01` — two-state presence (registered devices offline without fresh
  activity, including after restart), expired ephemeral entry cleanup, one SSE
  offline transition, and Android legacy unknown/missing handling as offline.
  Included in tagged `v0.3.1` source; no APK/GitHub Release published.

### v0.4.0 — Hardening and operations

- `TD-02` (TLS), `SEC-01` (internal CA), `TD-03` (R8), `TD-06` (device
  retirement), `VA-05` (release automation), `VA-06` (reproducible builds),
  `VA-04` (CI, when prioritized), `OPS-01`, `OPS-02`, `HP-02`,
  `DF-03`, `OBS-04`/`OBS-05`/`OBS-06`.
- `OBS-01`–`OBS-03` only if the owner approves a telemetry scope; broad
  telemetry is not a current priority.

### v0.5.0+ / future

- `HP-04a`, `HP-04b`, `HP-05a`, `HP-05b`, `HP-06`, `HP-07`, `HP-08`, `DF-04`,
  `DF-05a`/`DF-05b`/`DF-05c`, `FU-01`–`FU-04`, `PR-02`.

### Awaiting upstream

- `TD-04` (Go/netlink patch).

---

## 18. Approved product decisions — Relay device lifecycle

**Status: APPROVED** for `v0.3.0`. These decisions separate three independent
Relay responsibilities: device registration, device presence, and Relay health
monitoring. `KB-01`, `OBS-07`, and `TD-01` are implemented in the tagged
`v0.3.1` source (no GitHub Release/APK published yet).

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
open sub-question (section 19). The `KB-01` implementation preserves this
existing behavior: a nickname-only persistent record counts as registered.

### 18.2 Device presence (never creates devices)

- Presence heartbeats must never create devices.
- Only registered devices may update their presence.
- Unknown device IDs must receive HTTP `404`.
- Presence remains ephemeral.
- Expired presence entries must be cleaned up.
- Presence expiry must not delete registered devices.
- Android must handle a pre-registration presence `404` without treating it as a
  network failure or causing excessive retries.

**Current implementation (`KB-01` and `TD-01` in tagged `v0.3.1` source; no
GitHub Release/APK yet):**
`PUT /devices/{id}/presence` checks the persistent registry (`state.HasDevice`)
before touching the tracker and returns `404` (`{"error":"device not
registered"}`) for unknown IDs with no tracker or SSE side effects.
`GET /devices` lists only persistent-registry devices, so presence never adds
membership. Presence is two-state: a registered device with no fresh qualifying
activity is offline, including after a restart, and `Sweep` deletes expired
ephemeral tracker entries after emitting one offline transition without deleting
the registry or location. Server presence transitions are serialized with their
SSE publication so an expiry cannot overwrite a concurrent online revival.
Android's `HttpRelayClient` classifies only a presence `404` as pre-registration
(`RelayPresenceNotRegisteredException`); `RelayPublishSession` returns `404`
without success/failure events or lifecycle counters, and `PresenceHeartbeat`
keeps the healthy cadence (resetting retry backoff) without `onBeat`, `onMiss`,
or `onFailure`. Legacy `"unknown"`/missing presence is handled as offline, and
the UI shows only Online/Offline for presence while location freshness stays
separate. Other non-2xx responses remain failures with backoff. The fixes are not
yet committed, released, or deployed.

### 18.3 Relay health monitoring (independent of presence)

- Provide a read-only `GET /health`.
- Healthy: HTTP `200`, body `{"status":"ok"}`.
- Return HTTP `503` when a critical unhealthy condition is detectable.
- Health checks must not register devices, update presence, or generate SSE
  events.
- Suitable for Docker and Netdata.

**Current implementation (`OBS-07` in tagged `v0.3.1` source; no GitHub
Release/APK yet):**
`GET /health` is a read-only route. It returns `200 {"status":"ok"}` while the
relay is serving and `503 {"status":"unhealthy"}` once graceful shutdown has
begun (`Server.Close`, called from `http.Server.RegisterOnShutdown`). Shutdown
is the only unhealthy condition currently detectable; the probe reflects server
lifecycle state only and does not check storage/disk health, device presence,
registration, or network reachability. It never registers devices, updates
presence, or publishes SSE events. No Docker `HEALTHCHECK` or Compose
`healthcheck` was added (those files are unchanged). Included in tagged
`v0.3.1` source; no GitHub Release/APK, deployment, or installation yet.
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

- Tagged source release `v0.3.1` on `main` (no GitHub Release/APK published).
- GitHub Release `v0.3.0` metadata and assets.
- `dist/hearthlane-0.3.0/SOURCE.md`, `SHA256SUMS.txt`.
- Release commit `039ff12bfc5873949ddea2636660f5b9261822c4` and annotated tag
  `v0.3.0`.
- GitHub Release `v0.2.0` metadata and assets.
- `dist/hearthlane-0.2.0/SOURCE.md`, `SHA256SUMS.txt`.
- Deployment commit `635b5e11a18d6a4af081d7723b3a9a163d6ece40`.
- Repository commit history (branch `main`).
- Owner-provided UAT/release facts supplied for this reconciliation: UAT
  validation of the presence optimization over the local DNS/relay path (no
  observed Tailscale fallback), the last known UAT install (2026-10-19,
  `org.hearthlane.uat` `0.2.0-uat`/`versionCode 7`, SHA-256
  `1ba9b8bb42a66dadb75177a0ba24c240effa8b4255446da3eee4fe7a1f294e61`), and the
  absence of a completed 60-minute battery observation. These are **not**
  repository evidence and are not independently verified.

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
| `039ff12` | chore: release Hearthlane 0.3.0 |
| `f4b9c85` | chore: ignore dist/ build output |
| `3e82f23` | docs: add reconciled v0.3.0 backlog |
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

- `docs/BACKLOG.md` (initial reconciliation; later UAT/release reconciliation;
  `v0.3.0` release status and artifact metadata).
- `README.md` (`v0.3.0` release status and artifact metadata).
- `apps/android/app/build.gradle.kts` (`versionCode 8`, `versionName 0.3.0`).
- `apps/android/THIRD_PARTY_NOTICES.md` (release version heading `0.3.0`).
- Android and Relay source/tests included in the `v0.3.0` release
  (presence cadence/TTL, log redaction).
- `Dockerfile` and `compose.yaml` (existing working-tree development-environment
  diffs included as-is; not edited by the release preparation).

The `.opencode/` working-tree changes are not part of the `v0.3.0` release.
`AGENTS.md` was not modified by the release preparation.

---

## 22. v0.3.0 release (published)

- **Version metadata:** `versionName 0.3.0`, `versionCode 8`; UAT suffix
  `-uat` (`0.3.0-uat`).
- **Release identity:** annotated tag `v0.3.0` at commit
  `039ff12bfc5873949ddea2636660f5b9261822c4`; GitHub Release
  <https://github.com/usehearthlane/hearthlane/releases/tag/v0.3.0> published
  2026-12-29.
- **Release artifact:** `Hearthlane-0.3.0.apk` built from the tagged source,
  package `org.hearthlane`, `versionCode 8`, `versionName 0.3.0`, signed with
  the permanent PROD identity (APK Signature Scheme v2 verified), SHA-256
  `060c4625d5e765b068d8255d7a6bac831b40360e490e1612fd56475db58e5e9f`. The
  release also publishes `LICENSE`, `THIRD_PARTY_NOTICES.md`, `SOURCE.md`, and
  `SHA256SUMS.txt`.
- **Included application changes:** network-aware presence heartbeat (60 s
  Wi-Fi/other, 120 s cellular) with decoupled 30/60/120/240/300 s retry
  backoff; Relay/client presence offline TTL of 300 s; Android log redaction
  (no base URLs, error text, or exception messages in connection logs).
- **Included development-environment changes:** existing local `Dockerfile` and
  `compose.yaml` diffs, kept exactly as configured. Compose runtime validation
  (`docker compose config`/build/service launch) was unavailable in this
  workspace because Docker CLI and the sibling `../docker-ai-agents` path are
  unavailable; this is not recorded as a failure. Remote Compose alone was not
  treated as evidence that the owner's local workspace configuration is broken.
- **Unchanged:** location acquisition/publishing policy; Relay HTTP/SSE
  contract; PROD deployment.
- **Excluded:** `.opencode/` working-tree changes.
- **Deployment status:** publication is complete; no Relay deployment or Android
  installation was performed by the release process. Relay UAT/PROD deployment
  and Android app updates remain owner-operated. Relay 0.3.0 (300 s TTL) must be
  deployed before installing Android 0.3.0; PROD Relay remains on `v0.2.0`
  (90 s TTL).
- **Remaining steps:** owner-operated Relay deployment (300 s TTL) and Android
  app update. The last known UAT installation remains the 2026-10-19
  `0.2.0-uat` (`versionCode 7`) with SHA-256
  `1ba9b8bb42a66dadb75177a0ba24c240effa8b4255446da3eee4fe7a1f294e61`; the
  `v0.3.0` build is not assumed installed.

---

## 23. v0.3.0 validation record

- **Relay:** `go build ./...`, `go vet ./...`, and
  `go test -race -count=1 ./...` passed.
- **Android:** an initial full run stalled in
  `:core:relay:testDebugUnitTest` in
  `RelaySseClientTest.cancellation closes the stream and interrupts a blocked
  read` and hit its 3600 s execution timeout (exit 143). A focused rerun
  (`timeout 5m ./gradlew :core:relay:testDebugUnitTest --tests
  org.hearthlane.core.relay.RelaySseClientTest`) passed (exit 0) without source
  changes. The full Android validation
  (`./gradlew test lint :app:assembleDebug :app:assembleUatDebug`) then passed
  (exit 0), including `lint`, both debug assemblies, and
  `:app:verifyUatSigning`. One intermediate full run failed transiently at
  `:app:packageProdDebug`; re-running that task alone passed, and the subsequent
  full run completed successfully.
- **Compose runtime:** unavailable in this workspace (Docker CLI and sibling
  `../docker-ai-agents` path unavailable); not counted as a failure.
- **Signing:** `:app:verifyUatSigning` ran and passed; the UAT APK was verified
  as signed with the permanent UAT keystore.
- **Release artifact:** a clean checkout of tag `v0.3.0` built
  `:app:assembleProdRelease` with the configured PROD signing inputs. Package
  metadata confirmed `org.hearthlane`, `versionCode 8`, `versionName 0.3.0`;
  `apksigner verify` passed (APK Signature Scheme v2, signer certificate SHA-256
  `d64ab2b78b836bfbc1722b48b194081da5c9ee04fe81e21836aa613fb021a5a6`). APK
  SHA-256: `060c4625d5e765b068d8255d7a6bac831b40360e490e1612fd56475db58e5e9f`.
