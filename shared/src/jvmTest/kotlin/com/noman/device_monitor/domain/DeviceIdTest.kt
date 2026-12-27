package com.noman.device_monitor.domain

import com.noman.device_monitor.domain.model.DeviceId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class DeviceIdTest {

    @Test
    fun `DeviceId preserves its value`() {
        val id = DeviceId("TEMP-001")
        assertEquals("TEMP-001", id.value)
    }

    @Test
    fun `DeviceId rejects blank`() {
        assertFailsWith<IllegalArgumentException> { DeviceId("") }
        assertFailsWith<IllegalArgumentException> { DeviceId("   ") }
    }

    @Test
    fun `DeviceId toString returns the raw value`() {
        assertEquals("PRESS-003", DeviceId("PRESS-003").toString())
    }
}
