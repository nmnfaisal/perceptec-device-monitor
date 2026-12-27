---
name: device-protocol
description: Use whenever writing or reviewing code that touches the measurement-device TCP protocol — framing, parsing, sequence/ACK/RESEND, dedup, restart, overflow, reconnect, silence, severity, lost vs missing. Encodes the integrity rules that must never regress.
---

# Device protocol rules

The device is an untrusted external source. A change that breaks one of these is a defect regardless of tests passing.

- Framing: the socket is a byte stream. Reassemble lines on `\n`; one read may hold a partial line or several.
- Parsing never throws: an unparseable line is Broken and counted. No input crashes the app. A data value must match `-?\d+\.\d` (one decimal); a status line's message is the remainder after the fifth `;` (so an embedded `;` is kept); line length is capped; ranges in overflow and RESEND_UNAVAILABLE messages are parsed defensively and an unreadable range invents no missing rows.
- Save before ACK: write the event durably (as data or as a missing row) before advancing the ACK watermark. ACK makes the device delete the event, so ACKing before the write risks silent loss on a crash.
- Storage failure: if the database cannot be opened or a write fails, stop ACKing (nothing is durably saved) and show a critical error. The device buffer then fills and surfaces overflow rather than losing data silently.
- ACK watermark: hold ACK at the last gap-free seq. NEVER ACK past an unfilled gap. Cadence: every 250ms or 100 events, whichever first, up to the durably-written contiguous high.
- Gaps and lost: on a gap, keep the display live, RESEND immediately, and count each gapped seq as lost at detection, even if a resend later recovers it.
- Missing: a seq that will never arrive (retries exhausted, RESEND_UNAVAILABLE, overflow-discarded, orphaned by restart, or open at Stop) is written as a missing row with a reason before the watermark passes it. A missing seq's kind is unknown; count it as missing (assumption).
- Dedup: a duplicate is any seq at or below the ACK watermark, or already present in the bounded set of received-but-not-contiguous seqs above it. That set is bounded by the device's 3000-event buffer, so a reconnect replay cannot slip a duplicate past it. Drop duplicates before counting or recording.
- Restart: a changed boot id alone marks a restart (seq resetting to 1 is a consequence), same logical device, new run. Finalise open gaps as missing, reset dedup for the new boot, reset the watermark to next-1, record the boundary. The watermark also starts at next-1 on first connect and is kept across a same-boot reconnect.
- Silence: a per-device idle timer sized to HELLO rate (about 1s). Only a new seq resets it; a retransmit does not.
- Reconnect: backoff 250ms doubling to a 5s cap, reset to 250ms only after the device holds Live for 5s. Resume from the device's `next`, then dedup. The device list is fixed Start to Stop; reconnect to the same port.
- Out of range: outside HELLO min..max (inclusive) means record, count, and flag the current value on screen. Never drop.
- Buffer overflow: real data loss (e.g. `Events 1-250 discarded`). Record an overflow event with the discarded range; of that range mark as missing only the seqs never received, since some may already be saved; then advance the watermark. Show a prominent CRITICAL warning on both screens.
- Disconnect: when a connection drops, record a disconnect event with an arrival timestamp. This is an anomaly row in the store (kind `disconnect`), not only a state change.
- Reconnect (same boot): when HELLO arrives with the same boot id on a new connection, record a reconnect event with an arrival timestamp (kind `reconnect`) and increment the reconnect counter. The watermark and dedup state carry across a same-boot reconnect.
- Arrival timestamps: every event record, including missing-value records, carries an arrival timestamp. A missing row with `arrival_time = 0` is a defect.
- Error state: only when HELLO is missing or unreadable. Keep retrying on the same backoff.
- Never silent: every non-accepted value is counted or marked; every degraded state is visible.

## Severity (drives UI prominence; IEC 60601-1-8 consistency mindset)
- info: Connecting, Live.
- warning: Silent, Reconnecting.
- critical: buffer overflow or confirmed data loss.

## Required test fixtures (pure core, no sockets)
clean; single gap; gap unfilled then missing; duplicate after reconnect (up to 3000 behind); restart mid-stream; same-boot reconnect (reconnect record emitted, counter incremented); boundary == min and == max; out-of-range; disconnect recorded; all-20-misbehaving. Plus one integration test: a fake device that sends a few lines then drops.

## When reviewing
Trace each rule to code and test. Flag any path where a value is dropped uncounted, an ACK can pass a gap, an ACK precedes the durable write, a parse can throw, the dedup set is unbounded, a disconnect or reconnect is detected but not recorded, a missing record has no arrival timestamp, or the Stop summary is computed before Stop finalises.
