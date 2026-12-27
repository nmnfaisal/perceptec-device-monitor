package com.noman.device_monitor.data

import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.EventRecord

data class CommittedInfo(val deviceId: DeviceId, val bootId: String, val highSeq: Long)

interface SessionDataSource {
    fun startSession(startedAt: Long): String
    fun insertEvents(sessionId: String, events: List<Pair<DeviceId, EventRecord>>): List<CommittedInfo>
    fun completeSession(sessionId: String, endedAt: Long)
    fun markIncomplete()
}
