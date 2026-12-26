# Device Monitor

A Compose Desktop application that connects to up to 20 simulated TCP measurement devices, shows live readings, and records each session durably.

## Build and run

Requires JDK 21.

```bash
# Run the desktop app (opens the window)
./gradlew :desktopApp:run

# Run shared-module JVM tests
./gradlew :shared:jvmTest
```

**Note:** Plain `./gradlew test` does **not** pick up `shared`'s JVM tests. The `shared` module is a Kotlin Multiplatform module and its JVM test task is `:shared:jvmTest`, not `:shared:test`. Always use `./gradlew :shared:jvmTest` (or `./gradlew check` which includes it).

## Module layout

- **`desktopApp`** — Thin launcher: `main()` and the window. Depends on `shared`.
- **`shared`** — All application logic, organised by package:
  - `domain` — Pure Kotlin models and logic. No I/O.
  - `device` — TCP protocol: discovery, connection, parser, behind `DeviceGateway` (jvmMain).
  - `store` — SQLite persistence (jvmMain).
  - `ui` — Compose screens, ViewModel, immutable state.

## Database

The SQLite database is stored at `~/.device-monitor/device-monitor.db`. The path is printed on startup.

## Dependencies

See [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md) for the full list with versions and rationale. Manual constructor DI; no Koin, no JSON library.
