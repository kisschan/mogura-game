package com.moguru.game.android

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.net.Inet4Address
import java.net.InetAddress

class WifiNetworkTest {
    private fun ip(text: String) = InetAddress.getByName(text) as Inet4Address
    private val matchId = "%032x".format(7)
    private val own = WifiAddress(ip("192.168.1.10"), 24)

    @Test
    fun `an address reaches the other devices of its own network only`() {
        assertTrue(own.reaches(ip("192.168.1.20")))
        assertTrue(own.reaches(ip("192.168.1.254")))
        assertFalse(own.reaches(ip("192.168.2.20")))
        assertFalse(own.reaches(ip("10.168.1.20")))
        // The device itself is not another device.
        assertFalse(own.reaches(ip("192.168.1.10")))
        assertTrue(WifiAddress(ip("192.168.1.10"), 16).reaches(ip("192.168.2.20")))
        assertTrue(WifiAddress(ip("192.168.1.10"), 23).reaches(ip("192.168.0.20")))
        assertFalse(WifiAddress(ip("192.168.1.10"), 23).reaches(ip("192.168.2.20")))
        assertTrue(WifiAddress(ip("192.168.1.10"), 0).reaches(ip("8.8.8.8")))
        assertFalse(WifiAddress(ip("192.168.1.10"), 32).reaches(ip("192.168.1.11")))
        // The highest bit is part of the comparison.
        assertFalse(WifiAddress(ip("10.0.0.1"), 1).reaches(ip("200.0.0.1")))
        assertTrue(WifiAddress(ip("200.0.0.2"), 1).reaches(ip("200.0.0.1")))
        assertThrows(IllegalArgumentException::class.java) { WifiAddress(ip("192.168.1.10"), 33) }
    }

    @Test
    fun `a typed address is four numbers with an optional port`() {
        assertEquals(WifiEndpoint(ip("192.168.1.20"), WIFI_PORT), parseWifiEndpoint("192.168.1.20"))
        assertEquals(WifiEndpoint(ip("192.168.1.20"), 5000), parseWifiEndpoint(" 192.168.1.20:5000 "))
        assertEquals(WifiEndpoint(ip("0.0.0.255"), 1), parseWifiEndpoint("0.0.0.255:1"))
        assertEquals(WifiEndpoint(ip("192.168.1.20"), 65535), parseWifiEndpoint("192.168.1.20:65535"))
        // As a Japanese keyboard may type it.
        assertEquals(WifiEndpoint(ip("192.168.1.20"), 5000), parseWifiEndpoint("１９２．１６８．１．２０：５０００"))
        assertEquals(WifiEndpoint(ip("192.168.1.20"), WIFI_PORT), parseWifiEndpoint("１９２。１６８。１。２０"))
        val refused = listOf(
            "", " ", "192.168.1", "192.168.1.20.3", "192.168.1.256", "192.168..20", "192.168.1.", ".168.1.20",
            "192.168.1.20:", "192.168.1.20:0", "192.168.1.20:65536", "192.168.1.20:123456", "192.168.1.20:80:80",
            "192.168.1.20:x", "-1.168.1.20", "+1.168.1.20", "1e1.168.1.20", "0x10.168.1.20", "1920.168.1.20",
            "moguru.local", "localhost", "192.168.1.20 5000", "192,168,1,20", "[::1]:5000", "::1",
        )
        for (text in refused) assertNull(parseWifiEndpoint(text), "accepted \"$text\"")
    }

