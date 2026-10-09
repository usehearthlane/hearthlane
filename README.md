# Hearthlane

**Your private way home.**

Hearthlane is a private platform for accessing personal data and resources
hosted on infrastructure controlled by the user. This repository is a monorepo
that consolidates the previously independent Android application and location
relay repositories.

## Monorepo layout

```text
hearthlane/
├── apps/
│   └── android/     # Android application (Gradle project root)
├── services/
│   └── relay/       # Location relay (Go module)
│       └── deploy/  # Relay production Docker/Compose files
├── contracts/       # Shared API contracts (reserved; not populated yet)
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
./gradlew test lint :app:assembleDebug :app:assembleUatDebug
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

## Relay deployment

The relay production deployment files are kept in place:

```text
services/relay/deploy/Dockerfile
services/relay/deploy/compose.yml
```

The existing deployment command is preserved:

```text
cd services/relay/deploy
docker compose up -d --build
```

Compose project and volume identities are intentionally unchanged during the
migration. Production deployment migration (if any) is a separate, explicit
operation and is not performed from this repository automatically.

## No automatic deployment

Creating or cloning this monorepo does not deploy anything. No CI/CD workflow
is defined yet. Building the Android application or the relay never triggers a
deployment, a release, or any interaction with production infrastructure.

## Contracts

`contracts/` is reserved for future shared API contracts. It is intentionally
empty at this stage; no code generation is introduced.

## License

See `apps/android/LICENSE`. License handling is unchanged by the migration.
