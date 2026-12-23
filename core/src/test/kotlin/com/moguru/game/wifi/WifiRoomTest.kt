package com.moguru.game.wifi

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.model.Position
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class WifiRoomTest {
    private val matchId = "0123456789abcdef0123456789abcdef"
    private val a = "a".repeat(32)
    private val b = "b".repeat(32)
    private val c = "c".repeat(32)

    private fun room(playerCount: Int = 2) = WifiRoom.create(matchId, playerCount)
    private fun WifiRoom.joined(secret: String): WifiRoom = (join(secret) as WifiJoinResult.Joined).room

    @Test
    fun `a new room seats the host first and leaves one participant seat open`() {
        val room = room()

        assertEquals(matchId, room.matchId)
        assertEquals(listOf(WifiSeatKind.HOST, WifiSeatKind.PARTICIPANT), room.seats.map { it.kind })
        // Same defaults as the setup screen.
        assertEquals(listOf(0, 1), room.seats.map { it.playerId })
        assertEquals(listOf(Position(0, 1), Position(5, 1)), room.seats.map { it.nestPosition })
        assertEquals(0, room.startSeat)
        assertFalse(room.started)
        assertEquals(1, room.openSeatCount)
    }

    @Test
    fun `changing the player count restores defaults and makes every later seat a participant seat`() {
        val changed = room(3)
            .withSeatKind(2, WifiSeatKind.CPU)
            .withCpuDifficulty(2, CpuDifficulty.HARD)
            .withMole(0, 3)
            .withNest(1, Position(5, 4))
            .withStartSeat(2)
            .withPlayerCount(4)

        assertEquals(
            listOf(WifiSeatKind.HOST, WifiSeatKind.PARTICIPANT, WifiSeatKind.PARTICIPANT, WifiSeatKind.PARTICIPANT),
            changed.seats.map { it.kind },
        )
        assertEquals(listOf(0, 1, 2, 3), changed.seats.map { it.playerId })
        assertEquals(
            listOf(Position(0, 1), Position(5, 1), Position(0, 4), Position(5, 4)),
            changed.seats.map { it.nestPosition },
        )
        assertTrue(changed.seats.all { it.cpuDifficulty == CpuDifficulty.NORMAL })
        assertEquals(0, changed.startSeat)
        assertThrows(IllegalArgumentException::class.java) { room().withPlayerCount(1) }
        assertThrows(IllegalArgumentException::class.java) { room().withPlayerCount(5) }
    }

    @Test
    fun `participants enter the first open participant seat in the order they join`() {
        val room = room(4).withSeatKind(1, WifiSeatKind.CPU)

        val first = room.join(a) as WifiJoinResult.Joined
        val second = first.room.join(b) as WifiJoinResult.Joined

        assertEquals(2, first.seat)
        assertEquals(3, second.seat)
        assertEquals(a, second.room.seats[2].secret)
        assertTrue(second.room.seats[2].connected)
        assertEquals(0, second.room.openSeatCount)
        assertSame(WifiJoinResult.Full, second.room.join(c))
    }

    @Test
    fun `a started room accepts no new participant`() {
        val started = room().joined(a).started()

        assertTrue(started.started)
        assertSame(WifiJoinResult.InGame, started.join(b))
    }

    @Test
    fun `joined participants keep their seat order when the player count changes`() {
        val room = room(4).joined(a).withSeatKind(2, WifiSeatKind.CPU).joined(b)
        assertEquals(listOf(null, a, null, b), room.seats.map { it.secret })

        val three = room.withPlayerCount(3)
        assertEquals(listOf(null, a, b), three.seats.map { it.secret })
        assertTrue(three.seats[1].connected && three.seats[2].connected)
        assertEquals(emptyList<Int>(), room.seatsLostBy(three))

        // The host confirms before a change that makes someone lose a seat.
        val two = room.withPlayerCount(2)
        assertEquals(listOf(null, a), two.seats.map { it.secret })
        assertEquals(listOf(3), room.seatsLostBy(two))
        assertNull(two.seatOf(b))
    }

    @Test
    fun `a disconnected participant keeps both the seat and its connection state across a count change`() {
        val room = room(3).joined(a).joined(b).withConnection(1, connected = false)

        val four = room.withPlayerCount(4)

        assertEquals(listOf(null, a, b, null), four.seats.map { it.secret })
        assertEquals(listOf(false, false, true, false), four.seats.map { it.connected })
    }

    @Test
    fun `choosing a mole or nest already in use swaps it with that seat`() {
        val room = room(3).withMole(0, 2).withNest(2, Position(0, 1))

        assertEquals(listOf(2, 1, 0), room.seats.map { it.playerId })
        assertEquals(listOf(Position(0, 4), Position(5, 1), Position(0, 1)), room.seats.map { it.nestPosition })

        val unused = room.withMole(1, 3).withNest(1, Position(5, 4))
        assertEquals(listOf(2, 3, 0), unused.seats.map { it.playerId })
        assertEquals(Position(5, 4), unused.seats[1].nestPosition)
        assertThrows(IllegalArgumentException::class.java) { room.withMole(0, 4) }
        assertThrows(IllegalArgumentException::class.java) { room.withNest(0, Position(2, 2)) }
        assertThrows(IllegalArgumentException::class.java) { room.withMole(3, 0) }
    }

    @Test
    fun `turning an occupied seat into a CPU seat removes the participant and invalidates the secret`() {
        val room = room(3).joined(a).joined(b)

        val changed = room.withSeatKind(1, WifiSeatKind.CPU)

        assertEquals(WifiSeatKind.CPU, changed.seats[1].kind)
        assertNull(changed.seats[1].secret)
        assertFalse(changed.seats[1].connected)
        assertNull(changed.seatOf(a))
        assertEquals(2, changed.seatOf(b))
        assertEquals(listOf(1), room.seatsLostBy(changed))

        val reopened = changed.withSeatKind(1, WifiSeatKind.PARTICIPANT)
        assertTrue(reopened.seats[1].isOpen)
        assertEquals(1, (reopened.join(c) as WifiJoinResult.Joined).seat)
    }

    @Test
    fun `only later seats change kind and the host seat stays first`() {
        val room = room(3)

        assertThrows(IllegalArgumentException::class.java) { room.withSeatKind(0, WifiSeatKind.CPU) }
        assertThrows(IllegalArgumentException::class.java) { room.withSeatKind(1, WifiSeatKind.HOST) }
        assertThrows(IllegalArgumentException::class.java) { room.withSeatKind(3, WifiSeatKind.CPU) }
        assertThrows(IllegalArgumentException::class.java) { room.withSeatsSwapped(0, 1) }
        assertThrows(IllegalArgumentException::class.java) { room.withSeatsSwapped(1, 3) }
    }

    @Test
    fun `difficulty belongs to a CPU seat and survives switching the seat back and forth`() {
        val room = room(3).withSeatKind(2, WifiSeatKind.CPU).withCpuDifficulty(2, CpuDifficulty.EASY)

        assertEquals(CpuDifficulty.EASY, room.seats[2].cpuDifficulty)
        assertEquals(
            CpuDifficulty.EASY,
            room.withSeatKind(2, WifiSeatKind.PARTICIPANT).withSeatKind(2, WifiSeatKind.CPU).seats[2].cpuDifficulty,
        )
        // As on the setup screen, a seat that is not a CPU seat ignores the choice.
        assertEquals(room, room.withCpuDifficulty(1, CpuDifficulty.HARD))
    }

    @Test
    fun `swapping later seats changes the turn order and the first player stays with its seat`() {
        val room = room(4).joined(a).withSeatKind(2, WifiSeatKind.CPU).withStartSeat(1)

        val swapped = room.withSeatsSwapped(1, 2)

        assertEquals(listOf(0, 2, 1, 3), swapped.seats.map { it.playerId })
        assertEquals(WifiSeatKind.CPU, swapped.seats[1].kind)
        assertEquals(a, swapped.seats[2].secret)
        assertEquals(2, swapped.startSeat, "the participant who was first is still first")
        assertEquals(0, room.withStartSeat(0).withSeatsSwapped(1, 2).startSeat)
        assertEquals(room, room.withSeatsSwapped(2, 2))
    }

    @Test
    fun `the same device finds its seat again by its secret and an unknown device finds none`() {
        val room = room(3).joined(a).joined(b)

        assertEquals(1, room.seatOf(a))
        assertEquals(2, room.seatOf(b))
        assertNull(room.seatOf(c))
        assertNull(room.seatOf("not a secret"))

        val started = room.started()
        assertEquals(2, started.seatOf(b))
        assertNull(started.seatOf(c), "a device without the seat's secret cannot enter a started room")
    }

    @Test
    fun `a disconnected participant keeps the seat and a vacated seat forgets its secret`() {
        val room = room().joined(a)

        val disconnected = room.withConnection(1, connected = false)
        assertEquals(a, disconnected.seats[1].secret)
        assertFalse(disconnected.seats[1].connected)
        assertEquals(1, disconnected.seatOf(a))
        assertTrue(disconnected.withConnection(1, connected = true).seats[1].connected)

        val vacated = room.withSeatVacated(1)
        assertTrue(vacated.seats[1].isOpen)
        assertNull(vacated.seatOf(a))
        assertEquals(listOf(1), room.seatsLostBy(vacated))
        // Only a joined participant has a connection.
        assertThrows(IllegalArgumentException::class.java) { vacated.withConnection(1, connected = true) }
        assertThrows(IllegalArgumentException::class.java) { room.withConnection(0, connected = false) }
    }

    @Test
    fun `the game can start only with every participant seat filled and connected`() {
        val allCpu = room(3).withSeatKind(1, WifiSeatKind.CPU).withSeatKind(2, WifiSeatKind.CPU)
        assertEquals(WifiStartBlocker.NO_PARTICIPANT_SEAT, allCpu.startBlocker)

        val oneOpen = room(3).joined(a)
        assertEquals(WifiStartBlocker.OPEN_SEAT, oneOpen.startBlocker)

        val full = oneOpen.joined(b)
        assertNull(full.startBlocker)
        assertEquals(WifiStartBlocker.PARTICIPANT_DISCONNECTED, full.withConnection(2, connected = false).startBlocker)

        assertThrows(IllegalStateException::class.java) { oneOpen.started() }
        assertTrue(full.started().started)
        assertNull(room(3).withSeatKind(2, WifiSeatKind.CPU).joined(a).startBlocker)
    }

    @Test
    fun `a started room keeps its seats and only tracks connections`() {
        val started = room(3).joined(a).withSeatKind(2, WifiSeatKind.CPU).started()

        assertThrows(IllegalStateException::class.java) { started.withPlayerCount(2) }
        assertThrows(IllegalStateException::class.java) { started.withSeatKind(2, WifiSeatKind.PARTICIPANT) }
        assertThrows(IllegalStateException::class.java) { started.withMole(0, 3) }
        assertThrows(IllegalStateException::class.java) { started.withNest(0, Position(5, 4)) }
        assertThrows(IllegalStateException::class.java) { started.withCpuDifficulty(2, CpuDifficulty.HARD) }
        assertThrows(IllegalStateException::class.java) { started.withStartSeat(1) }
        assertThrows(IllegalStateException::class.java) { started.withSeatsSwapped(1, 2) }
        // Leaving a game in progress only disconnects, so the same device can come back.
        assertThrows(IllegalStateException::class.java) { started.withSeatVacated(1) }
        assertEquals(a, started.withConnection(1, connected = false).seats[1].secret)
    }

    @Test
    fun `the game is set up from the seats in turn order`() {
        val room = room(4)
            .joined(a)
            .withSeatKind(2, WifiSeatKind.CPU).withCpuDifficulty(2, CpuDifficulty.HARD)
            .joined(b)
            .withMole(0, 3).withNest(0, Position(5, 4))
            .withStartSeat(3)

        assertEquals(listOf(3, 1, 2, 0), room.playerConfigs().map { it.playerId })
        assertEquals(listOf("モグカ", "モグタ", "モグミ", "モグオ"), room.playerConfigs().map { it.name })
        assertEquals(Position(5, 4), room.playerConfigs().first().nestPosition)
        assertEquals(3, room.startSeat)
        assertEquals(3, room.hostPlayerId)
        assertEquals(mapOf(2 to CpuDifficulty.HARD), room.cpuDifficulties)
        assertEquals(mapOf(1 to a, 0 to b), room.remoteSecrets)
    }

    @Test
    fun `the view sent to every device holds no secret`() {
        val room = room(3).joined(a).withSeatKind(2, WifiSeatKind.CPU).withConnection(1, connected = false)

        val view = room.view()

        assertEquals(
            listOf(
                WifiSeatView(WifiSeatKind.HOST, 0, Position(0, 1), CpuDifficulty.NORMAL, occupied = true, connected = true),
                WifiSeatView(WifiSeatKind.PARTICIPANT, 1, Position(5, 1), CpuDifficulty.NORMAL, occupied = true, connected = false),
                WifiSeatView(WifiSeatKind.CPU, 2, Position(0, 4), CpuDifficulty.NORMAL, occupied = true, connected = true),
            ),
            view.seats,
        )
        assertEquals(0, view.startSeat)
        assertFalse(view.started)
        assertFalse(view.toString().contains(a))
        assertFalse(room(2).view().seats[1].occupied)
    }

    @Test
    fun `a reopened game waits for every participant to come back`() {
        val restored = WifiRoom.restored(
            matchId = matchId,
            players = listOf(2 to Position(0, 4), 0 to Position(0, 1), 3 to Position(5, 1)),
            cpuDifficulties = mapOf(3 to CpuDifficulty.EASY),
            remoteSecrets = mapOf(0 to a),
        )

        assertTrue(restored.started)
        assertEquals(listOf(WifiSeatKind.HOST, WifiSeatKind.PARTICIPANT, WifiSeatKind.CPU), restored.seats.map { it.kind })
        assertEquals(2, restored.hostPlayerId)
        assertEquals(a, restored.seats[1].secret)
        assertFalse(restored.seats[1].connected)
        assertEquals(CpuDifficulty.EASY, restored.seats[2].cpuDifficulty)
        assertEquals(1, restored.seatOf(a))
        assertSame(WifiJoinResult.InGame, restored.join(b))
        assertEquals(mapOf(0 to a), restored.remoteSecrets)
    }

    @Test
    fun `a reopened game needs exactly one player of this device and consistent operators`() {
        fun restored(
            players: List<Pair<Int, Position>> = listOf(0 to Position(0, 1), 1 to Position(5, 1), 2 to Position(0, 4)),
            cpu: Map<Int, CpuDifficulty> = mapOf(2 to CpuDifficulty.NORMAL),
            remote: Map<Int, String> = mapOf(1 to a),
        ) = WifiRoom.restored(matchId, players, cpu, remote)

        assertEquals(0, restored().hostPlayerId)
        // No other device takes part.
        assertThrows(IllegalArgumentException::class.java) { restored(remote = emptyMap()) }
        // Another device's player is not in the game, or is also a CPU.
        assertThrows(IllegalArgumentException::class.java) { restored(remote = mapOf(3 to a)) }
        assertThrows(IllegalArgumentException::class.java) { restored(remote = mapOf(2 to a)) }
        assertThrows(IllegalArgumentException::class.java) {
            restored(cpu = mapOf(1 to CpuDifficulty.NORMAL, 2 to CpuDifficulty.NORMAL))
        }
        assertThrows(IllegalArgumentException::class.java) { restored(cpu = mapOf(3 to CpuDifficulty.NORMAL)) }
        // The same faults with exactly one player of this device, so nothing else is wrong.
        assertThrows(IllegalArgumentException::class.java) {
            restored(cpu = mapOf(1 to CpuDifficulty.NORMAL, 2 to CpuDifficulty.NORMAL), remote = emptyMap())
        }
        assertThrows(IllegalArgumentException::class.java) { restored(remote = mapOf(1 to a, 3 to b)) }
        assertThrows(IllegalArgumentException::class.java) {
            restored(cpu = mapOf(2 to CpuDifficulty.NORMAL, 3 to CpuDifficulty.NORMAL))
        }
        // Two players of this device, then none.
        assertThrows(IllegalArgumentException::class.java) { restored(cpu = emptyMap()) }
        assertThrows(IllegalArgumentException::class.java) {
            restored(cpu = mapOf(0 to CpuDifficulty.NORMAL, 2 to CpuDifficulty.NORMAL))
        }
        // A repeated or malformed secret.
        assertThrows(IllegalArgumentException::class.java) {
            restored(cpu = emptyMap(), remote = mapOf(1 to a, 2 to a))
        }
        assertThrows(IllegalArgumentException::class.java) { restored(remote = mapOf(1 to "short")) }
        assertThrows(IllegalArgumentException::class.java) { restored(remote = mapOf(1 to matchId)) }
    }

    @Test
    fun `secrets and match ids are 128 random bits written as lower-case hex`() {
        val first = newWifiToken()
        val second = newWifiToken()

        assertTrue(isWifiToken(first) && isWifiToken(second))
        assertEquals(32, first.length)
        assertNotEquals(first, second)
        assertFalse(isWifiToken(""))
        assertFalse(isWifiToken("a".repeat(31)))
        assertFalse(isWifiToken("a".repeat(33)))
        assertFalse(isWifiToken("A".repeat(32)))
        assertFalse(isWifiToken("g".repeat(32)))
        assertFalse(isWifiToken("０".repeat(32)))
    }

    @Test
    fun `a room refuses a malformed match id and a secret that is already seated`() {
        assertThrows(IllegalArgumentException::class.java) { WifiRoom.create("room") }
        assertThrows(IllegalArgumentException::class.java) { room().join("secret") }
        assertThrows(IllegalArgumentException::class.java) { room(3).joined(a).join(a) }
        // The match ID tells games apart and is not a seat secret.
        assertThrows(IllegalArgumentException::class.java) { room().join(matchId) }
    }
}
