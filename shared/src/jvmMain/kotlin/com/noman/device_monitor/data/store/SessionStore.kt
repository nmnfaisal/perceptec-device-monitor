package com.noman.device_monitor.data.store

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import com.noman.device_monitor.data.CommittedInfo
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.EventRecord
import com.noman.device_monitor.store.DeviceMonitorDatabase
import com.noman.devicemonitor.store.Event
import com.noman.devicemonitor.store.Session
import java.io.File
import java.util.UUID

class SessionStore(private val driver: JdbcSqliteDriver) {

    private val db = DeviceMonitorDatabase(driver)
    private val q = db.deviceMonitorQueries

    fun startSession(startedAt: Long): String {
        val id = UUID.randomUUID().toString()
        q.startSession(id, startedAt)
        return id
    }

    fun completeSession(sessionId: String, endedAt: Long) {
        q.completeSession(endedAt, sessionId)
    }

    fun markIncomplete() {
        q.markIncomplete()
    }

    fun insertEvents(
        sessionId: String,
        events: List<Pair<DeviceId, EventRecord>>,
    ): List<CommittedInfo> {
        val highSeqs = mutableMapOf<Pair<String, String>, Long>()

        db.transaction {
            for ((deviceId, record) in events) {
                when (record) {
                    is EventRecord.Data -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = record.bootId,
                            seq = record.seq,
                            kind = "data",
                            device_timestamp = record.deviceTimestamp,
                            arrival_time = record.arrivalTime,
                            data_value = record.value,
                            out_of_range = if (record.outOfRange) 1L else 0L,
                            level = null, code = null, message = null,
                            detail = null, missing_reason = null,
                        )
                        val key = deviceId.value to record.bootId
                        highSeqs[key] = maxOf(highSeqs[key] ?: 0, record.seq)
                    }

                    is EventRecord.Status -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = record.bootId,
                            seq = record.seq,
                            kind = "status",
                            device_timestamp = record.deviceTimestamp,
                            arrival_time = record.arrivalTime,
                            data_value = null, out_of_range = null,
                            level = record.level.name,
                            code = record.code,
                            message = record.message,
                            detail = null, missing_reason = null,
                        )
                        val key = deviceId.value to record.bootId
                        highSeqs[key] = maxOf(highSeqs[key] ?: 0, record.seq)
                    }

                    is EventRecord.Broken -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = null, seq = null,
                            kind = "broken",
                            device_timestamp = null,
                            arrival_time = record.arrivalTime,
                            data_value = null, out_of_range = null,
                            level = null, code = null,
                            message = record.raw,
                            detail = null, missing_reason = null,
                        )
                    }

                    is EventRecord.Disconnect -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = null, seq = null,
                            kind = "disconnect",
                            device_timestamp = null,
                            arrival_time = record.arrivalTime,
                            data_value = null, out_of_range = null,
                            level = null, code = null, message = null,
                            detail = null, missing_reason = null,
                        )
                    }

                    is EventRecord.Reconnect -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = record.bootId, seq = null,
                            kind = "reconnect",
                            device_timestamp = null,
                            arrival_time = record.arrivalTime,
                            data_value = null, out_of_range = null,
                            level = null, code = null, message = null,
                            detail = null, missing_reason = null,
                        )
                    }

                    is EventRecord.Missing -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = record.bootId,
                            seq = record.seq,
                            kind = "missing",
                            device_timestamp = null,
                            arrival_time = record.arrivalTime,
                            data_value = null, out_of_range = null,
                            level = null, code = null, message = null,
                            detail = null,
                            missing_reason = record.reason,
                        )
                        val key = deviceId.value to record.bootId
                        highSeqs[key] = maxOf(highSeqs[key] ?: 0, record.seq)
                    }

                    is EventRecord.Overflow -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = record.bootId,
                            seq = record.seq,
                            kind = "overflow",
                            device_timestamp = record.deviceTimestamp,
                            arrival_time = record.arrivalTime,
                            data_value = null, out_of_range = null,
                            level = null, code = null, message = null,
                            detail = record.discardedRange,
                            missing_reason = null,
                        )
                        val key = deviceId.value to record.bootId
                        highSeqs[key] = maxOf(highSeqs[key] ?: 0, record.seq)
                    }

                    is EventRecord.Restart -> {
                        q.insertEvent(
                            session_id = sessionId,
                            device_id = deviceId.value,
                            boot_id = record.newBootId,
                            seq = null,
                            kind = "restart",
                            device_timestamp = null,
                            arrival_time = record.arrivalTime,
                            data_value = null, out_of_range = null,
                            level = null, code = null, message = null,
                            detail = "old=${record.oldBootId} new=${record.newBootId} next=${record.newNext}",
                            missing_reason = null,
                        )
                    }
                }
            }
        }

        return highSeqs.map { (key, seq) ->
            CommittedInfo(DeviceId(key.first), key.second, seq)
        }
    }

    fun loadSession(sessionId: String): Session? {
        return q.loadSession(sessionId).executeAsOneOrNull()
    }

    fun loadEvents(sessionId: String): List<Event> {
        return q.loadEvents(sessionId).executeAsList()
    }

    fun close() {
        driver.close()
    }

    companion object {
        fun create(path: String): SessionStore {
            val file = File(path)
            val isNew = !file.exists() || file.length() == 0L
            file.parentFile?.mkdirs()
            val driver = JdbcSqliteDriver("jdbc:sqlite:$path")
            if (isNew) {
                DeviceMonitorDatabase.Schema.create(driver)
            }
            driver.execute(null, "PRAGMA journal_mode=WAL", 0)
            driver.execute(null, "PRAGMA synchronous=FULL", 0)
            return SessionStore(driver)
        }

        fun createInMemory(): SessionStore {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            DeviceMonitorDatabase.Schema.create(driver)
            return SessionStore(driver)
        }
    }
}
