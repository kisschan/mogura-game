package com.moguru.game.android

import com.moguru.game.wifi.WifiClientMessage
import com.moguru.game.wifi.WifiCodec
import com.moguru.game.wifi.WifiHostMessage
import java.io.IOException

/**
 * A Wi-Fi network for tests. Like the real one it never reports from inside a call: everything
 * waits in a queue until [run]. Messages and announcements pass through the same encoding and
 * checks as on a real network, so a device gets what a connection would really bring it.
 */
internal class FakeWifi {
    private val queue = ArrayDeque<() -> Unit>()
    private val listening = mutableMapOf<WifiEndpoint, Room>()

    /** What rooms are announced under, in that order. Devices know a name until they hear that it has gone. */
    private val names = mutableListOf<String>()
    private val searching = mutableListOf<Search>()
    private var nextConnection = 1L
    private var nextName = 0

    val idle: Boolean get() = queue.isEmpty()

    /** Delivers everything that waits, and whatever that causes. */
    fun run() {
        repeat(10_000) { if (idle) return else step() }
        error("The devices never stop talking")
    }

    /** Delivers what has waited longest. */
    fun step() {
        queue.removeFirstOrNull()?.invoke()
    }

    fun device(address: String?): Device = Device(address)

    private fun post(task: () -> Unit) {
        queue.addLast(task)
    }

    /** Names are found and lost one by one, each with a report of its own. */
    private fun tell(search: Search, change: (WifiRoomList) -> Boolean) = post {
        if (search in searching && change(search.rooms)) search.found(search.rooms.all)
    }

    class Search(own: WifiAddress, val found: (List<WifiFoundRoom>) -> Unit) {
        val rooms = WifiRoomList(own)
    }

    class Line(val id: Long, val room: Room, val client: Client) {
        var ended = false

        /** The host is closing the connection: nothing more is taken from the other side. */
        var hostClosing = false

        /** A side that closed the connection itself is told nothing, as with real connections. */
        fun end() {
            if (ended) return
            ended = true
            room.lines.remove(id)
            if (!room.closed) room.events.onDisconnected(id)
            if (!client.closed) client.events.onDisconnected()
        }
    }

    inner class Room(val device: Device, val endpoint: WifiEndpoint, val events: WifiHostEvents) : WifiHostTransport {
        val lines = mutableMapOf<Long, Line>()
        var closed = false
        override val port: Int get() = endpoint.port

        override fun send(connection: Long, message: WifiHostMessage) {
            val line = lines[connection] ?: return
            if (line.hostClosing) return
            val payload = WifiCodec.encode(message)
            post {
                if (!line.ended && !line.client.closed) line.client.events.onMessage(WifiCodec.decodeHost(payload))
            }
        }

        override fun disconnect(connection: Long) {
            val line = lines[connection] ?: return
            line.hostClosing = true
            post { line.end() }
        }

        /** What the room sends to [connection] next cannot be read there. */
        fun garble(connection: Long) {
            val line = lines[connection] ?: return
            post { if (!line.ended && !line.client.closed) line.client.events.onInvalid() }
        }

        override fun close() {
            if (closed) return
            closed = true
            listening.remove(endpoint)
            device.rooms.remove(this)
            lines.values.toList().forEach { line -> post { line.end() } }
        }
    }

    inner class Client(val device: Device, val events: WifiClientEvents) : WifiClientTransport {
        var line: Line? = null
        var closed = false

        override fun send(message: WifiClientMessage) {
            // Nothing goes out before the connection is made, or after it was closed.
            val line = line ?: return
            if (closed) return
            val payload = WifiCodec.encode(message)
            post {
                if (!line.ended && !line.hostClosing && !line.room.closed) {
                    line.room.events.onMessage(line.id, WifiCodec.decodeClient(payload))
                }
            }
        }

        /** The connection is not made: the other device does not answer, though it is there. */
        fun fail() {
            closed = true
            device.clients.remove(this)
            post { events.onDisconnected() }
        }

        /** The device sends something its room cannot read. */
        fun garble() {
            val line = line ?: return
            post { if (!line.ended && !line.hostClosing && !line.room.closed) line.room.events.onInvalid(line.id) }
        }

        override fun close() {
            if (closed) return
            closed = true
            device.clients.remove(this)
            line?.let { line -> post { line.end() } }
        }
    }

