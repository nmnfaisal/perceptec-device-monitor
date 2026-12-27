package com.noman.device_monitor.domain

import com.noman.device_monitor.domain.model.Counters
import com.noman.device_monitor.domain.model.DeviceCommand
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceSnapshot
import com.noman.device_monitor.domain.model.EventRecord
import com.noman.device_monitor.domain.model.ParsedLine
import com.noman.device_monitor.domain.model.StatusLevel
import com.noman.device_monitor.domain.model.WindowStats
import kotlin.math.max
import kotlin.math.min

data class MonitorOutput(
    val commands: List<DeviceCommand> = emptyList(),
    val records: List<EventRecord> = emptyList(),
)

class DeviceMonitor(hello: ParsedLine.Hello) {

    val deviceId: DeviceId = hello.id
    val type: String = hello.type
    val unit: String = hello.unit
    val rate: Int = hello.rate
    val rangeMin: Double = hello.min
    val rangeMax: Double = hello.max
    private val bufferSize: Int = hello.buffer

    // Boot and sequence state
    private var currentBootId: String = hello.boot
    private var lowestUnaccounted: Long = hello.next
    private val accountedAbove: MutableSet<Long> = mutableSetOf()
    private var expectedNextSeq: Long = hello.next
    private var maxCommitted: Long = hello.next - 1

    // ACK tracking
    private var lastSentAck: Long = hello.next - 1
    private var lastAckTime: Long = 0L
    private var eventsSinceAck: Int = 0
    private val contiguousHigh: Long get() = lowestUnaccounted - 1
    private val safeAckHigh: Long get() = min(contiguousHigh, maxCommitted)

    // RESEND tracking
    private class ResendInfo(var attempts: Int, var lastAttemptTime: Long)
    private val pendingResends: MutableMap<Long, ResendInfo> = mutableMapOf()

    // Display state
    private var currentValue: Double? = null
    private var currentValueSeq: Long = 0L
    private var isCurrentOutOfRange: Boolean = false
    private val recentValues: ArrayDeque<TimedValue> = ArrayDeque()
    private class TimedValue(val time: Long, val value: Double)

    // Counters
    private var received: Long = 0
    private var outOfRangeCount: Long = 0
    private var infoCount: Long = 0
    private var warnCount: Long = 0
    private var errorCount: Long = 0
    private var brokenCount: Long = 0
    private var lostCount: Long = 0
    private var reconnectCount: Long = 0
    private var restartCount: Long = 0
    private var missingCount: Long = 0
    private var hadOverflow: Boolean = false

    // --- Public API ---

    fun onEvent(event: ParsedLine, now: Long): MonitorOutput = when (event) {
        is ParsedLine.Hello -> MonitorOutput()
        is ParsedLine.Data -> handleData(event, now)
        is ParsedLine.Status -> handleStatus(event, now)
        is ParsedLine.Broken -> handleBroken(event, now)
    }

    fun onHello(hello: ParsedLine.Hello, now: Long): MonitorOutput {
        if (hello.boot == currentBootId) {
            reconnectCount++
            return MonitorOutput(records = listOf(EventRecord.Reconnect(now, currentBootId)))
        }

        val records = mutableListOf<EventRecord>()
        finalisePendingGaps("device restarted", now, records)
        records.add(EventRecord.Restart(now, currentBootId, hello.boot, hello.next))
        restartCount++

        currentBootId = hello.boot
        lowestUnaccounted = hello.next
        accountedAbove.clear()
        expectedNextSeq = hello.next
        maxCommitted = hello.next - 1
        lastSentAck = hello.next - 1
        eventsSinceAck = 0
        currentValue = null
        currentValueSeq = 0
        isCurrentOutOfRange = false
        recentValues.clear()

        return MonitorOutput(records = records)
    }

    fun committed(bootId: String, highSeq: Long, now: Long): MonitorOutput {
        if (bootId != currentBootId) return MonitorOutput()
        maxCommitted = max(maxCommitted, highSeq)
        val commands = mutableListOf<DeviceCommand>()
        tryEmitAck(now, commands)
        return MonitorOutput(commands = commands)
    }

    fun tick(now: Long): MonitorOutput {
        val commands = mutableListOf<DeviceCommand>()
        val records = mutableListOf<EventRecord>()
        processResendRetries(now, commands, records)
        tryEmitAck(now, commands)
        return MonitorOutput(commands = commands, records = records)
    }

    fun stop(now: Long): MonitorOutput {
        val records = mutableListOf<EventRecord>()
        finalisePendingGaps("session ended", now, records)
        return MonitorOutput(records = records)
    }

