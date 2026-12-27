package com.noman.device_monitor.ui

import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.SessionSummary
import com.noman.device_monitor.ui.common.DisplayMapper

sealed interface AppUiState {
    data class Discovering(
        val devices: List<DeviceInfo>,
    ) : AppUiState

    data class Recording(
        val tiles: List<TileEntry>,
        val header: DisplayMapper.HeaderDisplay,
        val criticalError: String?,
        val subtitle: String,
        val deviceCount: Int,
        val selectedDetail: SelectedDetail?,
    ) : AppUiState

    data class SessionComplete(
        val summary: SessionSummary,
        val deviceCount: Int,
        val startedAt: Long?,
        val endedAt: Long?,
    ) : AppUiState
}

data class TileEntry(
    val deviceId: DeviceId,
    val display: DisplayMapper.TileDisplay,
    val connectionState: ConnectionState,
)

data class SelectedDetail(
    val deviceId: DeviceId,
    val display: DisplayMapper.DetailDisplay,
    val connectionState: ConnectionState,
    val subtitle: String,
    val recordingTime: String?,
    val deviceCount: Int,
)
