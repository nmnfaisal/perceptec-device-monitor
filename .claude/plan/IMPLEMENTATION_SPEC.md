# Device Monitor: Implementation Spec

Build plan for Claude Code. Phase-wise, test-first. Infrastructure, not a graded deliverable. Behaviour is defined by docs/REQUIREMENTS.md; structure by docs/DESIGN.md; review and interview notes are in plan/REVIEW_NOTES.md. Each phase below reads on its own in plain words; the requirement IDs in brackets are traceability tags, and the legend resolves any of them without opening another file.

## Working agreement

- One phase per prompt. Claude Code implements only the current phase.
- Tests are written before implementation in every phase that lists tests.
- Claude Code does not run git. At the end of a phase it outputs the suggested commit message and the changed files. The developer reviews the diff, runs the tests (`./gradlew :shared:jvmTest`, or `./gradlew check` for all), runs against the simulator where needed, and commits manually.
- No code that does not trace to a requirement ID. Nothing out of scope: charts, past-session browser, login, cloud sync, installer.
- Module layout: one code module `shared` (packages ui, domain, device, store), plus the template's thin `desktopApp` launcher. No feature modules. Pure code and its tests live in commonMain/commonTest; sockets and SQLite live in jvmMain/jvmTest; the Compose UI is in commonMain.
- Test runs and fixtures use a fixed simulator seed for reproducibility; the app does not store the seed (it cannot read it over TCP).

## Dependencies

Locked: java.net sockets, SQLDelight + SQLite (sqlite-jdbc), manual constructor DI (no Koin), kotlinx-coroutines, kotlin.test. Logged in docs/DEPENDENCIES.md. No JSON library; events are typed columns.

## Requirement legend (plain meaning of each ID)

Connection
- FR-C1: discover devices at launch, retrying if unreachable; open connections on Start; the list is fixed for the session.
- FR-C2: behaves the same for 1 device and for 20.
- FR-C3: a dropped device reconnects on its own.
- FR-C4: each device's connection state is always visible.

Display
- FR-L1: each overview tile shows ID, type, latest value with unit, and status.
- FR-L2: detail shows connection state, the ID, type, unit and normal range, the current value, and the 30-second min, average and max.
- FR-L3: detail shows all the counters.
- FR-L4: the UI stays smooth at 20 devices times 50 values a second.

Recording
- FR-S1: Start records every value, status message and anomaly per device.
- FR-S2: Stop finalises the session in order and records its start and end time.
- FR-S3: a stored session reloads after an app restart.
- FR-S4: a crash-cut session is kept and marked incomplete.

Failure and integrity
- FR-F1: never crash on bad input.
- FR-F2: detect sequence gaps; each gapped seq counts as lost.
- FR-F3: count broken lines, out-of-range values, reconnects, restarts and missing values.
- FR-F4: no accepted value is dropped without being counted or recorded.
- FR-F5: a database open or write failure stops ACKing and shows a critical error.

Diagnostics
- FR-D1: a timestamped anomaly log is persisted with the session.
- FR-D2: an integrity summary is shown at Stop.

User interface
- FR-U1: the overview holds the Start and Stop control.
- FR-U2: before Start, devices are listed by ID only.
- FR-U3: the overview header shows recording time and a per-status device count.
- FR-U4: degraded and error states are shown, not hidden.
- FR-U5: a tile opens the detail screen; a back control returns to the overview.

Protocol
- PR-1: the socket is a byte stream; reassemble lines on the newline.
- PR-2: parse by line type and validate strictly; a value is one decimal; a status message keeps an embedded `;`.
- PR-3: a line that does not match is broken; count it, never crash; cap line length.
- PR-4: read the one discovery line, then the connection closes.
- PR-5: survive an empty, partial or unreachable discovery response.
- PR-6: on a gap, RESEND and keep consuming; the live display never waits.
- PR-7: hold the ACK at the last gap-free seq, never past a gap, and only up to what is durably saved; ACK every 250ms or 100 events.
- PR-8: a duplicate is any seq at or below the ACK watermark, or already received above it.
- PR-8a: after 3 RESEND attempts a second apart, or RESEND_UNAVAILABLE, write the seq missing and move on.
- PR-9: on reconnect resume from the device's next and dedup; the watermark starts at next-1 on a new boot or first connect, and is kept on a same-boot reconnect.
- PR-10: a restart is a changed boot id alone; treat it as a new run of the same device.
- PR-11: one connection per device; it refuses connections while down.
- PR-12: on buffer overflow, record the discarded range, mark missing only the seqs never received, and warn critically.
- PR-13: handle RESEND_UNAVAILABLE and PROTOCOL_ERROR without retry storms.
- PR-14: a value outside the HELLO min-max (inclusive) is out of range; record and count it.
- PR-15: show Silent when no new seq arrives within the per-device window; a retransmit does not reset it.
- PR-16: sustain about 1000 lines a second without unbounded memory or UI stalls.

