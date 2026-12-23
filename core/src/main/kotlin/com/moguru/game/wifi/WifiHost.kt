package com.moguru.game.wifi

import com.moguru.game.engine.GameState
import com.moguru.game.model.Position
import com.moguru.game.persistence.GameSnapshot
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.TurnConsumptionAnimationEvent

/**
 * The host's side of a room (requirements 17.3, 17.4 and 17.6): which connection holds which seat, what
 * every device has been told, and which operations wait to be applied. The game itself stays with the
 * owner, who calls this from a single thread and does the actual sending through [send] and [disconnect].
 * Every connection is reported with [onConnected] and, when it has ended, with [onDisconnected], under
 * an id that no other connection of this host gets.
 */
class WifiHost(
    room: WifiRoom,
    private val send: (connection: Long, message: WifiHostMessage) -> Unit,
    /** Closes a connection once everything sent to it has gone out. */
    private val disconnect: (connection: Long) -> Unit,
    private val newSecret: () -> String = { newWifiToken() },
) {
    var room: WifiRoom = room
        private set

    /** The number of the latest result; 0 before the first one. It advances only with [publish]. */
    var number = 0
        private set

    private class Held(val connection: Long, val id: Int, val basedOn: Int, val operation: WifiOperation)

    /** Connections that were reported and that the host has not closed. Nothing is taken from any other. */
    private val open = mutableSetOf<Long>()

    /** Seated connections with the secret of their seat. Seats are found by secret because the host can move them. */
    private val secrets = mutableMapOf<Long, String>()

    /** Connections that hold the latest game and only need what is new. */
    private val synced = mutableSetOf<Long>()
    private val announced = mutableMapOf<Long, WifiHostMessage.Room>()
    private var hostWaiting = emptySet<WifiWaitReason>()
    private var latest: GameSnapshot? = null
    private var latestGame: WifiGame? = null
    private val held = ArrayDeque<Held>()
    private var applying: Held? = null

    /** Players still in the game whose device is away: reason (a) to pause, and the moles to show for it. */
    val awayPlayerIds: Set<Int>
        get() {
            val engine = latest?.engine?.takeIf { it.gameState == GameState.PLAYING } ?: return emptySet()
            val out = engine.players.filter { it.health <= 0 }.map { it.id }
            return room.seats
                .filter { it.kind == WifiSeatKind.PARTICIPANT && !it.connected && it.playerId !in out }
                .map { it.playerId }.toSet()
        }

    /** Why play waits, as every device is told. Nothing waits once the game is over (17.6). */
    private val waiting: Set<WifiWaitReason>
        get() = when {
            latest?.engine?.gameState == GameState.FINISHED -> emptySet()
            awayPlayerIds.isEmpty() -> hostWaiting
            else -> hostWaiting + WifiWaitReason.PARTICIPANT_AWAY
        }

    /**
     * No operation of any device is applied: 17.6 a, c or d. (b, a hidden host, has no connections at all.)
     * Who is away counts from the first [publish] on, so a room reopened from a save publishes its game at once.
     */
    val paused: Boolean
        get() = waiting.any { it != WifiWaitReason.HOST_CPU }

    /** A device connected. The host speaks first, so that no secret is sent to the wrong game. */
    fun onConnected(connection: Long) {
        open += connection
        send(connection, WifiHostMessage.Hello(WIFI_PROTOCOL_VERSION, room.matchId))
    }

    /** Returns true if [message] is an operation that now waits for [takeOperation]. */
    fun onMessage(connection: Long, message: WifiClientMessage): Boolean {
        // What a connection sent before the host closed it may still arrive.
        if (connection !in open) return false
        when (message) {
            is WifiClientMessage.Join -> join(connection, message)
            WifiClientMessage.Leave -> leave(connection)
            is WifiClientMessage.Operation -> return hold(connection, message)
            WifiClientMessage.Ping -> Unit
        }
        return false
    }

    /**
     * [connection] sent something unreadable, too large or too often, or broke the order of messages
     * (17.8). Its device is told not to reconnect by itself; a seat it had is kept for the user to return to.
     */
    fun onInvalid(connection: Long) {
        if (connection !in open) return
        turnAway(connection, WifiEndReason.INVALID)
        onDisconnected(connection)
    }

    /** The connection ended. A seat stays with its device, before the start as well as during a game. */
    fun onDisconnected(connection: Long) {
        open -= connection
        val seat = forget(connection)?.let(room::seatOf) ?: return
        room = room.withConnection(seat, connected = false)
        announce()
    }

    /** A change of the room by the host. Participants who lose their seat by it are told and disconnected. */
    fun edit(change: (WifiRoom) -> WifiRoom) {
        val next = change(room)
        for (seat in room.seatsLostBy(next)) {
            val connection = secrets.entries.firstOrNull { it.value == room.seats[seat].secret }?.key ?: continue
            forget(connection)
            turnAway(connection, WifiEndReason.REMOVED)
        }
        room = next
        announce()
    }

    /** The host's own reasons why play waits: an open screen (c), a save to retry (d), a stopped CPU. */
    fun setWaiting(reasons: Set<WifiWaitReason>) {
        hostWaiting = reasons - WifiWaitReason.PARTICIPANT_AWAY
        announce()
    }

    /**
     * The saved game after a change, to be shown on every device. It becomes the next result when the game
     * or the selected destination differs from the last one; a change of the host's own display does not
     * count. The operation taken last is answered here: applied, or applied without a change.
     */
    fun publish(
        game: GameSnapshot,
        selectedMovePosition: Position?,
        lastMessage: String?,
        awaitsChoice: Boolean,
        eat: EatAnimationEvent? = null,
        capture: CaptureAnimationEvent? = null,
        consumption: TurnConsumptionAnimationEvent? = null,
        before: WifiGame? = null,
    ) {
        check(room.started)
        val next = WifiGame.of(game, selectedMovePosition, lastMessage, awaitsChoice)
        // Built before anything changes or goes out: playback that cannot be shown is refused here.
        val result = WifiHostMessage.Result(number + 1, next, eat, capture, consumption, before)
        val shown = latestGame
        val changed = game != latest || shown?.selectedMovePosition != selectedMovePosition || shown?.awaitsChoice != awaitsChoice
        if (changed) {
            // Only the new log lines travel (17.8): the log of a game only grows.
            val sentLines = latest?.logs?.size ?: 0
            val lines = WifiCodec.logFrames(sentLines, game.logs.drop(sentLines))
            latest = game
            latestGame = next
            number++
            for (connection in secrets.keys.toList()) {
                if (connection in synced) {
                    lines.forEach { send(connection, it) }
                    send(connection, result)
                } else {
                    sync(connection)
                }
            }
        }
        applying?.let {
            applying = null
            answer(it, if (changed) WifiOutcome.APPLIED else WifiOutcome.UNCHANGED)
        }
        // A player may be out now, or the game over: a missing device then no longer pauses.
        announce()
    }

    /**
     * The next waiting operation to apply, checked right before in the order of 17.4: the seat of the
     * sender, that it was based on the latest result, and whose turn it is. The rules come last, with the
     * caller, who then calls [publish] or [reject]. Operations that fail a check are answered and skipped.
     * Call it only when the host's own playback, saving and automatic progress are over.
     */
    fun takeOperation(): WifiOperation? {
        if (applying != null || paused) return null
        while (true) {
            val next = held.removeFirstOrNull() ?: return null
            // The host may have moved on while the operation waited.
            if (mayApply(next)) {
                applying = next
                return next.operation
            }
            answer(next, WifiOutcome.REJECTED)
        }
    }

    /** The rules refused the operation taken last. [message] is shown on the device that sent it and nowhere else. */
    fun reject(message: String?) {
        val operation = checkNotNull(applying)
        applying = null
        answer(operation, WifiOutcome.REJECTED, message)
    }

    /** The host closes the room. Every device is told and every connection closed. */
    fun close() {
        for (connection in secrets.keys.toList()) {
            forget(connection)
            turnAway(connection, WifiEndReason.CLOSED)
        }
        // A connection without a seat had no room to be told about.
        open.toList().forEach(::hangUp)
    }

    private fun join(connection: Long, message: WifiClientMessage.Join) {
        if (connection in secrets) return onInvalid(connection)
        if (message.version != WIFI_PROTOCOL_VERSION) return turnAway(connection, WifiEndReason.VERSION)
        val secret = message.secret
        if (secret != null) {
            val seat = room.seatOf(secret) ?: return turnAway(connection, WifiEndReason.NO_SEAT)
            // The same device came back: its new connection replaces the old one.
            secrets.entries.firstOrNull { it.value == room.seats[seat].secret }?.key?.let { old ->
                forget(old)
                hangUp(old)
            }
            room = room.withConnection(seat, connected = true)
            seated(connection, room.seats[seat].secret!!)
            return
        }
        when (val joined = room.join(newSecret())) {
            is WifiJoinResult.Joined -> {
                room = joined.room
                seated(connection, joined.room.seats[joined.seat].secret!!)
            }
            WifiJoinResult.Full -> turnAway(connection, WifiEndReason.FULL)
            WifiJoinResult.InGame -> turnAway(connection, WifiEndReason.IN_GAME)
        }
    }

    private fun seated(connection: Long, secret: String) {
        secrets[connection] = secret
        send(connection, WifiHostMessage.Welcome(secret))
        announce()
        if (latestGame != null) sync(connection)
    }

    private fun leave(connection: Long) {
        val secret = forget(connection)
        hangUp(connection)
        val seat = secret?.let(room::seatOf) ?: return
        // Before the start the seat becomes free; a game keeps it for the device to come back.
        room = if (room.started) room.withConnection(seat, connected = false) else room.withSeatVacated(seat)
        announce()
    }

    private fun hold(connection: Long, message: WifiClientMessage.Operation): Boolean {
        if (connection !in secrets) {
            onInvalid(connection)
            return false
        }
        val operation = Held(connection, message.id, message.basedOn, message.operation)
        // One operation of a device at a time: another one before the answer is a duplicate.
        val duplicate = held.any { it.connection == connection } || applying?.connection == connection
        // What cannot be applied is answered at once, however busy the host is.
        if (paused || duplicate || !mayApply(operation)) {
            answer(operation, WifiOutcome.REJECTED)
            return false
        }
        return held.add(operation)
    }

    /** The checks of 17.4 that come before the rules: the sender's seat, the latest result, whose turn it is. */
    private fun mayApply(operation: Held): Boolean {
        val playerId = secrets[operation.connection]?.let(room::seatOf)?.let { room.seats[it].playerId } ?: return false
        val engine = latest?.engine?.takeIf { it.gameState == GameState.PLAYING } ?: return false
        return operation.basedOn == number && playerId == engine.players[engine.currentPlayerIndex].id
    }

    /** Everything a device needs to show the latest state: every log line, then the game. Nothing is played back. */
    private fun sync(connection: Long) {
        WifiCodec.logFrames(0, latest!!.logs).forEach { send(connection, it) }
        send(connection, WifiHostMessage.Sync(number, latestGame!!))
        synced += connection
    }

    /** Tells every device what is new about the room and the wait. Once play is paused, waiting operations go back unapplied. */
    private fun announce() {
        val reasons = waiting
        val view = room.view()
        for ((connection, secret) in secrets.toList()) {
            val message = WifiHostMessage.Room(view, room.seatOf(secret)!!, reasons)
            if (announced.put(connection, message) != message) send(connection, message)
        }
        if (paused) {
            val returned = held.toList()
            held.clear()
            returned.forEach { answer(it, WifiOutcome.REJECTED) }
        }
    }

    private fun answer(operation: Held, outcome: WifiOutcome, message: String? = null) {
        // The connection may be gone or replaced by now; its operation then gets no answer.
        if (operation.connection in secrets) send(operation.connection, WifiHostMessage.Reply(operation.id, outcome, message))
    }

    private fun turnAway(connection: Long, reason: WifiEndReason) {
        send(connection, WifiHostMessage.Bye(reason))
        hangUp(connection)
    }

    /** Closes [connection]. Whatever it still sends is ignored. */
    private fun hangUp(connection: Long) {
        open -= connection
        disconnect(connection)
    }

    /** Drops [connection] with the operations it still had waiting, and returns the secret of its seat. */
    private fun forget(connection: Long): String? {
        held.removeAll { it.connection == connection }
        synced -= connection
        announced -= connection
        return secrets.remove(connection)
    }
}
