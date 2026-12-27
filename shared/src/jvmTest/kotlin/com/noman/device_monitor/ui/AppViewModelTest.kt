package com.noman.device_monitor.ui

import com.noman.device_monitor.domain.*
import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.Counters
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.DeviceSnapshot
import com.noman.device_monitor.domain.model.DeviceState
import com.noman.device_monitor.domain.model.MonitorState
import com.noman.device_monitor.domain.model.SessionSummary
import com.noman.device_monitor.domain.model.WindowStats
import com.noman.device_monitor.ui.common.DisplayMapper
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.*
import kotlin.test.*

@OptIn(ExperimentalCoroutinesApi::class)
class AppViewModelTest {

    private val dev1 = DeviceId("DEV-01")
    private val dev2 = DeviceId("DEV-02")
    private val deviceInfo1 = DeviceInfo(dev1, "localhost", 7001)
    private val deviceInfo2 = DeviceInfo(dev2, "localhost", 7002)

    private val snapshot1 = DeviceSnapshot(
        deviceId = dev1, type = "TEMP", unit = "C",
        rangeMin = 0.0, rangeMax = 100.0,
        currentValue = 25.3,
        counters = Counters(received = 10),
        stats30s = WindowStats(min = 20.0, max = 30.0, avg = 25.0, sampleCount = 50),
    )

    private lateinit var fakeRepo: FakeMonitoringRepository
    private lateinit var vmScope: CoroutineScope

    @BeforeTest
    fun setup() {
        fakeRepo = FakeMonitoringRepository()
    }

    @AfterTest
    fun tearDown() {
        if (::vmScope.isInitialized) vmScope.cancel()
    }

    private fun TestScope.createViewModel(
        clock: () -> Long = { 1000L },
    ): AppViewModel {
        vmScope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        return AppViewModel(
            repository = fakeRepo,
            scope = vmScope,
            clock = clock,
        )
    }

    @Test
    fun `discovery state before start`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()

        assertTrue(vm.uiState.value is AppUiState.Discovering)
        assertEquals(emptyList(), (vm.uiState.value as AppUiState.Discovering).devices)

