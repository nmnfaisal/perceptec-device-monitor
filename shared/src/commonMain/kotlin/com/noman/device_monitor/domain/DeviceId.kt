package com.noman.device_monitor.domain

@JvmInline
value class DeviceId(val value: String) {
    init {
        require(value.isNotBlank())
    }

    override fun toString(): String = value
}
