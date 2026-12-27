package com.noman.device_monitor.domain.model

enum class ConnectionState { CONNECTING, LIVE, SILENT, RECONNECTING, ERROR }

data class DeviceState(
    val connectionState: ConnectionState = ConnectionState.CONNECTING,
    val snapshot: DeviceSnapshot? = null,
)

data class MonitorState(
    val isRunning: Boolean = false,
    val devices: Map<DeviceId, DeviceState> = emptyMap(),
    val criticalError: String? = null,
)

data class SessionSummary(
    val received: Long = 0,
    val outOfRange: Long = 0,
    val lost: Long = 0,
    val missing: Long = 0,
    val broken: Long = 0,
    val restarts: Long = 0,
    val reconnects: Long = 0,
    val info: Long = 0,
    val warn: Long = 0,
    val error: Long = 0,
)
