package com.noman.device_monitor.domain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class SessionController(
    private val gateway: DeviceGateway,
    private val storeWriter: StoreWriter,
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    private val log: EventLog = EventLog.NOOP,
) {

    private val _state = MutableStateFlow(MonitorState())
    val state: StateFlow<MonitorState> = _state.asStateFlow()

    private var sessionId: String? = null
    private val recordsChannel = Channel<Pair<DeviceId, EventRecord>>(Channel.UNLIMITED)
    private val connectionStates = MutableStateFlow<Map<DeviceId, ConnectionState>>(emptyMap())
    private var deviceIds = emptyList<DeviceId>()
    private var dbFailed = false
    private var tickJob: Job? = null

    fun start(devices: List<DeviceGateway.DeviceInfo>) {
        dbFailed = false
        deviceIds = devices.map { it.id }

        try {
            sessionId = storeWriter.startSession(clock())
        } catch (e: Exception) {
            dbFailed = true
            _state.value = MonitorState(criticalError = "Database error: ${e.message}")
            return
        }

        gateway.startAll(
            devices = devices,
            onRecords = { deviceId, records ->
                for (r in records) recordsChannel.trySend(deviceId to r)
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

    suspend fun stop(): SessionSummary {
        tickJob?.cancel()
        tickJob?.join()
        tickJob = null

        val summary = computeSummary()

        gateway.stop()

        if (!dbFailed) {
            try {
                flushNow()
            } catch (_: Exception) {
                dbFailed = true
                _state.update { it.copy(criticalError = "Database write failed during stop") }
            }
        }

        val sid = sessionId
        if (sid != null && !dbFailed) {
            try {
                storeWriter.completeSession(sid, clock())
            } catch (_: Exception) {}
        }

        sessionId = null
        deviceIds = emptyList()
        connectionStates.value = emptyMap()
        _state.value = MonitorState()

        return summary
    }

    private fun tick() {
        if (!dbFailed) flushNow()
        updateMonitorState()
    }

    private fun flushNow() {
        val sid = sessionId ?: return
        val batch = drainRecords()
        if (batch.isEmpty()) return

        try {
            val committed = storeWriter.insertEvents(sid, batch)
            val now = clock()
            for (info in committed) {
                log.log(info.deviceId, "COMMITTED", "boot" to info.bootId, "seq" to info.highSeq)
                gateway.committed(info.deviceId, info.bootId, info.highSeq, now)
            }
        } catch (e: Exception) {
            dbFailed = true
            log.log("WRITE_FAILED", "error" to e.message)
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
        val now = clock()
        var r = 0L; var oor = 0L; var l = 0L; var m = 0L; var b = 0L; var rs = 0L
        var i = 0L; var w = 0L; var e = 0L
        for (id in deviceIds) {
            val snap = gateway.snapshot(id, now) ?: continue
            r += snap.counters.received
            oor += snap.counters.outOfRange
            l += snap.counters.lost
            m += snap.counters.missing
            b += snap.counters.broken
            rs += snap.counters.restarts
            i += snap.counters.info
            w += snap.counters.warn
            e += snap.counters.error
        }
        return SessionSummary(r, oor, l, m, b, rs, i, w, e)
    }

    private fun updateMonitorState() {
        val now = clock()
        val states = connectionStates.value
        val devices = deviceIds.associateWith { id ->
            DeviceState(
                connectionState = states[id] ?: ConnectionState.CONNECTING,
                snapshot = gateway.snapshot(id, now),
            )
        }
        _state.value = MonitorState(
            isRunning = sessionId != null,
            devices = devices,
            criticalError = if (dbFailed) _state.value.criticalError else null,
        )
    }
}
