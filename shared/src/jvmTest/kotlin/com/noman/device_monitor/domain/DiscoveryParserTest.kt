package com.noman.device_monitor.domain

import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.protocol.DiscoveryParser
import kotlin.test.Test
import kotlin.test.assertEquals

class DiscoveryParserTest {

    @Test
    fun `well-formed multi-device line`() {
        val entries = DiscoveryParser.parse("DEVICES;DEV-01:7001;DEV-02:7002;DEV-03:7003")
        assertEquals(3, entries.size)
        assertEquals(DeviceId("DEV-01"), entries[0].id)
        assertEquals(7001, entries[0].port)
        assertEquals(DeviceId("DEV-03"), entries[2].id)
        assertEquals(7003, entries[2].port)
    }

    @Test
    fun `single device`() {
        val entries = DiscoveryParser.parse("DEVICES;DEV-01:7001")
        assertEquals(1, entries.size)
        assertEquals(DeviceId("DEV-01"), entries[0].id)
        assertEquals(7001, entries[0].port)
    }

    @Test
    fun `empty string returns empty list`() {
        assertEquals(emptyList(), DiscoveryParser.parse(""))
    }

    @Test
    fun `no DEVICES prefix returns empty list`() {
        assertEquals(emptyList(), DiscoveryParser.parse("HELLO;id=DEV-01"))
    }

    @Test
    fun `missing port is skipped`() {
        val entries = DiscoveryParser.parse("DEVICES;DEV-01;DEV-02:7002")
        assertEquals(1, entries.size)
        assertEquals(DeviceId("DEV-02"), entries[0].id)
    }

    @Test
    fun `empty id is skipped`() {
        val entries = DiscoveryParser.parse("DEVICES;:7001;DEV-02:7002")
        assertEquals(1, entries.size)
        assertEquals(DeviceId("DEV-02"), entries[0].id)
    }

    @Test
    fun `non-numeric port is skipped`() {
        val entries = DiscoveryParser.parse("DEVICES;DEV-01:abc;DEV-02:7002")
        assertEquals(1, entries.size)
        assertEquals(DeviceId("DEV-02"), entries[0].id)
    }
}
