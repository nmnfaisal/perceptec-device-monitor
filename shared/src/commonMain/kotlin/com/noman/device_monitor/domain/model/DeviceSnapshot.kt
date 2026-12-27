package com.noman.device_monitor.domain.model

data class Counters(
    val received: Long = 0,
    val outOfRange: Long = 0,
    val info: Long = 0,
    val warn: Long = 0,
    val error: Long = 0,
    val broken: Long = 0,
    val lost: Long = 0,
    val reconnects: Long = 0,
    val restarts: Long = 0,
    val missing: Long = 0,
)

data class WindowStats(
    val min: Double? = null,
    val max: Double? = null,
    val avg: Double? = null,
    val sampleCount: Int = 0,
)

data class DeviceSnapshot(
    val deviceId: DeviceId,
    val type: String,
    val unit: String,
    val rangeMin: Double,
    val rangeMax: Double,
    val currentValue: Double? = null,
    val isOutOfRange: Boolean = false,
    val counters: Counters = Counters(),
    val hadOverflow: Boolean = false,
    val stats30s: WindowStats = WindowStats(),
)
