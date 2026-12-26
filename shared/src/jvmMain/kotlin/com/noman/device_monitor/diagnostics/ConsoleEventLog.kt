package com.noman.device_monitor.diagnostics

import com.noman.device_monitor.domain.DeviceId
import com.noman.device_monitor.domain.EventLog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ConsoleEventLog : EventLog {

    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

    override fun log(deviceId: DeviceId, event: String, vararg details: Pair<String, Any?>) {
        val ts = fmt.format(Instant.now())
        val detailStr = if (details.isEmpty()) "" else " | ${details.joinToString(" ") { "${it.first}=${it.second}" }}"
        println("$ts | ${deviceId.value} | $event$detailStr")
    }

    override fun log(event: String, vararg details: Pair<String, Any?>) {
        val ts = fmt.format(Instant.now())
        val detailStr = if (details.isEmpty()) "" else " | ${details.joinToString(" ") { "${it.first}=${it.second}" }}"
        println("$ts | -- | $event$detailStr")
    }
}
