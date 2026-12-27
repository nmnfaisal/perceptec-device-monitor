# Dependencies and tech stack

Every library and runtime, with its purpose and failure stance (IEC 62304 SOUP mindset, as design discipline, not compliance implemented here). The set is kept minimal.

| Dependency | Version | Purpose | Failure stance |
|---|---|---|---|
| JDK | 21 | Runtime and compile target | Platform. Required by the simulator and the app. |
| Kotlin | 2.5.0 | Language | Platform. |
| Gradle (Kotlin DSL) | 8.x | Build | Build-time only. |
| Compose Multiplatform (Desktop) | 1.13.0 | UI framework | UI only. A failure is a rendering fault, not a data fault; the record is independent of the UI. |
| Compose Material 3 | 1.13.0 | Design system components | UI only. Buttons, cards, theming. |
| kotlinx-coroutines | 1.11.0 | Concurrency | Structured and session-scoped; cancellation is the teardown path. |
| kotlinx-coroutines-swing | 1.11.0 | Swing EDT dispatcher for Compose Desktop | UI thread integration only. |
| java.net sockets (JDK) | 21 | TCP transport, behind `DeviceDataSource` | All failures become connection-state changes and reconnect. Cancellation by closing the socket. Zero extra dependency. |
| SQLDelight | 2.0.2 | Typed SQL for the session store | Generated, type-checked queries; the schema is versioned. Failures are contained in the data layer. |
| SQLite JDBC driver (sqlite-jdbc) | 3.47.1.0 | Embedded database engine on the JVM | Single-file database, WAL mode, synchronous=FULL. A crash loses only the uncommitted batch, which was never ACKed. |
| kotlin.test + JUnit | 2.5.0 | Unit tests | Test-only. |
| kotlinx-coroutines-test | 1.11.0 | Virtual-time tests for reconnect and silence timing | Test-only. |

## Notes

- Dependency injection is manual constructor injection, no framework. The object graph is small (4 real objects), so fewer SOUP items.
- The database lives at `~/.device-monitor/device-monitor.db`; the path is printed on startup and noted in the README.
- No JSON serialization library is needed; events are stored as typed columns in SQLite.
- Rationale for a minimal set: fewer SOUP items and less to fail, which is the right instinct for measurement-device software.
