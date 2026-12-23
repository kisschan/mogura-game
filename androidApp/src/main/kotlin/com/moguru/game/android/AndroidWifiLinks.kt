package com.moguru.game.android

import com.moguru.game.wifi.WifiClient
import com.moguru.game.wifi.WifiClientMessage
import com.moguru.game.wifi.WifiEndReason
import com.moguru.game.wifi.WifiHost
import com.moguru.game.wifi.WifiHostMessage
import com.moguru.game.wifi.WifiReturnInfo
import com.moguru.game.wifi.WifiRoom
import com.moguru.game.wifi.WifiRoomView
import java.io.IOException

/** How long a participant's device waits before it tries its room again (requirements 17.6). */
internal const val WIFI_RECONNECT_MILLIS = 2_000L

/**
 * A room this device hosts: the seats and what every device was told ([host]), and the connections,
 * which exist only while the app is shown and on a Wi-Fi network (17.6, 17.8). [changed] is called
 * after anything another device did, never from inside a call into this class.
 */
internal class WifiHostLink(
    room: WifiRoom,
    /** Decided each time a room opens (17.2). It tells rooms apart and is not a password. */
    val roomNumber: Int,
    private val network: WifiNetwork,
    private val changed: () -> Unit,
) {
    private var transport: WifiHostTransport? = null
    private var events: Events? = null
    private var address: WifiAddress? = null
    private var port: Int? = null
    private var announcement: AutoCloseable? = null
    private var announced: WifiRoomNotice? = null
    private val connections = mutableSetOf<Long>()

    val host = WifiHost(
        room,
        send = { connection, message -> transport?.send(connection, message) },
        disconnect = { connection -> transport?.disconnect(connection) },
    )

    /** Where other devices reach the room now; null while it does not listen. */
    val endpoint: WifiEndpoint?
        get() {
            val listening = transport ?: return null
            return address?.let { WifiEndpoint(it.address, listening.port) }
        }

    /**
     * Listens and announces while the app is [shown] and the device is on a Wi-Fi network, on the
     * address it has there now. Otherwise every connection is closed and its device counts as away.
     */
    fun sync(shown: Boolean) {
        val wanted = network.address.takeIf { shown }
        if (wanted != address) {
            stop()
            if (wanted != null) start(wanted)
        }
        announce()
    }

    /** A change of the room by the host, told to every device and to the ones looking for rooms. */
    fun edit(change: (WifiRoom) -> WifiRoom) {
        host.edit(change)
        announce()
    }

    /** The host closes the room: every device is told, then nothing listens any more (17.8). */
    fun close() {
        host.close()
        events = null
        announcement?.close()
        announcement = null
        transport?.close()
        transport = null
        address = null
        connections.clear()
    }

    private fun start(wanted: WifiAddress) {
        val current = Events()
        val opened = try {
            // The room comes back on the port it had, so that devices find it where they left it.
            network.listen(current, port)
        } catch (e: IOException) {
            // Tried again with the next change of the network or of what the app shows.
            return
        }
        events = current
        transport = opened
        address = wanted
        port = opened.port
    }

    private fun stop() {
        events = null
        announcement?.close()
        announcement = null
        announced = null
        transport?.close()
        transport = null
        address = null
        // Nothing is reported for these connections any more, so the room is told here.
        connections.toList().forEach(host::onDisconnected)
        connections.clear()
    }

    /** Announced again only when what devices look for has changed. */
    private fun announce() {
        val listening = transport ?: return
        val room = host.room
        val notice = WifiRoomNotice(roomNumber, room.openSeatCount, room.started, room.matchId)
        if (notice == announced) return
        announcement?.close()
        announcement = network.announce(listening.port, notice)
        announced = notice
    }

    private inner class Events : WifiHostEvents {
        override fun onConnected(connection: Long) {
            if (this !== events) return
            connections += connection
            host.onConnected(connection)
        }

        override fun onMessage(connection: Long, message: WifiClientMessage) = heard { host.onMessage(connection, message) }

        override fun onInvalid(connection: Long) = heard {
            host.onInvalid(connection)
            false
        }

        override fun onDisconnected(connection: Long) = heard {
            connections -= connection
            host.onDisconnected(connection)
            false
        }

        /**
         * [event] returns whether an operation now waits for the owner to take it. Other than that, only a
         * change of the room counts: a device without a seat makes none, whatever it sends (17.5).
         */
        private fun heard(event: () -> Boolean) {
            if (this !== events) return
            val before = host.room
            if (!event() && host.room == before) return
            announce()
            changed()
        }
    }
}

