package com.noman.device_monitor.device

import com.noman.device_monitor.domain.*
import kotlinx.coroutines.*
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DeviceGatewayIntegrationTest {

    private val hello = "HELLO;id=DEV-01;type=TEMP;unit=C;rate=50;min=0;max=100;boot=AAAA;next=1;buffer=3000"

    @Test
    fun `gateway delivers parsed lines and reconnects after drop`() = runBlocking {
        val serverSocket = ServerSocket(0)
        val port = serverSocket.localPort
        val connectCount = AtomicInteger(0)
        val serverAcks = Collections.synchronizedList(mutableListOf<String>())
        val receivedRecords = Collections.synchronizedList(mutableListOf<EventRecord>())
        val states = Collections.synchronizedList(mutableListOf<ConnectionState>())
        val allDataReceived = CompletableDeferred<Unit>()

        val serverJob = launch(Dispatchers.IO) {
            repeat(2) { i ->
                val client = serverSocket.accept()
                connectCount.incrementAndGet()
                val out = BufferedWriter(OutputStreamWriter(client.getOutputStream()))
                val inp = BufferedReader(InputStreamReader(client.getInputStream()))

                launch(Dispatchers.IO) {
                    try {
                        while (true) {
                            val cmd = inp.readLine() ?: break
                            serverAcks.add(cmd)
                        }
                    } catch (_: Exception) {}
                }

                if (i == 0) {
                    out.write("$hello\n")
                    out.write("D;1;1000;25.0\n")
                    out.write("D;2;1020;26.0\n")
                    out.write("D;3;1040;27.0\n")
                    out.flush()
                    delay(300)
                    client.close()
                } else {
                    out.write("HELLO;id=DEV-01;type=TEMP;unit=C;rate=50;min=0;max=100;boot=AAAA;next=4;buffer=3000\n")
                    out.write("D;4;1060;28.0\n")
                    out.write("D;5;1080;29.0\n")
                    out.flush()
                    delay(2000)
                    client.close()
                }
            }
        }

        val gateway = SocketDeviceGateway(scope = this)

        val devices = listOf(
            DeviceGateway.DeviceInfo(DeviceId("DEV-01"), "127.0.0.1", port)
        )

        gateway.startAll(
            devices = devices,
            onRecords = { _, records ->
                receivedRecords.addAll(records)
                if (receivedRecords.filterIsInstance<EventRecord.Data>().size >= 5) {
                    allDataReceived.complete(Unit)
                }
            },
            onStateChange = { _, state -> states.add(state) },
        )

        withTimeout(10_000) { allDataReceived.await() }

        gateway.stop()
        serverJob.cancel()
        serverSocket.close()

        val dataRecords = receivedRecords.filterIsInstance<EventRecord.Data>()
        assertTrue(dataRecords.size >= 5, "Expected >=5 data records, got ${dataRecords.size}")
        assertEquals(25.0, dataRecords.first { it.seq == 1L }.value)
        assertEquals(29.0, dataRecords.first { it.seq == 5L }.value)

        assertEquals(2, connectCount.get(), "Expected 2 connections (reconnect)")

        assertTrue(states.contains(ConnectionState.CONNECTING), "Expected CONNECTING state")
        assertTrue(states.contains(ConnectionState.LIVE), "Expected LIVE state")

        assertTrue(serverAcks.any { it.startsWith("ACK;") }, "Expected ACK on the wire: $serverAcks")
    }
}
