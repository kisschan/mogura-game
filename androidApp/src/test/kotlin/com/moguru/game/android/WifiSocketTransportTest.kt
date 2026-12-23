package com.moguru.game.android

import com.moguru.game.wifi.WifiClientMessage
import com.moguru.game.wifi.WifiCodec
import com.moguru.game.wifi.WifiEndReason
import com.moguru.game.wifi.WifiFrameRate
import com.moguru.game.wifi.WifiHostMessage
import com.moguru.game.wifi.WifiOperation
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.io.DataOutputStream
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/** Real sockets on this computer's loopback address: what the app does between devices on a Wi-Fi network. */
class WifiSocketTransportTest {
    private val loopback = InetAddress.getByName("127.0.0.1") as Inet4Address
    private val timing = WifiSocketTiming(silenceMillis = 1_500, pingMillis = 200, connectMillis = 2_000, closeMillis = 500)
    private val main = Executors.newSingleThreadExecutor()
    private val opened = mutableListOf<AutoCloseable>()
    private val matchId = "%032x".format(1)

    /** What a side was told, in order. Pings are left out: they only keep a connection alive. */
    private class Events {
        val all = LinkedBlockingQueue<String>()
        fun next(): String = all.poll(5, TimeUnit.SECONDS) ?: fail("nothing was reported")
        fun none(millis: Long) = assertNull(all.poll(millis, TimeUnit.MILLISECONDS))
    }

    private val hostSide = Events()
    private val clientSide = Events()
    private val connections = LinkedBlockingQueue<Long>()

    private val hostEvents = object : WifiHostEvents {
        override fun onConnected(connection: Long) {
            connections += connection
            hostSide.all += "connected"
        }
        override fun onMessage(connection: Long, message: WifiClientMessage) {
            if (message != WifiClientMessage.Ping) hostSide.all += "message $message"
        }
        override fun onInvalid(connection: Long) { hostSide.all += "invalid" }
        override fun onDisconnected(connection: Long) { hostSide.all += "disconnected" }
    }

    private val clientEvents = object : WifiClientEvents {
        override fun onMessage(message: WifiHostMessage) {
            if (message != WifiHostMessage.Ping) clientSide.all += "message $message"
        }
        override fun onInvalid() { clientSide.all += "invalid" }
        override fun onDisconnected() { clientSide.all += "disconnected" }
    }

    @AfterEach
    fun closeEverything() {
        opened.forEach { runCatching { it.close() } }
        main.shutdownNow()
    }

    /** On a port of its own unless one is asked for: another run of these tests may be using the app's. */
    private fun host(port: Int = 0, timing: WifiSocketTiming = this.timing) =
        WifiSocketHost(loopback, port, main, hostEvents, timing).also { opened += it }

    private fun client(port: Int, bind: (Socket) -> Unit = {}) =
        WifiSocketClient(WifiEndpoint(loopback, port), bind, main, clientEvents, timing).also { opened += it }

    private fun raw(port: Int) = Socket(loopback, port).also { opened += it }

    /** The next byte, or -1 once the other side has closed. Silence fails the test with a timeout instead. */
    private fun Socket.readOrEnd(): Int {
        soTimeout = 5_000
        return try { getInputStream().read() } catch (e: SocketException) { -1 }
    }

    private fun connection(): Long = connections.poll(5, TimeUnit.SECONDS) ?: fail("no connection was reported")

    @Test
    fun `messages arrive in order on both sides after the connection is reported`() {
        val host = host()
        val client = client(host.port)
        assertEquals("connected", hostSide.next())
        val id = connection()

        host.send(id, WifiHostMessage.Hello(1, matchId))
        assertEquals("message ${WifiHostMessage.Hello(1, matchId)}", clientSide.next())
        client.send(WifiClientMessage.Join(1, null))
        assertEquals("message ${WifiClientMessage.Join(1, null)}", hostSide.next())

        repeat(50) { client.send(WifiClientMessage.Operation(it, 3, WifiOperation.Skip)) }
        repeat(50) { host.send(id, WifiHostMessage.Reply(it, com.moguru.game.wifi.WifiOutcome.REJECTED, "理由 $it")) }
        repeat(50) { assertEquals("message ${WifiClientMessage.Operation(it, 3, WifiOperation.Skip)}", hostSide.next()) }
        repeat(50) {
            assertEquals(
                "message ${WifiHostMessage.Reply(it, com.moguru.game.wifi.WifiOutcome.REJECTED, "理由 $it")}",
                clientSide.next(),
            )
        }
    }