        vm.setDiscoveredDevices(listOf(deviceInfo1, deviceInfo2))
        val discovering = vm.uiState.value as AppUiState.Discovering
        assertEquals(2, discovering.devices.size)
        assertEquals(dev1, discovering.devices[0].id)
    }

    @Test
    fun `start transitions to recording`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1))
        vm.onAction(AppAction.Start)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state is AppUiState.Recording, "Expected Recording, got $state")
        assertEquals(1, state.deviceCount)
        assertEquals(1, state.tiles.size)
        assertNull(state.selectedDetail)
    }

    @Test
    fun `stop transitions to session complete with summary`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1))
        vm.onAction(AppAction.Start)
        advanceUntilIdle()

        fakeRepo.stopResult = SessionSummary(received = 100, missing = 5)
        vm.onAction(AppAction.Stop)
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state is AppUiState.SessionComplete, "Expected SessionComplete, got $state")
        assertEquals(100, state.summary.received)
        assertEquals(5, state.summary.missing)
        assertEquals(1, state.deviceCount)
    }

    @Test
    fun `selected device navigation`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1))
        vm.onAction(AppAction.Start)

        fakeRepo.updateState(
            MonitorState(
                isRunning = true,
                devices = mapOf(dev1 to DeviceState(ConnectionState.LIVE, snapshot1)),
            )
        )
        vm.onAction(AppAction.Tick(1000L))

        var recording = vm.uiState.value as AppUiState.Recording
        assertNull(recording.selectedDetail)

        vm.onAction(AppAction.SelectDevice(dev1))
        recording = vm.uiState.value as AppUiState.Recording
        assertNotNull(recording.selectedDetail)
        assertEquals(dev1, recording.selectedDetail.deviceId)

        vm.onAction(AppAction.Back)
        recording = vm.uiState.value as AppUiState.Recording
        assertNull(recording.selectedDetail)
    }

    @Test
    fun `timer updates recording time`() = runTest {
        var clock = 1000L
        val vm = createViewModel(clock = { clock })
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1))
        vm.onAction(AppAction.Start)
        advanceUntilIdle()

        clock = 66_000L
        vm.onAction(AppAction.Tick(clock))

        val recording = vm.uiState.value as AppUiState.Recording
        assertEquals("00:01:05", recording.header.recordingTime)
    }

    @Test
    fun `summary displayed after stop`() = runTest {
        var clock = 1000L
        val vm = createViewModel(clock = { clock })
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1, deviceInfo2))
        vm.onAction(AppAction.Start)
        advanceUntilIdle()

        clock = 10_000L
        fakeRepo.stopResult = SessionSummary(received = 50, outOfRange = 3, warn = 1)
        vm.onAction(AppAction.Stop)
        advanceUntilIdle()

        val state = vm.uiState.value as AppUiState.SessionComplete
        assertEquals(50, state.summary.received)
        assertEquals(3, state.summary.outOfRange)
        assertEquals(1, state.summary.warn)
        assertEquals(2, state.deviceCount)
        assertNotNull(state.startedAt)
        assertNotNull(state.endedAt)
    }

    @Test
    fun `display mapper called for tiles`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1))
        vm.onAction(AppAction.Start)

        fakeRepo.updateState(
            MonitorState(
                isRunning = true,
                devices = mapOf(dev1 to DeviceState(ConnectionState.LIVE, snapshot1)),
            )
        )
        vm.onAction(AppAction.Tick(1000L))

        val recording = vm.uiState.value as AppUiState.Recording
        assertEquals(1, recording.tiles.size)
        val tile = recording.tiles[0]
        assertEquals(dev1, tile.deviceId)
        assertEquals(ConnectionState.LIVE, tile.connectionState)
        assertEquals("25.3 C", tile.display.valueText)
        assertFalse(tile.display.isStale)
        assertEquals(DisplayMapper.Severity.NORMAL, tile.display.severity)
    }

    @Test
    fun `display mapper called for detail`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1))
        vm.onAction(AppAction.Start)

        fakeRepo.updateState(
            MonitorState(
                isRunning = true,
                devices = mapOf(dev1 to DeviceState(ConnectionState.LIVE, snapshot1)),
            )
        )
        vm.onAction(AppAction.Tick(1000L))

        vm.onAction(AppAction.SelectDevice(dev1))
        val recording = vm.uiState.value as AppUiState.Recording
        val detail = recording.selectedDetail
        assertNotNull(detail)
        assertEquals(dev1, detail.deviceId)
        assertEquals("25.3 C", detail.display.valueText)
        assertEquals("20.0", detail.display.statsMin)
        assertEquals("30.0", detail.display.statsMax)
        assertEquals(10, detail.display.counters.received)
    }

    @Test
    fun `view devices from summary returns to discovering`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        val devices = listOf(deviceInfo1)
        vm.setDiscoveredDevices(devices)
        vm.onAction(AppAction.Start)
        advanceUntilIdle()

        fakeRepo.stopResult = SessionSummary()
        vm.onAction(AppAction.Stop)
        advanceUntilIdle()
        assertTrue(vm.uiState.value is AppUiState.SessionComplete)

        vm.onAction(AppAction.ViewDevices)
        val discovering = vm.uiState.value as AppUiState.Discovering
        assertEquals(devices, discovering.devices)
    }

    @Test
    fun `new session from summary returns to recording`() = runTest {
        val vm = createViewModel()
        advanceUntilIdle()
        vm.setDiscoveredDevices(listOf(deviceInfo1))
        vm.onAction(AppAction.Start)
        advanceUntilIdle()

        fakeRepo.stopResult = SessionSummary()
        vm.onAction(AppAction.Stop)
        advanceUntilIdle()
        assertTrue(vm.uiState.value is AppUiState.SessionComplete)

        vm.onAction(AppAction.Start)
        advanceUntilIdle()
        assertTrue(vm.uiState.value is AppUiState.Recording)
    }

    private class FakeMonitoringRepository : MonitoringRepository {
        private val _state = MutableStateFlow(MonitorState())
        override val state: StateFlow<MonitorState> = _state.asStateFlow()

        var startCalled = false
        var stopCalled = false
        var startedDevices = emptyList<DeviceInfo>()
        var stopResult = SessionSummary()

        override fun start(devices: List<DeviceInfo>) {
            startCalled = true
            startedDevices = devices
            _state.value = MonitorState(
                isRunning = true,
                devices = devices.associate { it.id to DeviceState() },
            )
        }

        override suspend fun stop(): SessionSummary {
            stopCalled = true
            _state.value = MonitorState()
            return stopResult
        }

        fun updateState(state: MonitorState) {
            _state.value = state
        }
    }
}
