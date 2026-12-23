package com.moguru.game.android

import com.moguru.game.wifi.InvalidWifiMessageException
import com.moguru.game.wifi.WifiClientMessage
import com.moguru.game.wifi.WifiCodec
import com.moguru.game.wifi.WifiFrameRate
import com.moguru.game.wifi.WifiHostMessage
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** How a connection is timed. The defaults are what the app uses; tests shorten them. */
internal data class WifiSocketTiming(
    /** A device that sends nothing for this long counts as disconnected (requirements 17.6). */
    val silenceMillis: Int = 10_000,
    /** An idle connection says this often that it is still there. */
    val pingMillis: Long = 3_000,
    val connectMillis: Int = 5_000,
    /** How long a closing connection may take to send what still waits and to be closed by the other side. */
    val closeMillis: Long = 2_000,
)

/** Connections a room keeps at once: its three participants, devices coming back, and ones being turned away. */
internal const val WIFI_MAX_CONNECTIONS = 8

/** Frames that may wait to go out on one connection. A device that takes nothing in is cut off. */
private const val MAX_WAITING_FRAMES = 1024

/** Marks the end of what a connection sends. Compared by identity, never sent. */
private val END = ByteArray(0)

/**
 * One connection: a thread reads frames and another writes them. Nothing read is trusted (17.8): a frame
 * that is too large, frames that come too often and a payload [decode] refuses stop the reading and are
 * reported with [invalid]. [received], [invalid] and [closed] run on the connection's own threads;
 * [closed] is the last of them and runs once.
 */
private class WifiSocketLine<In>(
    private val socket: Socket,
    private val timing: WifiSocketTiming,
    private val ping: ByteArray,
    private val decode: (ByteArray) -> In,
    private val received: (In) -> Unit,
    private val invalid: () -> Unit,
    private val closed: () -> Unit,
) {
    private val outgoing = LinkedBlockingQueue<ByteArray>(MAX_WAITING_FRAMES)
    private val closing = AtomicBoolean()
    private val finished = AtomicBoolean()
    private val over = CountDownLatch(1)

    fun start() {
        thread(name = "wifi-read", isDaemon = true) { read() }
        thread(name = "wifi-write", isDaemon = true) { write() }
    }

    fun send(payload: ByteArray) {
        if (!closing.get() && !outgoing.offer(payload)) finish()
    }

    /**
     * Closes once everything sent so far has gone out and the other side has closed too: closing first
     * could discard what it has not read yet. After [WifiSocketTiming.closeMillis] it closes regardless.
     */
    fun close() {
        if (closing.getAndSet(true)) return
        if (!outgoing.offer(END)) return finish()
        closeWithin(timing.closeMillis)
    }

    private fun closeWithin(millis: Long) {
        thread(name = "wifi-close", isDaemon = true) {
            if (!over.await(millis, TimeUnit.MILLISECONDS)) finish()
        }
    }

    private fun read() {
        try {
            socket.soTimeout = timing.silenceMillis
            val input = socket.getInputStream().buffered()
            try {
                val rate = WifiFrameRate()
                while (true) {
                    val payload = WifiCodec.readFrame(input)
                    if (!rate.allow(System.nanoTime() / 1_000_000)) throw InvalidWifiMessageException()
                    val message = decode(payload)
                    // What still arrives while the connection closes is read, so that it closes cleanly, and dropped.
                    report { received(message) }
                }
            } catch (untrusted: InvalidWifiMessageException) {
                report(invalid)
                // The owner says why and closes; should it not, the connection ends by itself.
                closeWithin(2 * timing.closeMillis)
                val rest = ByteArray(4096)
                while (input.read(rest) >= 0) {}
            }
        } catch (e: IOException) {
            // The end of the stream, silence for too long, or the connection is gone.
        } finally {
            finish()
        }
    }

    private fun write() {
        try {
            // A result is shown as soon as it is saved (17.4), so no frame waits for another to fill a packet.
            socket.tcpNoDelay = true
            val output = socket.getOutputStream().buffered()
            while (true) {
                val next = outgoing.poll(timing.pingMillis, TimeUnit.MILLISECONDS) ?: ping
                if (next === END) break
                WifiCodec.writeFrame(output, next)
            }
            // The other side reads to the end and closes; the reading thread then ends the connection.
            socket.shutdownOutput()
        } catch (e: Exception) {
            finish()
        }
    }

    /** Not once the connection closes. [finish] waits for a report that is being made, so [closed] comes last. */
    private fun report(event: () -> Unit) = synchronized(closing) { if (!closing.get()) event() }

    private fun finish() {
        if (finished.getAndSet(true)) return
        synchronized(closing) { closing.set(true) }
        runCatching { socket.close() }
        // Wakes the writing thread if it waits for something to send.
        outgoing.clear()
        outgoing.offer(END)
        over.countDown()
        closed()
    }
}

