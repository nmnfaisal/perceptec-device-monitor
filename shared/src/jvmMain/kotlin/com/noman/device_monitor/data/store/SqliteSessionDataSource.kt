package com.noman.device_monitor.data.store

import com.noman.device_monitor.data.CommittedInfo
import com.noman.device_monitor.data.SessionDataSource
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.EventRecord

class SqliteSessionDataSource(internal val store: SessionStore) : SessionDataSource {

    override fun startSession(startedAt: Long): String =
        store.startSession(startedAt)

    override fun insertEvents(
        sessionId: String,
        events: List<Pair<DeviceId, EventRecord>>,
    ): List<CommittedInfo> =
        store.insertEvents(sessionId, events)

    override fun completeSession(sessionId: String, endedAt: Long) =
        store.completeSession(sessionId, endedAt)

    override fun markIncomplete() =
        store.markIncomplete()

    fun close() = store.close()

    companion object {
        fun createInMemory(): SqliteSessionDataSource =
            SqliteSessionDataSource(SessionStore.createInMemory())
    }
}