    /** One device's view of the network. [address] null: the device is not on Wi-Fi. */
    inner class Device(address: String?) : WifiNetwork {
        override var address: WifiAddress? = address?.let(::wifiAddress)
            get() = field.also { asked++ }
            private set

        /** How often the device was asked where it is: on a real one the system is asked every time. */
        var asked = 0
            private set
        val rooms = mutableListOf<Room>()
        val clients = mutableListOf<Client>()
        private val watchers = mutableListOf<() -> Unit>()
        private var announcements = 0
        private var searches = 0

        /** What the device has open on the network, for checking that nothing is used unasked (17.8). */
        val listens: Boolean get() = rooms.isNotEmpty()
        val announces: Boolean get() = announcements > 0
        val looksForRooms: Boolean get() = searches > 0
        val watches: Boolean get() = watchers.isNotEmpty()

        /** Word that a name has gone does not get out: the device has left the network it was announced on. */
        var leavesNames = false

        /** The device leaves its Wi-Fi network (null) or joins one. Every connection it had is gone. */
        fun moveTo(next: String?) {
            address = next?.let(::wifiAddress)
            rooms.toList().forEach { room -> room.lines.values.toList().forEach { line -> post { line.end() } } }
            clients.toList().forEach { client -> client.line?.let { line -> post { line.end() } } }
            watchers.toList().forEach { changed -> post { if (changed in watchers) changed() } }
        }

        override fun watch(changed: () -> Unit): AutoCloseable {
            watchers += changed
            return AutoCloseable { watchers -= changed }
        }

        override fun listen(events: WifiHostEvents, port: Int?): WifiHostTransport {
            val own = address ?: throw IOException("not on Wi-Fi")
            var endpoint = WifiEndpoint(own.address, port ?: WIFI_PORT)
            while (endpoint in listening) endpoint = endpoint.copy(port = endpoint.port + 1)
            return Room(this, endpoint, events).also {
                listening[endpoint] = it
                rooms += it
            }
        }

        override fun announce(port: Int, notice: WifiRoomNotice): AutoCloseable {
            val own = address ?: return AutoCloseable {}
            val name = wifiRoomName(notice, WifiEndpoint(own.address, port), nextName++)
            names += name
            announcements++
            searching.forEach { search -> tell(search) { it.add(name) } }
            var open = true
            return AutoCloseable {
                if (open) {
                    open = false
                    announcements--
                    if (!leavesNames) {
                        names -= name
                        searching.forEach { search ->
                            tell(search) {
                                it.withdraw(name)
                                it.remove(name)
                            }
                        }
                    }
                }
            }
        }

        override fun search(found: (List<WifiFoundRoom>) -> Unit): AutoCloseable {
            val own = address ?: return AutoCloseable {}
            val search = Search(own, found)
            searching += search
            searches++
            names.forEach { name -> tell(search) { it.add(name) } }
            return AutoCloseable { if (searching.remove(search)) searches-- }
        }

        override fun connect(endpoint: WifiEndpoint, events: WifiClientEvents): WifiClientTransport {
            val client = Client(this, events)
            clients += client
            post {
                if (client.closed) return@post
                val room = listening[endpoint]?.takeIf {
                    address?.reaches(endpoint.address) == true && it.device.address?.address == endpoint.address
                }
                if (room == null) {
                    events.onDisconnected()
                } else {
                    val line = Line(nextConnection++, room, client)
                    room.lines[line.id] = line
                    client.line = line
                    room.events.onConnected(line.id)
                }
            }
            return client
        }
    }

    private companion object {
        fun wifiAddress(text: String) = WifiAddress(requireNotNull(parseIpv4(text)), 24)
    }
}
