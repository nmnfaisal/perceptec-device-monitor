package com.noman.device_monitor.ui

import com.noman.device_monitor.domain.model.DeviceId

sealed interface AppAction {
    data object Start : AppAction
    data object Stop : AppAction
    data class SelectDevice(val id: DeviceId) : AppAction
    data object Back : AppAction
    data object ViewDevices : AppAction
    data class Tick(val now: Long) : AppAction
}
