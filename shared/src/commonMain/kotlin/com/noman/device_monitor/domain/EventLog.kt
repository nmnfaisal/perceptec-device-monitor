package com.noman.device_monitor.domain

interface EventLog {
    fun line(device: String, outgoing: Boolean, message: String)

    companion object {
        val NOOP: EventLog = object : EventLog {
            override fun line(device: String, outgoing: Boolean, message: String) {}
        }
    }
}