    @Test
    fun `what was sent before closing a connection still arrives`() {
        val host = host()
        client(host.port)
        hostSide.next()
        val id = connection()

        host.send(id, WifiHostMessage.Bye(WifiEndReason.CLOSED))
        host.disconnect(id)

        assertEquals("message ${WifiHostMessage.Bye(WifiEndReason.CLOSED)}", clientSide.next())
        assertEquals("disconnected", clientSide.next())
        assertEquals("disconnected", hostSide.next())
        // Nothing is sent to a connection that is gone.
        host.send(id, WifiHostMessage.Ping)
        host.disconnect(id)
        hostSide.none(300)
    }

    @Test
    fun `a participant that leaves is heard before its connection ends`() {
        val host = host()
        val client = client(host.port)
        hostSide.next()
        // The host speaks first: a participant sends nothing before it has heard from the room.
        host.send(connection(), WifiHostMessage.Hello(1, matchId))
        clientSide.next()

        client.send(WifiClientMessage.Leave)
        client.close()

        assertEquals("message ${WifiClientMessage.Leave}", hostSide.next())
        assertEquals("disconnected", hostSide.next())
        // The side that closed is told nothing more.
        clientSide.none(300)
    }

    @Test
    fun `the end of a connection comes after what was being reported when it ended`() {
        val reporting = CountDownLatch(1)
        val ended = CountDownLatch(1)
        // Hands the device's message over slowly, while the connection ends on another thread.
        val slow = Executor { event ->
            if (Thread.currentThread().name == "wifi-read") {
                reporting.countDown()
                ended.await(1, TimeUnit.SECONDS)
                main.execute(event)
            } else {
                main.execute(event)
                if (reporting.count == 0L) ended.countDown()
            }
        }
        val host = WifiSocketHost(loopback, 0, slow, hostEvents, timing).also { opened += it }
        val device = raw(host.port)
        assertEquals("connected", hostSide.next())
        WifiCodec.writeFrame(device.getOutputStream(), WifiCodec.encode(WifiClientMessage.Leave))
        assertTrue(reporting.await(5, TimeUnit.SECONDS))
        // Gone without a goodbye: the writing thread finds out with its next ping.
        device.setSoLinger(true, 0)
        device.close()
        assertEquals("message ${WifiClientMessage.Leave}", hostSide.next())
        assertEquals("disconnected", hostSide.next())
    }

    @Test
    fun `a device that takes nothing in is cut off`() {
        val host = host(timing = timing.copy(silenceMillis = 60_000))
        raw(host.port)
        assertEquals("connected", hostSide.next())
        val id = connection()
        // Far more than the system's own buffers and the frames that may wait take up.
        repeat(20_000) { host.send(id, WifiHostMessage.Logs(0, listOf("x".repeat(8_000)))) }
        assertEquals("disconnected", hostSide.next())
    }

    @Test
    fun `an unreadable message is reported once and nothing more is taken from the device`() {
        // Time enough for the room to answer on a slow computer, while the device says nothing more.
        val host = host(timing = timing.copy(silenceMillis = 60_000, closeMillis = 5_000))
        val device = raw(host.port)
        assertEquals("connected", hostSide.next())
        val id = connection()

        WifiCodec.writeFrame(device.getOutputStream(), byteArrayOf(0x7f, 1, 2, 3))
        WifiCodec.writeFrame(device.getOutputStream(), WifiCodec.encode(WifiClientMessage.Leave))
        assertEquals("invalid", hostSide.next())
        hostSide.none(300)

        // The room says why and closes, and the device can read that to the end.
        host.send(id, WifiHostMessage.Bye(WifiEndReason.INVALID))
        host.disconnect(id)
        val input = device.getInputStream()
        var told: WifiHostMessage
        do told = WifiCodec.decodeHost(WifiCodec.readFrame(input)) while (told == WifiHostMessage.Ping)
        assertEquals(WifiHostMessage.Bye(WifiEndReason.INVALID), told)
        assertEquals(-1, input.read())
        device.close()
        assertEquals("disconnected", hostSide.next())
    }

    @Test
    fun `a frame over the size limit is refused without being read`() {
        val host = host()
        val device = raw(host.port)
        hostSide.next()
        DataOutputStream(device.getOutputStream()).run {
            writeInt(WifiCodec.MAX_FRAME_BYTES + 1)
            flush()
        }
        assertEquals("invalid", hostSide.next())
    }