    fun snapshot(now: Long): DeviceSnapshot {
        pruneWindow(now)
        return DeviceSnapshot(
            deviceId = deviceId,
            type = type,
            unit = unit,
            rangeMin = rangeMin,
            rangeMax = rangeMax,
            currentValue = currentValue,
            isOutOfRange = isCurrentOutOfRange,
            counters = Counters(
                received = received,
                outOfRange = outOfRangeCount,
                info = infoCount,
                warn = warnCount,
                error = errorCount,
                broken = brokenCount,
                lost = lostCount,
                reconnects = reconnectCount,
                restarts = restartCount,
                missing = missingCount,
            ),
            hadOverflow = hadOverflow,
            stats30s = computeWindowStats(),
        )
    }

    // --- Private handlers ---

    private fun handleData(event: ParsedLine.Data, now: Long): MonitorOutput {
        if (isDuplicate(event.seq)) return MonitorOutput()

        val commands = mutableListOf<DeviceCommand>()
        val records = mutableListOf<EventRecord>()

        pendingResends.remove(event.seq)
        accountFor(event.seq)
        detectGaps(event.seq, now, commands)
        expectedNextSeq = max(expectedNextSeq, event.seq + 1)

        val outOfRange = event.value < rangeMin || event.value > rangeMax
        received++
        if (outOfRange) outOfRangeCount++

        records.add(
            EventRecord.Data(
            bootId = currentBootId, seq = event.seq,
            deviceTimestamp = event.timestamp, arrivalTime = now,
            value = event.value, outOfRange = outOfRange,
        ))

        if (event.seq > currentValueSeq) {
            currentValueSeq = event.seq
            currentValue = event.value
            isCurrentOutOfRange = outOfRange
        }

        recentValues.addLast(TimedValue(now, event.value))
        eventsSinceAck++
        tryEmitAck(now, commands)

        return MonitorOutput(commands = commands, records = records)
    }

    private fun handleStatus(event: ParsedLine.Status, now: Long): MonitorOutput {
        if (isDuplicate(event.seq)) return MonitorOutput()

        val commands = mutableListOf<DeviceCommand>()
        val records = mutableListOf<EventRecord>()

        pendingResends.remove(event.seq)
        accountFor(event.seq)
        detectGaps(event.seq, now, commands)
        expectedNextSeq = max(expectedNextSeq, event.seq + 1)

        when (event.level) {
            StatusLevel.INFO -> infoCount++
            StatusLevel.WARN -> warnCount++
            StatusLevel.ERROR -> errorCount++
        }

        when (event.code) {
            "BUFFER_OVERFLOW" -> {
                handleOverflow(event, now, commands, records)
                return MonitorOutput(commands = commands, records = records)
            }
            "RESEND_UNAVAILABLE" -> {
                handleResendUnavailable(event, now, records)
            }
        }

        records.add(
            EventRecord.Status(
            bootId = currentBootId, seq = event.seq,
            deviceTimestamp = event.timestamp, arrivalTime = now,
            level = event.level, code = event.code, message = event.message,
        ))

        eventsSinceAck++
        tryEmitAck(now, commands)
        return MonitorOutput(commands = commands, records = records)
    }

    private fun handleBroken(event: ParsedLine.Broken, now: Long): MonitorOutput {
        brokenCount++
        return MonitorOutput(records = listOf(EventRecord.Broken(now, event.raw)))
    }

    private fun handleOverflow(
        event: ParsedLine.Status, now: Long,
        commands: MutableList<DeviceCommand>, records: MutableList<EventRecord>,
    ) {
        hadOverflow = true
        records.add(
            EventRecord.Overflow(
            bootId = currentBootId, seq = event.seq,
            deviceTimestamp = event.timestamp, arrivalTime = now,
            discardedRange = event.message,
        ))

        val range = parseRange(event.message) ?: return
        for (seq in range) {
            if (seq < lowestUnaccounted) continue
            if (seq in accountedAbove) continue
            pendingResends.remove(seq)
            records.add(EventRecord.Missing(currentBootId, seq, now, "overflow"))
            missingCount++
            accountFor(seq)
        }
        expectedNextSeq = max(expectedNextSeq, range.last + 1)
        eventsSinceAck++
        tryEmitAck(now, commands)
    }

