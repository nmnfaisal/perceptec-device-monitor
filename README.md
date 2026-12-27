# Device Monitor

A Compose Desktop application that connects to up to 20 simulated TCP measurement devices, shows live readings, and records each session durably to SQLite.

![Device Monitor recording](docs/recording.gif)

## Build and run

Requires **JDK 21**.

```bash
# 1. Start the simulator (provided jar)
java -jar device-monitor-task-main/device-sim.jar

# 2. Run the desktop app (opens the window)
./gradlew :desktopApp:run

# 3. Run all tests
./gradlew :shared:jvmTest
```

> **Note:** Plain `./gradlew test` does **not** pick up `shared`'s JVM tests. The `shared` module is a Kotlin Multiplatform module and its JVM test task is `:shared:jvmTest`, not `:shared:test`. Use `./gradlew :shared:jvmTest` (or `./gradlew check` which includes it).

### Wire logging

The app prints a verbatim transcript of every TCP message sent and received. To filter to a single device or control ANSI color output:

```bash
# Filter to one device
LOG_DEVICE=DEV-02 ./gradlew :desktopApp:run

# Force color (useful in IntelliJ)
LOG_COLOR=always ./gradlew :desktopApp:run

# Disable color (clean for log files)
./gradlew :desktopApp:run 2>&1 | tee run.log   # LOG_COLOR=auto detects non-TTY
```

## Architecture

### Data flow

The app follows **MVVM with unidirectional data flow**. Data enters from TCP sockets at the bottom, flows up through pure domain logic, and reaches the UI as immutable state. User intent flows back down as sealed `AppAction` types.

```
┌─────────────────────────────────────────────────────────────────────┐
│  UI Layer (Compose Desktop)                                         │
│                                                                     │
│  OverviewScreen ◄──── AppUiState (sealed) ◄──── AppViewModel        │
│  DetailScreen        Discovering │               ▲  │               │
│                      Recording   │               │  │               │
│                      SessionComplete             │  ▼               │
│                                          AppAction (sealed)         │
│                                          Start │ Stop │ Select │ …  │
└──────────────────────────────────┬──────────────────────────────────┘
                                   │ observes StateFlow<MonitorState>
                                   │
┌──────────────────────────────────┼──────────────────────────────────┐
│  Domain Layer (pure Kotlin, zero I/O imports)                       │
│                                  │                                  │
│  MonitoringRepository (interface)│                                  │
│                                  │                                  │
│  DeviceMonitor ─── pure state machine                               │
│  gap detection, dedup, ACK watermark, silence, restart              │
│                                                                     │
│  Models: DeviceId, EventRecord, MonitorState, ParsedLine, ...       │
│  Parsers: LineParser, DiscoveryParser (never throw)                 │
└──────────────────────────────────┬──────────────────────────────────┘
                                   │ implements
                                   │
┌──────────────────────────────────┼──────────────────────────────────┐
│  Data Layer (I/O behind domain interfaces)                          │
│                                  │                                  │
│  MonitoringRepositoryImpl ───────┤                                  │
│    │                             │                                  │
│    ├── DeviceDataSource ──► SocketDeviceDataSource (TCP/reconnect)  │
│    │     DeviceEvent ──► Connected │ Line │ Disconnected            │
│    │                                                                │
│    ├── SessionDataSource ──► SqliteSessionDataSource (SQLDelight)   │
│    │     save-before-ACK: write ──► then ACK                        │
│    │                                                                │
│    └── 250ms flush loop ──► bounded channel (2000 records)          │
└─────────────────────────────────────────────────────────────────────┘
```

### Dependency rule

```
  ui ──────► domain ◄────── data
             (owns interfaces)

  domain defines:  MonitoringRepository, DeviceDataSource, SessionDataSource
  data implements: MonitoringRepositoryImpl, SocketDeviceDataSource, SqliteSessionDataSource
  ui depends on:   domain interfaces only (never imports data layer)
  domain imports:  zero I/O — no java.net, no SQLite, no coroutine dispatchers
```

### Concurrency model

```
                        ┌─────────────────┐
   TCP socket ────────► │  Actor (DEV-01) │──── owns its DeviceMonitor instance
                        │  Channel<Msg>   │──── Event │ Tick │ Commit │ Stop
                        └────────┬────────┘
                                 │ EventRecord
                                 ▼
                        ┌─────────────────┐
   TCP socket ────────► │  Actor (DEV-02) │     Bounded Channel
                        └────────┬────────┘     (2000 records)
                                 │                    │
                                 ▼                    ▼
                        ┌─────────────────────────────────┐
                        │  Flush loop (250ms)              │
                        │  drain ──► insertEvents ──► ACK  │
                        └─────────────────────────────────┘
```

