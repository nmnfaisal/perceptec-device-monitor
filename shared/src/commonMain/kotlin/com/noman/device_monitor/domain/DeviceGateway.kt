package com.noman.device_monitor.domain

enum class ConnectionState { CONNECTING, LIVE, SILENT, RECONNECTING, ERROR }

interface DeviceGateway {

    data class DeviceInfo(val id: DeviceId, val host: String, val port: Int)

    suspend fun discover(host: String, port: Int): List<DeviceInfo>

    fun startAll(
        devices: List<DeviceInfo>,
        onRecords: (DeviceId, List<EventRecord>) -> Unit,
        onStateChange: (DeviceId, ConnectionState) -> Unit,
    )

    fun committed(deviceId: DeviceId, bootId: String, highSeq: Long, now: Long)

    fun snapshot(deviceId: DeviceId, now: Long): DeviceSnapshot?

    suspend fun stop()
}
