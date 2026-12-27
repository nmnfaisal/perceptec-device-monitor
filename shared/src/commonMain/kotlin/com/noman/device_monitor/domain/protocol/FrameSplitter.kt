package com.noman.device_monitor.domain.protocol

class FrameSplitter {

    private val buffer = StringBuilder()

    fun feed(chunk: String): List<String> {
        buffer.append(chunk)
        val lines = mutableListOf<String>()
        while (true) {
            val idx = buffer.indexOf('\n')
            if (idx < 0) break
            lines.add(buffer.substring(0, idx))
            buffer.delete(0, idx + 1)
        }
        return lines
    }
}
