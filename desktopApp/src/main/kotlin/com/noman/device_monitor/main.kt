package com.noman.device_monitor

import androidx.compose.runtime.*
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.noman.device_monitor.data.MonitoringRepositoryImpl
import com.noman.device_monitor.data.device.SocketDeviceDataSource
import com.noman.device_monitor.data.store.SessionStore
import com.noman.device_monitor.data.store.SqliteSessionDataSource
import com.noman.device_monitor.diagnostics.ConsoleEventLog
import com.noman.device_monitor.domain.EventLog
import com.noman.device_monitor.ui.AppAction
import com.noman.device_monitor.ui.AppViewModel
import kotlinx.coroutines.*

fun main(args: Array<String> = emptyArray()) {
    val log = createEventLog(args)
    println("Database: ${AppConfig.DB_PATH}")

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val (viewModel, repository, sessionDs, deviceDs) = createAppGraph(appScope, log)

    application {
        LaunchedEffect(Unit) { discoverDevices(deviceDs, viewModel) }
        LaunchedEffect(Unit) { tickLoop(viewModel) }

        val uiState by viewModel.uiState.collectAsState()

        Window(
            onCloseRequest = { onClose(appScope, repository, sessionDs, ::exitApplication) },
            title = "Device Monitor",
        ) {
            App(uiState = uiState, onAction = viewModel::onAction)
        }
    }
}

private fun createEventLog(args: Array<String>): EventLog {
    val logDevice = args.firstOrNull { it.startsWith("--log-device=") }?.substringAfter("=")
        ?: System.getenv("LOG_DEVICE")
        ?: System.getProperty("LOG_DEVICE")
    val logColor = args.firstOrNull { it.startsWith("--log-color=") }?.substringAfter("=")
        ?: System.getenv("LOG_COLOR")
        ?: System.getProperty("LOG_COLOR")
        ?: "auto"

    val filterNote = if (logDevice != null) " (filtered: $logDevice)" else ""
    println("Wire logging: ON$filterNote")

    return ConsoleEventLog(deviceFilter = logDevice, colorMode = logColor)
}

private data class AppGraph(
    val viewModel: AppViewModel,
    val repository: MonitoringRepositoryImpl,
    val sessionDs: SqliteSessionDataSource,
    val deviceDs: SocketDeviceDataSource,
)

private fun createAppGraph(scope: CoroutineScope, log: EventLog): AppGraph {
    val store = SessionStore.create(AppConfig.DB_PATH)
    val sessionDs = SqliteSessionDataSource(store)
    sessionDs.markIncomplete()
    val deviceDs = SocketDeviceDataSource(scope = scope, log = log)
    val repository = MonitoringRepositoryImpl(deviceDs, sessionDs, scope, clock = System::currentTimeMillis)
    val viewModel = AppViewModel(repository, scope)
    return AppGraph(viewModel, repository, sessionDs, deviceDs)
}

private suspend fun discoverDevices(deviceDs: SocketDeviceDataSource, viewModel: AppViewModel) {
    while (currentCoroutineContext().isActive) {
        val devices = deviceDs.discover(AppConfig.DISCOVERY_HOST, AppConfig.DISCOVERY_PORT)
        if (devices.isNotEmpty()) {
            viewModel.setDiscoveredDevices(devices)
            break
        }
        delay(AppConfig.DISCOVERY_POLL_MS)
    }
}

private suspend fun tickLoop(viewModel: AppViewModel) {
    while (currentCoroutineContext().isActive) {
        delay(AppConfig.TICK_INTERVAL_MS)
        viewModel.onAction(AppAction.Tick(System.currentTimeMillis()))
    }
}

private fun onClose(
    scope: CoroutineScope,
    repository: MonitoringRepositoryImpl,
    sessionDs: SqliteSessionDataSource,
    exit: () -> Unit,
) {
    scope.launch {
        if (repository.state.value.isRunning) {
            repository.stop()
        }
        sessionDs.close()
        exit()
    }
}
