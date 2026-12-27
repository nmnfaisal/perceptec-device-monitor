# Device Monitor — Technical Design

Companion to REQUIREMENTS.md (the what); this is the how. Essential performance: capture every accepted reading to the durable record, and clearly signal whenever the stream is compromised. Dependencies and their rationale are in DEPENDENCIES.md.

## 1. Modules and packages

One code module, `shared`, holds all logic as packages; `desktopApp` owns `main()`, the window, and wiring only. Packages in `shared`: `ui` (composables that render `AppUiState` and send `AppAction`; `AppViewModel` owns all screen state and calls `DisplayMapper`), `domain` (pure Kotlin: models, `DeviceMonitor`, `MonitoringRepository` interface — no I/O), `data` (`MonitoringRepositoryImpl` is the single source of truth: owns one `DeviceMonitor` per device, connects both data sources, enforces save-before-ACK; `DeviceDataSource`: discovery, sockets, framing, parsing, reconnect backoff, commands — emits connected/line/disconnected events, no monitors, no counters; `SessionDataSource`: SQLite only, no generated types leak). Dependency direction: `ui` and `data` depend on `domain`; `domain` depends on nothing. Pure code in `commonMain`; socket and SQLite implementations in `jvmMain`. No DI framework. (DR-1, DR-4.)

## 2. Path of a value (socket to screen)

1. Discovery runs at launch, reads the one `DEVICES;...` line (device IDs and ports), and closes; the list is fixed for the session. Type and unit are unknown until Start connects and reads HELLO, so the pre-Start list shows IDs only.
2. Per device, `DeviceDataSource` reads the byte stream; framing splits on newline (a read may hold a partial line or several). It handles reconnect backoff and sends ACK/RESEND commands on behalf of the repository.
3. A pure `LineParser` yields `Hello | Data | Status | Broken(raw)`; it never throws.
4. `MonitoringRepositoryImpl` owns one pure `DeviceMonitor` per device. Each monitor tracks the watermark, detects gaps, dedups, classifies out-of-range, detects restarts and reconnects, updates counters, decides ACK/RESEND, and emits an immutable `DeviceSnapshot`. One coroutine per device owns its monitor (events, ticks, commits), so no locks.
5. Record first: accepted readings, status, and integrity events (including disconnects, reconnects, and missing rows with timestamps) are written to `SessionDataSource` through a bounded queue of about 2000 events.
6. Then ACK: after each commit the repository reports `committed(bootId, seq)` back to the monitor, and only then does the monitor advance the ACK watermark (save before ACK). The monitor stays pure: time enters as a `tick(now)` input for retries and silence, never read directly. RESEND is sent immediately on a gap, since it deletes nothing.
7. Snapshots flow up as `StateFlow`; `MonitoringRepositoryImpl` combines them into `MonitorState`; `AppViewModel` maps it to `AppUiState` via `DisplayMapper`; Compose renders `AppUiState` and sends `AppAction`. Every reading, event, and tile is bound to its `DeviceId`; on disconnect a tile is cleared, never left showing a stale number.

## 3. Threading

Structured concurrency. `MonitoringRepositoryImpl` creates a session scope on Start and cancels it on Stop, tearing down every socket, reader, and writer. `DeviceDataSource` runs one blocking read coroutine per device on `Dispatchers.IO`, cancelled by closing the socket. One coroutine per device in the repository owns its `DeviceMonitor` (events, ticks, commits), so the monitor's state needs no locks. A bounded channel of about 2000 events feeds the writer; when the channel is full the reader suspends, which stops ACKs, which lets the device buffer fill, and an overflow there surfaces as a visible warning rather than a silent drop. The UI collects conflated `StateFlow`s: it samples the latest value while the record captures every event.

## 4. State

