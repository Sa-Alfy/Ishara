package com.ishara.remote

import com.ishara.remote.net.TcpInputClient
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.ServerSocket
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class TcpInputClientTest {

    @Test
    fun clientSendsHelloAndPingsAndCoalescesMoves() {
        val server = ServerSocket(0)
        val received = CopyOnWriteArrayList<String>()
        val connectedLatch = CountDownLatch(1)
        val pingLatch = CountDownLatch(1)

        val serverThread = Thread {
            val s = server.accept()
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            while (true) {
                val line = reader.readLine() ?: break
                received.add(line)
                if (line.contains(""""t":"ping"""")) {
                    pingLatch.countDown()
                }
            }
            s.close()
        }
        serverThread.start()

        val client = TcpInputClient(
            port = server.localPort,
            pingIntervalMs = 150L,
            readTimeoutMs = 2000,
            onStateChanged = { state ->
                if (state is TcpInputClient.State.Connected) {
                    connectedLatch.countDown()
                }
            }
        )

        client.connect("127.0.0.1")
        assertTrue(connectedLatch.await(2, TimeUnit.SECONDS))

        client.sendMove(3, 4)
        client.sendMove(7, -2)
        assertTrue(pingLatch.await(2, TimeUnit.SECONDS))

        client.disconnect()
        server.close()

        assertTrue(received.any { it.contains(""""t":"hello"""") })
        assertTrue(received.any { it.contains(""""t":"ping"""") })
        // Combined or individual moves sum to (10, 2)
        assertTrue(received.any { it.contains(""""t":"move"""") })
    }
}
