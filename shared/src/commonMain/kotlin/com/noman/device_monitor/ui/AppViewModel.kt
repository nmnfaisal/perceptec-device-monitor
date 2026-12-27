package com.noman.device_monitor.ui

import com.noman.device_monitor.domain.*
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.SessionSummary
import com.noman.device_monitor.ui.common.DisplayMapper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class AppViewModel(
    private val repository: MonitoringRepository,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var discoveredDevices = emptyList<DeviceInfo>()
    private var summary: SessionSummary? = null
    private var recordingStartedAt: Long? = null
    private var recordingEndedAt: Long? = null
    private var now: Long = clock()
    private var selectedDevice: DeviceId? = null
    private var showDiscoveryAfterSummary = false
    private var isStopping = false

    private val _uiState = MutableStateFlow<AppUiState>(AppUiState.Discovering(emptyList()))
    val uiState: StateFlow<AppUiState> = _uiState.asStateFlow()

    init {
        scope.launch {
            repository.state.collect { recompute() }
        }
    }

    fun setDiscoveredDevices(devices: List<DeviceInfo>) {
        discoveredDevices = devices
        recompute()
    }

    fun onAction(action: AppAction) {
        when (action) {
            is AppAction.Start -> {
                summary = null
                recordingEndedAt = null
                showDiscoveryAfterSummary = false
                recordingStartedAt = clock()
                repository.start(discoveredDevices)
                recompute()
            }
            is AppAction.Stop -> {
                isStopping = true
                scope.launch {
                    val endTime = clock()
                    val s = repository.stop()
                    summary = s
                    recordingEndedAt = endTime
                    selectedDevice = null
                    isStopping = false
                    recompute()
                }
            }
            is AppAction.SelectDevice -> {
                selectedDevice = action.id
                recompute()
            }
            is AppAction.Back -> {
                selectedDevice = null
                recompute()
            }
            is AppAction.ViewDevices -> {
                showDiscoveryAfterSummary = true
                recompute()
            }
            is AppAction.Tick -> {
                now = action.now
                recompute()
            }
        }
    }

    private fun recompute() {
        if (isStopping) return

        val monitorState = repository.state.value
        val isRecording = monitorState.isRunning

        val sel = selectedDevice
        if (!isRecording && sel != null && !monitorState.devices.containsKey(sel)) {
            selectedDevice = null
        }

        _uiState.value = when {
            isRecording -> {
                val deviceCount = discoveredDevices.size
                val tiles = monitorState.devices.entries.map { (id, ds) ->
                    TileEntry(id, DisplayMapper.mapTile(id, ds), ds.connectionState)
                }
                val startedAt = recordingStartedAt ?: now
                val header = DisplayMapper.mapHeader(monitorState, startedAt, now)
                val subtitle = "Perceptec \u00B7 $deviceCount devices connected"

                val selected = selectedDevice
                val selectedDetail = if (selected != null && monitorState.devices.containsKey(selected)) {
                    val ds = monitorState.devices[selected]!!
                    SelectedDetail(
                        deviceId = selected,
                        display = DisplayMapper.mapDetail(selected, ds),
                        connectionState = ds.connectionState,
                        subtitle = subtitle,
                        recordingTime = header.recordingTime,
                        deviceCount = deviceCount,
                    )
                } else {
                    if (selected != null) selectedDevice = null
                    null
                }

                AppUiState.Recording(
                    tiles = tiles,
                    header = header,
                    criticalError = monitorState.criticalError,
                    subtitle = subtitle,
                    deviceCount = deviceCount,
                    selectedDetail = selectedDetail,
                )
            }
            summary != null && !showDiscoveryAfterSummary -> {
                AppUiState.SessionComplete(
                    summary = summary!!,
                    deviceCount = discoveredDevices.size,
                    startedAt = recordingStartedAt,
                    endedAt = recordingEndedAt,
                )
            }
            else -> {
                AppUiState.Discovering(discoveredDevices)
            }
        }
    }
}
