package com.noman.device_monitor.domain

import com.noman.device_monitor.domain.model.DeviceCommand
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.EventRecord
import com.noman.device_monitor.domain.model.ParsedLine
import com.noman.device_monitor.domain.model.StatusLevel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DeviceMonitorTest {

    // --- helpers ---

    private fun hello(
        boot: String = "BOOT1",
        next: Long = 1,
        min: Double = 40.0,
        max: Double = 60.0,
        buffer: Int = 3000,
    ) = ParsedLine.Hello(
        id = DeviceId("DEV-01"), type = "PRESSURE", unit = "kPa",
        rate = 50, min = min, max = max, boot = boot, next = next, buffer = buffer,
    )

    private fun data(seq: Long, value: Double, ts: Long = 1_000_000L + seq * 20) =
        ParsedLine.Data(seq = seq, timestamp = ts, value = value)

    private fun status(
        seq: Long,
        level: StatusLevel = StatusLevel.INFO,
        code: String = "TEST",
        message: String = "test msg",
        ts: Long = 1_000_000L + seq * 20,
    ) = ParsedLine.Status(seq = seq, timestamp = ts, level = level, code = code, message = message)

    private val T0 = 100_000L

    /** Feed sequential data starting at [from] with values in range. */
    private fun feedClean(
        monitor: DeviceMonitor,
        from: Long,
        to: Long,
        baseTime: Long = T0,
        value: Double = 50.0,
    ): List<MonitorOutput> = (from..to).map { seq ->
        monitor.onEvent(data(seq, value), baseTime + seq)
    }

    // --- clean stream ---

    @Test
    fun `clean stream counts received and sets current value`() {
        val m = DeviceMonitor(hello())
        feedClean(m, 1, 5, value = 50.0)
        val snap = m.snapshot(T0 + 10)
        assertEquals(5, snap.counters.received)
        assertEquals(50.0, snap.currentValue)
        assertEquals(0, snap.counters.lost)
        assertEquals(0, snap.counters.missing)
    }

    // --- gap and RESEND ---

    @Test
    fun `single gap emits RESEND and counts lost`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(2, 50.0), T0 + 2)
        val out = m.onEvent(data(4, 50.0), T0 + 4) // gap at 3

        val resend = out.commands.filterIsInstance<DeviceCommand.Resend>()
        assertEquals(1, resend.size)
        assertEquals(3L, resend[0].from)
        assertEquals(3L, resend[0].to)
        assertEquals(1, m.snapshot(T0 + 4).counters.lost)
    }

    @Test
    fun `RESEND fill is accepted and does not add duplicates`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(2, 50.0), T0 + 2)
        m.onEvent(data(4, 50.0), T0 + 4) // gap at 3
        val fillOut = m.onEvent(data(3, 50.0), T0 + 5) // fill the gap

        assertEquals(4, m.snapshot(T0 + 5).counters.received)
        // No new RESEND on fill
        assertTrue(fillOut.commands.filterIsInstance<DeviceCommand.Resend>().isEmpty())
    }

    @Test
    fun `gap left unfilled becomes missing after 3 retries`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0)
        m.onEvent(data(3, 50.0), T0 + 1) // gap at 2

        // 3 retry ticks, 1 second apart
        m.tick(T0 + 1001)  // retry 2
        m.tick(T0 + 2001)  // retry 3
        val out = m.tick(T0 + 3001) // exhausted → missing

        val missing = out.records.filterIsInstance<EventRecord.Missing>()
        assertEquals(1, missing.size)
        assertEquals(2L, missing[0].seq)
        assertEquals(1, m.snapshot(T0 + 3001).counters.missing)
    }

    // --- dedup ---

    @Test
    fun `duplicate below watermark is dropped`() {
        val m = DeviceMonitor(hello())
        feedClean(m, 1, 5)
        m.committed("BOOT1", 5, T0 + 100)
        m.tick(T0 + 500) // ACK emitted, watermark at 5

        val out = m.onEvent(data(3, 50.0), T0 + 600) // dup: seq 3 <= watermark
        assertTrue(out.records.isEmpty())
        assertEquals(5, m.snapshot(T0 + 600).counters.received) // unchanged
    }

    @Test
    fun `duplicate in received set above watermark is dropped`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(2, 50.0), T0 + 2)
        // Don't commit, so watermark stays at 0. seq 1,2 are in accountedAbove.

        val out = m.onEvent(data(2, 50.0), T0 + 3) // dup above watermark
        assertTrue(out.records.isEmpty())
        assertEquals(2, m.snapshot(T0 + 3).counters.received) // unchanged
    }

    @Test
    fun `dedup handles seq up to buffer size behind newest`() {
        val m = DeviceMonitor(hello(buffer = 3000))
        // Feed 3000 events without committing
        for (seq in 1L..3000L) {
            m.onEvent(data(seq, 50.0), T0 + seq)
        }
        assertEquals(3000, m.snapshot(T0 + 3001).counters.received)

        // Reconnect replay of seq 1 — should be deduped
        val out = m.onEvent(data(1, 50.0), T0 + 3002)
        assertTrue(out.records.isEmpty())
        assertEquals(3000, m.snapshot(T0 + 3002).counters.received)
    }

    // --- restart ---

    @Test
    fun `restart detected by boot id change finalises open gaps`() {
        val m = DeviceMonitor(hello(boot = "BOOT1"))
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(3, 50.0), T0 + 3) // gap at 2

        val out = m.onHello(hello(boot = "BOOT2", next = 1), T0 + 10)

        // Open gap at 2 becomes missing
        val missing = out.records.filterIsInstance<EventRecord.Missing>()
        assertTrue(missing.any { it.seq == 2L && it.bootId == "BOOT1" })

        val snap = m.snapshot(T0 + 10)
        assertEquals(1, snap.counters.restarts)
        assertEquals(1, snap.counters.missing)
        // Current value cleared (new boot, no readings yet)
        assertNull(snap.currentValue)
    }

    // --- watermark on first connect ---

    @Test
    fun `first connect with next greater than 1 sets watermark to next minus 1`() {
        val m = DeviceMonitor(hello(next = 5))
        // First event is seq 5 — no gap expected
        val out = m.onEvent(data(5, 50.0), T0 + 1)
        assertTrue(out.commands.filterIsInstance<DeviceCommand.Resend>().isEmpty())
        assertEquals(0, m.snapshot(T0 + 1).counters.lost)
    }

    // --- current value ---

    @Test
    fun `resent older value does not move current value`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(3, 55.0), T0 + 3) // gap at 2, current = 55.0

        assertEquals(55.0, m.snapshot(T0 + 3).currentValue)

        m.onEvent(data(2, 52.0), T0 + 5) // fill gap, older seq
        assertEquals(55.0, m.snapshot(T0 + 5).currentValue) // unchanged
        assertEquals(3, m.snapshot(T0 + 5).counters.received) // counted
    }

    // --- out of range ---

    @Test
    fun `value at min boundary is in range`() {
        val m = DeviceMonitor(hello(min = 40.0, max = 60.0))
        m.onEvent(data(1, 40.0), T0 + 1) // exactly min
        assertEquals(0, m.snapshot(T0 + 1).counters.outOfRange)
        assertEquals(false, m.snapshot(T0 + 1).isOutOfRange)
    }

    @Test
    fun `value at max boundary is in range`() {
        val m = DeviceMonitor(hello(min = 40.0, max = 60.0))
        m.onEvent(data(1, 60.0), T0 + 1) // exactly max
        assertEquals(0, m.snapshot(T0 + 1).counters.outOfRange)
        assertEquals(false, m.snapshot(T0 + 1).isOutOfRange)
    }

    @Test
    fun `value outside range is counted and flagged`() {
        val m = DeviceMonitor(hello(min = 40.0, max = 60.0))
        m.onEvent(data(1, 39.9), T0 + 1) // below min
        m.onEvent(data(2, 60.1), T0 + 2) // above max

        val snap = m.snapshot(T0 + 2)
        assertEquals(2, snap.counters.outOfRange)
        assertEquals(true, snap.isOutOfRange) // current value (highest seq) is out of range
    }

    // --- status counting ---

    @Test
    fun `status messages counted per level`() {
        val m = DeviceMonitor(hello())
        m.onEvent(status(1, StatusLevel.INFO, "CALIBRATION_OK"), T0 + 1)
        m.onEvent(status(2, StatusLevel.WARN, "SENSOR_DRIFT"), T0 + 2)
        m.onEvent(status(3, StatusLevel.ERROR, "SENSOR_FAULT"), T0 + 3)
        m.onEvent(status(4, StatusLevel.INFO, "SELF_TEST_OK"), T0 + 4)

        val c = m.snapshot(T0 + 4).counters
        assertEquals(2, c.info)
        assertEquals(1, c.warn)
        assertEquals(1, c.error)
    }

    // --- ACK watermark ---

    @Test
    fun `ACK never advances past an open gap`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0)
        m.onEvent(data(2, 50.0), T0 + 1)
        m.onEvent(data(4, 50.0), T0 + 2) // gap at 3
        m.onEvent(data(5, 50.0), T0 + 3)

        // Commit all received seqs
        m.committed("BOOT1", 5, T0 + 100)
        val out = m.tick(T0 + 500) // cadence triggers

        val ack = out.commands.filterIsInstance<DeviceCommand.Ack>()
        if (ack.isNotEmpty()) {
            // ACK must NOT go past 2 (gap at 3)
            assertTrue(ack[0].seq <= 2, "ACK ${ack[0].seq} passed gap at 3")
        }
    }

    // --- lost counting ---

    @Test
    fun `lost counted on gap detection even when later recovered`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(3, 50.0), T0 + 3) // gap at 2 → lost += 1

        assertEquals(1, m.snapshot(T0 + 3).counters.lost)

        m.onEvent(data(2, 50.0), T0 + 5) // fill the gap
        // Lost count does NOT decrease
        assertEquals(1, m.snapshot(T0 + 5).counters.lost)
    }

    // --- overflow ---

    @Test
    fun `overflow marks missing only never-received seqs in discarded range`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(2, 50.0), T0 + 2)
        m.onEvent(data(5, 50.0), T0 + 5) // gaps at 3, 4

        // Overflow discards 1-5; of those, 1,2,5 were received; 3,4 were not
        val out = m.onEvent(
            status(6, StatusLevel.ERROR, "BUFFER_OVERFLOW", "Events 1-5 discarded"),
            T0 + 6,
        )

        val missing = out.records.filterIsInstance<EventRecord.Missing>()
        val missingSeqs = missing.map { it.seq }.toSet()
        assertEquals(setOf(3L, 4L), missingSeqs)

        val snap = m.snapshot(T0 + 6)
        assertEquals(2, snap.counters.missing)
        assertTrue(snap.hadOverflow)
    }

    // --- stop ---

    @Test
    fun `open gaps become missing at stop`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(3, 50.0), T0 + 3) // gap at 2

        val out = m.stop(T0 + 10)

        val missing = out.records.filterIsInstance<EventRecord.Missing>()
        assertEquals(1, missing.size)
        assertEquals(2L, missing[0].seq)
        assertEquals(1, m.snapshot(T0 + 10).counters.missing)
    }

    // --- same-boot reconnect ---

    @Test
    fun `same-boot reconnect emits Reconnect record and increments counter`() {
        val m = DeviceMonitor(hello(boot = "BOOT1"))
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(2, 50.0), T0 + 2)

        val out = m.onHello(hello(boot = "BOOT1", next = 3), T0 + 100)

        val reconnects = out.records.filterIsInstance<EventRecord.Reconnect>()
        assertEquals(1, reconnects.size)
        assertEquals("BOOT1", reconnects[0].bootId)
        assertEquals(T0 + 100, reconnects[0].arrivalTime)
        assertEquals(1, m.snapshot(T0 + 100).counters.reconnects)
    }

    @Test
    fun `same-boot reconnect preserves watermark and counters`() {
        val m = DeviceMonitor(hello(boot = "BOOT1"))
        feedClean(m, 1, 5)
        m.committed("BOOT1", 5, T0 + 50)

        m.onHello(hello(boot = "BOOT1", next = 6), T0 + 100)

        val snap = m.snapshot(T0 + 100)
        assertEquals(5, snap.counters.received)
        assertEquals(1, snap.counters.reconnects)
    }

    // --- missing record timestamps ---

    @Test
    fun `missing records from retries carry arrival time`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0)
        m.onEvent(data(3, 50.0), T0 + 1) // gap at 2

        m.tick(T0 + 1001)
        m.tick(T0 + 2001)
        val out = m.tick(T0 + 3001) // exhausted → missing

        val missing = out.records.filterIsInstance<EventRecord.Missing>()
        assertEquals(1, missing.size)
        assertEquals(T0 + 3001, missing[0].arrivalTime)
    }

    @Test
    fun `missing records from stop carry arrival time`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(3, 50.0), T0 + 3) // gap at 2

        val stopTime = T0 + 10_000
        val out = m.stop(stopTime)

        val missing = out.records.filterIsInstance<EventRecord.Missing>()
        assertEquals(1, missing.size)
        assertEquals(stopTime, missing[0].arrivalTime)
    }

    // --- broken lines ---

    @Test
    fun `broken line is counted but does not affect sequence tracking`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(ParsedLine.Broken("garbage"), T0 + 2)
        m.onEvent(data(2, 50.0), T0 + 3)

        val snap = m.snapshot(T0 + 3)
        assertEquals(2, snap.counters.received)
        assertEquals(1, snap.counters.broken)
        assertEquals(0, snap.counters.lost) // no gap — broken has no seq
    }

    // --- 30-second window ---

    @Test
    fun `30-second window stats are computed correctly`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 45.0), T0)
        m.onEvent(data(2, 55.0), T0 + 1)
        m.onEvent(data(3, 50.0), T0 + 2)

        val stats = m.snapshot(T0 + 3).stats30s
        assertEquals(45.0, stats.min)
        assertEquals(55.0, stats.max)
        assertEquals(50.0, stats.avg)
        assertEquals(3, stats.sampleCount)
    }

    @Test
    fun `30-second window drops old values`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 45.0), T0)           // old
        m.onEvent(data(2, 55.0), T0 + 29_000)  // still in window at T0+30_001
        m.onEvent(data(3, 50.0), T0 + 30_000)  // in window

        val stats = m.snapshot(T0 + 30_001).stats30s
        assertEquals(2, stats.sampleCount)
        assertEquals(50.0, stats.min)
        assertEquals(55.0, stats.max)
    }

    // --- RESEND_UNAVAILABLE ---

    @Test
    fun `RESEND_UNAVAILABLE marks affected seqs as missing`() {
        val m = DeviceMonitor(hello())
        m.onEvent(data(1, 50.0), T0 + 1)
        m.onEvent(data(4, 50.0), T0 + 4) // gaps at 2, 3

        val out = m.onEvent(
            status(5, StatusLevel.WARN, "RESEND_UNAVAILABLE", "Events 2-3 are no longer available"),
            T0 + 5,
        )

        val missing = out.records.filterIsInstance<EventRecord.Missing>()
        assertEquals(setOf(2L, 3L), missing.map { it.seq }.toSet())
        assertEquals(2, m.snapshot(T0 + 5).counters.missing)
    }
}
