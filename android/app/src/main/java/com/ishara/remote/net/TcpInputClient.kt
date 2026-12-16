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
 * - Coalesces consecutive pending move deltas while preserving strict ordering
 *   with button/control events (e.g. move -> down -> move -> up).
 * - Gives each connection its own Session state so an old thread can never
 *   interfere with a new session or emit stale UI callbacks.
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

    private sealed class OutItem {
        data class Control(val json: String) : OutItem()
        data class Move(var dx: Int, var dy: Int) : OutItem()
    }

    private inner class Session(private val host: String) {
        val lock = Object()
        val queue = ArrayDeque<OutItem>()

        @Volatile
        var running = true

        @Volatile
        var socket: Socket? = null

        @Volatile
        var workerThread: Thread? = null

        fun start() {
            val thread = Thread({ runSession() }, "IsharaTcpClient")
            workerThread = thread
            thread.start()
        }

        fun cancel() {
            running = false
            synchronized(lock) {
                queue.clear()
                lock.notifyAll()
            }
            try {
                socket?.close()
            } catch (_: Exception) {
            }
            workerThread?.interrupt()
        }

        fun enqueueMove(dx: Int, dy: Int) {
            if (!running || (dx == 0 && dy == 0)) return
            synchronized(lock) {
                if (!running) return
                val tail = queue.peekLast()
                if (tail is OutItem.Move) {
                    tail.dx += dx
                    tail.dy += dy
                } else {
                    queue.addLast(OutItem.Move(dx, dy))
                }
                lock.notifyAll()
            }
        }

        fun enqueueControl(json: String) {
            if (!running) return
            synchronized(lock) {
                if (!running) return
                queue.addLast(OutItem.Control(json))
                lock.notifyAll()
            }
        }

        private fun runSession() {
            var activeSocket: Socket? = null
            var readerThread: Thread? = null
            var errorMessage: String? = null

            try {
                val s = Socket()
                socket = s
                if (!running) {
                    s.close()
                    return
                }

                s.tcpNoDelay = true
                s.soTimeout = readTimeoutMs
                s.connect(InetSocketAddress(host, port), connectTimeoutMs)
                activeSocket = s

                if (!running) {
                    return
                }

                val writer = BufferedWriter(OutputStreamWriter(s.getOutputStream(), StandardCharsets.UTF_8))
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), StandardCharsets.UTF_8))

                synchronized(lock) {
                    queue.addFirst(OutItem.Control("""{"t":"hello","protocolVersion":1,"capabilities":["input"]}"""))
                }

                reportState(this, State.Connected)

                readerThread = Thread({
                    try {
                        while (running) {
                            val line = reader.readLine() ?: break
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
                    var nextItem: OutItem? = null

                    synchronized(lock) {
                        if (!running) return@synchronized

                        if (queue.isEmpty()) {
                            val now = System.currentTimeMillis()
                            val remainingWait = pingIntervalMs - (now - lastPingAt)
                            if (remainingWait > 0) {
                                lock.wait(remainingWait)
                            }
                        }

                        if (!running) return@synchronized

                        val nowAfterWait = System.currentTimeMillis()
                        if (nowAfterWait - lastPingAt >= pingIntervalMs) {
                            queue.addLast(OutItem.Control("""{"t":"ping"}"""))
                            lastPingAt = nowAfterWait
                        }

                        if (queue.isNotEmpty()) {
                            nextItem = queue.removeFirst()
                        }
                    }

                    when (val item = nextItem) {
                        is OutItem.Control -> {
                            writer.write(item.json)
                            writer.write("\n")
                            writer.flush()
                        }
                        is OutItem.Move -> {
                            if (item.dx != 0 || item.dy != 0) {
                                writer.write("""{"t":"move","dx":${item.dx},"dy":${item.dy}}""")
                                writer.write("\n")
                                writer.flush()
                            }
                        }
                        null -> {}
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
                try {
                    socket?.close()
                } catch (_: Exception) {
                }
                socket = null
                readerThread?.interrupt()

                val finalError = errorMessage
                if (finalError != null) {
                    reportState(this, State.Error(finalError))
                } else {
                    reportState(this, State.Disconnected)
                }
            }
        }
    }

    private val sessionLock = Object()

    @Volatile
    private var activeSession: Session? = null

    fun connect(host: String) {
        val trimmedHost = host.trim()
        if (trimmedHost.isEmpty()) {
            disconnect()
            onStateChanged(State.Error("Enter the PC IP address"))
            return
        }

        val newSession = Session(trimmedHost)
        val oldSession: Session?
        synchronized(sessionLock) {
            oldSession = activeSession
            activeSession = newSession
        }
        oldSession?.cancel()
        reportState(newSession, State.Connecting)
        newSession.start()
    }

    fun disconnect() {
        val oldSession: Session?
        synchronized(sessionLock) {
            oldSession = activeSession
            activeSession = null
        }
        if (oldSession != null) {
            oldSession.cancel()
            onStateChanged(State.Disconnected)
        }
    }

    fun sendMove(dx: Int, dy: Int) {
        activeSession?.enqueueMove(dx, dy)
    }

    fun sendLeftButton(down: Boolean) {
        activeSession?.enqueueControl("""{"t":"button","b":"left","down":$down}""")
    }

    private fun reportState(session: Session, state: State) {
        val isCurrent = synchronized(sessionLock) { activeSession === session }
        if (isCurrent) {
            onStateChanged(state)
        }
    }

    companion object {
        const val DEFAULT_PORT = 47801
        const val DEFAULT_PING_INTERVAL_MS = 2000L
        const val DEFAULT_READ_TIMEOUT_MS = 6000
        const val DEFAULT_CONNECT_TIMEOUT_MS = 3000
    }
}
