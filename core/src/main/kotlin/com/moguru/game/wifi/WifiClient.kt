package com.moguru.game.wifi

import com.moguru.game.engine.TurnPhase
import com.moguru.game.model.Board
import com.moguru.game.model.CellType
import com.moguru.game.model.FoodCard
import com.moguru.game.model.Player
import com.moguru.game.model.Position
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.presenter.TurnConsumptionAnimationEvent

/** What a participant's device keeps to get back into its room or game (17.7). It stores nothing else of a game. */
data class WifiReturnInfo(val matchId: String, val secret: String) {
    init {
        require(isWifiToken(matchId) && isWifiToken(secret) && matchId != secret)
    }
}

/** A game the host sent, checked and ready to show. [controller] is for reading only: the host alone plays. */
class WifiReplica(
    val controller: MoguraGameController,
    val selectedMovePosition: Position?,
    val lastMessage: String?,
    /** The host waits for the current player's operation. */
    val awaitsChoice: Boolean,
)

/** The next thing for the play screen to show: a result with its playback, or only the latest state. */
class WifiStep(
    val number: Int,
    val game: WifiReplica,
    val eat: EatAnimationEvent? = null,
    val capture: CaptureAnimationEvent? = null,
    val consumption: TurnConsumptionAnimationEvent? = null,
    /** The display to keep while [consumption] is shown. */
    val before: WifiReplica? = null,
    /** Show [game] as it is: what happened while the device was away or not looking is not played back (17.5, 17.6). */
    val resync: Boolean = false,
)

/**
 * A participant's side of one connection to a host (requirements 17.4 to 17.8). Nothing the host sends
 * is trusted: every game is checked like a save before it is handed out, and anything a host would not
 * send ends the connection with [WifiEndReason.INVALID]. A new connection gets a new client.
 * Call it from a single thread; the owner does the actual sending through [send].
 */
