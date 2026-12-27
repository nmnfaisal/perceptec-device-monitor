package com.noman.device_monitor.ui

import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.Counters
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceSnapshot
import com.noman.device_monitor.domain.model.DeviceState
import com.noman.device_monitor.domain.model.MonitorState
import com.noman.device_monitor.domain.model.WindowStats
import com.noman.device_monitor.ui.common.DisplayMapper
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DisplayMapperTest {

    private val dev1 = DeviceId("DEV-01")
    private val baseSnapshot = DeviceSnapshot(
        deviceId = dev1, type = "TEMP", unit = "C",
        rangeMin = 0.0, rangeMax = 100.0,
        currentValue = 25.3,
        counters = Counters(
            received = 10, outOfRange = 1, info = 3, warn = 2, error = 1,
            broken = 0, lost = 2, reconnects = 1, restarts = 0, missing = 1
        ),
        stats30s = WindowStats(min = 20.0, max = 30.0, avg = 25.0, sampleCount = 50),
    )

    @Test
    fun `Live device shows value normally, not stale`() {
        val state = DeviceState(ConnectionState.LIVE, baseSnapshot)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("25.3 C", tile.valueText)
        assertFalse(tile.isStale)
        assertEquals(DisplayMapper.Severity.NORMAL, tile.severity)
    }

    @Test
    fun `Silent device shows value with stale flag`() {
        val state = DeviceState(ConnectionState.SILENT, baseSnapshot)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("25.3 C", tile.valueText)
        assertTrue(tile.isStale)
        assertEquals(DisplayMapper.Severity.WARNING, tile.severity)
    }

    @Test
    fun `Connecting device shows dashes`() {
        val state = DeviceState(ConnectionState.CONNECTING, baseSnapshot)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("--", tile.valueText)
        assertTrue(tile.isStale)
    }

    @Test
    fun `Reconnecting device shows dashes`() {
        val state = DeviceState(ConnectionState.RECONNECTING, baseSnapshot)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("--", tile.valueText)
        assertTrue(tile.isStale)
        assertEquals(DisplayMapper.Severity.WARNING, tile.severity)
    }

    @Test
    fun `Error state is CRITICAL severity`() {
        val state = DeviceState(ConnectionState.ERROR, baseSnapshot)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals(DisplayMapper.Severity.CRITICAL, tile.severity)
    }

    @Test
    fun `30s stats shown when available`() {
        val state = DeviceState(ConnectionState.LIVE, baseSnapshot)
        val detail = DisplayMapper.mapDetail(dev1, state)
        assertEquals("20.0", detail.statsMin)
        assertEquals("25.0", detail.statsAvg)
        assertEquals("30.0", detail.statsMax)
        assertEquals(50, detail.sampleCount)
    }

    @Test
    fun `30s stats show dashes when empty`() {
        val snap = baseSnapshot.copy(stats30s = WindowStats())
        val state = DeviceState(ConnectionState.LIVE, snap)
        val detail = DisplayMapper.mapDetail(dev1, state)
        assertEquals("--", detail.statsMin)
        assertEquals("--", detail.statsAvg)
        assertEquals("--", detail.statsMax)
        assertEquals(0, detail.sampleCount)
    }

    @Test
    fun `counters are passed through correctly`() {
        val state = DeviceState(ConnectionState.LIVE, baseSnapshot)
        val detail = DisplayMapper.mapDetail(dev1, state)
        assertEquals(10, detail.counters.received)
        assertEquals(1, detail.counters.outOfRange)
        assertEquals(3, detail.counters.info)
        assertEquals(2, detail.counters.warn)
        assertEquals(1, detail.counters.error)
        assertEquals(0, detail.counters.broken)
        assertEquals(2, detail.counters.lost)
        assertEquals(1, detail.counters.reconnects)
        assertEquals(0, detail.counters.restarts)
        assertEquals(1, detail.counters.missing)
    }

    @Test
    fun `severity is CRITICAL on buffer overflow`() {
        val snap = baseSnapshot.copy(hadOverflow = true)
        val state = DeviceState(ConnectionState.LIVE, snap)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals(DisplayMapper.Severity.CRITICAL, tile.severity)
    }

    @Test
    fun `out of range is flagged`() {
        val snap = baseSnapshot.copy(isOutOfRange = true)
        val state = DeviceState(ConnectionState.LIVE, snap)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertTrue(tile.isOutOfRange)
    }

    @Test
    fun `header shows recording time and status counts`() {
        val state = MonitorState(
            isRunning = true,
            devices = mapOf(
                DeviceId("A") to DeviceState(ConnectionState.LIVE),
                DeviceId("B") to DeviceState(ConnectionState.LIVE),
                DeviceId("C") to DeviceState(ConnectionState.SILENT),
            ),
        )
        val header = DisplayMapper.mapHeader(state, startedAt = 0, now = 65_000)
        assertEquals("00:01:05", header.recordingTime)
        assertEquals(2, header.statusCounts[ConnectionState.LIVE])
        assertEquals(1, header.statusCounts[ConnectionState.SILENT])
    }

    @Test
    fun `header shows hours when recording exceeds one hour`() {
        val state = MonitorState(isRunning = true)
        val header = DisplayMapper.mapHeader(state, startedAt = 0, now = 3_661_000)
        assertEquals("01:01:01", header.recordingTime)
    }

    @Test
    fun `null snapshot with connecting shows dashes and empty type`() {
        val state = DeviceState(ConnectionState.CONNECTING, snapshot = null)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("--", tile.valueText)
        assertEquals("", tile.type)
    }

    @Test
    fun `foot note shows reconnecting text`() {
        val state = DeviceState(ConnectionState.RECONNECTING, baseSnapshot)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("Reconnecting", tile.footNote)
    }

    @Test
    fun `foot note is empty when badge present`() {
        val snap = baseSnapshot.copy(isOutOfRange = true)
        val state = DeviceState(ConnectionState.LIVE, snap)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("", tile.footNote)
    }

    @Test
    fun `foot note shows silent text`() {
        val state = DeviceState(ConnectionState.SILENT, baseSnapshot)
        val tile = DisplayMapper.mapTile(dev1, state)
        assertEquals("No data", tile.footNote)
    }

    @Test
    fun `oor detail shows below range`() {
        val snap = baseSnapshot.copy(currentValue = -5.0, isOutOfRange = true)
        val state = DeviceState(ConnectionState.LIVE, snap)
        val detail = DisplayMapper.mapDetail(dev1, state)
        assertEquals("OUT OF RANGE \u00B7 BELOW 0.0", detail.oorDetail)
    }

    @Test
    fun `oor detail shows above range`() {
        val snap = baseSnapshot.copy(currentValue = 150.0, isOutOfRange = true)
        val state = DeviceState(ConnectionState.LIVE, snap)
        val detail = DisplayMapper.mapDetail(dev1, state)
        assertEquals("OUT OF RANGE \u00B7 ABOVE 100.0", detail.oorDetail)
    }

    @Test
    fun `oor detail is empty when in range`() {
        val state = DeviceState(ConnectionState.LIVE, baseSnapshot)
        val detail = DisplayMapper.mapDetail(dev1, state)
        assertEquals("", detail.oorDetail)
    }
}
