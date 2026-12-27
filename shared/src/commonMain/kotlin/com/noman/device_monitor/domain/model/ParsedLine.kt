package com.noman.device_monitor.domain.model

enum class StatusLevel { INFO, WARN, ERROR }

sealed interface ParsedLine {

    data class Hello(
        val id: DeviceId,
        val type: String,
        val unit: String,
        val rate: Int,
        val min: Double,
        val max: Double,
        val boot: String,
        val next: Long,
        val buffer: Int,
    ) : ParsedLine

    data class Data(
        val seq: Long,
        val timestamp: Long,
        val value: Double,
    ) : ParsedLine

    data class Status(
        val seq: Long,
        val timestamp: Long,
        val level: StatusLevel,
        val code: String,
        val message: String,
    ) : ParsedLine

    data class Broken(val raw: String) : ParsedLine
}