## Test scope

Unit-tested, no network, no Compose: parser (all line forms); monitor (gaps, ACK watermark, dedup as watermark plus above-set, restart, out-of-range boundaries, lost and missing); store (round-trip, incomplete marking, reload); framing (partial and multi-line chunks, socket faked); the pure MonitorState-to-display mapper (staleness, 30s stats, empty "--"). Plus one integration test (Phase 3): a tiny in-process fake device that sends a few lines then drops, proving the gateway. No Compose UI tests.

## Phases

About 6 hours total. At the limit, stop and record what remains in README.md.

### Phase 0: Skeleton [20m]
Goal: a project that builds, runs an empty window, and runs its tests.
Build: delete template cruft (Greeting.kt, GreetingUtil.kt, the sample App and Platform files); confirm packages ui, domain, device, store in `shared`, with `desktopApp` holding `main()` and the window; lock and log dependencies. The git repo already exists, so do not run `git init`; make the first commit the requirements and design docs. Add one trivial domain test so the test task runs.
Done when: `./gradlew run` opens a window; `./gradlew :shared:jvmTest` runs. Plain `./gradlew test` does not run the `shared` module's JVM tests, so confirm the task graph on first run and record the exact command in the README.
Commit (manual): `chore: project skeleton and dependencies`.

### Phase 1: Models and parser [30m]
Goal: turn a raw line into a typed event, and never crash on a bad one.
Build: model types and a pure `LineParser` producing `Hello | Data | Status | Broken(raw)` that never throws. A data value must be one decimal (`-?\d+\.\d`); a status line's message is the remainder after the fifth `;`, so an embedded `;` is kept; line length is capped.
Tests first: valid D, S, HELLO; the broken `5l.2`; truncated; extra field; missing field; empty value; a value that is not one-decimal; a status whose message contains `;`; an over-long line.
Commit (manual): `feat(domain): line parser`.
Traces: PR-1, PR-2, PR-3, FR-F1.

### Phase 2: DeviceMonitor, the pure core [80m]
Goal: the brain that decides what is live, lost, missing, duplicate or a restart, and what to ACK, with no sockets and no clock of its own.
Build: a pure monitor per device, driven by its inputs. It consumes incoming events, `committed(bootId, seq)` callbacks from the writer, and `tick(now)` (time for retries and silence comes in as input, never read directly), and emits a snapshot, records to save, and ACK/RESEND. It tracks the watermark; detects gaps; dedups (anything at or below the watermark, or already in the bounded above-watermark set, bounded by the 3000 buffer); advances the ACK only after a `committed` callback confirms a seq is durably saved (save before ACK); sends RESEND at once; counts a gapped seq as lost on detection; writes a seq missing (with a reason) when unrecoverable; detects a restart by boot id alone and resets the watermark to next-1 for the new boot (next-1 on first connect, kept on a same-boot reconnect); shows the current value as the highest-seq reading of the current boot; treats the min-max as inclusive; and handles RESEND_UNAVAILABLE and PROTOCOL_ERROR without retry storms.
Tests first: clean stream; single gap then RESEND fill; gap left unfilled then written missing; duplicate after reconnect dropped (including one up to 3000 behind the newest); restart detected by boot id change alone; first connect with next>1 sets the watermark to next-1; a resent older value counted once without moving the current value; boundary at min and at max; out-of-range counted and flagged; status messages counted per level (INFO, WARN, ERROR); ACK never advances past an open gap; lost counted on gap detection even when later recovered; overflow marks missing only never-received seqs in the discarded range; open gaps become missing at Stop.
Commit (manual): `feat(domain): device monitor`.
Traces: PR-6, PR-7, PR-8, PR-8a, PR-10, PR-12, PR-13, PR-14, FR-F2, FR-F3, FR-F4.

### Phase 3: Gateway, framing, reconnect, silence [55m]
Goal: talk to the real sockets behind a clean interface, and survive drops and silence.
Build: a `DeviceGateway` interface in domain and a socket implementation in device. Discovery runs at launch to list devices by ID (connections open on Start), and the list is fixed for the session. Frame on the newline; write ACK and RESEND; reconnect to the same port with backoff 250ms doubling to 5s, reset only after the device holds Live for 5s; run a per-device silence timer sized to the HELLO rate (about 1s), reset only by a new seq; enter the Error state only when HELLO is missing or unreadable.
Tests first: the framing splitter fed partial and multi-line chunks; discovery-line parsing; one integration test with a tiny in-process fake device that sends a few lines then drops.
Commit (manual): `feat(device): gateway, framing, reconnect, silence`.
Traces: PR-1, PR-4, PR-5, PR-9, PR-11, PR-15, FR-C1, FR-C3.

