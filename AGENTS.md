# AGENTS.md

This file provides guidance to AI coding agents working in the Hearthlane
monorepo. Component-specific instructions are kept inside each project.

## Repository purpose

Hearthlane is a private platform for accessing personal data hosted on
infrastructure controlled by the user. This monorepo consolidates two
independently developed components under one history.

## Component boundaries

Keep the components independent. Do not introduce shared build coupling, shared
workflows that build both components for unrelated changes, or premature
abstractions between them.

| Component | Path | Type | Build entry point |
|---|---|---|---|
| Android application | `apps/android/` | Gradle / Kotlin | `apps/android/gradlew` |
| Location relay | `services/relay/` | Go module (`hearthlane-relay`) | `services/relay/go.mod` |

- Do not rename the Go module.
- Do not change Android application IDs, version codes, flavors, or signing
  configuration without explicit approval.
- Do not reorganize internal project code during migration work.
- Project-specific agent instructions live in `apps/android/AGENTS.md` and
  `services/relay/AGENTS.md` and take precedence within their project.

## Contracts

`contracts/relay/` is reserved for the shared Relay API contract (specification,
JSON examples, compatibility fixtures, documentation). It is intentionally not
populated yet. Agents may inspect and modify `contracts/relay/**`, but must not
introduce code generation or change the Relay API without explicit approval.

The Relay API is the only boundary between the Android application and the
relay. Contract compatibility must be preserved across both components:

- Never change the Relay HTTP contract (routes, request/response fields,
  status codes) without explicit approval and a documented justification.
- Any contract change must keep the Android client (`apps/android/`) compatible,
  or be documented as an agreed, deliberate breaking change.
- Before modifying a contract, validate the change against both the relay
  implementation and the Android client, and run the relay tests
  (`go test ./...`) plus the Android tests (`./gradlew test`).
- Never copy code between the two components; the contract is the boundary, not
  a shared library.

## Build and test commands

Run commands from each component's project root.

| Component | Command | Purpose |
|---|---|---|
| Android | `cd apps/android && ./gradlew test` | Unit tests |
| Android | `cd apps/android && ./gradlew lint` | Lint |
| Android | `cd apps/android && ./gradlew :app:assembleDebug` | Debug build |
| Android | `cd apps/android && ./gradlew :app:assembleUatDebug` | UAT build |
| Relay | `cd services/relay && go build ./...` | Build |
| Relay | `cd services/relay && go test ./...` | Tests |
| Relay | `cd services/relay && go test -race ./...` | Race tests |
| Relay | `cd services/relay && go vet ./...` | Vet |

Never build both components merely because they share a repository; changes to
one component must not require the other to be rebuilt.

## Development environment

A single unified development environment lives at the monorepo root:

- `Dockerfile` — based on the former Android environment (Java 21, Android
  SDK/NDK, Go 1.25, gomobile, OpenCode tooling). This is a superset of the
  former Relay environment.
- `compose.yaml` — development only; mounts the monorepo at `/workspace`.
- `.opencode/` — consolidated OpenCode configuration (private endpoints come
  from environment variables only).
- `.dockerignore`

Inside the container the monorepo is available at `/workspace`:

```text
/workspace/apps/android
/workspace/services/relay
```

The root `compose.yaml` is exclusively for development and is unrelated to the
Relay production deployment. Never deploy from it.

## Relay deployment

Relay production deployment files remain in `services/relay/deploy/`.

- Do not change Compose project name, container name, volume names, port
  mappings, environment variables, or persistent storage configuration without
  explicit approval.
- Do not run `docker compose up`, `docker compose down`, or
  `docker compose down -v`.
- Do not connect to Proxmox or any production host.
- Do not access, inspect, or modify production relay data or volumes.
- Production deployment migration is a separate, approved operation.

## Change policy for agents

- Never commit, stage, push, tag, or release without explicit user approval.
- Never rewrite history of the source repositories.
- Never create release tags automatically.
- Keep the Android pending working-tree changes unstaged unless explicitly
  asked otherwise.
- Android application installation and migration on physical devices requires
  explicit approval; never install or uninstall Android applications
  unilaterally.

## Privacy and secrets

- Never commit secrets, credentials, tokens, private keys, keystores, signing
  material, `.env` files, databases, or local device captures.
- Never commit local diagnostic captures, UAT backups/archives, or device logs
  (`artifacts/`, `hearthlane-*.log`, `hearthlane-*.txt`, `adb-logcat.txt`).
- Use environment variables or neutral configuration instead of hardcoded
  private endpoints.
- Do not print secret values, private endpoints, or private infrastructure
  coordinates in logs, reports, or commits.

## Language policy

All repository artifacts (code, comments, documentation, commit messages, test
names, release notes) are written in English. Conversational explanations to the
user are provided in Brazilian Portuguese unless requested otherwise.
