package com.ishara.remote.net

import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.util.ArrayDeque

/**
 * Plain TCP transport client for M1 (port 47801, TCP_NODELAY enabled).
 *
 * - Coalesces pending move deltas (pendingDx / pendingDy) instead of queuing every touch event.
 * - Sends a keepalive ping every 2 seconds.
 * - Treats 6 seconds without any received data/pong as disconnected.
 */
class TcpInputClient(
    private val port: Int = DEFAULT_PORT,
    private val pingIntervalMs: Long = DEFAULT_PING_INTERVAL_MS,
    private val readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    private val connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
    private val onStateChanged: (State) -> Unit
) {
    sealed class State {
        data object Disconnected : State()
        data object Connecting : State()
        data object Connected : State()
        data class Error(val message: String) : State()
    }

    private val lock = Object()
    private val controlQueue = ArrayDeque<String>()
    private var pendingDx = 0
    private var pendingDy = 0

    @Volatile
    private var running = false

    @Volatile
    private var socket: Socket? = null
    private var workerThread: Thread? = null

    fun connect(host: String) {
        disconnect()

        val trimmedHost = host.trim()
        if (trimmedHost.isEmpty()) {
            onStateChanged(State.Error("Enter the PC IP address"))
            return
        }

        running = true
        onStateChanged(State.Connecting)

        val thread = Thread({
            runSession(trimmedHost)
        }, "IsharaTcpClient")
        workerThread = thread
        thread.start()
    }

    fun disconnect() {
        running = false
        synchronized(lock) {
            controlQueue.clear()
            pendingDx = 0
            pendingDy = 0
            lock.notifyAll()
        }
        try {
            socket?.close()
        } catch (_: Exception) {
        }
        socket = null
        workerThread = null
    }

    fun sendMove(dx: Int, dy: Int) {
        if (!running || (dx == 0 && dy == 0)) return
        synchronized(lock) {
            pendingDx += dx
            pendingDy += dy
            lock.notifyAll()
        }
    }

    fun sendLeftButton(down: Boolean) {
        if (!running) return
        val msg = """{"t":"button","b":"left","down":$down}"""
        synchronized(lock) {
            controlQueue.addLast(msg)
            lock.notifyAll()
        }
    }

    private fun runSession(host: String) {
        var activeSocket: Socket? = null
        var readerThread: Thread? = null
        var errorMessage: String? = null

        try {
            val s = Socket()
            s.tcpNoDelay = true
            s.soTimeout = readTimeoutMs
            s.connect(InetSocketAddress(host, port), connectTimeoutMs)
            activeSocket = s
            socket = s

            val writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))
            val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))

            // Queue handshake first
            synchronized(lock) {
                controlQueue.addLast("""{"t":"hello","protocolVersion":1,"capabilities":["input"]}""")
            }

            onStateChanged(State.Connected)

            // Reader thread enforces the 6s readTimeoutMs for incoming data/pong
            readerThread = Thread({
                try {
                    while (running) {
                        val line = reader.readLine() ?: break
                        // Any valid line resets socket soTimeout; unknown lines are ignored.
                        if (line.isEmpty()) continue
                    }
                } catch (_: Exception) {
                    // SocketTimeoutException (6s without data/pong) or IOException on close
                } finally {
                    if (running) {
                        running = false
                        synchronized(lock) { lock.notifyAll() }
                    }
                }
            }, "IsharaTcpReader")
            readerThread.start()

            var lastPingAt = System.currentTimeMillis()

            while (running) {
                var nextControl: String? = null
                var moveDx = 0
                var moveDy = 0

                synchronized(lock) {
                    if (!running) return@synchronized

                    if (controlQueue.isEmpty() && pendingDx == 0 && pendingDy == 0) {
                        val now = System.currentTimeMillis()
                        val remainingWait = pingIntervalMs - (now - lastPingAt)
                        if (remainingWait > 0) {
                            lock.wait(remainingWait)
                        }
                    }

                    if (!running) return@synchronized

                    val nowAfterWait = System.currentTimeMillis()
                    if (nowAfterWait - lastPingAt >= pingIntervalMs) {
                        controlQueue.addLast("""{"t":"ping"}""")
                        lastPingAt = nowAfterWait
                    }

                    if (controlQueue.isNotEmpty()) {
                        nextControl = controlQueue.removeFirst()
                    } else if (pendingDx != 0 || pendingDy != 0) {
                        moveDx = pendingDx
                        moveDy = pendingDy
                        pendingDx = 0
                        pendingDy = 0
                    }
                }

                if (nextControl != null) {
                    writer.write(nextControl)
                    writer.write("\n")
                    writer.flush()
                } else if (moveDx != 0 || moveDy != 0) {
                    writer.write("""{"t":"move","dx":$moveDx,"dy":$moveDy}""")
                    writer.write("\n")
                    writer.flush()
                }
            }
        } catch (e: Exception) {
            if (running) {
                errorMessage = e.message ?: "Connection failed"
            }
        } finally {
            running = false
            try {
                activeSocket?.close()
            } catch (_: Exception) {
            }
            socket = null
            readerThread?.interrupt()
            val finalError = errorMessage
            if (finalError != null) {
                onStateChanged(State.Error(finalError))
            } else {
                onStateChanged(State.Disconnected)
            }
        }
    }

    companion object {
        const val DEFAULT_PORT = 47801
        const val DEFAULT_PING_INTERVAL_MS = 2000L
        const val DEFAULT_READ_TIMEOUT_MS = 6000
        const val DEFAULT_CONNECT_TIMEOUT_MS = 3000
    }
}