### Phase 4: SQLite store [45m]
Goal: record every event durably so a session survives a restart and a crash leaves an honest, incomplete record.
Build: a SQLDelight schema with `session(id, started_at, ended_at, status)` and `event(..., kind, ..., detail, missing_reason)` indexed on (session_id, device_id, seq), where `kind` is data, status, broken, gap, disconnect, reconnect, restart, overflow or missing. The database lives at `~/.device-monitor/device-monitor.db`, in WAL mode with `synchronous=FULL`, and the path is printed on startup. Inserts are batched in one transaction per 250ms tick, and after each transaction the writer reports `committed(bootId, seq)` back to the monitor. Status goes running to complete, or to incomplete on the next launch if it was left running. The monitor decides which seqs are missing; missing rows carry a reason and overflow events carry their discarded range in `detail`.
Tests first: round-trip; reload; incomplete marking (a session left running becomes incomplete on next launch).
Commit (manual): `feat(store): sqlite session store`.
Traces: FR-S1, FR-S2, FR-S3, FR-S4, FR-D1.

### Phase 5: Controller and wiring [30m]
Goal: tie the devices, the monitor and the store into a session you can Start and Stop safely.
Build: a `SessionController` that combines device snapshots into `MonitorState`; a `SessionScope` created on Start and cancelled on Stop. The Stop order is close the sockets, mark open gaps missing, flush the writer, then set `ended_at` and complete last, so a crash mid-flush still leaves the session incomplete. A database open or write failure stops ACKing and shows a critical error. The ACK watermark advances only after the store commits (save before ACK). A window close triggers a clean Stop. Wiring is manual constructor injection in desktopApp, and each Start mints a new session.
Tests first: Start to Stop transitions with fake gateways; the Stop order; a DB write failure stops ACKing and surfaces a critical error; the terminal summary totals.
Commit (manual): `feat(domain): session controller and wiring`.
Traces: FR-S1, FR-S2, FR-D2, FR-F5, scale 1 and 20.

### Phase 6: UI [60m]
Goal: the two screens a technician uses, honest about what is live and what is not.
Build: an Overview of tiles keyed by DeviceId, each showing ID and type, status, and the current value de-emphasised with its age when not Live, "--" while Connecting or Reconnecting, and cleared on disconnect; a severity colour; the Start and Stop control; before Start the discovered devices listed by ID only; a header with recording time and a per-status device count; a tile opens the detail screen; and the terminal summary. The Detail screen has a back control to the overview; the current value; the 30-second min, average and max with a sample count and "--" when empty; the full counters (received, out-of-range, INFO, WARN, ERROR, broken, lost, reconnects, restarts, missing); an out-of-range badge; and a critical banner on buffer overflow.
Tests: the display-mapper unit test if not already added; no Compose tests.
Commit (manual): `feat(ui): overview and detail`.
Traces: FR-L1, FR-L2, FR-L3, FR-L4, FR-U1, FR-U2, FR-U3, FR-U4, FR-U5, PR-12.

### Phase 6.5: Architecture correction

Goal: fix data-integrity bugs found during review (D1–D10 in the architecture divergence report), then restructure to match DESIGN.md. No UI changes; no behaviour change beyond step (a).

#### Step a: Data-integrity fixes

Tests first (failing, then green):
- A disconnect produces an `EventRecord.Disconnect` with an arrival timestamp, stored as kind `disconnect`.
- A same-boot reconnect produces an `EventRecord.Reconnect`, increments the reconnect counter, and is stored as kind `reconnect`.
- Reconnects appear in the Stop summary and on the detail screen (counter > 0 after a reconnect).
- The Stop summary includes missing values finalised during stop (computed from the durable record, not from pre-stop snapshots).
- `EventRecord.Missing` carries an `arrivalTime`; the store writes a real timestamp (not 0).

Fixes:
- Add `EventRecord.Disconnect(arrivalTime: Long)` and `EventRecord.Reconnect(arrivalTime: Long, bootId: String)`.
- `DeviceMonitor.onHello` with same boot: emit a Reconnect record and increment `reconnectCount`.
- `SocketDeviceGateway`: emit a Disconnect record via `recordsCallback` when the socket drops.
- Add `arrivalTime: Long` to `EventRecord.Missing`; pass `now` from every call site.
- `SessionStore`: add insert paths for the two new event kinds.
- `SessionController.stop`: compute summary from the database after flush (matching DESIGN.md §5), not from pre-stop snapshots. Add `StoreWriter.loadSummary(sessionId)` or equivalent.

Done when: `./gradlew :shared:jvmTest` green.
Commit: `fix(domain): record disconnects and reconnects; timestamp missing events; fix summary`.
Traces: FR-S1, FR-F3, FR-D1, FR-D2.

