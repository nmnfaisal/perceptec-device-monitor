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
    now: Long,
    onStart: () -> Unit,
    onStop: () -> Unit,
) {
    val state by monitorState.collectAsState()
    var selectedDevice by remember { mutableStateOf<DeviceId?>(null) }

    MaterialTheme {
        Surface(modifier = Modifier.fillMaxSize()) {
            val sel = selectedDevice
            if (sel != null && state.devices.containsKey(sel)) {
                DetailScreen(
                    deviceId = sel,
                    state = state.devices[sel]!!,
                    onBack = { selectedDevice = null },
                )
            } else {
                selectedDevice = null
                OverviewScreen(
                    state = state,
                    discoveredDevices = discoveredDevices,
                    summary = summary,
                    recordingStartedAt = recordingStartedAt,
                    now = now,
                    onStart = onStart,
                    onStop = onStop,
                    onDeviceClick = { selectedDevice = it },
                )
            }
        }
    }
}
