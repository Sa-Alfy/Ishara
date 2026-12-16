package com.ishara.remote

import com.ishara.remote.net.TcpInputClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun clientSendsHelloAndPingsAndCoalescesMovesToExactTotals() {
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

        val moveRegex = Regex(""""dx":(-?\d+),"dy":(-?\d+)""")
        var totalDx = 0
        var totalDy = 0
        var moveCount = 0
        for (msg in received) {
            val match = moveRegex.find(msg)
            if (match != null) {
                moveCount++
                totalDx += match.groupValues[1].toInt()
                totalDy += match.groupValues[2].toInt()
            }
        }

        assertTrue(moveCount >= 1)
        assertEquals(10, totalDx)
        assertEquals(2, totalDy)
    }

    @Test
    fun moveDownMoveUp_preservesOrder() {
        val server = ServerSocket(0)
        val received = CopyOnWriteArrayList<String>()
        val connectedLatch = CountDownLatch(1)
        val allFourLatch = CountDownLatch(4)

        val serverThread = Thread {
            val s = server.accept()
            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
            while (true) {
                val line = reader.readLine() ?: break
                if (line.contains(""""t":"move"""") || line.contains(""""t":"button"""")) {
                    received.add(line)
                    allFourLatch.countDown()
                }
            }
            s.close()
        }
        serverThread.start()

        val client = TcpInputClient(
            port = server.localPort,
            pingIntervalMs = 5000L,
            readTimeoutMs = 5000,
            onStateChanged = { state ->
                if (state is TcpInputClient.State.Connected) {
                    connectedLatch.countDown()
                }
            }
        )

        client.connect("127.0.0.1")
        assertTrue(connectedLatch.await(2, TimeUnit.SECONDS))

        client.sendMove(5, 6)
        client.sendLeftButton(true)
        client.sendMove(7, 8)
        client.sendLeftButton(false)

        assertTrue(allFourLatch.await(2, TimeUnit.SECONDS))

        client.disconnect()
        server.close()

        assertEquals(
            listOf(
                """{"t":"move","dx":5,"dy":6}""",
                """{"t":"button","b":"left","down":true}""",
                """{"t":"move","dx":7,"dy":8}""",
                """{"t":"button","b":"left","down":false}"""
            ),
            received.toList()
        )
    }

    @Test
    fun connectDisconnectConnect_oldSessionCannotAffectNewSession() {
        val server = ServerSocket(0)
        val states = CopyOnWriteArrayList<TcpInputClient.State>()
        val secondConnectedLatch = CountDownLatch(1)

        val serverThread = Thread {
            while (!server.isClosed) {
                try {
                    val s = server.accept()
                    Thread {
                        try {
                            val reader = BufferedReader(InputStreamReader(s.getInputStream()))
                            while (reader.readLine() != null) {
                                // keep open until client disconnects
                            }
                        } catch (_: Exception) {
                        } finally {
                            s.close()
                        }
                    }.start()
                } catch (_: Exception) {
                    break
                }
            }
        }
        serverThread.start()

        var connectedCount = 0
        val client = TcpInputClient(
            port = server.localPort,
            pingIntervalMs = 5000L,
            readTimeoutMs = 5000,
            onStateChanged = { state ->
                states.add(state)
                if (state is TcpInputClient.State.Connected) {
                    connectedCount++
                    if (connectedCount == 2 || states.count { it is TcpInputClient.State.Connecting } >= 2) {
                        secondConnectedLatch.countDown()
                    }
                }
            }
        )

        client.connect("127.0.0.1")
        client.disconnect()
        client.connect("127.0.0.1")

        assertTrue(secondConnectedLatch.await(2, TimeUnit.SECONDS))
        // Give any old thread a moment to settle; it must not emit a late Disconnected/Error
        Thread.sleep(150)

        assertTrue(states.last() is TcpInputClient.State.Connected)
        assertFalse(states.any { it is TcpInputClient.State.Error })

        client.disconnect()
        server.close()
    }
}
