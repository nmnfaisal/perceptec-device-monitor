package com.noman.device_monitor.data

import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceCommand
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.EventRecord
import com.noman.device_monitor.domain.model.ParsedLine
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class MonitoringRepositoryTest {

    private val dev1 = DeviceId("DEV-01")
    private val dev2 = DeviceId("DEV-02")
    private val devices = listOf(
        DeviceInfo(dev1, "localhost", 7001),
        DeviceInfo(dev2, "localhost", 7002),
    )

    private val hello1 = ParsedLine.Hello(
        id = dev1, type = "TEMP", unit = "C", rate = 50,
        min = 0.0, max = 100.0, boot = "AAAA", next = 1, buffer = 3000,
    )
    private val hello2 = ParsedLine.Hello(
        id = dev2, type = "PRESSURE", unit = "kPa", rate = 50,
        min = 40.0, max = 60.0, boot = "BBBB", next = 1, buffer = 3000,
    )

    private fun TestScope.createRepository(
        ds: FakeDeviceDataSource = FakeDeviceDataSource(),
        store: FakeSessionDataSource = FakeSessionDataSource(),
    ): Triple<MonitoringRepositoryImpl, FakeDeviceDataSource, FakeSessionDataSource> {
        val repo = MonitoringRepositoryImpl(ds, store, this, clock = { testScheduler.currentTime })
        return Triple(repo, ds, store)
    }

    @Test
    fun `start creates session and stop completes it`() = runTest {
        val (repo, ds, store) = createRepository()

        repo.start(devices)
        runCurrent()
        assertTrue(repo.state.value.isRunning)
        assertTrue(store.callLog.any { it == "startSession" })
        assertTrue(ds.callLog.any { it == "startAll" })

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()

        repo.stop()
        assertFalse(repo.state.value.isRunning)
        assertTrue(store.callLog.any { it == "completeSession" })
    }

    @Test
    fun `stop order is datasource-stop then flush then complete`() = runTest {
        val (repo, ds, store) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()

        repo.stop()

        val dsStopIdx = ds.callLog.indexOf("stop")
        assertTrue(dsStopIdx >= 0, "deviceDataSource.stop must be called")

        val flushIdx = store.callLog.indexOfLast { it.startsWith("insertEvents") }
        val completeIdx = store.callLog.indexOf("completeSession")

        assertTrue(completeIdx >= 0, "completeSession must be called")
        if (flushIdx >= 0) {
            assertTrue(completeIdx > flushIdx, "completeSession must come after flush")
        }
    }

    @Test
    fun `failure during flush leaves session not completed`() = runTest {
        val (repo, ds, store) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()

        store.failOnInsert = true
        repo.stop()

        assertFalse(store.callLog.contains("completeSession"),
            "completeSession must NOT be called when flush fails")
    }

    @Test
    fun `DB write failure stops ACKing and surfaces critical error`() = runTest {
        val (repo, ds, store) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()

        store.failOnInsert = true

        advanceTimeBy(300)
        runCurrent()

        assertNotNull(repo.state.value.criticalError, "Critical error must be surfaced")

        store.failOnInsert = false
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(2, 1020, 26.0), testScheduler.currentTime
        ))
        runCurrent()

        advanceTimeBy(300)
        runCurrent()

        val ackCommands = ds.sentCommands.flatMap { it.second }
            .filterIsInstance<DeviceCommand.Ack>()
        assertTrue(ackCommands.isEmpty(), "No ACK commands after DB failure — ACK must stop")

        repo.stop()
    }

    @Test
    fun `terminal summary totals are correct across devices`() = runTest {
        val (repo, ds, _) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        ds.simulateEvent(dev2, DeviceEvent.Connected(hello2))
        runCurrent()

        for (i in 1L..10L) {
            ds.simulateEvent(dev1, DeviceEvent.Line(
                ParsedLine.Data(i, 1000 + i * 20, 25.0 + i), testScheduler.currentTime
            ))
        }
        for (i in 1L..20L) {
            ds.simulateEvent(dev2, DeviceEvent.Line(
                ParsedLine.Data(i, 1000 + i * 20, 50.0), testScheduler.currentTime
            ))
        }
        runCurrent()

        val summary = repo.stop()

        assertEquals(30, summary.received)
    }

    @Test
    fun `summary includes missing values finalised during stop`() = runTest {
        val (repo, ds, _) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(3, 1040, 27.0), testScheduler.currentTime
        ))
        runCurrent()

        val summary = repo.stop()

        assertEquals(1, summary.missing, "Summary must reflect missing values finalised during stop")
    }

    @Test
    fun `summary includes reconnects`() = runTest {
        val (repo, ds, _) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(
            ParsedLine.Hello(
            id = dev1, type = "TEMP", unit = "C", rate = 50,
            min = 0.0, max = 100.0, boot = "AAAA", next = 2, buffer = 3000,
        )))
        runCurrent()

        val summary = repo.stop()

        assertEquals(1, summary.reconnects)
    }

    @Test
    fun `ACK advances only after commit returns`() = runTest {
        val (repo, ds, _) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()

        val acksBeforeFlush = ds.sentCommands.flatMap { it.second }
            .filterIsInstance<DeviceCommand.Ack>()
        assertTrue(acksBeforeFlush.isEmpty(), "No ACK before commit")

        advanceTimeBy(300)
        runCurrent()

        advanceTimeBy(300)
        runCurrent()

        val acksAfterFlush = ds.sentCommands.flatMap { it.second }
            .filterIsInstance<DeviceCommand.Ack>()
        assertTrue(acksAfterFlush.isNotEmpty(), "ACK must appear after commit")
        assertEquals(1L, acksAfterFlush.last().seq)

        repo.stop()
    }

    @Test
    fun `same-boot reconnect preserves monitor state and emits Reconnect record`() = runTest {
        val (repo, ds, store) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()

        advanceTimeBy(300)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(
            ParsedLine.Hello(
            id = dev1, type = "TEMP", unit = "C", rate = 50,
            min = 0.0, max = 100.0, boot = "AAAA", next = 2, buffer = 3000,
        )))
        runCurrent()

        advanceTimeBy(300)
        runCurrent()

        val insertCalls = store.insertedEvents
        val reconnects = insertCalls.filter { it.second is EventRecord.Reconnect }
        assertTrue(reconnects.isNotEmpty(), "Reconnect record must be emitted")
        assertEquals("AAAA", (reconnects[0].second as EventRecord.Reconnect).bootId)

        val summary = repo.stop()
        assertEquals(1, summary.received)
        assertEquals(1, summary.reconnects)
    }

    @Test
    fun `restart with new boot finalises gaps as missing and emits Restart record`() = runTest {
        val (repo, ds, store) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(3, 1040, 27.0), testScheduler.currentTime
        ))
        runCurrent()

        advanceTimeBy(300)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(
            ParsedLine.Hello(
            id = dev1, type = "TEMP", unit = "C", rate = 50,
            min = 0.0, max = 100.0, boot = "BBBB", next = 1, buffer = 3000,
        )))
        runCurrent()

        advanceTimeBy(300)
        runCurrent()

        val restarts = store.insertedEvents.filter { it.second is EventRecord.Restart }
        assertTrue(restarts.isNotEmpty(), "Restart record must be emitted")

        val missing = store.insertedEvents.filter { it.second is EventRecord.Missing }
        assertTrue(missing.isNotEmpty(), "Gap should be finalised as missing on restart")
        assertEquals(2L, (missing[0].second as EventRecord.Missing).seq)

        repo.stop()
    }

    @Test
    fun `write failure stops further flushes`() = runTest {
        val (repo, ds, store) = createRepository()
        repo.start(devices)
        runCurrent()

        ds.simulateEvent(dev1, DeviceEvent.Connected(hello1))
        runCurrent()
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(1, 1000, 25.0), testScheduler.currentTime
        ))
        runCurrent()

        store.failOnInsert = true
        advanceTimeBy(300)
        runCurrent()

        val insertCountAfterFailure = store.callLog.count { it.startsWith("insertEvents") }

        store.failOnInsert = false
        ds.simulateEvent(dev1, DeviceEvent.Line(
            ParsedLine.Data(2, 1020, 26.0), testScheduler.currentTime
        ))
        runCurrent()
        advanceTimeBy(300)
        runCurrent()

        val insertCountLater = store.callLog.count { it.startsWith("insertEvents") }
        assertEquals(insertCountAfterFailure, insertCountLater,
            "No further inserts after DB failure")

        repo.stop()
    }

    // --- Fakes ---

    class FakeDeviceDataSource : DeviceDataSource {
        val callLog = mutableListOf<String>()
        val sentCommands = mutableListOf<Pair<DeviceId, List<DeviceCommand>>>()
        private var onEvent: (suspend (DeviceId, DeviceEvent) -> Unit)? = null
        private var onState: ((DeviceId, ConnectionState) -> Unit)? = null

        override suspend fun discover(host: String, port: Int) =
            emptyList<DeviceInfo>()

        override fun startAll(
            devices: List<DeviceInfo>,
            onEvent: suspend (DeviceId, DeviceEvent) -> Unit,
            onStateChange: (DeviceId, ConnectionState) -> Unit,
        ) {
            callLog.add("startAll")
            this.onEvent = onEvent
            this.onState = onStateChange
        }

        override fun send(deviceId: DeviceId, commands: List<DeviceCommand>) {
            sentCommands.add(deviceId to commands)
        }

        override suspend fun stop() {
            callLog.add("stop")
        }

        suspend fun simulateEvent(deviceId: DeviceId, event: DeviceEvent) {
            onEvent?.invoke(deviceId, event)
        }

        fun simulateStateChange(deviceId: DeviceId, state: ConnectionState) {
            onState?.invoke(deviceId, state)
        }
    }

    class FakeSessionDataSource : SessionDataSource {
        val callLog = mutableListOf<String>()
        val insertedEvents = mutableListOf<Pair<DeviceId, EventRecord>>()
        var failOnInsert = false

        override fun startSession(startedAt: Long): String {
            callLog.add("startSession")
            return "test-session"
        }

        override fun insertEvents(
            sessionId: String,
            events: List<Pair<DeviceId, EventRecord>>,
        ): List<CommittedInfo> {
            callLog.add("insertEvents:${events.size}")
            if (failOnInsert) throw RuntimeException("DB write failed")
            insertedEvents.addAll(events)
            val highSeqs = mutableMapOf<Pair<String, String>, Long>()
            for ((deviceId, record) in events) {
                val pair = when (record) {
                    is EventRecord.Data -> record.bootId to record.seq
                    is EventRecord.Status -> record.bootId to record.seq
                    is EventRecord.Missing -> record.bootId to record.seq
                    is EventRecord.Overflow -> record.bootId to record.seq
                    else -> continue
                }
                val key = deviceId.value to pair.first
                highSeqs[key] = maxOf(highSeqs[key] ?: 0, pair.second)
            }
            return highSeqs.map { (k, v) -> CommittedInfo(DeviceId(k.first), k.second, v) }
        }

        override fun completeSession(sessionId: String, endedAt: Long) {
            callLog.add("completeSession")
        }

        override fun markIncomplete() {
            callLog.add("markIncomplete")
        }
    }
}
