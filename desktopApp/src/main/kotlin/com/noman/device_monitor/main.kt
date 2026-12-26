package com.noman.device_monitor

import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.noman.device_monitor.ui.App

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Device Monitor",
    ) {
        App()
    }
}