- **One coroutine per device** owns its `DeviceMonitor` instance (actor model)
- **No shared mutable state** on the hot path — no locks, no `synchronized`
- **Bounded channel** (2000 records) between actors and the flush loop provides backpressure
- State published via `MutableStateFlow<Map<DeviceId, DeviceSnapshot>>` — atomic, lock-free

### Package layout

```
desktopApp/            main(), Window, AppConfig, DI wiring
shared/
  domain/              Pure Kotlin — models, DeviceMonitor, interfaces, parsers
  data/                MonitoringRepositoryImpl, DeviceDataSource, SessionDataSource
    device/            SocketDeviceDataSource (TCP, reconnect backoff)
    store/             SessionStore (SQLDelight), SqliteSessionDataSource
  ui/                  AppViewModel, AppUiState, AppAction, DisplayMapper, Compose screens
  diagnostics/         ConsoleEventLog (ANSI color, device filter)
```

### Key design decisions

- **Save before ACK.** Every value is written to SQLite before the ACK watermark advances. ACKing tells the device to delete its buffer copy, so a crash after ACK but before write would silently lose data.
- **Pure core.** `DeviceMonitor` is a pure state machine with no I/O. All socket and database work lives behind interfaces (`DeviceDataSource`, `SessionDataSource`). This makes the core testable with fake collaborators and no threads.
- **Manual constructor DI.** The object graph is small (4 real objects). No Koin, no service locator.
- **Fixed device list.** The set of devices is locked from Start to Stop. Reconnect goes to the same port; no dynamic discovery mid-session.

## Database

SQLite database at `~/.device-monitor/device-monitor.db` (printed on startup).

- **WAL mode**, `synchronous=FULL` for durability.
- Schema: `sessions` (id, started, ended, status) and `events` (session, device, boot, seq, type, timestamp, value, unit, level, code, message, reason).
- Sessions start as `running` and move to `complete` on clean stop or `incomplete` on next launch (crash recovery).

## Testing

100 tests across 10 suites covering:

| Suite | Count | What it verifies |
|---|---|---|
| DeviceMonitorTest | 26 | Gap detection, dedup, restart, overflow, out-of-range, silence, watermark |
| DisplayMapperTest | 19 | Value formatting, severity, staleness, foot notes, OOR detail, header time |
| LineParserTest | 16 | Every wire format variant, broken lines, edge cases |
| MonitoringRepositoryTest | 11 | Save-before-ACK, DB failure stops ACKing, flush order, summary totals |
| AppViewModelTest | 10 | State transitions, action dispatch, UI state mapping |
| DiscoveryParserTest | 7 | Discovery response parsing |
| SessionStoreTest | 4 | Insert, complete, markIncomplete, schema |
| DeviceIdTest | 3 | Equality, comparison |
| SessionDataSourceTest | 2 | DataSource wrapper |
| DeviceDataSourceTest | 2 | Integration: fake device sends lines then drops |

## Limitations

- **No historical session browser.** The database stores every session but the UI shows only the current one.
- **Loss just before a restart is undetectable.** If events are lost in transit and the device restarts before the gap is seen, the app cannot know those seqs existed. A protocol limit, not a bug.
- **The 30-second window uses arrival time.** A late resend counts as recent, so a recovered value can nudge the window stats. Device-time bucketing would remove it.
- **Overflow and restart are lightly exercised.** Both paths have tests and fixtures but were not driven hard against the live simulator in the time box.
- **Single-machine.** The app and simulator must run on the same host (localhost).
- **No data export.** Recorded sessions can be queried with any SQLite client but there is no built-in export.

## Next steps

If this were carried forward beyond the take-home:

1. **SLF4J + Logback** for structured, leveled logging with file rotation.
2. **Session history screen** to browse and compare past recordings.
3. **Configurable connection** (host/port from a settings file or CLI).
4. **Sparkline or mini-chart** in the detail view for the 30-second window.
5. **Integration test harness** that starts the simulator programmatically and asserts end-to-end counters.

## Time spent

About 5 hours across three sittings, split roughly evenly: one on requirements and
design, one on guiding and evaluating the AI-generated code, and one on the
implementation, tests and documentation the brief asks for. Reviewing AI output and
tightening the spec took as much time as writing code, since that is where the
integrity decisions were made.

## Dependencies

See [docs/DEPENDENCIES.md](docs/DEPENDENCIES.md) for the full list with versions and rationale.