/**
 * This device's place in a room it joined: one connection after another to the same host, each with
 * its own [client]. A device that had a seat keeps trying to get back while the app is shown (17.6).
 * [changed] is called after anything the host did, never from inside a call into this class.
 */
internal class WifiClientLink(
    val endpoint: WifiEndpoint,
    private val network: WifiNetwork,
    private val scheduler: CpuStepScheduler,
    returnInfo: WifiReturnInfo?,
    /** The user agreed to give up the match of [returnInfo] for this room (17.7). */
    private val joinOther: Boolean,
    private val changed: () -> Unit,
) {
    /** What the device returns to its seat with. It changes when the host gives this device a seat. */
    var returnInfo: WifiReturnInfo? = returnInfo
        private set

    /** The current connection's side of what the devices say to each other. */
    lateinit var client: WifiClient
        private set

    /** What this device last heard of the room and its seat, kept while it reconnects. */
    var room: WifiRoomView? = null
        private set
    var seat: Int? = null
        private set

    /** The room did not answer before this device ever had a seat in it (17.2). Nothing is tried again. */
    var unreachable = false
        private set

    private var transport: WifiClientTransport? = null
    private var events: Events? = null
    private var retry: CpuStepCancellation? = null
    private var shown = true
    private var closed = false

    /** This device holds its seat on a live connection. False while it waits for the host (17.6 b). */
    val linked: Boolean get() = transport != null && client.room != null && client.ended == null

    /** Why this device's request or seat came to an end for good; null while the link is up or tries again. */
    val ended: WifiEndReason? get() = client.ended?.takeUnless { mayRetry() }

    init {
        connect()
    }

    /** A hidden app does not communicate (17.6): its connection is closed, and made again when it is shown. */
    fun setShown(value: Boolean) {
        if (closed || shown == value) return
        shown = value
        if (!value) {
            retry?.cancel()
            retry = null
            drop()
        } else if (transport == null && !unreachable && mayRetry()) {
            connect()
        }
    }

    /** The user leaves the room or the match (17.3, 17.6). The host hears of it if the connection is up. */
    fun leave() {
        if (linked) client.leave()
        close()
    }

    /** Ends the connection for good. Whatever was sent still goes out. */
    fun close() {
        closed = true
        retry?.cancel()
        retry = null
        drop()
    }

    private fun connect() {
        retry?.cancel()
        retry = null
        val current = Events()
        events = current
        // Once this device has a seat here, coming back never gives that seat up for another match.
        client = WifiClient({ transport?.send(it) }, returnInfo, joinOther && room == null)
        transport = network.connect(endpoint, current)
    }

    /** The connection is gone or of no use, and this device still has a seat to come back to. */
    private fun mayRetry(): Boolean = when (client.ended) {
        null, WifiEndReason.BEHIND -> true
        // Another room answered where this device's room was: its own room may yet come back there.
        WifiEndReason.OTHER_MATCH -> room != null
        else -> false
    }

    private fun retryLater() {
        retry = scheduler.schedule(WIFI_RECONNECT_MILLIS) {
            retry = null
            if (shown && !closed && transport == null) connect()
        }
    }

    private fun drop() {
        events = null
        transport?.close()
        transport = null
    }

    private fun heard() {
        client.returnInfo?.let { returnInfo = it }
        client.room?.let {
            room = it
            seat = client.seat
        }
        when (client.ended) {
            null -> Unit
            // Too many results waited here: the device starts again from the latest state (17.6).
            WifiEndReason.BEHIND -> {
                drop()
                if (shown) connect()
            }
            else -> {
                drop()
                if (shown && mayRetry()) retryLater()
            }
        }
        changed()
    }

    private inner class Events : WifiClientEvents {
        override fun onMessage(message: WifiHostMessage) {
            if (this !== events) return
            client.onMessage(message)
            // A ping only says that the host is still there.
            if (message != WifiHostMessage.Ping) heard()
        }

        override fun onInvalid() {
            if (this !== events) return
            client.onInvalid()
            heard()
        }

        override fun onDisconnected() {
            if (this !== events) return
            drop()
            if (client.ended == null) {
                if (room == null) unreachable = true else if (shown) retryLater()
            }
            changed()
        }
    }
}