    @Test
    fun `a device that sends frames too often is refused at the first frame over the limit`() {
        val host = host()
        val device = raw(host.port)
        hostSide.next()
        val leave = WifiCodec.encode(WifiClientMessage.Leave)
        val output = device.getOutputStream().buffered()
        repeat(WifiFrameRate.MAX_FRAMES + 1) { WifiCodec.writeFrame(output, leave) }
        repeat(WifiFrameRate.MAX_FRAMES) { assertEquals("message ${WifiClientMessage.Leave}", hostSide.next()) }
        assertEquals("invalid", hostSide.next())
    }

    @Test
    fun `an idle connection is kept and a silent device is dropped`() {
        val host = host()
        client(host.port)
        assertEquals("connected", hostSide.next())
        // Longer than a device may stay silent: the pings of both sides keep the connection.
        hostSide.none(2_500)
        clientSide.none(1)

        val silent = raw(host.port)
        assertEquals("connected", hostSide.next())
        assertEquals("disconnected", hostSide.next())
        // The room's pings went to the silent device until then, and its connection is closed now.
        var pinged = 0
        while (silent.readOrEnd() >= 0) pinged++
        assertTrue(pinged > 0)
        clientSide.none(1)
    }

    @Test
    fun `a device counts as gone after ten seconds of silence, and pings come well within that`() {
        // 17.6. The tests here shorten the times in the same proportion.
        val used = WifiSocketTiming()
        assertEquals(10_000, used.silenceMillis)
        assertTrue(used.pingMillis * 3 <= used.silenceMillis)
        assertTrue(timing.pingMillis * 3 <= timing.silenceMillis)
    }

    @Test
    fun `a participant's socket is tied to the Wi-Fi network before it connects, or it does not connect`() {
        val host = host()
        val connectedWhenTied = LinkedBlockingQueue<Boolean>()
        client(host.port) { socket -> connectedWhenTied += socket.isConnected }
        assertEquals(false, connectedWhenTied.poll(5, TimeUnit.SECONDS))
        assertEquals("connected", hostSide.next())

        // Without a Wi-Fi network to tie it to, nothing goes out (17.8).
        client(host.port) { throw IOException("not on Wi-Fi") }
        assertEquals("disconnected", clientSide.next())
        hostSide.none(300)
    }

    @Test
    fun `a room that closes tells nothing more and its participants see the connection end`() {
        val host = host()
        client(host.port)
        hostSide.next()
        connection()

        host.close()

        assertEquals("disconnected", clientSide.next())
        hostSide.none(300)
        // Nothing listens on the port any more.
        client(host.port)
        assertEquals("disconnected", clientSide.next())
    }

    @Test
    fun `a host that answers with something unreadable is reported as invalid`() {
        val server = ServerSocket(0, 1, loopback).also { opened += it }
        server.soTimeout = 5_000
        val client = client(server.localPort)
        val accepted = server.accept().also { opened += it }
        WifiCodec.writeFrame(accepted.getOutputStream(), byteArrayOf(0x7f))
        assertEquals("invalid", clientSide.next())
        client.close()
        clientSide.none(300)
    }

    @Test
    fun `a room keeps a fixed number of connections and turns further ones away at once`() {
        // These devices say nothing: they must not be dropped for it while the test counts them.
        val host = host(timing = timing.copy(silenceMillis = 60_000))
        val devices = List(WIFI_MAX_CONNECTIONS) { raw(host.port) }
        repeat(WIFI_MAX_CONNECTIONS) { assertEquals("connected", hostSide.next()) }

        assertEquals(-1, raw(host.port).readOrEnd())
        hostSide.none(300)

        // A place is free again once a device is gone.
        devices.first().close()
        assertEquals("disconnected", hostSide.next())
        raw(host.port)
        assertEquals("connected", hostSide.next())
    }

    @Test
    fun `a room listens on the port it had, or on another one while that is taken`() {
        val first = host()
        val second = host(first.port)
        assertNotEquals(first.port, second.port)
        first.close()
        // The same room comes back on its port, e.g. after the app was hidden.
        val again = host(first.port)
        assertEquals(first.port, again.port)
        client(again.port)
        assertEquals("connected", hostSide.next())
    }

    @Test
    fun `a room that closes with a device connected listens again on its port at once`() {
        // The app was hidden and is shown again (17.6): the participant comes back to the address it knows.
        val first = host()
        client(first.port)
        assertEquals("connected", hostSide.next())
        first.close()
        val again = host(first.port)
        assertEquals(first.port, again.port)
        assertEquals("disconnected", clientSide.next())
        client(again.port)
        assertEquals("connected", hostSide.next())
    }
}
