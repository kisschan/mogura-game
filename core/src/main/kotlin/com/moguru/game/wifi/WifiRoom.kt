package com.moguru.game.wifi

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.engine.PlayerConfig
import com.moguru.game.model.Position
import com.moguru.game.presenter.MoguraGameController
import java.security.MessageDigest
import java.security.SecureRandom

/** Who operates a seat of a Wi-Fi room (requirements 17.3). */
enum class WifiSeatKind {
    /** The person at the device that opened the room. Always the first seat while the room is being set up. */
    HOST,
    /** A person at another device. */
    PARTICIPANT,
    CPU,
}

data class WifiSeat(
    val kind: WifiSeatKind,
    /** The seat's mole. */
    val playerId: Int,
    val nestPosition: Position,
    val cpuDifficulty: CpuDifficulty = CpuDifficulty.NORMAL,
    /** Identifies the device that joined (17.6); null while a participant seat is open. Never advertised or listed. */
    val secret: String? = null,
    val connected: Boolean = false,
) {
    val isOpen: Boolean get() = kind == WifiSeatKind.PARTICIPANT && secret == null
}

sealed interface WifiJoinResult {
    data class Joined(val room: WifiRoom, val seat: Int) : WifiJoinResult

    /** Every participant seat is taken. */
    data object Full : WifiJoinResult

    /** The game has started, so only its own participants may come back. */
    data object InGame : WifiJoinResult
}

/** Why the host cannot start yet, in the order the conditions are checked. */
enum class WifiStartBlocker { NO_PARTICIPANT_SEAT, OPEN_SEAT, PARTICIPANT_DISCONNECTED }

/** What every device may see of a seat: no secret. */
data class WifiSeatView(
    val kind: WifiSeatKind,
    val playerId: Int,
    val nestPosition: Position,
    val cpuDifficulty: CpuDifficulty,
    val occupied: Boolean,
    val connected: Boolean,
)

data class WifiRoomView(val seats: List<WifiSeatView>, val startSeat: Int, val started: Boolean) {
    init {
        // Checked here because a view also arrives from another device and is then shown as it is.
        require(seats.size in 2..4 && startSeat in seats.indices)
        require(seats.count { it.kind == WifiSeatKind.HOST } == 1)
        val moles = seats.map { it.playerId }
        require(moles.distinct().size == moles.size)
        require(moles.all { id -> MoguraGameController.moleOptions.any { it.playerId == id } })
        val nests = seats.map { it.nestPosition }
        require(nests.distinct().size == nests.size && nests.all { it in MoguraGameController.nestPositions })
        require(seats.all { if (it.kind == WifiSeatKind.PARTICIPANT) it.occupied || !it.connected else it.occupied && it.connected })
        require(!started || seats.any { it.kind == WifiSeatKind.PARTICIPANT } && seats.all { it.occupied })
    }
}

/**
 * The seats of a Wi-Fi room and who sits in them. Only the host changes it, apart from participants
 * joining and leaving. The seat order is the turn order. Every change returns a new room.
 */
