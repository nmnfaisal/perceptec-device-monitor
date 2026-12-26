package com.noman.device_monitor.domain

interface EventLog {
    fun log(deviceId: DeviceId, event: String, vararg details: Pair<String, Any?>)
    fun log(event: String, vararg details: Pair<String, Any?>)

    companion object {
        val NOOP: EventLog = object : EventLog {
            override fun log(deviceId: DeviceId, event: String, vararg details: Pair<String, Any?>) {}
            override fun log(event: String, vararg details: Pair<String, Any?>) {}
        }
    }
}
