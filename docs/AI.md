# AI usage

## How I worked with AI

I drove, AI executed. I wrote the requirements and design first, turned them into a
phased implementation spec, and gave Claude Code one phase per prompt. I reviewed every
diff, ran the tests and the simulator after each phase, and only then committed. The git
history is deliberately phase-wise and un-squashed, so each commit is one concern I can
defend line by line.

## Tools

Claude Code CLI, with the model chosen by task: Opus for planning, spec review and
architecture decisions, Sonnet for code generation where throughput mattered more than
depth. I used it for code, the UI iteration, the wire-log format, and these documents.

## The bar I held AI to

This app stands in for measurement-device software, so I did not accept happy-path code.
I held every phase to a safety bar drawn from medical-device thinking, as design
discipline rather than a compliance claim: never lose a reading without recording it,
make every degraded state visible instead of silent, and keep the protocol core pure and
traceable to a requirement and a test. The influences are explicit in DESIGN.md: IEC
62304's requirement-to-test traceability and its SOUP discipline for third-party
components, ISO 14971's habit of naming a hazard and adding a control, the never-silent
principle behind IEC 60601-1-8 alarm design, and the EU MDR Rule 11 context for software
that informs clinical decisions. None of this is implemented as compliance; it is the
reason I pushed back on AI output that was merely functional.

## Decisions I directed

These are the instructions that changed the work, with why and the result.

1. **Stop polishing the spec, start building.** Repeated review passes were finding
   smaller and smaller issues. I judged the spec good enough and moved to code, with the
   rule that any real gap found during the build becomes a committed spec change, not
   another review round.
2. **Generalise persistence into a repository.** I replaced a persistence-only
   controller with a `MonitoringRepository` that owns both the device data source and the
   session store, so there is one place that enforces save-before-ACK as a structural
   invariant. (`f7ddb03`)
3. **Log the wire, not conclusions.** I had the derived-event logger (GAP, LOST, SILENT)
   replaced with a verbatim transcript of exactly what was sent and received. This let me
   replay a run and prove the UI counters matched the stream.
4. **Fixed-height, legible tiles.** I directed a Material 3 restyle with fixed tile
   height and a consistent severity palette, so a tile does not resize when it gains an
   "out of range" or "reconnecting" line. (`be9d11b`)

## Where AI was wrong, and how I caught it

1. **MVVM specified, no ViewModel built.** DESIGN.md called for MVVM, but AI wired the
   screens straight to controller state. I caught it reviewing the package structure
   against the design, and had it introduce `AppViewModel`, a sealed `AppUiState` and an
   `AppAction` type, moving all state computation out of the composables. (`f7ddb03`)
2. **Disconnects unrecorded, reconnect counter stuck at 0.** Replaying the wire log
   against the UI counters, I saw `(disconnected)` lines that the domain was ignoring and
   a reconnect count that never moved. I added `Disconnect` and `Reconnect` event records
   (`f7ddb03`) and wired their emission in the data source (`67a5fe2`), then re-ran the
   replay to confirm the counts.


## How I verified AI output

1. **Unit tests on the pure core.** 100 tests across 10 suites. `DeviceMonitor` (26)
   covers gap detection, dedup up to the 3000-event buffer, restart mid-stream, overflow,
   out-of-range boundaries and silence. `MonitoringRepository` (11) covers save-before-ACK,
   a database failure stopping ACKs, and flush ordering at Stop.
2. **Running against the simulator** after every phase, at 1 and 20 devices, checking
   connection states, value updates, reconnect behaviour and the session summary.
3. **Wire-log replay.** I compared the raw transcript of every `D;`, `S;`, `ACK;` and
   `RESEND;` against the UI counters to prove nothing was silently dropped or
   double-counted.
4. **Structure against DESIGN.md.** After each major change I checked that domain has no
   I/O imports, the data sources sit behind interfaces, and the ViewModel depends only on
   the repository interface.