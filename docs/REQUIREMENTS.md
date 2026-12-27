# Device Monitor — Requirements and Assumptions

A Compose Desktop app that connects to up to 20 simulated TCP measurement devices, shows live readings on two screens, records each session durably, and stays correct and visible when devices misbehave. This lists the requirements, the assumptions made where the brief is open, and the questions we would put to a customer. The how is in DESIGN.md.

In scope: the two screens, session recording that survives restarts with crash-cut sessions marked incomplete, and visible failure handling, for 1 and for 20 devices. Out of scope: other screens, login, cloud sync, an installer, charts.

## Requirements

**Discovery and connection**
- FR-C1: Discovery runs at app launch (retried if unreachable) to list the devices; Start then opens a connection per device. The device list is fixed for the session.
- FR-C2: Works unchanged for 1 to 20 devices.
- FR-C3: A dropped device reconnects automatically.
- FR-C4: Each device's connection state is always visible on the overview.

**Live display**
- FR-L1: Each overview tile shows the device ID, type, latest value with unit, and status.
- FR-L2: Detail shows the connection state; the device ID, type, unit, and normal range (min-max); the current value; and a 30-second min, average, and max.
- FR-L3: Detail shows all session counters: values received, out-of-range, INFO, WARN and ERROR message counts, broken lines, lost lines, reconnects, restarts, and missing values.
- FR-L4: The UI stays responsive at 20 devices times 50 values per second.

**Recording and persistence**
- FR-S1: Start records every accepted value, status message, and anomaly (disconnects and restarts included) per device.
- FR-S2: Stop finalises the session in order (close sockets, mark open gaps missing, flush, then set end time and status complete) and records its start and end time.
- FR-S3: A session reloads intact after an app restart.
- FR-S4: A crash-cut session is retained and marked incomplete.

**Failure handling and integrity**
- FR-F1: No crash on malformed, truncated, or unexpected input.
- FR-F2: Sequence gaps are detected; each gapped seq counts as lost.
- FR-F3: Broken lines, out-of-range values, reconnects, restarts, and missing values are counted.
- FR-F4: No accepted value is discarded without being counted or recorded.
- FR-F5: A database open or write failure stops ACKing and is shown as a critical error.

**Diagnostics**
- FR-D1: A timestamped event log is persisted with the session, covering broken lines, gaps, disconnects, reconnects, restarts, overflow, and missing values, not only counters. Every event row carries an arrival timestamp, including missing-value records.
- FR-D2: A per-session integrity summary at Stop: received, lost, broken, out-of-range, overflow drops, reconnects, restarts, missing. The summary reflects the final count after the Stop sequence completes, including values finalised as missing during shutdown.

**User interface**
- FR-U1: The overview holds the session Start and Stop control.
- FR-U2: Before Start, the overview lists the discovered devices by ID only (type, unit, and status need a device connection).
- FR-U3: The overview header shows the recording time and a per-status device count.
- FR-U4: Degraded and error states are shown, not hidden (empty, loading, and error states if time allows).
- FR-U5: A tile opens the device detail screen, and a back control returns to the overview.

