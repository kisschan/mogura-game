package com.moguru.game.android

import com.moguru.game.wifi.WifiClientMessage
import com.moguru.game.wifi.WifiHostMessage
import com.moguru.game.wifi.isWifiToken
import java.net.Inet4Address
import java.net.InetAddress
import java.nio.ByteBuffer
import java.text.Normalizer

/** The port a room listens on unless it is taken. A host shows its address without the port then. */
internal const val WIFI_PORT = 47126

/** How many rooms are listed at most, whatever a network announces (requirements 17.8). */
internal const val WIFI_MAX_ROOMS = 64

/** A room's announcement: number, free seats, started, match id, address, port, and the announcement's own tag. */
private val WIFI_ROOM_NAME = Regex("([0-9]{4})-([0-3])-([01])-([0-9a-f]{32})-([0-9a-f]{8})-([0-9a-f]{4})-[0-9a-f]{6}")

/** This device's place on the Wi-Fi network it is connected to. */
data class WifiAddress(val address: Inet4Address, val prefixLength: Int) {
    init {
        require(prefixLength in 0..32)
    }

    /** [other] is another device's address on this network (requirements 17.2). */
    fun reaches(other: Inet4Address): Boolean {
        val mask = if (prefixLength == 0) 0 else -1 shl (32 - prefixLength)
        return other != address && (other.bits() and mask) == (address.bits() and mask)
    }

    private fun Inet4Address.bits(): Int = ByteBuffer.wrap(this.address).int
}

/** Where a room listens. */
data class WifiEndpoint(val address: Inet4Address, val port: Int) {
    init {
        require(port in 1..65535)
    }

    /** What the host shows for typing in on another device. */
    fun label(): String = "${address.hostAddress}" + if (port == WIFI_PORT) "" else ":$port"
}

/** What a room tells every device that looks for rooms (17.2). Never a seat's secret. */
data class WifiRoomNotice(val roomNumber: Int, val openSeats: Int, val started: Boolean, val matchId: String) {
    init {
        require(roomNumber in 0..9999 && openSeats in 0..3 && isWifiToken(matchId))
    }
}

/** A room on the network. [name] is what it is announced under: another one each time it goes out. */
data class WifiFoundRoom(val endpoint: WifiEndpoint, val notice: WifiRoomNotice, val name: String)

/** The four digits a room is told apart by. Never a locale's own digits: people compare them across devices. */
internal fun wifiRoomNumberLabel(roomNumber: Int): String = roomNumber.toString().padStart(4, '0')

/** What a room's connections report. Every connection has an id no other connection of the device gets. */
interface WifiHostEvents {
    fun onConnected(connection: Long)
    fun onMessage(connection: Long, message: WifiClientMessage)

    /** [connection] sent something unreadable, too large or too often. Nothing more is taken from it. */
    fun onInvalid(connection: Long)
    fun onDisconnected(connection: Long)
}

/** A room that listens on the Wi-Fi network. */
interface WifiHostTransport : AutoCloseable {
    val port: Int
    fun send(connection: Long, message: WifiHostMessage)

    /** Closes [connection] once everything sent to it has gone out. */
    fun disconnect(connection: Long)

    /** Stops listening and closes every connection the same way. Nothing is reported afterwards. */
    override fun close()
}

/** What a participant's connection reports. */
interface WifiClientEvents {
    fun onMessage(message: WifiHostMessage)

    /** The host sent something unreadable, too large or too often. Nothing more is taken from it. */
    fun onInvalid()

    /** The connection ended, or could not be made. */
    fun onDisconnected()
}

interface WifiClientTransport : AutoCloseable {
    fun send(message: WifiClientMessage)

    /** Closes once everything sent has gone out. Nothing is reported afterwards. */
    override fun close()
}

/**
 * The Wi-Fi network as a match uses it (17.8: Wi-Fi only, never the mobile network). Everything is called
 * from the main thread and reports back on it, never from inside a call.
 */
interface WifiNetwork {
    /** Null while the device is not connected to a Wi-Fi network. */
    val address: WifiAddress?

    /** Calls [changed] whenever [address] may have changed, until closed. */
    fun watch(changed: () -> Unit): AutoCloseable

    /** Listens on [address], on [port] if it is free. Fails with an [java.io.IOException]. */
    fun listen(events: WifiHostEvents, port: Int?): WifiHostTransport