class WifiClient(
    private val send: (WifiClientMessage) -> Unit,
    returnInfo: WifiReturnInfo? = null,
    /** The user agreed to give up the game of [returnInfo] for another room (17.7). */
    private val joinOther: Boolean = false,
) {
    /** Changes when the host gives this device a seat: the owner stores it, replacing what it had. */
    var returnInfo: WifiReturnInfo? = returnInfo
        private set

    /**
     * Set once the connection is of no more use, with the reason to show. Nothing arriving later is taken
     * in. Only after [WifiEndReason.BEHIND] does the device connect again by itself.
     */
    var ended: WifiEndReason? = null
        private set
    var room: WifiRoomView? = null
        private set

    /** This device's seat in [room]. */
    var seat: Int? = null
        private set

    /** Why play is not advancing, as the host reports it. A lost connection is for the owner to notice. */
    var waiting: Set<WifiWaitReason> = emptySet()
        private set
    val playerId: Int? get() = seat?.let { room?.seats?.getOrNull(it)?.playerId }

    /**
     * False while the user looks at something else on this device (17.5). Whatever arrives meanwhile
     * becomes a single step afterwards: the latest state, without playback.
     */
    var watching = true
        set(value) {
            field = value
            if (!value) skipPlayback()
        }

    /** A game that arrived and passed the checks. [playback] is null when only the state is to be shown. */
    private class Arrived(val number: Int, val game: WifiGame, val playback: WifiHostMessage.Result?)

    private val board = Board()
    private var matchId: String? = null
    private var greeted = false
    private var welcomed = false
    private val logs = ArrayList<String>()
    private var logChars = 0
    private var received = 0
    private val pending = ArrayDeque<Arrived>()
    private var shown: WifiStep? = null
    private var shownAll = false
    private var nextId = 0
    private var outstanding: Int? = null
    private var refusal: String? = null

    /**
     * The device may send an operation (17.4): everything that arrived is shown, the latest result waits
     * for this seat, play is not held up, and the previous operation has been answered.
     */
    val canOperate: Boolean
        get() {
            val game = shown?.game ?: return false
            return ended == null && outstanding == null && waiting.isEmpty() && shownAll && pending.isEmpty() &&
                game.awaitsChoice && game.controller.currentPlayer?.id == playerId
        }

    fun onMessage(message: WifiHostMessage) {
        if (ended != null) return
        val answer = try {
            accept(message)
        } catch (invalid: RuntimeException) {
            end(WifiEndReason.INVALID)
            null
        }
        answer?.let(send)
    }

    /** The connection brought something unreadable, too large or too often (17.8). The host is trusted no further. */
    fun onInvalid() {
        if (ended == null) end(WifiEndReason.INVALID)
    }

    /**
     * The next thing to show, in order and each once; null when there is nothing more. Ask for it when
     * the previous one is completely shown, playback included: only then can the device operate.
     */
    fun take(): WifiStep? {
        if (!watching) return null
        val next = pending.removeFirstOrNull()
        shownAll = next == null
        if (next == null) return null
        val playback = next.playback
        return try {
            WifiStep(
                next.number, replica(next.game), playback?.eat, playback?.capture, playback?.consumption,
                playback?.before?.let(::replica), resync = playback == null,
            ).also { shown = it }
        } catch (invalid: RuntimeException) {
            // Checked when it arrived, so this is not expected; but nothing received may stop the app (17.8).
            end(WifiEndReason.INVALID)
            null
        }
    }

    /** Sends [operation] if the device may operate now. The next one has to wait for the host's answer. */
    fun operate(operation: WifiOperation): Boolean {
        if (!canOperate) return false
        val id = nextId++
        outstanding = id
        send(WifiClientMessage.Operation(id, shown!!.number, operation))
        return true
    }

    /** Why the rules refused this device's operation, to show once and on this device only (17.4). */
    fun takeRefusal(): String? = refusal.also { refusal = null }

    /** The user leaves the room or the game (17.3, 17.6). The owner closes the connection afterwards. */
    fun leave() = send(WifiClientMessage.Leave)

    /** Takes [message] in and returns the answer to send, or throws when a host would not send it now. */
    private fun accept(message: WifiHostMessage): WifiClientMessage? {
        when (message) {
            is WifiHostMessage.Hello -> {
                require(!greeted)
                greeted = true
                if (message.version != WIFI_PROTOCOL_VERSION) {
                    end(WifiEndReason.VERSION)
                    return null
                }
                val id = requireNotNull(message.matchId)
                matchId = id
                val known = returnInfo
                return when {
                    // The secret goes only to the host of the game it belongs to.
                    known != null && known.matchId == id -> WifiClientMessage.Join(WIFI_PROTOCOL_VERSION, known.secret)
                    known == null || joinOther -> WifiClientMessage.Join(WIFI_PROTOCOL_VERSION, null)
                    else -> {
                        end(WifiEndReason.OTHER_MATCH)
                        null
                    }
                }
            }
            is WifiHostMessage.Welcome -> {
                require(!welcomed)
                val id = requireNotNull(matchId)
                // A device that came back keeps its secret; the host of its game knows no other for it.
                require(returnInfo.let { it == null || it.matchId != id || it.secret == message.secret })
                returnInfo = WifiReturnInfo(id, message.secret)
                welcomed = true
            }
            is WifiHostMessage.Bye -> {
                // A refusal answers the request for a seat, and only a seat can be taken away or closed.
                require(matchId != null && message.reason in if (welcomed) SEATED_ENDS else UNSEATED_ENDS)
                end(message.reason)
            }
            is WifiHostMessage.Room -> {
                require(welcomed)
                val old = room
                // Once the game has started, the seats and this device's place among them stay as they are.
                require(
                    old == null || !old.started ||
                        message.view.started && message.yourSeat == seat && message.view.seated() == old.seated(),
                )
                room = message.view
                seat = message.yourSeat
                waiting = message.waiting
            }
            is WifiHostMessage.Logs -> {
                // Lines only ever follow the ones before: a game shown earlier keeps its log.
                require(room != null && message.start == logs.size)
                message.lines.forEach {
                    logs += it
                    logChars += it.length
                }
                require(logs.size <= MAX_LOG_LINES && logChars <= MAX_LOG_CHARS)
            }
            is WifiHostMessage.Sync -> {
                // The first game of a connection; results follow it one by one.
                require(received == 0)
                arrive(Arrived(message.number, message.game, null))
            }
            is WifiHostMessage.Result -> {
                require(received > 0 && message.number == received + 1)
                val players = message.game.game.engine.players.map { it.id }
                message.eat?.let {
                    require(it.id >= 0 && it.playerId in players)
                    requireHealth(it.requestedRecovery, it.actualRecovery, it.healthBefore, it.healthAfter)
                }
                message.capture?.let {
                    require(it.id >= 0 && it.playerId in players && it.foodIndex in 0 until FOOD_CARDS)
                    require(isCell(it.source) && (it.destination == null || isCell(it.destination)))
                }
                message.consumption?.let {
                    require(it.id >= 0 && it.playerId in players)
                    requireHealth(it.requestedConsumption, it.actualConsumption, it.healthBefore, it.healthAfter)
                }
                message.before?.let(::replica)
                arrive(Arrived(message.number, message.game, message))
            }
            is WifiHostMessage.Reply -> if (message.id == outstanding) {
                outstanding = null
                if (message.outcome == WifiOutcome.REJECTED) refusal = message.message
            }
            WifiHostMessage.Ping -> Unit
        }
        return null
    }

    private fun arrive(next: Arrived) {
        // Every line of the game's log was sent before it.
        require(next.game.logCount == logs.size)
        replica(next.game)
        received = next.number
        pending += next
        if (!watching) skipPlayback()
        // The host did nothing wrong. Coming back skips the playback (17.6), which nothing else may (17.4).
        if (pending.size > MAX_PENDING_STEPS) end(WifiEndReason.BEHIND)
    }

    /**
     * [game] with its log lines, checked the way a save is checked when it is loaded (17.8) and against
     * the seats of the room. Used to check a game when it arrives and to build it when it is shown, so
     * that games waiting to be shown do not each hold the whole log.
     */
    private fun replica(game: WifiGame): WifiReplica {
        val view = checkNotNull(room)
        require(view.started && game.logCount <= logs.size)
        val controller = MoguraGameController.fromSnapshot(game.game.copy(logs = logs.take(game.logCount)))
        val engine = game.game.engine
        game.selectedMovePosition?.let {
            require(engine.currentPhase == TurnPhase.MOVE && it in controller.moveTargets())
        }
        require(
            engine.players.map { Triple(it.id, it.name, it.nestPosition) } ==
                view.seats.map { Triple(it.playerId, MoguraGameController.playerNameForId(it.playerId), it.nestPosition) },
        )
        return WifiReplica(controller, game.selectedMovePosition, game.lastMessage, game.awaitsChoice)
    }

    private fun skipPlayback() {
        val last = pending.lastOrNull() ?: return
        pending.clear()
        pending += Arrived(last.number, last.game, null)
    }

    private fun end(reason: WifiEndReason) {
        ended = reason
        // What an untrustworthy host sent before is not shown either, and a device that fell behind starts again.
        if (reason == WifiEndReason.INVALID || reason == WifiEndReason.BEHIND) pending.clear()
    }

    private fun requireHealth(vararg values: Int) = require(values.all { it in 0..Player.MAX_HEALTH })

    private fun isCell(position: Position): Boolean =
        board.getCell(position)?.type.let { it != null && it != CellType.INVALID }

    /** The seats without what changes during a game. */
    private fun WifiRoomView.seated() = copy(seats = seats.map { it.copy(connected = true) })

    companion object {
        /** Far more than a game writes: a whole game is a few hundred lines of at most some dozen characters. */
        const val MAX_LOG_LINES = 100_000
        const val MAX_LOG_CHARS = 4_000_000

        /** Results that may wait to be shown. With one more, the device gives up the connection: [WifiEndReason.BEHIND]. */
        const val MAX_PENDING_STEPS = 256

        private val UNSEATED_ENDS = setOf(
            WifiEndReason.FULL, WifiEndReason.IN_GAME, WifiEndReason.VERSION, WifiEndReason.NO_SEAT, WifiEndReason.INVALID,
        )
        private val SEATED_ENDS = setOf(WifiEndReason.REMOVED, WifiEndReason.CLOSED, WifiEndReason.INVALID)

        /** No cell holds more food than there are cards. */
        private val FOOD_CARDS = FoodCard.createDeck(includeFrog = true).size
    }
}
