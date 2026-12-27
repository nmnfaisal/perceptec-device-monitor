package com.noman.device_monitor.diagnostics

import com.noman.device_monitor.domain.EventLog
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class ConsoleEventLog(
    private val deviceFilter: String? = null,
    colorMode: String = "auto",
) : EventLog {

    private val fmt = DateTimeFormatter.ofPattern("HH:mm:ss.SSS").withZone(ZoneId.systemDefault())

    private val useColor: Boolean = when (colorMode.lowercase()) {
        "always" -> true
        "never" -> false
        else -> System.console() != null
    }

    override fun line(device: String, outgoing: Boolean, message: String) {
        if (deviceFilter != null && device != deviceFilter && device != "disc") return

        val ts = fmt.format(Instant.now())
        val glyph = if (outgoing) "\u2192" else "\u2190"
        val paddedDevice = device.padEnd(6)
        val plain = "$ts  $glyph  $paddedDevice  $message"

        if (!useColor) {
            println(plain)
            return
        }

        val coloredGlyph: String
        val coloredMessage: String
        val isMeta = message.startsWith("(")

        if (outgoing) {
            coloredGlyph = "\u001B[36m$glyph\u001B[0m"
            coloredMessage = "\u001B[36m$message\u001B[0m"
        } else if (isMeta) {
            coloredGlyph = "\u001B[90m$glyph\u001B[0m"
            coloredMessage = "\u001B[90m$message\u001B[0m"
        } else if (message.startsWith("D;")) {
            coloredGlyph = glyph
            coloredMessage = message
        } else {
            coloredGlyph = "\u001B[34m$glyph\u001B[0m"
            coloredMessage = "\u001B[34m$message\u001B[0m"
        }

        println("$ts  $coloredGlyph  $paddedDevice  $coloredMessage")
    }
}