    private fun handleResendUnavailable(
        event: ParsedLine.Status, now: Long, records: MutableList<EventRecord>,
    ) {
        val range = parseRange(event.message) ?: return
        for (seq in range) {
            if (seq < lowestUnaccounted) continue
            if (seq in accountedAbove) continue
            pendingResends.remove(seq)
            records.add(EventRecord.Missing(currentBootId, seq, now, "resend unavailable"))
            missingCount++
            accountFor(seq)
        }
    }

    // --- Helpers ---

    private fun isDuplicate(seq: Long): Boolean =
        seq < lowestUnaccounted || seq in accountedAbove

    private fun accountFor(seq: Long) {
        if (seq < lowestUnaccounted) return
        accountedAbove.add(seq)
        while (lowestUnaccounted in accountedAbove) {
            accountedAbove.remove(lowestUnaccounted)
            lowestUnaccounted++
        }
    }

    private fun detectGaps(
        receivedSeq: Long, now: Long, commands: MutableList<DeviceCommand>,
    ) {
        if (receivedSeq <= expectedNextSeq) return
        val gapFrom = expectedNextSeq
        val gapTo = receivedSeq - 1
        for (seq in gapFrom..gapTo) {
            if (seq in accountedAbove || seq < lowestUnaccounted) continue
            if (seq in pendingResends) continue
            lostCount++
            pendingResends[seq] = ResendInfo(1, now)
        }
        commands.add(DeviceCommand.Resend(gapFrom, gapTo))
    }

    private fun processResendRetries(
        now: Long,
        commands: MutableList<DeviceCommand>,
        records: MutableList<EventRecord>,
    ) {
        val retrySeqs = mutableListOf<Long>()
        val expired = mutableListOf<Long>()

        for ((seq, info) in pendingResends) {
            if (now - info.lastAttemptTime < 1000) continue
            if (info.attempts >= 3) {
                expired.add(seq)
            } else {
                info.attempts++
                info.lastAttemptTime = now
                retrySeqs.add(seq)
            }
        }

        for (seq in expired) {
            pendingResends.remove(seq)
            records.add(EventRecord.Missing(currentBootId, seq, now, "retries exhausted"))
            missingCount++
            accountFor(seq)
        }

        if (retrySeqs.isNotEmpty()) {
            commands.addAll(buildResendCommands(retrySeqs))
        }
    }

    private fun finalisePendingGaps(reason: String, now: Long, records: MutableList<EventRecord>) {
        for ((seq, _) in pendingResends) {
            records.add(EventRecord.Missing(currentBootId, seq, now, reason))
            missingCount++
            accountFor(seq)
        }
        pendingResends.clear()
    }

    private fun tryEmitAck(now: Long, commands: MutableList<DeviceCommand>) {
        val safe = safeAckHigh
        if (safe <= lastSentAck) return
        if (eventsSinceAck < 100 && now - lastAckTime < 250) return

        commands.add(DeviceCommand.Ack(safe))
        lastSentAck = safe
        lastAckTime = now
        eventsSinceAck = 0
    }

    private fun pruneWindow(now: Long) {
        while (recentValues.isNotEmpty() && recentValues.first().time < now - 30_000) {
            recentValues.removeFirst()
        }
    }

    private fun computeWindowStats(): WindowStats {
        if (recentValues.isEmpty()) return WindowStats()
        var wMin = Double.MAX_VALUE
        var wMax = -Double.MAX_VALUE
        var sum = 0.0
        for (tv in recentValues) {
            if (tv.value < wMin) wMin = tv.value
            if (tv.value > wMax) wMax = tv.value
            sum += tv.value
        }
        return WindowStats(wMin, wMax, sum / recentValues.size, recentValues.size)
    }

    companion object {
        private val RANGE_PATTERN = Regex("""Events (\d+)-(\d+)""")

        internal fun parseRange(message: String): LongRange? {
            val match = RANGE_PATTERN.find(message) ?: return null
            val from = match.groupValues[1].toLongOrNull() ?: return null
            val to = match.groupValues[2].toLongOrNull() ?: return null
            if (from < 1 || from > to) return null
            return from..to
        }

        private fun buildResendCommands(seqs: List<Long>): List<DeviceCommand.Resend> {
            val sorted = seqs.sorted()
            if (sorted.isEmpty()) return emptyList()
            val result = mutableListOf<DeviceCommand.Resend>()
            var from = sorted[0]
            var to = sorted[0]
            for (i in 1 until sorted.size) {
                if (sorted[i] == to + 1) {
                    to = sorted[i]
                } else {
                    result.add(DeviceCommand.Resend(from, to))
                    from = sorted[i]
                    to = sorted[i]
                }
            }
            result.add(DeviceCommand.Resend(from, to))
            return result
        }
    }
}
