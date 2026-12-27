package com.noman.device_monitor.data.device

import com.noman.device_monitor.data.*
import com.noman.device_monitor.domain.*
import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceCommand
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.ParsedLine
import com.noman.device_monitor.domain.protocol.DiscoveryParser
import com.noman.device_monitor.domain.protocol.LineParser
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.Socket
import java.net.SocketTimeoutException
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

class SocketDeviceDataSource(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val delayFn: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val log: EventLog = EventLog.NOOP,
) : DeviceDataSource {

    private val sockets = mutableMapOf<DeviceId, Socket>()
    private val writers = mutableMapOf<DeviceId, BufferedWriter>()
    private val jobs = mutableListOf<Job>()
    private val lock = Any()

    private var eventCallback: (suspend (DeviceId, DeviceEvent) -> Unit)? = null
    private var stateCallback: ((DeviceId, ConnectionState) -> Unit)? = null

    override suspend fun discover(host: String, port: Int): List<DeviceInfo> =
        withContext(Dispatchers.IO) {
            try {
                log.line("disc", true, "CONNECT :$port")
                Socket(host, port).use { socket ->
                    socket.soTimeout = 5000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    val line = reader.readLine() ?: return@withContext emptyList()
                    log.line("disc", false, line)
                    log.line("disc", false, "(closed)")
                    DiscoveryParser.parse(line).map { entry ->
                        DeviceInfo(entry.id, host, entry.port)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

    override fun startAll(
        devices: List<DeviceInfo>,
        onEvent: suspend (DeviceId, DeviceEvent) -> Unit,
        onStateChange: (DeviceId, ConnectionState) -> Unit,
    ) {
        eventCallback = onEvent
        stateCallback = onStateChange
        for (device in devices) {
            val job = scope.launch(Dispatchers.IO) {
                deviceLoop(device)
            }
            jobs.add(job)
        }
    }

    override fun send(deviceId: DeviceId, commands: List<DeviceCommand>) {
        val writer = synchronized(lock) { writers[deviceId] } ?: return
        synchronized(writer) {
            try {
                for (cmd in commands) {
                    val line = when (cmd) {
                        is DeviceCommand.Ack -> "ACK;${cmd.seq}"
                        is DeviceCommand.Resend -> "RESEND;${cmd.from};${cmd.to}"
                    }
                    log.line(deviceId.value, true, line)
                    writer.write(line)
                    writer.write("\n")
                }
                writer.flush()
            } catch (_: Exception) {}
        }
    }

    override suspend fun stop() {
        jobs.forEach { it.cancel() }
        synchronized(lock) {
            sockets.values.forEach { try { it.close() } catch (_: Exception) {} }
            sockets.clear()
            writers.clear()
        }
        jobs.forEach { it.join() }
        jobs.clear()
    }

    private suspend fun deviceLoop(device: DeviceInfo) {
        var backoff = INITIAL_BACKOFF
        val devTag = device.id.value

        var attempt = 0
        while (coroutineContext.isActive) {
            stateCallback?.invoke(device.id, ConnectionState.CONNECTING)
            log.line(devTag, true, "CONNECT :${device.port}")
            val socket: Socket
            try {
                socket = Socket(device.host, device.port)
            } catch (e: Exception) {
                if (!coroutineContext.isActive) break
                attempt++
                stateCallback?.invoke(device.id, ConnectionState.RECONNECTING)
                log.line(devTag, false, "(disconnected: ${e.message ?: "connection refused"})")
                delayFn(backoff)
                backoff = min(backoff * 2, MAX_BACKOFF)
                continue
            }

            synchronized(lock) { sockets[device.id] = socket }

            try {
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))
                synchronized(lock) { writers[device.id] = writer }

                val firstLine = reader.readLine()
                if (firstLine == null) {
                    log.line(devTag, false, "(disconnected: no HELLO)")
                    socket.close()
                    if (!coroutineContext.isActive) break
                    stateCallback?.invoke(device.id, ConnectionState.RECONNECTING)
                    eventCallback?.invoke(device.id, DeviceEvent.Disconnected)
                    delayFn(backoff)
                    backoff = min(backoff * 2, MAX_BACKOFF)
                    continue
                }

                log.line(devTag, false, firstLine)

                val hello = LineParser.parse(firstLine)
                if (hello !is ParsedLine.Hello) {
                    stateCallback?.invoke(device.id, ConnectionState.ERROR)
                    log.line(devTag, false, "(error: bad HELLO)")
                    socket.close()
                    if (!coroutineContext.isActive) break
                    delayFn(backoff)
                    backoff = min(backoff * 2, MAX_BACKOFF)
                    continue
                }

                eventCallback?.invoke(device.id, DeviceEvent.Connected(hello))

                stateCallback?.invoke(device.id, ConnectionState.LIVE)
                log.line(devTag, false, "(connected)")
                attempt = 0
                val liveStartTime = clock()
                var lastNewSeqTime = clock()
                val silenceTimeout = max(1000L, 2000L / hello.rate)

                socket.soTimeout = silenceTimeout.toInt()

                while (coroutineContext.isActive) {
                    val line: String?
                    try {
                        line = reader.readLine()
                    } catch (_: SocketTimeoutException) {
                        if (clock() - lastNewSeqTime >= silenceTimeout) {
                            stateCallback?.invoke(device.id, ConnectionState.SILENT)
                        }
                        continue
                    }

                    if (line == null) {
                        log.line(devTag, false, "(disconnected: EOF)")
                        break
                    }

                    log.line(devTag, false, line)

                    val parsed = LineParser.parse(line)
                    val now = clock()

                    if (parsed is ParsedLine.Hello) {
                        eventCallback?.invoke(device.id, DeviceEvent.Connected(parsed))
                    } else {
                        eventCallback?.invoke(device.id, DeviceEvent.Line(parsed, now))
                    }

                    val hasNewSeq = parsed is ParsedLine.Data || parsed is ParsedLine.Status
                    if (hasNewSeq) {
                        lastNewSeqTime = now
                        stateCallback?.invoke(device.id, ConnectionState.LIVE)
                    }
                }

                if (clock() - liveStartTime >= BACKOFF_RESET_THRESHOLD) {
                    backoff = INITIAL_BACKOFF
                }
            } catch (_: Exception) {
                if (!coroutineContext.isActive) break
            } finally {
                try { socket.close() } catch (_: Exception) {}
                synchronized(lock) {
                    sockets.remove(device.id)
                    writers.remove(device.id)
                }
            }

            if (!coroutineContext.isActive) break
            attempt++
            stateCallback?.invoke(device.id, ConnectionState.RECONNECTING)
            eventCallback?.invoke(device.id, DeviceEvent.Disconnected)
            log.line(devTag, false, "(disconnected: socket closed)")
            delayFn(backoff)
            backoff = min(backoff * 2, MAX_BACKOFF)
        }
    }

    companion object {
        private const val INITIAL_BACKOFF = 250L
        private const val MAX_BACKOFF = 5000L
        private const val BACKOFF_RESET_THRESHOLD = 5000L
    }
}
