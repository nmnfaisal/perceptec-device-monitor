package com.noman.device_monitor.data.device

import com.noman.device_monitor.data.*
import com.noman.device_monitor.domain.model.ConnectionState
import com.noman.device_monitor.domain.model.DeviceId
import com.noman.device_monitor.domain.model.DeviceInfo
import com.noman.device_monitor.domain.model.ParsedLine
import kotlinx.coroutines.*
import java.io.BufferedWriter
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceDataSourceTest {

    private val helloLine = "HELLO;id=DEV-01;type=TEMP;unit=C;rate=50;min=0;max=100;boot=AAAA;next=1;buffer=3000"

    @Test
    fun `emits Connected then Line then Disconnected events`() = runBlocking {
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort
        val events = Collections.synchronizedList(mutableListOf<Pair<DeviceId, DeviceEvent>>())
        val states = Collections.synchronizedList(mutableListOf<ConnectionState>())
        val allReceived = CompletableDeferred<Unit>()

        val serverJob = launch(Dispatchers.IO) {
            val client = serverSocket.accept()
            val out = BufferedWriter(OutputStreamWriter(client.getOutputStream()))
            out.write("$helloLine\n")
            out.write("D;1;1000;25.0\n")
            out.write("D;2;1020;26.0\n")
            out.flush()
            delay(300)
            client.close()
        }

        val ds = SocketDeviceDataSource(scope = this)
        val devices = listOf(
            DeviceInfo(DeviceId("DEV-01"), "127.0.0.1", port)
        )

        ds.startAll(
            devices = devices,
            onEvent = { id, event ->
                events.add(id to event)
                val lineCount = events.count { it.second is DeviceEvent.Line }
                if (lineCount >= 2) allReceived.complete(Unit)
            },
            onStateChange = { _, state -> states.add(state) },
        )

        withTimeout(10_000) { allReceived.await() }

        // Give time for the disconnect to propagate
        delay(500)
        ds.stop()
        serverJob.cancel()
        serverSocket.close()

        val connected = events.filter { it.second is DeviceEvent.Connected }
        assertEquals(1, connected.size, "Expected one Connected event")
        val hello = (connected[0].second as DeviceEvent.Connected).hello
        assertEquals(DeviceId("DEV-01"), hello.id)
        assertEquals("TEMP", hello.type)
        assertEquals("AAAA", hello.boot)

        val lines = events.filter { it.second is DeviceEvent.Line }
        assertEquals(2, lines.size, "Expected 2 Line events")
        val first = (lines[0].second as DeviceEvent.Line).parsed as ParsedLine.Data
        assertEquals(1L, first.seq)
        assertEquals(25.0, first.value)

        val disconnected = events.filter { it.second is DeviceEvent.Disconnected }
        assertTrue(disconnected.isNotEmpty(), "Expected at least one Disconnected event")

        assertTrue(states.contains(ConnectionState.CONNECTING))
        assertTrue(states.contains(ConnectionState.LIVE))
    }

    @Test
    fun `reconnect emits Connected again after drop`() = runBlocking {
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort
        val events = Collections.synchronizedList(mutableListOf<Pair<DeviceId, DeviceEvent>>())
        val secondConnected = CompletableDeferred<Unit>()

        val serverJob = launch(Dispatchers.IO) {
            repeat(2) { i ->
                val client = serverSocket.accept()
                val out = BufferedWriter(OutputStreamWriter(client.getOutputStream()))
                if (i == 0) {
                    out.write("$helloLine\n")
                    out.write("D;1;1000;25.0\n")
                    out.flush()
                    delay(200)
                    client.close()
                } else {
                    out.write("HELLO;id=DEV-01;type=TEMP;unit=C;rate=50;min=0;max=100;boot=AAAA;next=2;buffer=3000\n")
                    out.write("D;2;1020;26.0\n")
                    out.flush()
                    delay(2000)
                    client.close()
                }
            }
        }

        val ds = SocketDeviceDataSource(scope = this)
        val devices = listOf(
            DeviceInfo(DeviceId("DEV-01"), "127.0.0.1", port)
        )

        ds.startAll(
            devices = devices,
            onEvent = { id, event ->
                events.add(id to event)
                val connectedCount = events.count { it.second is DeviceEvent.Connected }
                if (connectedCount >= 2) secondConnected.complete(Unit)
            },
            onStateChange = { _, _ -> },
        )

        withTimeout(10_000) { secondConnected.await() }
        ds.stop()
        serverJob.cancel()
        serverSocket.close()

        val connectedEvents = events.filter { it.second is DeviceEvent.Connected }
        assertEquals(2, connectedEvents.size, "Expected two Connected events (original + reconnect)")

        val disconnectedEvents = events.filter { it.second is DeviceEvent.Disconnected }
        assertTrue(disconnectedEvents.isNotEmpty(), "Expected at least one Disconnected event between connects")
    }
}
