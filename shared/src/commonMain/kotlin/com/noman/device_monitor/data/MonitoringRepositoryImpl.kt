package com.noman.device_monitor.data

import com.noman.device_monitor.domain.*
import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.DeviceSnapshot
import com.noman.device_monitor.domain.model.DeviceState
import com.noman.device_monitor.domain.model.EventRecord
import com.noman.device_monitor.domain.model.MonitorState
import com.noman.device_monitor.domain.model.SessionSummary
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class MonitoringRepositoryImpl(
    private val deviceDataSource: DeviceDataSource,
    private val sessionDataSource: SessionDataSource,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
) : MonitoringRepository {

    private val _state = MutableStateFlow(MonitorState())
    override val state: StateFlow<MonitorState> = _state.asStateFlow()

    private var sessionId: String? = null
    private var deviceIds = emptyList<DeviceId>()
    private val connectionStates = MutableStateFlow<Map<DeviceId, ConnectionState>>(emptyMap())
    private var dbFailed = false

    private sealed interface ActorMsg {
        data class Event(val event: DeviceEvent) : ActorMsg
        data class Tick(val now: Long) : ActorMsg
        data class Commit(val bootId: String, val highSeq: Long, val now: Long) : ActorMsg
        data object Stop : ActorMsg
    }

    private class DeviceActor(val channel: Channel<ActorMsg>, val job: Job)

    private val actors = mutableMapOf<DeviceId, DeviceActor>()
    private val deviceSnapshots = MutableStateFlow<Map<DeviceId, DeviceSnapshot>>(emptyMap())
    private val recordsChannel = Channel<Pair<DeviceId, EventRecord>>(RECORD_QUEUE_CAPACITY)

    private var tickJob: Job? = null

    override fun start(devices: List<DeviceInfo>) {
        dbFailed = false
        deviceIds = devices.map { it.id }

        try {
            sessionId = sessionDataSource.startSession(clock())
        } catch (e: Exception) {
            dbFailed = true
            _state.value = MonitorState(criticalError = "Database error: ${e.message}")
            return
        }

        for (device in devices) {
            val ch = Channel<ActorMsg>(Channel.BUFFERED)
            val id = device.id
            val job = scope.launch { runDeviceActor(id, ch) }
            actors[id] = DeviceActor(ch, job)
        }

        deviceDataSource.startAll(
            devices = devices,
            onEvent = { deviceId, event ->
                actors[deviceId]?.channel?.trySend(ActorMsg.Event(event))
            },
            onStateChange = { deviceId, newState ->
                connectionStates.update { it + (deviceId to newState) }
            },
        )

        tickJob = scope.launch {
            while (isActive) {
                delay(250)
                tick()
            }
        }

        updateMonitorState()
    }

    private suspend fun runDeviceActor(deviceId: DeviceId, channel: Channel<ActorMsg>) {
        var monitor: DeviceMonitor? = null

        for (msg in channel) {
            when (msg) {
                is ActorMsg.Event -> {
                    when (val event = msg.event) {
                        is DeviceEvent.Connected -> {
                            val now = clock()
                            val m = monitor
                            if (m != null) {
                                val output = m.onHello(event.hello, now)
                                processOutput(deviceId, output)
                            } else {
                                monitor = DeviceMonitor(event.hello)
                            }
                            val snap = monitor.snapshot(now)
                            deviceSnapshots.update { snaps -> snaps + (deviceId to snap) }
                        }
                        is DeviceEvent.Line -> {
                            val m = monitor ?: continue
                            val output = m.onEvent(event.parsed, event.timestamp)
                            processOutput(deviceId, output)
                            deviceSnapshots.update { it + (deviceId to m.snapshot(event.timestamp)) }
                        }
                        is DeviceEvent.Disconnected -> {
                            recordsChannel.trySend(deviceId to EventRecord.Disconnect(clock()))
                        }
                    }
                }
                is ActorMsg.Tick -> {
                    val m = monitor ?: continue
                    val output = m.tick(msg.now)
                    processOutput(deviceId, output)
                    deviceSnapshots.update { it + (deviceId to m.snapshot(msg.now)) }
                }
                is ActorMsg.Commit -> {
                    val m = monitor ?: continue
                    val output = m.committed(msg.bootId, msg.highSeq, msg.now)
                    processOutput(deviceId, output)
                }
                is ActorMsg.Stop -> {
                    val m = monitor
                    if (m != null) {
                        val now = clock()
                        val output = m.stop(now)
                        processOutput(deviceId, output)
                        deviceSnapshots.update { it + (deviceId to m.snapshot(now)) }
                    }
                    return
                }
            }
        }
    }

    private fun processOutput(deviceId: DeviceId, output: MonitorOutput) {
        for (r in output.records) {
            recordsChannel.trySend(deviceId to r)
        }
        if (output.commands.isNotEmpty()) {
            deviceDataSource.send(deviceId, output.commands)
        }
    }

    override suspend fun stop(): SessionSummary {
        tickJob?.cancel()
        tickJob?.join()
        tickJob = null

        deviceDataSource.stop()

        for ((_, actor) in actors) {
            actor.channel.send(ActorMsg.Stop)
        }
        for ((_, actor) in actors) {
            actor.job.join()
        }

        if (!dbFailed) {
            try {
                flushNow()
            } catch (_: Exception) {
                dbFailed = true
                _state.update { it.copy(criticalError = "Database write failed during stop") }
            }
        }

        val summary = computeSummary()

        val sid = sessionId
        if (sid != null && !dbFailed) {
            try {
                sessionDataSource.completeSession(sid, clock())
            } catch (_: Exception) {}
        }

        sessionId = null
        deviceIds = emptyList()
        actors.clear()
        deviceSnapshots.value = emptyMap()
        connectionStates.value = emptyMap()
        _state.value = MonitorState()

        return summary
    }

    private fun tick() {
        val now = clock()
        for ((_, actor) in actors) {
            actor.channel.trySend(ActorMsg.Tick(now))
        }
        if (!dbFailed) flushNow()
        updateMonitorState()
    }

    private fun flushNow() {
        val sid = sessionId ?: return
        val batch = drainRecords()
        if (batch.isEmpty()) return

        try {
            val committed = sessionDataSource.insertEvents(sid, batch)
            val now = clock()
            for (info in committed) {
                actors[info.deviceId]?.channel?.trySend(
                    ActorMsg.Commit(info.bootId, info.highSeq, now)
                )
            }
        } catch (e: Exception) {
            dbFailed = true
            _state.update { it.copy(criticalError = "Database write failed: ${e.message}") }
        }
    }

    private fun drainRecords(): List<Pair<DeviceId, EventRecord>> {
        val batch = mutableListOf<Pair<DeviceId, EventRecord>>()
        while (true) {
            val item = recordsChannel.tryReceive().getOrNull() ?: break
            batch.add(item)
        }
        return batch
    }

    private fun computeSummary(): SessionSummary {
        var r = 0L; var oor = 0L; var l = 0L; var m = 0L; var b = 0L; var rs = 0L
        var rc = 0L; var i = 0L; var w = 0L; var e = 0L
        for ((_, snap) in deviceSnapshots.value) {
            r += snap.counters.received
            oor += snap.counters.outOfRange
            l += snap.counters.lost
            m += snap.counters.missing
            b += snap.counters.broken
            rs += snap.counters.restarts
            rc += snap.counters.reconnects
            i += snap.counters.info
            w += snap.counters.warn
            e += snap.counters.error
        }
        return SessionSummary(r, oor, l, m, b, rs, rc, i, w, e)
    }

    private fun updateMonitorState() {
        val states = connectionStates.value
        val snaps = deviceSnapshots.value
        val devices = deviceIds.associateWith { id ->
            DeviceState(
                connectionState = states[id] ?: ConnectionState.CONNECTING,
                snapshot = snaps[id],
            )
        }
        _state.value = MonitorState(
            isRunning = sessionId != null,
            devices = devices,
            criticalError = if (dbFailed) _state.value.criticalError else null,
        )
    }

    companion object {
        private const val RECORD_QUEUE_CAPACITY = 2000
    }
}
