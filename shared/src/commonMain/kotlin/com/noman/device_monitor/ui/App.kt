package com.noman.device_monitor.ui

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.noman.device_monitor.domain.*
import kotlinx.coroutines.flow.StateFlow

@Composable
fun App(
    monitorState: StateFlow<MonitorState>,
    discoveredDevices: List<DeviceGateway.DeviceInfo>,
    summary: SessionSummary?,
    recordingStartedAt: Long?,
    recordingEndedAt: Long?,
    now: Long,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val state by monitorState.collectAsState()
    var selectedDevice by remember { mutableStateOf<DeviceId?>(null) }
    var showDiscoveryAfterSummary by remember { mutableStateOf(false) }

    // Reset discovery flag when a new recording starts
    LaunchedEffect(state.isRunning) {
        if (state.isRunning) showDiscoveryAfterSummary = false
    }

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            val sel = selectedDevice
            if (sel != null && state.devices.containsKey(sel)) {
                DetailScreen(
                    deviceId = sel,
                    state = state.devices[sel]!!,
                    isRecording = state.isRunning,
                    recordingStartedAt = recordingStartedAt,
                    now = now,
                    deviceCount = discoveredDevices.size,
                    onBack = { selectedDevice = null },
                    onStop = onStop,
                )
            } else {
                selectedDevice = null
                val effectiveSummary = if (showDiscoveryAfterSummary) null else summary
                OverviewScreen(
                    state = state,
                    discoveredDevices = discoveredDevices,
                    summary = effectiveSummary,
                    recordingStartedAt = recordingStartedAt,
                    recordingEndedAt = recordingEndedAt,
                    now = now,
                    onStart = onStart,
                    onStop = onStop,
                    onDeviceClick = { selectedDevice = it },
                    onViewDevices = { showDiscoveryAfterSummary = true },
                )
            }
        }
    }
}
