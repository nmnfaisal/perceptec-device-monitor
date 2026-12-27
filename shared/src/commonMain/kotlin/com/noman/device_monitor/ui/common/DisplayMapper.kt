package com.noman.device_monitor.ui.common

import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceState
import com.noman.device_monitor.domain.model.MonitorState
import kotlin.collections.iterator

object DisplayMapper {

    enum class Severity { NORMAL, WARNING, CRITICAL }

    data class TileDisplay(
        val id: String,
        val type: String,
        val valueText: String,
        val unitText: String,
        val isStale: Boolean,
        val severity: Severity,
        val connectionLabel: String,
        val isOutOfRange: Boolean,
        val hadOverflow: Boolean,
        val footNote: String = "",
    )

    data class DetailDisplay(
        val id: String,
        val type: String,
        val unit: String,
        val rangeMin: String,
        val rangeMax: String,
        val valueText: String,
        val isStale: Boolean,
        val severity: Severity,
        val connectionLabel: String,
        val isOutOfRange: Boolean,
        val hadOverflow: Boolean,
        val statsMin: String,
        val statsAvg: String,
        val statsMax: String,
        val sampleCount: Int,
        val counters: CounterDisplay,
        val oorDetail: String = "",
    )

    data class CounterDisplay(
        val received: Long,
        val outOfRange: Long,
        val info: Long,
        val warn: Long,
        val error: Long,
        val broken: Long,
        val lost: Long,
        val reconnects: Long,
        val restarts: Long,
        val missing: Long,
    )

    data class HeaderDisplay(
        val recordingTime: String,
        val statusCounts: Map<ConnectionState, Int>,
    )

    fun mapTile(deviceId: DeviceId, state: DeviceState): TileDisplay {
        val snap = state.snapshot
        val conn = state.connectionState

        val valueText = when {
            conn == ConnectionState.CONNECTING || conn == ConnectionState.RECONNECTING -> "--"
            snap?.currentValue == null -> "--"
            else -> "${formatDecimal(snap.currentValue)} ${snap.unit}"
        }

        val isStale = conn != ConnectionState.LIVE

        val severity = when {
            snap?.hadOverflow == true -> Severity.CRITICAL
            conn == ConnectionState.ERROR -> Severity.CRITICAL
            conn == ConnectionState.SILENT || conn == ConnectionState.RECONNECTING -> Severity.WARNING
            else -> Severity.NORMAL
        }

        val footNote = when {
            snap?.hadOverflow == true -> ""
            snap?.isOutOfRange == true -> ""
            conn == ConnectionState.SILENT -> "No data"
            conn == ConnectionState.RECONNECTING -> "Reconnecting"
            conn == ConnectionState.ERROR -> "No HELLO \u00B7 retrying"
            else -> ""
        }

        return TileDisplay(
            id = deviceId.value,
            type = snap?.type ?: "",
            valueText = valueText,
            unitText = snap?.unit ?: "",
            isStale = isStale,
            severity = severity,
            connectionLabel = conn.name.lowercase().replaceFirstChar { it.uppercase() },
            isOutOfRange = snap?.isOutOfRange ?: false,
            hadOverflow = snap?.hadOverflow ?: false,
            footNote = footNote,
        )
    }

    fun mapDetail(deviceId: DeviceId, state: DeviceState): DetailDisplay {
        val snap = state.snapshot
        val tile = mapTile(deviceId, state)
        val stats = snap?.stats30s

        val oorDetail = if (snap?.isOutOfRange == true && snap.currentValue != null) {
            when {
                snap.currentValue < snap.rangeMin -> "OUT OF RANGE \u00B7 BELOW ${formatDecimal(snap.rangeMin)}"
                snap.currentValue > snap.rangeMax -> "OUT OF RANGE \u00B7 ABOVE ${formatDecimal(snap.rangeMax)}"
                else -> "OUT OF RANGE"
            }
        } else ""

        return DetailDisplay(
            id = tile.id,
            type = tile.type,
            unit = snap?.unit ?: "",
            rangeMin = snap?.let { formatDecimal(it.rangeMin) } ?: "--",
            rangeMax = snap?.let { formatDecimal(it.rangeMax) } ?: "--",
            valueText = tile.valueText,
            isStale = tile.isStale,
            severity = tile.severity,
            connectionLabel = tile.connectionLabel,
            isOutOfRange = tile.isOutOfRange,
            hadOverflow = tile.hadOverflow,
            statsMin = stats?.min?.let { formatDecimal(it) } ?: "--",
            statsAvg = stats?.avg?.let { formatDecimal(it) } ?: "--",
            statsMax = stats?.max?.let { formatDecimal(it) } ?: "--",
            sampleCount = stats?.sampleCount ?: 0,
            counters = snap?.counters?.let { c ->
                CounterDisplay(c.received, c.outOfRange, c.info, c.warn, c.error,
                    c.broken, c.lost, c.reconnects, c.restarts, c.missing)
            } ?: CounterDisplay(0, 0, 0, 0, 0, 0, 0, 0, 0, 0),
            oorDetail = oorDetail,
        )
    }

    fun mapHeader(state: MonitorState, startedAt: Long, now: Long): HeaderDisplay {
        val elapsed = (now - startedAt).coerceAtLeast(0)
        val secs = (elapsed / 1000) % 60
        val mins = (elapsed / 60_000) % 60
        val hrs = elapsed / 3_600_000
        val timeStr = "%02d:%02d:%02d".format(hrs, mins, secs)

        val counts = mutableMapOf<ConnectionState, Int>()
        for ((_, ds) in state.devices) {
            counts[ds.connectionState] = (counts[ds.connectionState] ?: 0) + 1
        }

        return HeaderDisplay(recordingTime = timeStr, statusCounts = counts)
    }

    private fun formatDecimal(value: Double): String = "%.1f".format(value)
}
