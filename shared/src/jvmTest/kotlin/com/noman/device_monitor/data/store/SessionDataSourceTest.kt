package com.noman.device_monitor.data.store

import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.EventRecord
import com.noman.device_monitor.domain.model.StatusLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class SessionDataSourceTest {

    @Test
    fun `round-trips events through SessionDataSource`() {
        val ds = SqliteSessionDataSource.createInMemory()

        val sessionId = ds.startSession(1000L)

        val events = listOf(
            DeviceId("DEV-01") to EventRecord.Data("AAAA", 1, 100, 1001, 25.0, false) as EventRecord,
            DeviceId("DEV-01") to EventRecord.Status("AAAA", 2, 200, 1002, StatusLevel.WARN, "LOW_BAT", "battery low"),
            DeviceId("DEV-01") to EventRecord.Disconnect(1003),
            DeviceId("DEV-01") to EventRecord.Reconnect(1004, "AAAA"),
            DeviceId("DEV-01") to EventRecord.Missing("AAAA", 3, 1005, "retries exhausted"),
        )

        val committed = ds.insertEvents(sessionId, events)

        assertEquals(1, committed.size)
        assertEquals(DeviceId("DEV-01"), committed[0].deviceId)
        assertEquals("AAAA", committed[0].bootId)
        assertEquals(3, committed[0].highSeq)

        ds.completeSession(sessionId, 2000L)

        val session = ds.store.loadSession(sessionId)
        assertNotNull(session)
        assertEquals(1000L, session.started_at)
        assertEquals(2000L, session.ended_at)
        assertEquals("complete", session.status)

        val loaded = ds.store.loadEvents(sessionId)
        assertEquals(5, loaded.size)

        val dataRow = loaded.first { it.kind == "data" }
        assertEquals(1L, dataRow.seq)
        assertEquals(25.0, dataRow.data_value)

        val disconnectRow = loaded.first { it.kind == "disconnect" }
        assertEquals(1003L, disconnectRow.arrival_time)

        val reconnectRow = loaded.first { it.kind == "reconnect" }
        assertEquals(1004L, reconnectRow.arrival_time)
        assertEquals("AAAA", reconnectRow.boot_id)

        val missingRow = loaded.first { it.kind == "missing" }
        assertEquals(1005L, missingRow.arrival_time)
        assertEquals("retries exhausted", missingRow.missing_reason)

        ds.close()
    }

    @Test
    fun `markIncomplete transitions running sessions`() {
        val ds = SqliteSessionDataSource.createInMemory()

        val sessionId = ds.startSession(1000L)

        ds.markIncomplete()

        val session = ds.store.loadSession(sessionId)
        assertNotNull(session)
        assertEquals("incomplete", session.status)

        ds.close()
    }
}
