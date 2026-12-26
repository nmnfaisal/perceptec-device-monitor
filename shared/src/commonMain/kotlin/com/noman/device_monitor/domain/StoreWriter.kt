package com.noman.device_monitor.domain

data class CommittedInfo(val deviceId: DeviceId, val bootId: String, val highSeq: Long)

interface StoreWriter {
    fun startSession(startedAt: Long): String
    fun insertEvents(sessionId: String, events: List<Pair<DeviceId, EventRecord>>): List<CommittedInfo>
    fun completeSession(sessionId: String, endedAt: Long)
    fun markIncomplete()
}