    @Test
    fun `a host shows its address without the usual port`() {
        val usual = WifiEndpoint(ip("192.168.1.20"), WIFI_PORT)
        val other = WifiEndpoint(ip("192.168.1.20"), 51234)
        assertEquals("192.168.1.20", usual.label())
        assertEquals("192.168.1.20:51234", other.label())
        assertEquals(usual, parseWifiEndpoint(usual.label()))
        assertEquals(other, parseWifiEndpoint(other.label()))
        assertThrows(IllegalArgumentException::class.java) { WifiEndpoint(ip("192.168.1.20"), 0) }
        assertThrows(IllegalArgumentException::class.java) { WifiEndpoint(ip("192.168.1.20"), 65536) }
        assertEquals("0007", wifiRoomNumberLabel(7))
        assertEquals("9999", wifiRoomNumberLabel(9999))
        // The same digits on every device, whatever its language.
        val locale = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.forLanguageTag("ar-EG"))
            assertEquals("0042", wifiRoomNumberLabel(42))
        } finally {
            java.util.Locale.setDefault(locale)
        }
    }

    @Test
    fun `an announcement is read back as the room it describes`() {
        for (notice in listOf(
            WifiRoomNotice(0, 0, true, matchId),
            WifiRoomNotice(9999, 3, false, matchId),
            WifiRoomNotice(42, 1, false, "f".repeat(32)),
        )) {
            for (endpoint in listOf(WifiEndpoint(ip("192.168.1.20"), 5000), WifiEndpoint(ip("192.168.1.255"), 65535), WifiEndpoint(ip("192.168.1.1"), 1))) {
                val names = listOf(0, 7, 0xffffff, -1).map { wifiRoomName(notice, endpoint, it) }
                for (name in names) {
                    assertEquals(WifiFoundRoom(endpoint, notice, name), wifiFoundRoom(name, own))
                    // A name on the local network has at most 63 bytes, and these characters pass every system unchanged.
                    assertTrue(name.length <= 63 && name.all { it in '0'..'9' || it in 'a'..'f' || it == '-' }, name)
                }
                assertEquals(3, names.toSet().size)
            }
        }
        assertThrows(IllegalArgumentException::class.java) { WifiRoomNotice(10_000, 1, false, matchId) }
        assertThrows(IllegalArgumentException::class.java) { WifiRoomNotice(-1, 1, false, matchId) }
        assertThrows(IllegalArgumentException::class.java) { WifiRoomNotice(1, 4, false, matchId) }
        assertThrows(IllegalArgumentException::class.java) { WifiRoomNotice(1, -1, false, matchId) }
        assertThrows(IllegalArgumentException::class.java) { WifiRoomNotice(1, 1, false, "") }
    }

    @Test
    fun `an announcement that is not a room of this network is not listed`() {
        val good = listOf("1234", "2", "0", matchId, "c0a80114", "1388", "00002a")
        fun name(part: Int, value: String) = good.toMutableList().also { it[part] = value }.joinToString("-")
        val name = good.joinToString("-")
        assertEquals(
            WifiFoundRoom(WifiEndpoint(ip("192.168.1.20"), 5000), WifiRoomNotice(1234, 2, false, matchId), name),
            wifiFoundRoom(name, own),
        )
        val refused = buildList {
            add("")
            add("mogura")
            add(good.joinToString(""))
            add(good.dropLast(1).joinToString("-"))
            add(good.joinToString("-") + "-0")
            // The name the system gives a second service of the same name.
            add(good.joinToString("-") + " (2)")
            add(good.joinToString("-") + "\n")
            for (part in good.indices) {
                add(name(part, ""))
                add(name(part, good[part].dropLast(1)))
                add(name(part, good[part] + "0"))
                add(name(part, good[part].dropLast(1) + "x"))
            }
            for (value in listOf("-123", "+123", "１２３４", " 123")) add(name(0, value))
            for (value in listOf("4", "9", "-")) add(name(1, value))
            add(name(2, "2"))
            // A started room has no free seat.
            add(name(2, "1"))
            add(name(3, matchId.replace('0', 'A')))
            // Outside this device's network, this device itself, and no port.
            for (value in listOf("c0a80214", "08080808", "c0a8010a", "C0A80114")) add(name(4, value))
            add(name(5, "0000"))
        }
        for (name in refused) assertNull(wifiFoundRoom(name, own), "listed \"$name\"")
    }

    private fun room(host: Int, openSeats: Int, port: Int = WIFI_PORT, match: Int = host * 100_000 + port, tag: Int = 0): WifiFoundRoom {
        val endpoint = WifiEndpoint(ip("192.168.1.$host"), port)
        val notice = WifiRoomNotice(host, openSeats, false, "%032x".format(match))
        return WifiFoundRoom(endpoint, notice, wifiRoomName(notice, endpoint, tag))
    }

    /** The system says that a name has gone, and nothing else about the room follows. */
    private fun WifiRoomList.lose(name: String): Boolean {
        withdraw(name)
        return remove(name)
    }

    @Test
    fun `the list shows each room as it was announced last, and only so many rooms`() {
        val rooms = WifiRoomList(own)
        assertFalse(rooms.add("printer"))
        assertFalse(rooms.lose("printer"))
        assertTrue(rooms.add(room(20, 2).name))
        assertTrue(rooms.add(room(30, 1).name))
        assertEquals(listOf(room(20, 2), room(30, 1)), rooms.all)
        // Someone joined. The withdrawal of the first name comes later than the new name, and changes nothing.
        assertTrue(rooms.add(room(20, 1).name))
        assertEquals(setOf(room(20, 1), room(30, 1)), rooms.all.toSet())
        assertEquals(2, rooms.all.size)
        assertFalse(rooms.lose(room(20, 2).name))
        assertEquals(2, rooms.all.size)
        // It may also never come. The room must not be back with its old seats once it has closed.
        assertTrue(rooms.add(room(20, 0).name))
        assertTrue(rooms.lose(room(20, 0).name))
        assertEquals(listOf(room(30, 1)), rooms.all)
        assertFalse(rooms.lose(room(20, 0).name))

        val many = (1..WIFI_MAX_ROOMS + 5).map { room(20, 1, port = 1000 + it) }
        many.forEach { rooms.add(it.name) }
        assertEquals(WIFI_MAX_ROOMS, rooms.all.size)
        // A listed room still changes, and a place that becomes free is given away again.
        assertTrue(rooms.add(room(30, 0).name))
        assertTrue(room(30, 0) in rooms.all)
        assertFalse(rooms.add(many.last().name))
        assertTrue(rooms.lose(room(30, 0).name))
        assertTrue(rooms.add(many.last().name))
        assertEquals(WIFI_MAX_ROOMS, rooms.all.size)
    }

    @Test
    fun `a room that changes or moves stays on the list in one line`() {
        val rooms = WifiRoomList(own)
        rooms.add(room(20, 2).name)
        rooms.add(room(30, 1).name)

        // Its old name goes first, and the new one takes a moment: nothing disappears under a finger meanwhile.
        rooms.withdraw(room(20, 2).name)
        assertEquals(setOf(room(20, 2), room(30, 1)), rooms.all.toSet())
        assertTrue(rooms.add(room(20, 1).name))
        assertFalse(rooms.remove(room(20, 2).name))
        assertEquals(setOf(room(20, 1), room(30, 1)), rooms.all.toSet())

        // The same name is found again before its room was taken off.
        rooms.withdraw(room(20, 1).name)
        assertTrue(rooms.add(room(20, 1).name))
        assertFalse(rooms.remove(room(20, 1).name))
        assertEquals(setOf(room(20, 1), room(30, 1)), rooms.all.toSet())

        // Its host put the app away for a moment: the same room at the same address goes out as another announcement.
        assertTrue(rooms.add(room(20, 1, tag = 1).name))
        assertEquals(setOf(room(20, 1, tag = 1), room(30, 1)), rooms.all.toSet())
        assertFalse(rooms.lose(room(20, 1).name))
        assertEquals(2, rooms.all.size)

        // Its host has another address now, or listens on another port. Word that the old name has gone comes late or never.
        val match = 20 * 100_000 + WIFI_PORT
        assertTrue(rooms.add(room(40, 1, match = match).name))
        assertEquals(setOf(room(40, 1, match = match), room(30, 1)), rooms.all.toSet())
        assertFalse(rooms.lose(room(20, 1, tag = 1).name))
        assertTrue(rooms.add(room(40, 1, port = 5000, match = match).name))
        assertEquals(setOf(room(40, 1, port = 5000, match = match), room(30, 1)), rooms.all.toSet())
        assertEquals(2, rooms.all.size)

        // Its host closed the room and opened another one in the same place: the first one is not there any more.
        assertTrue(rooms.add(room(40, 3, port = 5000, match = 7).name))
        assertEquals(setOf(room(40, 3, port = 5000, match = 7), room(30, 1)), rooms.all.toSet())
        assertEquals(2, rooms.all.size)
    }
}