/** A room's listening socket on [address]. Events are passed on through [main] and stop with [close]. */
internal class WifiSocketHost(
    address: InetAddress,
    port: Int?,
    private val main: Executor,
    private val events: WifiHostEvents,
    private val timing: WifiSocketTiming = WifiSocketTiming(),
) : WifiHostTransport {
    private val server: ServerSocket = listen(address, port ?: WIFI_PORT)
    private val lines = ConcurrentHashMap<Long, WifiSocketLine<WifiClientMessage>>()
    @Volatile private var closed = false

    override val port: Int = server.localPort

    init {
        thread(name = "wifi-accept", isDaemon = true) { accept() }
    }

    override fun send(connection: Long, message: WifiHostMessage) {
        lines[connection]?.send(WifiCodec.encode(message))
    }

    override fun disconnect(connection: Long) {
        lines[connection]?.close()
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        lines.values.forEach { it.close() }
    }

    private fun accept() {
        while (!closed) {
            val socket = try {
                server.accept()
            } catch (e: IOException) {
                if (closed || server.isClosed) return
                Thread.sleep(100)
                continue
            }
            if (closed || lines.size >= WIFI_MAX_CONNECTIONS) {
                runCatching { socket.close() }
                continue
            }
            val id = nextConnection.getAndIncrement()
            val line = WifiSocketLine(
                socket, timing, PING, WifiCodec::decodeClient,
                received = { message -> post { events.onMessage(id, message) } },
                invalid = { post { events.onInvalid(id) } },
                closed = {
                    lines.remove(id)
                    post { events.onDisconnected(id) }
                },
            )
            lines[id] = line
            // Posted before the connection reads anything, so it is reported before its first message.
            post { events.onConnected(id) }
            line.start()
            // The room closed while this connection came in.
            if (closed) line.close()
        }
    }

    private fun post(event: () -> Unit) {
        if (!closed) main.execute { if (!closed) event() }
    }

    private companion object {
        val PING = WifiCodec.encode(WifiHostMessage.Ping)

        /** Shared by every room of the process: a connection id is never used twice. */
        val nextConnection = AtomicLong()

        /** On [port] if it is free, otherwise on any port. */
        fun listen(address: InetAddress, port: Int): ServerSocket = try {
            bound(address, port)
        } catch (e: IOException) {
            bound(address, 0)
        }

        fun bound(address: InetAddress, port: Int): ServerSocket {
            val server = ServerSocket()
            try {
                // The same room listens again right after the app comes back.
                server.reuseAddress = true
                server.bind(InetSocketAddress(address, port))
                return server
            } catch (e: IOException) {
                runCatching { server.close() }
                throw e
            }
        }
    }
}

/**
 * A participant's connection to [endpoint]. [bind] ties the socket to the Wi-Fi network before it
 * connects. Events are passed on through [main] and stop with [close].
 */
internal class WifiSocketClient(
    endpoint: WifiEndpoint,
    bind: (Socket) -> Unit,
    private val main: Executor,
    private val events: WifiClientEvents,
    private val timing: WifiSocketTiming = WifiSocketTiming(),
) : WifiClientTransport {
    private val socket = Socket()
    @Volatile private var line: WifiSocketLine<WifiHostMessage>? = null
    @Volatile private var closed = false

    init {
        thread(name = "wifi-connect", isDaemon = true) {
            try {
                bind(socket)
                socket.connect(InetSocketAddress(endpoint.address, endpoint.port), timing.connectMillis)
            } catch (e: Exception) {
                runCatching { socket.close() }
                post { events.onDisconnected() }
                return@thread
            }
            val connected = WifiSocketLine(
                socket, timing, PING, WifiCodec::decodeHost,
                received = { message -> post { events.onMessage(message) } },
                invalid = { post { events.onInvalid() } },
                closed = { post { events.onDisconnected() } },
            )
            line = connected
            connected.start()
            // Closed while it was connecting.
            if (closed) connected.close()
        }
    }

    /** Nothing goes out before the connection is made. The host speaks first, so nothing needs to. */
    override fun send(message: WifiClientMessage) {
        line?.send(WifiCodec.encode(message))
    }

    override fun close() {
        closed = true
        line?.close() ?: runCatching { socket.close() }
    }

    private fun post(event: () -> Unit) {
        if (!closed) main.execute { if (!closed) event() }
    }

    private companion object {
        val PING = WifiCodec.encode(WifiClientMessage.Ping)
    }
}
