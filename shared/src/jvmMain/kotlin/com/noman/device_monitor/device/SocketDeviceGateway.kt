package com.noman.device_monitor.device

import com.noman.device_monitor.domain.*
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

class SocketDeviceGateway(
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val delayFn: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    private val log: EventLog = EventLog.NOOP,
) : DeviceGateway {

    private val monitors = mutableMapOf<DeviceId, DeviceMonitor>()
    private val sockets = mutableMapOf<DeviceId, Socket>()
    private val jobs = mutableListOf<Job>()
    private val lock = Any()

    private var recordsCallback: ((DeviceId, List<EventRecord>) -> Unit)? = null
    private var stateCallback: ((DeviceId, ConnectionState) -> Unit)? = null

    override suspend fun discover(host: String, port: Int): List<DeviceGateway.DeviceInfo> =
        withContext(Dispatchers.IO) {
            try {
                Socket(host, port).use { socket ->
                    socket.soTimeout = 5000
                    val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                    val line = reader.readLine() ?: return@withContext emptyList()
                    DiscoveryParser.parse(line).map { entry ->
                        DeviceGateway.DeviceInfo(entry.id, host, entry.port)
                    }
                }
            } catch (_: Exception) {
                emptyList()
            }
        }

    override fun startAll(
        devices: List<DeviceGateway.DeviceInfo>,
        onRecords: (DeviceId, List<EventRecord>) -> Unit,
        onStateChange: (DeviceId, ConnectionState) -> Unit,
    ) {
        recordsCallback = onRecords
        stateCallback = onStateChange
        for (device in devices) {
            val job = scope.launch(Dispatchers.IO) {
                deviceLoop(device)
            }
            jobs.add(job)
        }
    }

    override fun committed(deviceId: DeviceId, bootId: String, highSeq: Long, now: Long) {
        val monitor = synchronized(lock) { monitors[deviceId] } ?: return
        val output = synchronized(monitor) { monitor.committed(bootId, highSeq, now) }
        if (output.commands.isNotEmpty()) {
            val socket = synchronized(lock) { sockets[deviceId] }
            if (socket != null) writeCommands(socket, output.commands)
        }
    }

    override fun snapshot(deviceId: DeviceId, now: Long): DeviceSnapshot? {
        val monitor = synchronized(lock) { monitors[deviceId] } ?: return null
        return synchronized(monitor) { monitor.snapshot(now) }
    }

    override suspend fun stop() {
        jobs.forEach { it.cancel() }
        synchronized(lock) {
            sockets.values.forEach { try { it.close() } catch (_: Exception) {} }
            sockets.clear()
        }
        jobs.forEach { it.join() }
        jobs.clear()

        synchronized(lock) {
            for ((id, monitor) in monitors) {
                val output = synchronized(monitor) { monitor.stop(clock()) }
                if (output.records.isNotEmpty()) {
                    recordsCallback?.invoke(id, output.records)
                }
            }
            monitors.clear()
        }
    }

    private suspend fun deviceLoop(device: DeviceGateway.DeviceInfo) {
        var backoff = INITIAL_BACKOFF
        val splitter = FrameSplitter()

        var attempt = 0
        while (coroutineContext.isActive) {
            stateCallback?.invoke(device.id, ConnectionState.CONNECTING)
            log.log(device.id, "CONN", "state" to "CONNECTING")
            val socket: Socket
            try {
                socket = Socket(device.host, device.port)
            } catch (_: Exception) {
                if (!coroutineContext.isActive) break
                attempt++
                stateCallback?.invoke(device.id, ConnectionState.RECONNECTING)
                log.log(device.id, "CONN", "state" to "RECONNECTING", "attempt" to attempt, "backoffMs" to backoff)
                delayFn(backoff)
                backoff = min(backoff * 2, MAX_BACKOFF)
                continue
            }

            synchronized(lock) { sockets[device.id] = socket }

            try {
                val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))

                val firstLine = reader.readLine()
                if (firstLine == null) {
                    socket.close()
                    if (!coroutineContext.isActive) break
                    stateCallback?.invoke(device.id, ConnectionState.RECONNECTING)
                    delayFn(backoff)
                    backoff = min(backoff * 2, MAX_BACKOFF)
                    continue
                }

                val hello = LineParser.parse(firstLine)
                if (hello !is ParsedLine.Hello) {
                    stateCallback?.invoke(device.id, ConnectionState.ERROR)
                    log.log(device.id, "CONN", "state" to "ERROR", "reason" to "bad HELLO")
                    socket.close()
                    if (!coroutineContext.isActive) break
                    delayFn(backoff)
                    backoff = min(backoff * 2, MAX_BACKOFF)
                    continue
                }

                val monitor = synchronized(lock) {
                    val existing = monitors[device.id]
                    if (existing != null) {
                        val output = synchronized(existing) { existing.onHello(hello, clock()) }
                        emitOutput(device.id, writer, output)
                        existing
                    } else {
                        val m = DeviceMonitor(hello)
                        monitors[device.id] = m
                        m
                    }
                }

                stateCallback?.invoke(device.id, ConnectionState.LIVE)
                log.log(device.id, "CONN", "state" to "CONNECTED")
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
                            log.log(device.id, "CONN", "state" to "SILENT")
                        }
                        val tickOutput = synchronized(monitor) { monitor.tick(clock()) }
                        emitOutput(device.id, writer, tickOutput)
                        continue
                    }

                    if (line == null) {
                        log.log(device.id, "CONN", "state" to "DISCONNECTED")
                        break
                    }

                    log.log(device.id, "RX_RAW", "raw" to line)
                    val parsed = LineParser.parse(line)
                    log.log(device.id, "PARSED", "type" to when (parsed) {
                        is ParsedLine.Hello -> "HELLO"
                        is ParsedLine.Data -> "DATA"
                        is ParsedLine.Status -> "STATUS"
                        is ParsedLine.Broken -> "BROKEN(${parsed.raw})"
                    })
                    val now = clock()
                    val output = synchronized(monitor) {
                        if (parsed is ParsedLine.Hello) {
                            monitor.onHello(parsed, now)
                        } else {
                            monitor.onEvent(parsed, now)
                        }
                    }

                    val hasNewSeq = output.records.any { it is EventRecord.Data || it is EventRecord.Status }
                    if (hasNewSeq) {
                        lastNewSeqTime = now
                        stateCallback?.invoke(device.id, ConnectionState.LIVE)
                    }

                    emitOutput(device.id, writer, output)
                }

                if (clock() - liveStartTime >= BACKOFF_RESET_THRESHOLD) {
                    backoff = INITIAL_BACKOFF
                }
            } catch (_: Exception) {
                if (!coroutineContext.isActive) break
            } finally {
                try { socket.close() } catch (_: Exception) {}
                synchronized(lock) { sockets.remove(device.id) }
            }

            if (!coroutineContext.isActive) break
            attempt++
            stateCallback?.invoke(device.id, ConnectionState.RECONNECTING)
            log.log(device.id, "CONN", "state" to "RECONNECTING", "attempt" to attempt, "backoffMs" to backoff)
            delayFn(backoff)
            backoff = min(backoff * 2, MAX_BACKOFF)
        }
    }

    private fun emitOutput(deviceId: DeviceId, writer: BufferedWriter, output: MonitorOutput) {
        if (output.commands.isNotEmpty()) {
            try {
                for (cmd in output.commands) {
                    val line = when (cmd) {
                        is DeviceCommand.Ack -> {
                            log.log(deviceId, "ACK_SENT", "seq" to cmd.seq)
                            "ACK;${cmd.seq}"
                        }
                        is DeviceCommand.Resend -> {
                            log.log(deviceId, "RESEND_SENT", "from" to cmd.from, "to" to cmd.to)
                            "RESEND;${cmd.from};${cmd.to}"
                        }
                    }
                    writer.write(line)
                    writer.write("\n")
                }
                writer.flush()
            } catch (_: Exception) {}
        }
        for (rec in output.records) {
            logRecord(deviceId, rec)
        }
        if (output.records.isNotEmpty()) {
            recordsCallback?.invoke(deviceId, output.records)
        }
    }

    private fun logRecord(deviceId: DeviceId, rec: EventRecord) {
        when (rec) {
            is EventRecord.Data -> {
                log.log(deviceId, "ACCEPTED", "boot" to rec.bootId, "seq" to rec.seq, "value" to rec.value)
                if (rec.outOfRange) {
                    log.log(deviceId, "OUT_OF_RANGE", "boot" to rec.bootId, "seq" to rec.seq, "value" to rec.value)
                }
            }
            is EventRecord.Status -> log.log(deviceId, "STATUS", "boot" to rec.bootId, "seq" to rec.seq,
                "level" to rec.level, "code" to rec.code, "message" to rec.message)
            is EventRecord.Broken -> log.log(deviceId, "BROKEN", "raw" to rec.raw)
            is EventRecord.Missing -> log.log(deviceId, "MISSING", "boot" to rec.bootId, "seq" to rec.seq, "reason" to rec.reason)
            is EventRecord.Overflow -> log.log(deviceId, "OVERFLOW", "boot" to rec.bootId, "seq" to rec.seq,
                "discardedRange" to rec.discardedRange)
            is EventRecord.Restart -> log.log(deviceId, "RESTART", "oldBoot" to rec.oldBootId, "newBoot" to rec.newBootId,
                "newNext" to rec.newNext)
        }
    }

    private fun writeCommands(socket: Socket, commands: List<DeviceCommand>) {
        try {
            val writer = BufferedWriter(OutputStreamWriter(socket.getOutputStream()))
            for (cmd in commands) {
                val line = when (cmd) {
                    is DeviceCommand.Ack -> "ACK;${cmd.seq}"
                    is DeviceCommand.Resend -> "RESEND;${cmd.from};${cmd.to}"
                }
                writer.write(line)
                writer.write("\n")
            }
            writer.flush()
        } catch (_: Exception) {}
    }

    companion object {
        private const val INITIAL_BACKOFF = 250L
        private const val MAX_BACKOFF = 5000L
        private const val BACKOFF_RESET_THRESHOLD = 5000L
    }
}