data class WifiRoom(
    /** Tells this game apart from others, also after it is reopened from the save. Not a secret. */
    val matchId: String,
    val seats: List<WifiSeat>,
    val startSeat: Int = 0,
    /** Set when the game starts: seats are fixed from then on and nobody new can join. */
    val started: Boolean = false,
) {
    init {
        require(isWifiToken(matchId))
        view() // seats, moles, nests and the first player have the shape every device relies on
        require(started || seats.first().kind == WifiSeatKind.HOST)
        val secrets = seats.mapNotNull { it.secret }
        require(secrets.distinct().size == secrets.size && secrets.all { isWifiToken(it) && it != matchId })
        require(seats.all { it.kind == WifiSeatKind.PARTICIPANT || it.secret == null && !it.connected })
    }

    val openSeatCount: Int get() = seats.count { it.isOpen }

    val hostPlayerId: Int get() = seats.first { it.kind == WifiSeatKind.HOST }.playerId

    /** CPU operators by player ID, as the save stores them. */
    val cpuDifficulties: Map<Int, CpuDifficulty>
        get() = seats.filter { it.kind == WifiSeatKind.CPU }.associate { it.playerId to it.cpuDifficulty }

    /** Players operated from other devices, with the secret each device returns with. */
    val remoteSecrets: Map<Int, String>
        get() = seats.mapNotNull { seat -> seat.secret?.let { seat.playerId to it } }.toMap()

    val startBlocker: WifiStartBlocker?
        get() {
            val participants = seats.filter { it.kind == WifiSeatKind.PARTICIPANT }
            return when {
                participants.isEmpty() -> WifiStartBlocker.NO_PARTICIPANT_SEAT
                participants.any { it.isOpen } -> WifiStartBlocker.OPEN_SEAT
                participants.any { !it.connected } -> WifiStartBlocker.PARTICIPANT_DISCONNECTED
                else -> null
            }
        }

    /** Back to the setup screen's defaults with every later seat a participant seat. Joined participants stay in seat order. */
    fun withPlayerCount(playerCount: Int): WifiRoom {
        checkLobby()
        val joined = seats.filter { it.secret != null }
        val defaults = create(matchId, playerCount)
        return defaults.copy(seats = defaults.seats.mapIndexed { index, seat ->
            joined.getOrNull(index - 1)?.let { seat.copy(secret = it.secret, connected = it.connected) } ?: seat
        })
    }

    /** A participant in a seat that becomes a CPU seat loses it. */
    fun withSeatKind(seat: Int, kind: WifiSeatKind): WifiRoom {
        checkLobby()
        require(seat in 1..seats.lastIndex && kind != WifiSeatKind.HOST)
        if (seats[seat].kind == kind) return this
        return withSeat(seat) { it.copy(kind = kind, secret = null, connected = false) }
    }

    /** As on the setup screen, a mole in use changes places with this seat's. */
    fun withMole(seat: Int, playerId: Int): WifiRoom {
        checkLobby()
        require(seat in seats.indices && MoguraGameController.moleOptions.any { it.playerId == playerId })
        val current = seats[seat].playerId
        val other = seats.indexOfFirst { it.playerId == playerId }
        return copy(seats = seats.mapIndexed { index, value ->
            when (index) {
                seat -> value.copy(playerId = playerId)
                other -> value.copy(playerId = current)
                else -> value
            }
        })
    }

    fun withNest(seat: Int, nestPosition: Position): WifiRoom {
        checkLobby()
        require(seat in seats.indices && nestPosition in MoguraGameController.nestPositions)
        val current = seats[seat].nestPosition
        val other = seats.indexOfFirst { it.nestPosition == nestPosition }
        return copy(seats = seats.mapIndexed { index, value ->
            when (index) {
                seat -> value.copy(nestPosition = nestPosition)
                other -> value.copy(nestPosition = current)
                else -> value
            }
        })
    }

    /** Ignored for a seat that is not a CPU seat, as on the setup screen. */
    fun withCpuDifficulty(seat: Int, difficulty: CpuDifficulty): WifiRoom {
        checkLobby()
        if (seats.getOrNull(seat)?.kind != WifiSeatKind.CPU) return this
        return withSeat(seat) { it.copy(cpuDifficulty = difficulty) }
    }

    fun withStartSeat(seat: Int): WifiRoom {
        checkLobby()
        return copy(startSeat = seat)
    }

    /** Changes the turn order of two later seats. Whoever plays first stays first. */
    fun withSeatsSwapped(first: Int, second: Int): WifiRoom {
        checkLobby()
        require(first in 1..seats.lastIndex && second in 1..seats.lastIndex)
        return copy(
            seats = seats.mapIndexed { index, value ->
                when (index) {
                    first -> seats[second]
                    second -> seats[first]
                    else -> value
                }
            },
            startSeat = when (startSeat) {
                first -> second
                second -> first
                else -> startSeat
            },
        )
    }

    /** A new device takes the first open participant seat. [secret] is the one issued to it for this seat. */
    fun join(secret: String): WifiJoinResult {
        require(isWifiToken(secret) && secret != matchId && seatOf(secret) == null)
        if (started) return WifiJoinResult.InGame
        val seat = seats.indexOfFirst { it.isOpen }
        if (seat < 0) return WifiJoinResult.Full
        return WifiJoinResult.Joined(withSeat(seat) { it.copy(secret = secret, connected = true) }, seat)
    }

    /** The seat a returning device holds, before or after the start. Each comparison takes constant time. */
    fun seatOf(secret: String): Int? {
        val given = secret.toByteArray()
        return seats.indexOfFirst { it.secret != null && MessageDigest.isEqual(it.secret.toByteArray(), given) }
            .takeIf { it >= 0 }
    }

    /** A disconnected participant keeps the seat. */
    fun withConnection(seat: Int, connected: Boolean): WifiRoom {
        require(seats.getOrNull(seat)?.secret != null)
        return withSeat(seat) { it.copy(connected = connected) }
    }

    /** The participant left or was removed before the start. The seat's secret stops working. */
    fun withSeatVacated(seat: Int): WifiRoom {
        checkLobby()
        require(seats.getOrNull(seat)?.secret != null)
        return withSeat(seat) { it.copy(secret = null, connected = false) }
    }

    /** Seats of this room whose participant has no seat in [next]. The host confirms such a change first. */
    fun seatsLostBy(next: WifiRoom): List<Int> =
        seats.indices.filter { index -> seats[index].secret?.let { next.seatOf(it) == null } == true }

    fun started(): WifiRoom {
        checkLobby()
        check(startBlocker == null)
        return copy(started = true)
    }

    /** Player settings in turn order, for starting the game with [startSeat] as the first player. */
    fun playerConfigs(): List<PlayerConfig> = seats.map {
        PlayerConfig(MoguraGameController.playerNameForId(it.playerId), it.nestPosition, it.playerId)
    }

    fun view(): WifiRoomView = WifiRoomView(
        seats.map {
            val participant = it.kind == WifiSeatKind.PARTICIPANT
            WifiSeatView(
                it.kind, it.playerId, it.nestPosition, it.cpuDifficulty,
                occupied = !participant || it.secret != null,
                connected = !participant || it.connected,
            )
        },
        startSeat, started,
    )

    private fun checkLobby() = check(!started) { "The seats are fixed once the game has started" }

    private fun withSeat(seat: Int, change: (WifiSeat) -> WifiSeat): WifiRoom =
        copy(seats = seats.mapIndexed { index, value -> if (index == seat) change(value) else value })

    companion object {
        fun create(matchId: String, playerCount: Int = 2): WifiRoom {
            require(playerCount in 2..4)
            return WifiRoom(
                matchId,
                MoguraGameController.defaultConfigs(playerCount).mapIndexed { index, config ->
                    WifiSeat(
                        if (index == 0) WifiSeatKind.HOST else WifiSeatKind.PARTICIPANT,
                        config.playerId ?: index, config.nestPosition,
                    )
                },
            )
        }

        /**
         * The room of a saved game being reopened: started, with every participant still to come back.
         * [players] are in turn order. The one player who is neither a CPU nor another device's is this device's.
         */
        fun restored(
            matchId: String,
            players: List<Pair<Int, Position>>,
            cpuDifficulties: Map<Int, CpuDifficulty>,
            remoteSecrets: Map<Int, String>,
        ): WifiRoom {
            val ids = players.map { it.first }
            require(ids.containsAll(remoteSecrets.keys) && ids.containsAll(cpuDifficulties.keys))
            require(remoteSecrets.keys.none { it in cpuDifficulties })
            return WifiRoom(
                matchId,
                players.map { (id, nest) ->
                    when (id) {
                        in remoteSecrets -> WifiSeat(WifiSeatKind.PARTICIPANT, id, nest, secret = remoteSecrets.getValue(id))
                        in cpuDifficulties -> WifiSeat(WifiSeatKind.CPU, id, nest, cpuDifficulties.getValue(id))
                        else -> WifiSeat(WifiSeatKind.HOST, id, nest)
                    }
                },
                started = true,
            )
        }
    }
}

/** 128 random bits as 32 lower-case hex digits: the size 17.6 asks of a seat secret, and what match IDs use. */
fun newWifiToken(random: SecureRandom = SecureRandom()): String =
    ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }

fun isWifiToken(text: String): Boolean = text.length == 32 && text.all { it in '0'..'9' || it in 'a'..'f' }
