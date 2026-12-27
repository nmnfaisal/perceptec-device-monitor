package com.noman.device_monitor

import androidx.compose.runtime.*
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.noman.device_monitor.device.SocketDeviceGateway
import com.noman.device_monitor.diagnostics.ConsoleEventLog
import com.noman.device_monitor.domain.*
import com.noman.device_monitor.store.SessionStore
import com.noman.device_monitor.ui.App
import kotlinx.coroutines.*

private const val DISCOVERY_HOST = "127.0.0.1"
private const val DISCOVERY_PORT = 7000
private val DB_PATH = "${System.getProperty("user.home")}/.device-monitor/device-monitor.db"

fun main(args: Array<String> = emptyArray()) {
    val logEvents = "--log-events" in args || System.getenv("LOG_EVENTS") == "1"
    val log: EventLog = if (logEvents) ConsoleEventLog() else EventLog.NOOP
    if (logEvents) println("Event logging: ON")
    println("Database: $DB_PATH")

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val store = SessionStore.create(DB_PATH)
    store.markIncomplete()
    val gateway = SocketDeviceGateway(scope = appScope, log = log)
    val controller = SessionController(gateway, store, appScope, clock = System::currentTimeMillis, log = log)

    application {
        var discoveredDevices by remember { mutableStateOf(emptyList<DeviceGateway.DeviceInfo>()) }
        var summary by remember { mutableStateOf<SessionSummary?>(null) }
        var recordingStartedAt by remember { mutableStateOf<Long?>(null) }
        var recordingEndedAt by remember { mutableStateOf<Long?>(null) }
        var now by remember { mutableStateOf(System.currentTimeMillis()) }

        LaunchedEffect(Unit) {
            while (isActive) {
                delay(200)
                now = System.currentTimeMillis()
            }
        }

        LaunchedEffect(Unit) {
            while (discoveredDevices.isEmpty()) {
                discoveredDevices = gateway.discover(DISCOVERY_HOST, DISCOVERY_PORT)
                if (discoveredDevices.isEmpty()) delay(2000)
            }
        }

        Window(
            onCloseRequest = {
                appScope.launch {
                    if (controller.state.value.isRunning) {
                        controller.stop()
                    }
                    store.close()
                    exitApplication()
                }
            },
            title = "Device Monitor",
        ) {
            App(
                monitorState = controller.state,
                discoveredDevices = discoveredDevices,
                summary = summary,
                recordingStartedAt = recordingStartedAt,
                recordingEndedAt = recordingEndedAt,
                now = now,
                onStart = {
                    summary = null
                    recordingEndedAt = null
                    recordingStartedAt = System.currentTimeMillis()
                    controller.start(discoveredDevices)
                },
                onStop = {
                    appScope.launch {
                        val endTime = System.currentTimeMillis()
                        val s = controller.stop()
                        summary = s
                        recordingEndedAt = endTime
                    }
                },
            )
        }
    }
}
