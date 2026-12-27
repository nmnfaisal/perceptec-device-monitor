package com.noman.device_monitor.domain

import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.ParsedLine
import com.noman.device_monitor.domain.model.StatusLevel
import com.noman.device_monitor.domain.protocol.LineParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class LineParserTest {

    // --- Valid lines ---

    @Test
    fun `valid data line`() {
        val result = LineParser.parse("D;1042;1765890000123;51.7")
        val data = assertIs<ParsedLine.Data>(result)
        assertEquals(1042L, data.seq)
        assertEquals(1765890000123L, data.timestamp)
        assertEquals(51.7, data.value)
    }

    @Test
    fun `valid data line with negative value`() {
        val result = LineParser.parse("D;1;1765890000123;-3.4")
        val data = assertIs<ParsedLine.Data>(result)
        assertEquals(-3.4, data.value)
    }

    @Test
    fun `valid status line`() {
        val result = LineParser.parse("S;1043;1765890000140;WARN;SENSOR_DRIFT;Sensor needs calibration")
        val status = assertIs<ParsedLine.Status>(result)
        assertEquals(1043L, status.seq)
        assertEquals(1765890000140L, status.timestamp)
        assertEquals(StatusLevel.WARN, status.level)
        assertEquals("SENSOR_DRIFT", status.code)
        assertEquals("Sensor needs calibration", status.message)
    }

    @Test
    fun `valid HELLO line`() {
        val result = LineParser.parse(
            "HELLO;id=DEV-01;type=PRESSURE;unit=kPa;rate=50;min=40;max=60;boot=7F3A;next=1;buffer=3000"
        )
        val hello = assertIs<ParsedLine.Hello>(result)
        assertEquals(DeviceId("DEV-01"), hello.id)
        assertEquals("PRESSURE", hello.type)
        assertEquals("kPa", hello.unit)
        assertEquals(50, hello.rate)
        assertEquals(40.0, hello.min)
        assertEquals(60.0, hello.max)
        assertEquals("7F3A", hello.boot)
        assertEquals(1L, hello.next)
        assertEquals(3000, hello.buffer)
    }

    // --- Broken lines ---

    @Test
    fun `broken value 5l dot 2`() {
        val result = LineParser.parse("D;1;1765890000123;5l.2")
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `truncated data line is broken`() {
        val result = LineParser.parse("D;1;1765890000123")
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `extra field in data line is broken`() {
        val result = LineParser.parse("D;1;1765890000123;51.7;extra")
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `missing field in data line is broken`() {
        val result = LineParser.parse("D;1")
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `empty value in data line is broken`() {
        val result = LineParser.parse("D;1;1765890000123;")
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `value without decimal is broken`() {
        val result = LineParser.parse("D;1;1765890000123;51")
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `value with two decimals is broken`() {
        val result = LineParser.parse("D;1;1765890000123;51.72")
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `status message with embedded semicolon is preserved`() {
        val result = LineParser.parse("S;1;1765890000123;ERROR;BUFFER_OVERFLOW;Events 1-250 discarded;extra detail")
        val status = assertIs<ParsedLine.Status>(result)
        assertEquals("Events 1-250 discarded;extra detail", status.message)
    }

    @Test
    fun `over-long line is broken`() {
        val long = "D;" + "1".repeat(5000)
        val result = LineParser.parse(long)
        assertIs<ParsedLine.Broken>(result)
    }

    @Test
    fun `empty line is broken`() {
        assertIs<ParsedLine.Broken>(LineParser.parse(""))
    }

    @Test
    fun `random garbage is broken`() {
        assertIs<ParsedLine.Broken>(LineParser.parse("not a protocol line at all"))
    }

    @Test
    fun `unknown level in status is broken`() {
        val result = LineParser.parse("S;1;1765890000123;DEBUG;CODE;msg")
        assertIs<ParsedLine.Broken>(result)
    }
}