`MonitorState` is session status plus a `Map<DeviceId, DeviceSnapshot>`, all immutable. `DeviceSnapshot`: id, type, unit, connection state, severity, current value with its freshness, 30-second min/avg/max with sample count, and the counters (received, out-of-range, INFO/WARN/ERROR, broken, lost, reconnects, restarts, missing). The current value is the highest-seq data reading of the current boot, so a resent older value never overwrites it, and the 30-second window is by arrival time. `MonitoringRepositoryImpl` exposes `StateFlow<MonitorState>`. `AppViewModel` owns all screen state (discovery, selected device, timer, summary), depends only on `MonitoringRepository`, and calls `DisplayMapper` to convert `MonitorState` into `AppUiState`. The UI is a pure function of `AppUiState`; intents are a small `AppAction` type. `DisplayMapper` turns `MonitorState` into display values (staleness, the 30s stats, the empty "—" case) and is unit-tested. Silent keeps the last value de-emphasised with its age; Connecting and Reconnecting show no value ("--") because none is current; stats show "--" when the window holds no fresh samples. States move Connecting to Live, Live to and from Silent as the silence timer fires or new data arrives, Live or Silent to Reconnecting on a drop, back to Live on reconnect, and to Error only on a missing or unreadable HELLO. Silence is per device, derived from HELLO `rate`, and only a new seq resets the silence timer; a retransmit does not. The detail screen opens from a tile and a back control returns to the overview.

## 5. Storage (SQLite via SQLDelight)

One SQLite database at `~/.device-monitor/device-monitor.db` (path printed on startup), in WAL mode so the UI can read while the writer writes. Two tables:

- `session(id, started_at, ended_at, status)`
- `event(session_id, device_id, boot_id, seq, arrival_ts, device_ts, kind, value, level, code, message, detail, missing_reason)`, indexed on `(session_id, device_id, seq)`. `kind` is one of data, status, broken, gap, disconnect, reconnect, restart, overflow, or missing; `detail` carries specifics such as an overflow's discarded range or a restart's boot id. The task requires disconnects and restarts to be stored and FR-D1 requires the anomaly log, so every anomaly is an event row, not only a counter.

Writes are batched: events accumulate in memory and commit in one transaction per 250ms tick (the trap to avoid is per-row autocommit). SQLite runs with `synchronous=FULL`, so a committed transaction survives power loss; at four commits a second the fsync cost is negligible, and this is what makes save-before-ACK a durability guarantee rather than only crash-safety. Incomplete marking: status is `running` at Start, `complete` at Stop; on launch any session still `running` is set `incomplete`. On Stop the order is: close the sockets, finalise open gaps as missing, flush the writer, then set `ended_at` and `complete` last, so a crash mid-flush still leaves the session incomplete. A crash loses only the uncommitted batch, which was never ACKed, so it is not silent loss. The Stop summary is a COUNT grouped over the session's events: received, lost, broken, out-of-range, overflow drops, reconnects, restarts, missing. SQLite is chosen to match the target stack; batched transactions sustain well over 1000 inserts/s, and storage stays behind the `store` interface so it is swappable.

## 6. Error handling

