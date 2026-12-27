package com.noman.device_monitor.domain.model

sealed interface EventRecord {

    data class Data(
        val bootId: String,
        val seq: Long,
        val deviceTimestamp: Long,
        val arrivalTime: Long,
        val value: Double,
        val outOfRange: Boolean,
    ) : EventRecord

    data class Status(
        val bootId: String,
        val seq: Long,
        val deviceTimestamp: Long,
        val arrivalTime: Long,
        val level: StatusLevel,
        val code: String,
        val message: String,
    ) : EventRecord

    data class Broken(
        val arrivalTime: Long,
        val raw: String,
    ) : EventRecord

    data class Disconnect(
        val arrivalTime: Long,
    ) : EventRecord

    data class Reconnect(
        val arrivalTime: Long,
        val bootId: String,
    ) : EventRecord

    data class Missing(
        val bootId: String,
        val seq: Long,
        val arrivalTime: Long,
        val reason: String,
    ) : EventRecord

    data class Overflow(
        val bootId: String,
        val seq: Long,
        val deviceTimestamp: Long,
        val arrivalTime: Long,
        val discardedRange: String,
    ) : EventRecord

    data class Restart(
        val arrivalTime: Long,
        val oldBootId: String,
        val newBootId: String,
        val newNext: Long,
    ) : EventRecord
}
