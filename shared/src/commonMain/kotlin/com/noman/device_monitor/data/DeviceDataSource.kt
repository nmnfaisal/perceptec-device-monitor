package com.noman.device_monitor.data

import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceCommand
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.ParsedLine

sealed interface DeviceEvent {
    data class Connected(val hello: ParsedLine.Hello) : DeviceEvent
    data class Line(val parsed: ParsedLine, val timestamp: Long) : DeviceEvent
    data object Disconnected : DeviceEvent
}

interface DeviceDataSource {

    suspend fun discover(host: String, port: Int): List<DeviceInfo>

    fun startAll(
        devices: List<DeviceInfo>,
        onEvent: suspend (DeviceId, DeviceEvent) -> Unit,
        onStateChange: (DeviceId, ConnectionState) -> Unit,
    )

    fun send(deviceId: DeviceId, commands: List<DeviceCommand>)

    suspend fun stop()
}
