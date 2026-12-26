# Device Monitor — Technical Design

Companion to REQUIREMENTS.md (the what); this is the how. Essential performance: capture every accepted reading to the durable record, and clearly signal whenever the stream is compromised. Dependencies and their rationale are in DEPENDENCIES.md.

## 1. Modules and packages

One code module, `shared`, holds all logic as packages; `desktopApp` is the thin launcher the Compose Multiplatform template requires (it owns `main()` and the window). Packages in `shared`: `ui` (Compose screens, ViewModel, immutable state), `domain` (pure Kotlin: models and monitor logic, no I/O), `device` (protocol: discovery, connection, parser, behind `DeviceGateway`), `store` (SQLite persistence). Dependency direction: ui, device, store depend on domain; domain depends on nothing. Only `device` imports a socket API. (DR-1.)

## 2. Path of a value (socket to screen)

1. Discovery runs at launch, reads the one `DEVICES;...` line (device IDs and ports), and closes; the list is fixed for the session. Type and unit are unknown until Start connects and reads HELLO, so the pre-Start list shows IDs only.
2. Per device, a connection reads the byte stream; framing splits on newline (a read may hold a partial line or several).
3. A pure `LineParser` yields `Hello | Data | Status | Broken(raw)`; it never throws.
4. A pure `DeviceMonitor` (one per device) tracks the watermark, detects gaps, dedups, classifies out-of-range, detects restarts, updates counters, decides ACK/RESEND, and emits an immutable `DeviceSnapshot`.
5. Record first: accepted readings, status, and integrity events (including missing rows) are written to the store.
6. Then ACK: after each transaction the writer reports `committed(bootId, seq)` back to the monitor, and only then does the monitor advance the ACK watermark (save before ACK). The monitor stays pure: time enters as a `tick(now)` input for retries and silence, never read directly. RESEND is sent immediately on a gap, since it deletes nothing.
7. Snapshots flow up as `StateFlow`; a `SessionController` combines them into `MonitorState`; the ViewModel maps it to UI state; Compose renders. Every reading, event, and tile is bound to its `DeviceId`; on disconnect a tile is cleared, never left showing a stale number.

## 3. Threading

Structured concurrency. A `SessionScope` is created on Start and cancelled on Stop, tearing down every socket, reader, and writer. One blocking read coroutine per device on `Dispatchers.IO`, cancelled by closing the socket. Per-device confinement means the monitor's state needs no locks. The writer runs on its own single-threaded dispatcher behind a bounded queue of about 2000 events; when the queue is full the reader stops reading, which stops ACKs, which lets the device buffer fill, and an overflow there surfaces as a visible warning rather than a silent drop. The UI collects conflated `StateFlow`s: it samples the latest value while the record captures every event.

## 4. State

`MonitorState` is session status plus a `Map<DeviceId, DeviceSnapshot>`, all immutable. `DeviceSnapshot`: id, type, unit, connection state, severity, current value with its freshness, 30-second min/avg/max with sample count, and the counters (received, out-of-range, INFO/WARN/ERROR, broken, lost, reconnects, restarts, missing). The current value is the highest-seq data reading of the current boot, so a resent older value never overwrites it, and the 30-second window is by arrival time. The ViewModel exposes one `StateFlow<MonitorState>`; the UI is a pure function of it; intents are a small `Action` type. A pure mapper turns `MonitorState` into display values (staleness, the 30s stats, the empty "—" case) and is unit-tested. Silent keeps the last value de-emphasised with its age; Connecting and Reconnecting show no value ("--") because none is current; stats show "--" when the window holds no fresh samples. States move Connecting to Live, Live to and from Silent as the silence timer fires or new data arrives, Live or Silent to Reconnecting on a drop, back to Live on reconnect, and to Error only on a missing or unreadable HELLO. Silence is per device, derived from HELLO `rate`, and only a new seq resets the silence timer; a retransmit does not. The detail screen opens from a tile and a back control returns to the overview.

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

## 7. Decision records

DR-1: One code module (`shared`) with package boundaries, plus the template's thin `desktopApp` launcher, not a feature-module split. Context: a 6-hour task where reviewers want reasoning, not ceremony. Consequence: fast iteration, boundaries guarded by review, and a later module split is mechanical because `domain` is I/O-free.

DR-2: Pure protocol core behind `DeviceGateway`. The hard logic (gap, ACK, dedup, restart) is pure and synchronous, tested with synthetic streams and reproducible via a fixed simulator seed on test runs; sockets are a thin, replaceable adapter.

DR-3: MVVM with one immutable `StateFlow` and a small `Action` type, not full MVI. Conflation handles 20 high-rate streams cleanly; the replayable history MVI would add is already provided by the event store.