- Fail loud, never silent. Every degraded condition maps to a visible state (Connecting, Live, Silent, Reconnecting, or Error), a severity (info, warning, critical), or a counter.
- ACK watermark. Hold ACK at the last gap-free seq; never ACK past an unfilled gap, because ACK makes the device delete buffered events. Advance only to the seq durably written as data or as a missing row (save before ACK). Cadence: every 250ms or 100 events, whichever first.
- Gaps, lost, missing. On a gap, keep the display live, RESEND immediately, and count each gapped seq as lost at detection (even if a resend later recovers it). A seq that will never arrive (retries exhausted, RESEND_UNAVAILABLE, overflow-discarded, orphaned by restart, or open at Stop) is written as a missing row with a reason before the watermark passes it. Because seq is shared by data and status, a missing seq is an event of unknown kind (assumption).
- Dedup. Everything at or below the watermark is a duplicate (no memory needed); above it, a bounded set of received-but-not-contiguous seqs catches the rest. The set is bounded by the device's 3000-event buffer, so a reconnect replay of up to that size cannot slip a duplicate through.
- Restart. A changed boot id marks a restart (seq resetting to 1 is a consequence, not the trigger): same logical device, new run; finalise open gaps as missing, reset dedup for the new boot, and start the watermark at `next - 1`. The watermark also starts at `next - 1` on first connect, and is kept across a same-boot reconnect.
- Buffer overflow. A device BUFFER_OVERFLOW (for example `Events 1-250 discarded`) is real data loss. Record an overflow event with the discarded range in `detail`, and of that range mark as missing only the seqs never received, since some may already be saved as data; then the watermark can advance past them. Show a prominent critical warning on both screens.
- Reconnect. Backoff 250ms doubling to a 5s cap, reset to 250ms only after the device holds Live for 5s. On reconnect, resume from the device's `next`, then dedup. Connect once at Start; the device list is fixed Start to Stop; a dropped device reconnects to its own port. Error state only when HELLO is missing or unreadable, with retries continuing on the same backoff. Window close is a clean Stop; only a kill or crash leaves a session incomplete.
- Robust parsing. The parser cannot throw; malformed input is Broken and counted. A data value must match `-?\d+\.\d` (one decimal); line length is capped; in a status line the message is the remainder after the fifth `;`, so an embedded `;` is kept; ranges in BUFFER_OVERFLOW and RESEND_UNAVAILABLE are parsed defensively, and an unreadable range invents no missing rows.
- Storage failure. If the database cannot be opened or a write fails, stop ACKing (nothing is durably saved, so nothing may be confirmed) and show a critical error; the device buffer then fills and surfaces overflow rather than losing data silently.

## 7. Risk register

Hazards treated as design drivers (ISO 14971 mindset, not a compliance artifact);
each has a control and a test that proves it.

| Hazard | Control | Evidence |
|---|---|---|
| A wrong value trusted as current | Out-of-range flagged; value bound to DeviceId and cleared on disconnect; stale values dimmed with age | boundary and DisplayMapper staleness tests |
| A reading lost silently | Save-before-ACK; never ACK past a gap; lost and missing counted and recorded | DeviceMonitor gap/ACK tests; repository save-before-ACK test |
| Data loss on crash or power cut | WAL with synchronous=FULL; uncommitted batch never ACKed; session marked incomplete | store round-trip and incomplete-marking tests |
| One bad device stalls the rest | Per-device coroutine; bounded channel with back-pressure | 20-device run; back-pressure channel |

## 8. Decision records

DR-1: One code module (`shared`) with package boundaries, plus the template's thin `desktopApp` launcher, not a feature-module split. Context: a 6-hour task where reviewers want reasoning, not ceremony. Consequence: fast iteration, boundaries guarded by review, and a later module split is mechanical because `domain` is I/O-free.

DR-2: Pure protocol core behind `DeviceGateway`. The hard logic (gap, ACK, dedup, restart) is pure and synchronous, tested with synthetic streams and reproducible via a fixed simulator seed on test runs; sockets are a thin, replaceable adapter.

DR-3: MVVM with one immutable `StateFlow` and a small `Action` type, not full MVI. Conflation handles 20 high-rate streams cleanly; the replayable history MVI would add is already provided by the event store.

DR-4: Architecture correction (Phase 6.5). After Phase 6 the gateway owned the monitors (domain logic in the socket layer), SessionController did I/O orchestration from domain, there was no ViewModel, disconnect and reconnect events were unrecorded, and the record channel was unbounded. The code worked but broke the design's boundary rules. Fix: correct the data-integrity bugs first, then extract DeviceDataSource and SessionDataSource, make MonitoringRepositoryImpl the single source of truth (owns the monitors, enforces save-before-ACK, coroutine-per-device instead of locks, bounded ~2000 queue), and add AppViewModel. Consequence: domain is genuinely I/O-free and the code matches the design. No new modules, no DI framework.