**Protocol (behaviour on the wire)**
- PR-1: Treat the socket as a byte stream; reassemble lines on newline.
- PR-2: Parse by line type (HELLO, D, S); validate strictly; a data value matches `-?\d+\.\d` (one decimal); in a status line the message keeps an embedded `;` (split with a field limit).
- PR-3: A line that does not match exactly is broken: count it, never crash. Cap line length defensively.
- PR-4: Read the one discovery line, then expect the connection to close.
- PR-5: Survive an empty, partial, or unreachable discovery response.
- PR-6: On a gap, RESEND the missing range and keep consuming; the live display never waits.
- PR-7: Hold the ACK watermark at the last gap-free seq; never ACK past a gap; advance only to what is durably written (data or missing). Cadence: every 250ms or 100 events, whichever first.
- PR-8: Dedup by (bootId, seq): a duplicate is any seq at or below the watermark, or already received above it.
- PR-8a: Bound the backfill; after 3 RESEND attempts (1 second apart) or RESEND_UNAVAILABLE, write the seq as missing and advance.
- PR-9: On reconnect, resume from the device's `next`, then dedup. The ACK watermark starts at `next - 1` on a new boot or first connect, and is kept across a same-boot reconnect.
- PR-10: Detect a restart by a changed boot id alone (seq resetting to 1 is a consequence); treat it as a new run of the same device.
- PR-11: One connection per device; the device refuses connections while down.
- PR-12: On BUFFER_OVERFLOW, record the overflow with its discarded range; of that range mark as missing only the seqs never received; show a critical warning. Parse the range defensively; an unreadable range invents no missing rows.
- PR-13: Handle RESEND_UNAVAILABLE and PROTOCOL_ERROR without retry storms.
- PR-14: Classify a value outside HELLO min..max (inclusive) as out-of-range; record and count it.
- PR-15: Flag Silent when no new seq arrives within the per-device window; a retransmit does not reset it.
- PR-16: Sustain about 1000 lines per second without unbounded memory or UI stalls.

## Assumptions (with reasons)

- ACK cadence: every 250ms or 100 events, whichever first, and only up to durably-written seqs. Reason: keeps the device buffer well clear of overflow and the ACK promise honest, without chatter.
- Lost line: a seq that did not arrive when expected, counted even if a resend later recovers it. Reason: the brief counts lost lines but does not define them; this measures wire hiccups.
- Missing value: a seq that will never arrive (retries exhausted, RESEND_UNAVAILABLE, overflow, restart, or Stop), stored with a reason. A missing seq's kind is unknown, so it is counted as missing. Reason: the brief forbids silent loss but does not define missing.
- Dedup window: bounded by the device's 3000-event buffer, since a reconnect can resend up to that. Reason: a smaller fixed window could re-accept a real duplicate.
- Current value: the highest-seq data reading of the current boot; a resent older value is recorded and counted once but never moves the displayed value backward. Reason: out-of-order resends must not rewind the display.
- Replayed events: unconfirmed events a device replays from an earlier session are recorded in the new session. Reason: the new session records what it actually receives.
- Out-of-range boundary: min and max inclusive. Reason: the brief gives a range, not boundary handling.
- Silence: Silent after about 1 second (roughly 50 missed readings) with no new seq. Reason: above normal jitter, below the device's ~2 second retransmit.
- RESEND retries: 3 attempts, 1 second apart, then the seq is marked missing. Reason: bounded, and well inside the device's buffer window.
- Reconnect backoff: 250ms doubling to a 5s cap, reset only after 5 seconds of staying Live. Reason: avoids a flapping device resetting the backoff.
- Restart identity: a restarted device is the same logical device, new run, tagged by boot id. Reason: keeps the overview stable.
- Window close: treated as a clean Stop; only a kill or crash marks a session incomplete. Reason: a deliberate close is not a failure.
- Storage: one SQLite database at `~/.device-monitor/device-monitor.db`, batched transactions, WAL with `synchronous=FULL`, path printed on startup. Reason: survives restarts and power loss (so save-before-ACK holds), stays out of the repo, matches the target stack.
- Dependency injection: manual constructor injection, no framework. Reason: the app is small; fewer dependencies to justify.

## Known limitation

Events the device sent but we never received immediately before a restart cannot be detected: the device's unconfirmed copy is gone with the restart and we never saw those seqs, so no signal remains. We note this rather than pretend to count it.

## Questions we would confirm with a customer (non-blocking)

Each has a working assumption above and does not block the build.
- Should a BUFFER_OVERFLOW be a prominent operator alarm or only a counter? (assumed alarm)
- Is a restarted device the same logical device or a new one? (assumed same device, new run)
- What storage durability is required on a hard crash? (assumed committed data survives, uncommitted data is never ACKed)
- Should the 30-second window use wall-clock or device time? (assumed wall-clock)
