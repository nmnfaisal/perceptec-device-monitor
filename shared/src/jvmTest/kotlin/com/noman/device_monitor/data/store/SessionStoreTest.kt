package com.noman.device_monitor.data.store

import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.EventRecord
import com.noman.device_monitor.domain.model.StatusLevel
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SessionStoreTest {

    @Test
    fun `round-trip - written events are read back intact`() {
        val store = SessionStore.createInMemory()

        val sessionId = store.startSession(1000L)
        val events = listOf(
            DeviceId("DEV-01") to EventRecord.Data("AAAA", 1, 1000, 2000, 25.5, false) as EventRecord,
            DeviceId("DEV-01") to EventRecord.Data("AAAA", 2, 1020, 2020, 999.0, true),
            DeviceId("DEV-01") to EventRecord.Status("AAAA", 3, 1040, 2040, StatusLevel.INFO, "CALIBRATION_OK", "passed"),
            DeviceId("DEV-01") to EventRecord.Broken(2060, "garbage line"),
            DeviceId("DEV-01") to EventRecord.Missing("AAAA", 4, 2080, "retries exhausted"),
            DeviceId("DEV-01") to EventRecord.Overflow("AAAA", 10, 1100, 2100, "Events 5-8 discarded"),
            DeviceId("DEV-01") to EventRecord.Restart(2200, "AAAA", "BBBB", 1),
        )

        store.insertEvents(sessionId, events)
        val loaded = store.loadEvents(sessionId)

        assertEquals(7, loaded.size)

        val dataRow = loaded.first { it.kind == "data" && it.seq == 1L }
        assertEquals("DEV-01", dataRow.device_id)
        assertEquals("AAAA", dataRow.boot_id)
        assertEquals(1000, dataRow.device_timestamp)
        assertEquals(2000, dataRow.arrival_time)
        assertEquals(25.5, dataRow.data_value)
        assertEquals(0L, dataRow.out_of_range)

        val outOfRangeRow = loaded.first { it.kind == "data" && it.seq == 2L }
        assertEquals(1L, outOfRangeRow.out_of_range)

        val statusRow = loaded.first { it.kind == "status" }
        assertEquals("INFO", statusRow.level)
        assertEquals("CALIBRATION_OK", statusRow.code)
        assertEquals("passed", statusRow.message)

        val brokenRow = loaded.first { it.kind == "broken" }
        assertEquals("garbage line", brokenRow.message)

        val missingRow = loaded.first { it.kind == "missing" }
        assertEquals(4, missingRow.seq)
        assertEquals(2080, missingRow.arrival_time)
        assertEquals("retries exhausted", missingRow.missing_reason)

        val overflowRow = loaded.first { it.kind == "overflow" }
        assertEquals("Events 5-8 discarded", overflowRow.detail)

        val restartRow = loaded.first { it.kind == "restart" }
        assertEquals("old=AAAA new=BBBB next=1", restartRow.detail)

        store.close()
    }

    @Test
    fun `reload - stored session reloads after simulated restart`() {
        val dbFile = File.createTempFile("test-dm-", ".db")
        dbFile.deleteOnExit()

        val store1 = SessionStore.create(dbFile.absolutePath)
        val sessionId = store1.startSession(1000L)
        store1.insertEvents(sessionId, listOf(
            DeviceId("DEV-01") to EventRecord.Data("AAAA", 1, 1000, 2000, 25.0, false),
            DeviceId("DEV-01") to EventRecord.Data("AAAA", 2, 1020, 2020, 26.0, false),
        ))
        store1.completeSession(sessionId, 3000L)
        store1.close()

        val store2 = SessionStore.create(dbFile.absolutePath)
        val session = store2.loadSession(sessionId)
        assertNotNull(session)
        assertEquals("complete", session.status)
        assertEquals(3000, session.ended_at)

        val events = store2.loadEvents(sessionId)
        assertEquals(2, events.size)
        assertEquals("data", events[0].kind)
        assertEquals(25.0, events[0].data_value)
        assertEquals(26.0, events[1].data_value)
        store2.close()
    }

    @Test
    fun `disconnect and reconnect records are stored and read back`() {
        val store = SessionStore.createInMemory()
        val sessionId = store.startSession(1000L)

        store.insertEvents(sessionId, listOf(
            DeviceId("DEV-01") to EventRecord.Disconnect(5000) as EventRecord,
            DeviceId("DEV-01") to EventRecord.Reconnect(5500, "AAAA"),
        ))

        val loaded = store.loadEvents(sessionId)
        assertEquals(2, loaded.size)

        val disconnectRow = loaded.first { it.kind == "disconnect" }
        assertEquals("DEV-01", disconnectRow.device_id)
        assertEquals(5000, disconnectRow.arrival_time)

        val reconnectRow = loaded.first { it.kind == "reconnect" }
        assertEquals("DEV-01", reconnectRow.device_id)
        assertEquals(5500, reconnectRow.arrival_time)
        assertEquals("AAAA", reconnectRow.boot_id)

        store.close()
    }

    @Test
    fun `incomplete marking - session left running becomes incomplete on next launch`() {
        val dbFile = File.createTempFile("test-dm-", ".db")
        dbFile.deleteOnExit()

        val store1 = SessionStore.create(dbFile.absolutePath)
        val sessionId = store1.startSession(1000L)
        store1.insertEvents(sessionId, listOf(
            DeviceId("DEV-01") to EventRecord.Data("AAAA", 1, 1000, 2000, 25.0, false),
        ))
        store1.close()

        val store2 = SessionStore.create(dbFile.absolutePath)
        store2.markIncomplete()
        val session = store2.loadSession(sessionId)
        assertNotNull(session)
        assertEquals("incomplete", session.status)
        store2.close()
    }
}
