package com.noman.device_monitor.domain

sealed interface DeviceCommand {
    data class Ack(val seq: Long) : DeviceCommand
    data class Resend(val from: Long, val to: Long) : DeviceCommand
}
