package com.moguru.game.wifi

import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.persistence.GameSnapshot
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.DigTileChoice
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.TurnConsumptionAnimationEvent

/**
 * Version of what devices send each other. Devices with different versions do not play together
 * (requirements 17.8), so raise it whenever the rules, the state checks, the save format or anything
 * below changes.
 */
const val WIFI_PROTOCOL_VERSION = 1

/** One input of the player whose turn it is, as the play screen offers it (17.4). */
sealed interface WifiOperation {
    /** A tap on a board cell: dig there, move there, or capture on the player's own cell. */
    data class TapCell(val position: Position) : WifiOperation

    /** The destination shown before the move is confirmed. */
    data class SelectMove(val position: Position) : WifiOperation
    data class SelectDigTile(val choice: DigTileChoice) : WifiOperation
    data class SelectRotation(val rotation: Rotation) : WifiOperation
    data object ConfirmDig : WifiOperation
    data class SelectCaptureTarget(val index: Int) : WifiOperation
    data class SelectRobberyTarget(val index: Int) : WifiOperation
    data object Capture : WifiOperation
    data object Rob : WifiOperation

    /** Stops the dice roulette. The host then decides the roll. */
    data object StopDice : WifiOperation

    /** Confirms a capture that needs no dice. */
    data object ConfirmCapture : WifiOperation
    data object Eat : WifiOperation
    data object Carry : WifiOperation
    data object Skip : WifiOperation
    data object FinishTurn : WifiOperation
}

/** How the host answered an operation (17.4). */
enum class WifiOutcome {
    /** Applied. The result was sent just before this answer. */
    APPLIED,

    /** Applied, but nothing changed. */
    UNCHANGED,

    /** Not applied. The answer carries a reason only when the rules refused the operation. */
    REJECTED,
}

/** Why a device does not get into a room, or is sent back to the setup screen. */
enum class WifiEndReason {
    FULL,
    IN_GAME,
    VERSION,

    /** No seat belongs to the device that tried to return. */
    NO_SEAT,

    /** The host took the seat away. */
    REMOVED,

    /** The host closed the room. */
    CLOSED,

    /** The other device sent something unreadable, too large or too often. No automatic reconnection follows. */
    INVALID,

    /** The room belongs to another game than the one this device can return to. Never sent: the device finds out itself. */
    OTHER_MATCH,

    /**
     * More results wait on this device than it may keep. Never sent: the device finds out itself, connects
     * again and goes on from the latest state, as after any lost connection (17.6).
     */
    BEHIND,
}

/** Why play is not advancing, as far as the host can tell: 17.6 a, c and d, and a CPU the host has to restart. */
enum class WifiWaitReason { PARTICIPANT_AWAY, HOST_SCREEN, HOST_SAVE, HOST_CPU }

/**
 * A game as every device shows it: what the host saved. The log lines travel separately, only the new
 * ones each time, so [game] carries none and [logCount] says how many belong to it.
 */
data class WifiGame(
    val game: GameSnapshot,
    val logCount: Int,
    val selectedMovePosition: Position?,
    val lastMessage: String?,
    /** The host waits for the current player's operation and will not advance by itself (17.4). */
    val awaitsChoice: Boolean,
) {
    init {
        require(game.logs.isEmpty() && logCount >= 0)
    }

    companion object {
        fun of(game: GameSnapshot, selectedMovePosition: Position?, lastMessage: String?, awaitsChoice: Boolean) =
            WifiGame(game.copy(logs = emptyList()), game.logs.size, selectedMovePosition, lastMessage, awaitsChoice)
    }
}

sealed interface WifiClientMessage {
    /** The answer to the host's greeting. [secret] is set by a device returning to its seat. */
    data class Join(val version: Int, val secret: String?) : WifiClientMessage

    /** Leaves the room before the start, or the game after it. */
    data object Leave : WifiClientMessage

    /** [basedOn] is the number of the result the participant was looking at. */
    data class Operation(val id: Int, val basedOn: Int, val operation: WifiOperation) : WifiClientMessage
    data object Ping : WifiClientMessage
}

sealed interface WifiHostMessage {
    /** The first message of a connection. A device of another version reads no further than [version]. */
    data class Hello(val version: Int, val matchId: String?) : WifiHostMessage

    /** The device has a seat. It returns to it with [secret]. */
    data class Welcome(val secret: String) : WifiHostMessage
    data class Bye(val reason: WifiEndReason) : WifiHostMessage
    data class Room(val view: WifiRoomView, val yourSeat: Int, val waiting: Set<WifiWaitReason>) : WifiHostMessage {
        init {
            val seat = requireNotNull(view.seats.getOrNull(yourSeat))
            require(seat.kind == WifiSeatKind.PARTICIPANT && seat.occupied)
        }
    }

    /** Log lines from line [start] on. Earlier lines stay as they are. */
    data class Logs(val start: Int, val lines: List<String>) : WifiHostMessage {
        init {
            require(start >= 0)
        }
    }

    /** The latest state for a device that joined or came back. Nothing is played back. */
    data class Sync(val number: Int, val game: WifiGame) : WifiHostMessage {
        init {
            require(number >= 1)
        }
    }

    /**
     * The next result, shown once and in order. [before] comes with [consumption]: the display to keep
     * while the health loss of the finished turn is shown.
     */
    data class Result(
        val number: Int,
        val game: WifiGame,
        val eat: EatAnimationEvent? = null,
        val capture: CaptureAnimationEvent? = null,
        val consumption: TurnConsumptionAnimationEvent? = null,
        val before: WifiGame? = null,
    ) : WifiHostMessage {
        init {
            require(number >= 1)
            require(listOfNotNull(eat, capture, consumption).size <= 1)
            require((consumption == null) == (before == null))
        }
    }

    data class Reply(val id: Int, val outcome: WifiOutcome, val message: String?) : WifiHostMessage
    data object Ping : WifiHostMessage
}
