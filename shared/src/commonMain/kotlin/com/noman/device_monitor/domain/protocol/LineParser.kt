package com.noman.device_monitor.domain.protocol

import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.ParsedLine
import com.noman.device_monitor.domain.model.StatusLevel

object LineParser {

    const val MAX_LINE_LENGTH = 4096

    private val VALUE_PATTERN = Regex("""-?\d+\.\d""")

    fun parse(line: String): ParsedLine {
        if (line.length > MAX_LINE_LENGTH) {
            return ParsedLine.Broken(line.substring(0, MAX_LINE_LENGTH))
        }
        return when {
            line.startsWith("HELLO;") -> parseHello(line)
            line.startsWith("D;") -> parseData(line)
            line.startsWith("S;") -> parseStatus(line)
            else -> ParsedLine.Broken(line)
        }
    }

    private fun parseData(line: String): ParsedLine {
        val parts = line.split(";")
        if (parts.size != 4) return ParsedLine.Broken(line)

        val seq = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return ParsedLine.Broken(line)
        val timestamp = parts[2].toLongOrNull()?.takeIf { it > 0 } ?: return ParsedLine.Broken(line)
        if (!VALUE_PATTERN.matches(parts[3])) return ParsedLine.Broken(line)
        val value = parts[3].toDoubleOrNull() ?: return ParsedLine.Broken(line)

        return ParsedLine.Data(seq = seq, timestamp = timestamp, value = value)
    }

    private fun parseStatus(line: String): ParsedLine {
        val parts = line.split(";", limit = 6)
        if (parts.size != 6) return ParsedLine.Broken(line)

        val seq = parts[1].toLongOrNull()?.takeIf { it > 0 } ?: return ParsedLine.Broken(line)
        val timestamp = parts[2].toLongOrNull()?.takeIf { it > 0 } ?: return ParsedLine.Broken(line)
        val level = StatusLevel.entries.find { it.name == parts[3] } ?: return ParsedLine.Broken(line)
        val code = parts[4].takeIf { it.isNotEmpty() } ?: return ParsedLine.Broken(line)
        val message = parts[5]

        return ParsedLine.Status(seq = seq, timestamp = timestamp, level = level, code = code, message = message)
    }

    private fun parseHello(line: String): ParsedLine {
        val parts = line.split(";")
        if (parts.size != 10) return ParsedLine.Broken(line)

        val fields = mutableMapOf<String, String>()
        for (i in 1 until parts.size) {
            val eq = parts[i].indexOf('=')
            if (eq < 0) return ParsedLine.Broken(line)
            fields[parts[i].substring(0, eq)] = parts[i].substring(eq + 1)
        }

        val id = fields["id"]?.takeIf { it.isNotBlank() } ?: return ParsedLine.Broken(line)
        val type = fields["type"]?.takeIf { it.isNotBlank() } ?: return ParsedLine.Broken(line)
        val unit = fields["unit"]?.takeIf { it.isNotBlank() } ?: return ParsedLine.Broken(line)
        val rate = fields["rate"]?.toIntOrNull()?.takeIf { it > 0 } ?: return ParsedLine.Broken(line)
        val min = fields["min"]?.toDoubleOrNull() ?: return ParsedLine.Broken(line)
        val max = fields["max"]?.toDoubleOrNull() ?: return ParsedLine.Broken(line)
        val boot = fields["boot"]?.takeIf { it.isNotBlank() } ?: return ParsedLine.Broken(line)
        val next = fields["next"]?.toLongOrNull()?.takeIf { it >= 1 } ?: return ParsedLine.Broken(line)
        val buffer = fields["buffer"]?.toIntOrNull()?.takeIf { it > 0 } ?: return ParsedLine.Broken(line)

        return ParsedLine.Hello(
            id = DeviceId(id),
            type = type,
            unit = unit,
            rate = rate,
            min = min,
            max = max,
            boot = boot,
            next = next,
            buffer = buffer,
        )
    }
}
