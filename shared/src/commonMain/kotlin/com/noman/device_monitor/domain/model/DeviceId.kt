package com.noman.device_monitor.domain.model

@JvmInline
value class DeviceId(val value: String) {
    init {
        require(value.isNotBlank())
    }

    override fun toString(): String = value
}

data class DeviceInfo(val id: DeviceId, val host: String, val port: Int)
