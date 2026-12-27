package com.noman.device_monitor.domain

import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.MonitorState
import com.noman.device_monitor.domain.model.SessionSummary
import kotlinx.coroutines.flow.StateFlow

interface MonitoringRepository {
    val state: StateFlow<MonitorState>
    fun start(devices: List<DeviceInfo>)
    suspend fun stop(): SessionSummary
}