#### Step b: Extract the two data sources

Tests: existing tests continue to pass. New tests confirm:
- `DeviceDataSource` emits `Connected(hello)`, `Line(parsed)`, `Disconnected` events.
- `SessionDataSource` round-trips events and sessions.

Fixes:
- `DeviceDataSource` interface in domain: `discover()`, `connect()` → emits a sealed `DeviceEvent` (Connected, Line, Disconnected). No monitors, no counters.
- `SessionDataSource` interface in domain: `startSession`, `insertEvents`, `completeSession`, `markIncomplete`, `loadSummary`.
- `SocketDeviceDataSource` extracted from `SocketDeviceGateway`: sockets, framing, parsing, reconnect backoff, sending commands. No monitor, no snapshot.
- `SqliteSessionDataSource` extracted from `SessionStore`: clean interface boundary, no generated types leak.

Done when: `./gradlew :shared:jvmTest` green. No behaviour change.
Commit: `refactor(data): extract DeviceDataSource and SessionDataSource`.
Traces: DR-4.

#### Step c: MonitoringRepositoryImpl

Tests first (with fake data sources):
- ACK advances only after commit returns.
- Same-boot reconnect: monitor state preserved, reconnect record emitted.
- Restart (new boot): open gaps finalised as missing, restart record emitted.
- Stop order: close data source → finalise gaps → flush → complete.
- Write failure: ACK stops, critical error surfaced, further records not flushed.

Fixes:
- `MonitoringRepository` interface in domain: `start`, `stop`, `state: StateFlow<MonitorState>`.
- `MonitoringRepositoryImpl` owns one `DeviceMonitor` per device. One coroutine per device owns its monitor (events, ticks, commits) — no locks. Bounded channel (~2000 events). Connects `DeviceDataSource` events to monitor inputs. Commits via `SessionDataSource`; calls `monitor.committed` on success. Exposes `StateFlow<MonitorState>`.
- Delete `SessionController`, `DeviceGateway` interface, `StoreWriter` interface.
- Migrate all `SessionControllerTest` cases.

Done when: `./gradlew :shared:jvmTest` green. No behaviour change.
Commit: `refactor(data): MonitoringRepositoryImpl replaces SessionController`.
Traces: DR-4, FR-F5.

#### Step d: AppViewModel

Tests first:
- Discovery state before Start.
- Start/Stop transitions update `AppUiState` correctly.
- Selected device navigation.
- Timer updates.
- Summary displayed after stop.
- `DisplayMapper` called (tile and detail displays produced).

Fixes:
- `AppUiState`: sealed hierarchy covering discovery, recording, and summary screens.
- `AppAction`: sealed interface (`Start`, `Stop`, `SelectDevice`, `Back`, `ViewDevices`, `Tick`).
- `AppViewModel`: owns discovery list, timer, summary, selected device; depends on `MonitoringRepository` only; maps to `AppUiState` using `DisplayMapper`.
- Composables receive `AppUiState` and emit `AppAction` only.
- `main.kt` reduced to wiring and window close.

Done when: `./gradlew :shared:jvmTest` green. No behaviour change.
Commit: `refactor(ui): AppViewModel owns screen state`.
Traces: DR-3, FR-U1–FR-U5.

#### Step e: Package moves

No logic changes. Only `package` declarations, `import` statements, and file locations.
- `domain`: models, `DeviceMonitor`, `MonitoringRepository` interface. No I/O imports.
- `data`: `MonitoringRepositoryImpl`, `DeviceDataSource` interface, `SessionDataSource` interface.
- `data.device` (jvmMain): `SocketDeviceDataSource`.
- `data.store` (jvmMain): `SqliteSessionDataSource`.
- `ui`: `AppViewModel`, `AppUiState`, `AppAction`, `DisplayMapper`, composables.
- Remove dead files (`DeviceGateway.kt`, `SessionController.kt`, `StoreWriter.kt`).

Done when: `./gradlew :shared:jvmTest` green. No runtime import of `java.net` or SQLite in `domain`.
Commit: `refactor: package moves and import fixes`.

### Phase 7: Hardening and docs [40m]
Goal: prove it under load and write the graded documents.
Build: run against `--devices 20 --seed <n>`, confirm the counters and states, and that the UI stays responsive without unbounded memory (PR-16). Write README (build and run, the database path, setup and why, limitations, next steps, time spent), UX.md (flows, and three screenshots: overview with 20 devices, detail, an error state), and AI.md (how AI was used, three to five prompt excerpts including one where it was wrong and how it was caught, how generated code was verified). Finalise DEPENDENCIES.md.
Commit (manual): `docs: README, UX, AI`.
Traces: PR-16, and the documentation deliverables.
