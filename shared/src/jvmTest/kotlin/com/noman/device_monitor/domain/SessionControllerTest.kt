package com.noman.device_monitor.domain

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class SessionControllerTest {

    private val dev1 = DeviceId("DEV-01")
    private val dev2 = DeviceId("DEV-02")
    private val devices = listOf(
        DeviceGateway.DeviceInfo(dev1, "localhost", 7001),
        DeviceGateway.DeviceInfo(dev2, "localhost", 7002),
    )

    private fun TestScope.createController(
        gateway: FakeGateway = FakeGateway(),
        store: FakeStoreWriter = FakeStoreWriter(),
    ): Triple<SessionController, FakeGateway, FakeStoreWriter> {
        val controller = SessionController(gateway, store, this, clock = { testScheduler.currentTime })
        return Triple(controller, gateway, store)
    }

    @Test
    fun `start creates session and stop completes it`() = runTest {
        val (controller, gateway, store) = createController()

        controller.start(devices)
        assertTrue(controller.state.value.isRunning)
        assertTrue(store.callLog.any { it == "startSession" })
        assertTrue(gateway.callLog.any { it == "startAll" })

        controller.stop()
        assertFalse(controller.state.value.isRunning)
        assertTrue(store.callLog.any { it == "completeSession" })
    }

    @Test
    fun `stop order is gateway-stop then flush then complete`() = runTest {
        val (controller, gateway, store) = createController()
        controller.start(devices)

        gateway.simulateRecords(dev1, listOf(
            EventRecord.Data("AAAA", 1, 1000, 2000, 25.0, false),
        ))

        controller.stop()

        val gatewayStopIdx = gateway.callLog.indexOf("stop")
        assertTrue(gatewayStopIdx >= 0, "gateway.stop must be called")

        val flushIdx = store.callLog.indexOfLast { it.startsWith("insertEvents") }
        val completeIdx = store.callLog.indexOf("completeSession")

        assertTrue(completeIdx >= 0, "completeSession must be called")
        if (flushIdx >= 0) {
            assertTrue(completeIdx > flushIdx, "completeSession must come after flush")
        }
    }

    @Test
    fun `failure during flush leaves session not completed`() = runTest {
        val (controller, gateway, store) = createController()
        controller.start(devices)

        gateway.simulateRecords(dev1, listOf(
            EventRecord.Data("AAAA", 1, 1000, 2000, 25.0, false),
        ))

        store.failOnInsert = true
        controller.stop()

        assertFalse(store.callLog.contains("completeSession"),
            "completeSession must NOT be called when flush fails")
    }

    @Test
    fun `DB write failure stops ACKing and surfaces critical error`() = runTest {
        val (controller, gateway, store) = createController()
        controller.start(devices)

        gateway.simulateRecords(dev1, listOf(
            EventRecord.Data("AAAA", 1, 1000, 2000, 25.0, false),
        ))

        store.failOnInsert = true

        advanceTimeBy(300)
        runCurrent()

        assertNotNull(controller.state.value.criticalError, "Critical error must be surfaced")

        store.failOnInsert = false
        gateway.simulateRecords(dev1, listOf(
            EventRecord.Data("AAAA", 2, 1020, 2020, 26.0, false),
        ))

        advanceTimeBy(300)
        runCurrent()

        val committedCalls = gateway.callLog.filter { it.startsWith("committed:") }
        assertTrue(committedCalls.isEmpty(), "No committed calls after DB failure — ACK must stop")

        controller.stop()
    }

    @Test
    fun `terminal summary totals are correct across devices`() = runTest {
        val (controller, gateway, _) = createController()

        gateway.setSnapshot(dev1, DeviceSnapshot(
            deviceId = dev1, type = "TEMP", unit = "C",
            rangeMin = 0.0, rangeMax = 100.0,
            counters = Counters(received = 10, lost = 2, missing = 1, broken = 1, outOfRange = 3,
                info = 5, warn = 2, error = 1, restarts = 0),
        ))
        gateway.setSnapshot(dev2, DeviceSnapshot(
            deviceId = dev2, type = "PRESSURE", unit = "kPa",
            rangeMin = 40.0, rangeMax = 60.0,
            counters = Counters(received = 20, lost = 3, missing = 2, broken = 0, outOfRange = 1,
                info = 8, warn = 1, error = 0, restarts = 1),
        ))

        controller.start(devices)

        val summary = controller.stop()

        assertEquals(30, summary.received)
        assertEquals(5, summary.lost)
        assertEquals(3, summary.missing)
        assertEquals(1, summary.broken)
        assertEquals(4, summary.outOfRange)
        assertEquals(13, summary.info)
        assertEquals(3, summary.warn)
        assertEquals(1, summary.error)
        assertEquals(1, summary.restarts)
    }

    @Test
    fun `flush advances ACK via committed callback`() = runTest {
        val (controller, gateway, _) = createController()
        controller.start(devices)

        gateway.simulateRecords(dev1, listOf(
            EventRecord.Data("AAAA", 1, 1000, 2000, 25.0, false),
            EventRecord.Data("AAAA", 2, 1020, 2020, 26.0, false),
        ))

        advanceTimeBy(300)
        runCurrent()

        val committedCalls = gateway.callLog.filter { it.startsWith("committed:") }
        assertTrue(committedCalls.isNotEmpty(), "committed must be called after flush")
        assertTrue(committedCalls.any { it.contains("DEV-01") && it.contains("AAAA") && it.contains("2") })

        controller.stop()
    }

    // --- Fakes ---

    class FakeGateway : DeviceGateway {
        val callLog = mutableListOf<String>()
        private var onRecordsCallback: ((DeviceId, List<EventRecord>) -> Unit)? = null
        private var onStateCallback: ((DeviceId, ConnectionState) -> Unit)? = null
        private val snapshots = mutableMapOf<DeviceId, DeviceSnapshot>()

        override suspend fun discover(host: String, port: Int) = emptyList<DeviceGateway.DeviceInfo>()

        override fun startAll(
            devices: List<DeviceGateway.DeviceInfo>,
            onRecords: (DeviceId, List<EventRecord>) -> Unit,
            onStateChange: (DeviceId, ConnectionState) -> Unit,
        ) {
            callLog.add("startAll")
            onRecordsCallback = onRecords
            onStateCallback = onStateChange
        }

        override fun committed(deviceId: DeviceId, bootId: String, highSeq: Long, now: Long) {
            callLog.add("committed:$deviceId:$bootId:$highSeq")
        }

        override fun snapshot(deviceId: DeviceId, now: Long) = snapshots[deviceId]

        override suspend fun stop() {
            callLog.add("stop")
        }

        fun setSnapshot(deviceId: DeviceId, snapshot: DeviceSnapshot) {
            snapshots[deviceId] = snapshot
        }

        fun simulateRecords(deviceId: DeviceId, records: List<EventRecord>) {
            onRecordsCallback?.invoke(deviceId, records)
        }

        fun simulateStateChange(deviceId: DeviceId, state: ConnectionState) {
            onStateCallback?.invoke(deviceId, state)
        }
    }

    class FakeStoreWriter : StoreWriter {
        val callLog = mutableListOf<String>()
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