    /** Lets devices that [search] find the room listening on [port], until closed. */
    fun announce(port: Int, notice: WifiRoomNotice): AutoCloseable

    /** Reports the rooms on the network now, and again whenever they change, until closed. */
    fun search(found: (List<WifiFoundRoom>) -> Unit): AutoCloseable
    fun connect(endpoint: WifiEndpoint, events: WifiClientEvents): WifiClientTransport
}

/**
 * The address a host shows, as typed: four numbers, and a port unless it is the usual one. Names are
 * not looked up. Other forms of the same digits and marks count as well (NFKC), such as the full-width
 * ones a Japanese keyboard types, and so does its full stop 「。」.
 */
internal fun parseWifiEndpoint(text: String): WifiEndpoint? {
    val parts = Normalizer.normalize(text, Normalizer.Form.NFKC).replace('。', '.').trim().split(":")
    if (parts.size > 2) return null
    val address = parseIpv4(parts[0]) ?: return null
    val port = if (parts.size == 1) WIFI_PORT else decimal(parts[1], 5)?.takeIf { it in 1..65535 } ?: return null
    return WifiEndpoint(address, port)
}

internal fun parseIpv4(text: String): Inet4Address? {
    val numbers = text.split(".").map { decimal(it, 3)?.takeIf { number -> number <= 255 } ?: return null }
    if (numbers.size != 4) return null
    return InetAddress.getByAddress(ByteArray(4) { numbers[it].toByte() }) as Inet4Address
}

private fun decimal(text: String, maxDigits: Int): Int? =
    text.takeIf { it.length in 1..maxDigits && it.all { digit -> digit in '0'..'9' } }?.toInt()

/**
 * The name a room is announced under. It says all the list needs: names reach every device that looks for
 * rooms, while a question about one is never answered once its host has gone. At most 63 bytes, the most a
 * name may have. [tag] gives each announcement a name of its own, because the one before may still be on
 * its way out.
 */
internal fun wifiRoomName(notice: WifiRoomNotice, endpoint: WifiEndpoint, tag: Int): String = listOf(
    wifiRoomNumberLabel(notice.roomNumber),
    notice.openSeats,
    if (notice.started) 1 else 0,
    notice.matchId,
    endpoint.address.address.toHexString(),
    endpoint.port.toString(16).padStart(4, '0'),
    (tag and 0xffffff).toString(16).padStart(6, '0'),
).joinToString("-")

/**
 * The room announced under [name], or null. Nothing announced is trusted (17.8), and a room that is not
 * on this device's Wi-Fi network is not listed (17.2).
 */
internal fun wifiFoundRoom(name: String, own: WifiAddress): WifiFoundRoom? {
    val (roomNumber, openSeats, started, matchId, address, port) =
        (WIFI_ROOM_NAME.matchEntire(name) ?: return null).destructured
    val host = (InetAddress.getByAddress(address.hexToByteArray()) as Inet4Address).takeIf(own::reaches) ?: return null
    if (port.toInt(16) == 0) return null
    // A started room has no seat to give.
    if (started == "1" && openSeats != "0") return null
    return WifiFoundRoom(
        WifiEndpoint(host, port.toInt(16)),
        WifiRoomNotice(roomNumber.toInt(), openSeats.toInt(), started == "1", matchId),
        name,
    )
}

/** The rooms on this device's Wi-Fi network, by the names found and lost there (17.2). */
internal class WifiRoomList(private val own: WifiAddress) {
    private val rooms = LinkedHashMap<String, WifiFoundRoom>()
    private val withdrawn = mutableSetOf<String>()

    val all: List<WifiFoundRoom> get() = rooms.values.toList()

    /** True if [name] is a room and listed now. */
    fun add(name: String): Boolean {
        withdrawn -= name
        val room = wifiFoundRoom(name, own) ?: return false
        // A room is announced anew whenever it changes or gets another address. Word that the name before
        // has gone may come late or never.
        rooms.values.removeAll { it.endpoint == room.endpoint || it.notice.matchId == room.notice.matchId }
        if (rooms.size == WIFI_MAX_ROOMS) return false
        rooms[name] = room
        return true
    }

    /** [name] has gone. Its room stays until [remove]: if it only changed, its new name is on the way. */
    fun withdraw(name: String) {
        withdrawn += name
    }

    /** Takes the room off if [name] was withdrawn and has not been found again. True if that changed the list. */
    fun remove(name: String): Boolean = withdrawn.remove(name) && rooms.remove(name) != null
}
