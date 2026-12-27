package com.noman.device_monitor.domain.protocol

import com.noman.device_monitor.domain.model.DeviceId

object DiscoveryParser {

    data class DiscoveryEntry(val id: DeviceId, val port: Int)

    fun parse(line: String): List<DiscoveryEntry> {
        if (!line.startsWith("DEVICES;")) return emptyList()
        return line.split(";").drop(1).mapNotNull { part ->
            val colon = part.indexOf(':')
            if (colon < 1) return@mapNotNull null
            val id = part.substring(0, colon)
            val port = part.substring(colon + 1).toIntOrNull() ?: return@mapNotNull null
            if (port <= 0) return@mapNotNull null
            DiscoveryEntry(DeviceId(id), port)
        }
    }
}
