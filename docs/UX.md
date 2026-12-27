# UX Documentation

## Recording

![Device Monitor in action](recording.gif)

The recording above shows the full user flow: discovery, live monitoring with 12 devices, device detail drill-down, and session summary after stop.

## Screens and flows

### 1. Discovery (pre-start)

The app launches and immediately polls `localhost:7000` for the device list. While waiting, the screen shows "Discovering devices...". Once devices are found, a centered "Ready to record" view appears with a 2-column grid listing each device by ID and port. A green **Start recording** button appears in the top bar.

**Flow:** App launch &rarr; discovery poll &rarr; device list displayed &rarr; user clicks Start.

### 2. Overview (recording)

After Start, the screen switches to a tile grid showing all connected devices. Each tile is a fixed-height card (152dp) with:

- A **4dp left accent strip** colored by severity (green = live, amber = warning, red = critical, grey = idle).
- **Header row:** device ID, type (e.g. PRESSURE), and a status chip (Live, Silent, Reconnecting, Error, Connecting).
- **Value area:** the latest reading in large tabular-figure text with unit, or "--" when no data is available.
- **Foot row:** a badge (OUT OF RANGE or BUFFER OVERFLOW) or a footnote (e.g. "No data", "Reconnecting").

The **top bar** shows the brand, count pills (Live 9, Silent 1, etc.), a recording pill with elapsed time, and a Stop button. If a buffer overflow occurs, a red critical banner appears below the top bar.

**Flow:** Tile grid auto-updates at ~5 Hz &rarr; user clicks a tile to drill into detail &rarr; user clicks Stop to end the session.

### 3. Device detail

Clicking a tile opens the detail view for that device:

- **Back link** ("&larr; All devices") returns to the overview.
- **Header:** device ID, type, unit, and normal range, with a status chip.
- **Readout card:** the current value in large text, with an OUT OF RANGE badge when applicable (e.g. "OUT OF RANGE &middot; BELOW 92.0").
- **30-second stats:** four stat cards showing Min, Avg, Max, and Samples for the sliding window.
- **Counters since start:** a 2-column grid of all counters (Received, Out of Range, Lost, Missing, Broken, Reconnects, Restarts, INFO, WARN, ERROR) with values colored by severity.

The top bar still shows the recording pill and Stop button, so the user can stop from any screen.

### 4. Session summary (post-stop)

After stopping, a centered summary card appears with:

- **Title and metadata:** "Session summary", duration, device count, and end time.
- **3&times;3 stat grid:** Received, Out of Range, Lost, Missing, Broken, Restarts, INFO, WARN, ERROR. Values are colored by severity (orange for OOR/warnings, red for critical/errors).
- **Footer:** the database path and a note that every value was recorded before acknowledgement.
- **Actions:** "View devices" returns to the discovery list; "New session" starts a fresh recording.

## Error states

| State | Visual treatment |
|---|---|
| Silent (no data for ~1s) | Amber accent strip, "Silent" chip, "No data" footnote, value kept but dimmed |
| Reconnecting | Amber accent strip, "Reconnecting" chip, value shows "--", "Reconnecting" footnote |
| Error (bad HELLO) | Red accent strip, "Error" chip, value shows "--" |
| Out of range | Green accent (device is live), "OUT OF RANGE" badge in foot row |
| Buffer overflow | Red accent, "BUFFER OVERFLOW" badge in foot row, red critical banner across the top |
| Database failure | Red critical banner: "Database write failed" &mdash; ACKing stops to prevent silent data loss |

## Design principles

- **Screens are dumb renderers.** All display logic (formatting, severity, staleness, "--" rules) lives in `DisplayMapper`, a pure function that maps `MonitorState` to display-ready models. Screens consume these models without conditional logic.
- **Fixed-height tiles.** Every tile is 152dp regardless of content, so the grid stays stable as values and states change. The foot row is always reserved (24dp) whether it holds a badge, a footnote, or nothing.
- **Tabular figures.** All numeric readouts use `fontFeatureSettings = "tnum"` so digits don't shift as values change.
- **Clinical palette.** Muted, high-contrast colors inspired by medical device UI conventions. Severity colors are consistent across the accent strip, chips, badges, and counter values.
