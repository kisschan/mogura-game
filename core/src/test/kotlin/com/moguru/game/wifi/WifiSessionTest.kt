package com.moguru.game.wifi

import com.moguru.game.cpu.CpuAction
import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.cpu.cpuObservation
import com.moguru.game.engine.GameState
import com.moguru.game.engine.TurnPhase
import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.persistence.GameSnapshot
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.GameActionResult
import com.moguru.game.presenter.TurnConsumptionAnimationEvent
import com.moguru.game.wifi.WifiHostMessage.Bye
import com.moguru.game.wifi.WifiHostMessage.Hello
import com.moguru.game.wifi.WifiHostMessage.Logs
import com.moguru.game.wifi.WifiHostMessage.Reply
import com.moguru.game.wifi.WifiHostMessage.Result
import com.moguru.game.wifi.WifiHostMessage.Room
import com.moguru.game.wifi.WifiHostMessage.Sync
import com.moguru.game.wifi.WifiHostMessage.Welcome
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

private const val MATCH = "0123456789abcdef0123456789abcdef"
private const val OTHER_MATCH = "fedcba9876543210fedcba9876543210"

/** A two-player game in which the participant finds a food that cannot escape. */
private const val NO_DICE_SEED = 0

/** One participant's device and what reached it. */
private class Device(val connection: Long) {
    lateinit var client: WifiClient
    val received = mutableListOf<WifiHostMessage>()
    var open = true

    /** Operations this device sent. */
    var operations = 0

    /** Everything shown so far: result number to the game as this device holds it. */
    val shown = mutableListOf<Pair<Int, GameSnapshot>>()
    val steps = mutableListOf<WifiStep>()

    /** Shows whatever arrived, as the play screen does once its playback is over. */
    fun show() {
        while (true) {
            val step = client.take() ?: return
            steps += step
            shown += step.number to step.game.controller.exportSnapshot()
        }
    }

    inline fun <reified T : WifiHostMessage> all(): List<T> = received.filterIsInstance<T>()
    inline fun <reified T : WifiHostMessage> last(): T = all<T>().last()
}

/** A host and its participants. Every message passes through the codec, as real frames would. */
private class Net(room: WifiRoom = WifiRoom.create(MATCH), firstSecret: Int = 0xa0) {
    val devices = mutableMapOf<Long, Device>()
    private var issued = firstSecret
    val host = WifiHost(
        room,
        send = { connection, message ->
            val device = devices.getValue(connection)
            check(device.open) { "$message was sent to a closed connection" }
            val arrived = WifiCodec.decodeHost(WifiCodec.encode(message))
            assertEquals(message, arrived)
            device.received += arrived
            device.client.onMessage(arrived)
        },
        disconnect = { devices.getValue(it).open = false },
        newSecret = { "%032x".format(issued++) },
    )

    fun connect(connection: Long, returnInfo: WifiReturnInfo? = null, joinOther: Boolean = false): Device {
        val device = Device(connection)
        device.client = WifiClient(
            send = { message ->
                if (message is WifiClientMessage.Operation) device.operations++
                if (device.open) host.onMessage(connection, WifiCodec.decodeClient(WifiCodec.encode(message)))
            },
            returnInfo = returnInfo,
            joinOther = joinOther,
        )
        devices[connection] = device
        host.onConnected(connection)
        return device
    }

    /** A connection whose device sends nothing by itself: the test sends for it. */
    fun silent(connection: Long): Device {
        val device = Device(connection)
        device.client = WifiClient(send = {})
        devices[connection] = device
        host.onConnected(connection)
        return device
    }

    /** The connection broke on the participant's side. */
    fun drop(device: Device) {
        device.open = false
        host.onDisconnected(device.connection)
    }

    fun deviceOf(playerId: Int): Device? = devices.values.firstOrNull { it.open && it.client.playerId == playerId }
}

/**
 * What the Android host does around the game, reduced to the points where a result goes out: apply an
 * operation as the play screen does, play back, advance the phases that offer no choice.
 */
private class Table(private val net: Net, seed: Int) {
    val controller = seededController(seed)
    private val policy = CpuDifficulty.NORMAL.createStrategy()
    private var eatChances = 0
    private var selectedMove: Position? = null
    private var lastMessage: String? = null

    /** The host's game at every result. */
    val published = mutableMapOf<Int, GameSnapshot>()
    val playback = mutableListOf<Any>()

    fun start() {
        net.host.edit { it.started() }
        val result = controller.startNewGame(net.host.room.playerConfigs(), net.host.room.startSeat)
        check(result.success)
        publish(result.message)
    }

    private fun publish(
        message: String?,
        eat: EatAnimationEvent? = null,
        capture: CaptureAnimationEvent? = null,
        consumption: TurnConsumptionAnimationEvent? = null,
        before: WifiGame? = null,
    ) {
        lastMessage = message
        val game = controller.exportSnapshot()
        net.host.publish(game, selectedMove, message, controller.awaitsChoice, eat, capture, consumption, before)
        published.putIfAbsent(net.host.number, game)
        listOfNotNull(eat, capture, consumption).forEach { playback += it }
    }

    private fun display(message: String?) = WifiGame.of(controller.exportSnapshot(), selectedMove, message, awaitsChoice = false)

    /** After a rules action and its playback: the host advances until someone has to choose. */
    private fun settle(message: String?) {
        var note = message
        do {
            selectedMove = null
            val before = display(note)
            val auto = controller.autoAdvanceWhileNoChoice()
            if (auto != null) note = null
            val consumption = auto?.turnConsumptionAnimation
            publish(note, consumption = consumption, before = before.takeIf { consumption != null })
        } while (consumption != null && controller.engine!!.gameState == GameState.PLAYING)
        val engine = controller.engine!!
        check(controller.awaitsChoice || engine.gameState != GameState.PLAYING) { "the host rests where nobody can choose" }
    }

    private fun resolveCapture() {
        val result = controller.resolveCaptureRoll()
        check(result.success) { result.message }
        val event = controller.playScreenUiState().captureOutcome?.animation
        if (event != null) {
            publish(result.message, capture = event)
            settle(lastMessage)
        } else {
            settle(result.message)
        }
    }

    /** One operation as the play screen applies it. Returns the refusal, or null once it is applied. */
    fun perform(operation: WifiOperation): GameActionResult? {
        val before = display(lastMessage)
        val refused = GameActionResult(false, "")
        val result = when (operation) {
            is WifiOperation.TapCell -> when (controller.engine!!.currentPhase) {
                TurnPhase.DIG -> controller.digAt(operation.position, controller.playScreenUiState().selectedRotation)
                TurnPhase.MOVE -> controller.moveTo(operation.position)
                TurnPhase.CAPTURE ->
                    if (controller.currentPlayer?.position == operation.position) controller.captureCurrentPosition()
                    else GameActionResult(false, "捕獲するには現在のプレイヤーがいるマスを選んでください。")
                else -> GameActionResult(false, "右側の操作ボタンを使ってください。")
            }
            is WifiOperation.SelectMove -> {
                if (operation.position !in controller.moveTargets()) return refused
                selectedMove = operation.position
                publish(lastMessage)
                return null
            }
            is WifiOperation.SelectDigTile -> controller.selectPendingDigTile(operation.choice)
            is WifiOperation.SelectRotation -> controller.setPendingDigRotation(operation.rotation)
            WifiOperation.ConfirmDig -> controller.confirmPendingDig()
            is WifiOperation.SelectCaptureTarget -> controller.selectCaptureTarget(operation.index)
            is WifiOperation.SelectRobberyTarget -> controller.selectRobberyTarget(operation.index)
            WifiOperation.Capture -> controller.captureCurrentPosition()
            WifiOperation.Rob -> controller.robSelectedFood()
            WifiOperation.StopDice -> {
                if (!controller.rollCaptureDice().success) return refused
                publish(null)
                // The host's dice lands, then the host resolves the capture.
                resolveCapture()
                return null
            }
            WifiOperation.ConfirmCapture -> {
                val pending = controller.pendingCaptureRoll
                if (pending == null || pending.roll != null || pending.food.escapeMap.isNotEmpty()) return refused
                resolveCapture()
                return null
            }
            WifiOperation.Eat -> controller.eatPendingFood()
            WifiOperation.Carry -> controller.carryPendingFood()
            WifiOperation.Skip -> controller.skipPhase()
            WifiOperation.FinishTurn -> controller.finishTurn()
        }
        if (!result.success) return result
        val eat = result.eatAnimation
        val consumption = result.turnConsumptionAnimation
        val message = result.message.takeUnless { operation is WifiOperation.TapCell }
        when {
            eat != null -> {
                publish(message, eat = eat)
                settle(lastMessage)
            }
            consumption != null -> {
                selectedMove = null
                publish(message, consumption = consumption, before = before)
                if (controller.engine!!.gameState == GameState.PLAYING) settle(lastMessage)
            }
            else -> settle(message)
        }
        return null
    }

    /** Applies everything the participants sent, as the host does when it is neither playing back nor saving. */
    fun drain() {
        while (true) {
            val operation = net.host.takeOperation() ?: return
            perform(operation)?.let { net.host.reject(it.message.ifEmpty { null }) }
        }
    }

    /** What the standard CPU would do for the current player, as input on the play screen. */
    fun nextOperations(): List<WifiOperation> {
        val pending = controller.pendingCaptureRoll
        if (pending != null) {
            return listOf(if (pending.food.escapeMap.isEmpty()) WifiOperation.ConfirmCapture else WifiOperation.StopDice)
        }
        val observation = controller.cpuObservation()
        // The standard CPU eats only when its health is low. Eat every other time, so that eating is played back too.
        if (CpuAction.Eat in observation.legalActions && eatChances++ % 2 == 0) return listOf(WifiOperation.Eat)
        return when (val action = policy.choose(observation)!!) {
            is CpuAction.RevealDig -> listOf(WifiOperation.TapCell(action.position))
            is CpuAction.PrepareDig -> listOfNotNull(
                WifiOperation.SelectDigTile(action.choice).takeIf { controller.pendingDigTileChoice != action.choice },
                WifiOperation.SelectRotation(action.rotation),
            )
            CpuAction.ConfirmDig -> listOf(WifiOperation.ConfirmDig)
            is CpuAction.Move -> listOf(WifiOperation.SelectMove(action.position), WifiOperation.TapCell(action.position))
            is CpuAction.Capture -> listOf(WifiOperation.SelectCaptureTarget(action.foodIndex), WifiOperation.Capture)
            is CpuAction.Rob -> listOf(WifiOperation.SelectRobberyTarget(action.foodIndex), WifiOperation.Rob)
            CpuAction.Eat -> listOf(WifiOperation.Eat)
            CpuAction.Carry -> listOf(WifiOperation.Carry)
            CpuAction.Skip -> listOf(WifiOperation.Skip)
            CpuAction.FinishTurn -> listOf(WifiOperation.FinishTurn)
        }
    }

    /**
     * Plays on until [until] or the end: participants operate from their devices, the host's own seat and
     * the CPU seats on the host. Returns the number of operations participants sent.
     */
    fun play(until: () -> Boolean = { false }): Int {
        var sent = 0
        var guard = 0
        while (controller.engine!!.gameState == GameState.PLAYING && !until() && guard++ < 5000) {
            val device = net.deviceOf(controller.currentPlayer!!.id)
            for (operation in nextOperations()) {
                if (device == null) {
                    check(perform(operation) == null) { "$operation was refused on the host" }
                    continue
                }
                device.show()
                assertTrue(device.client.canOperate, "the device of the player to move can operate")
                assertTrue(device.client.operate(operation))
                assertFalse(device.client.canOperate, "no second operation before the answer")
                sent++
                drain()
                device.show()
                // A selection that was already shown changes nothing; everything else is a new result.
                assertNotEquals(WifiOutcome.REJECTED, device.last<Reply>().outcome, "$operation")
            }
        }
        net.devices.values.filter { it.open }.forEach { it.show() }
        return sent
    }
}

class WifiSessionTest {
    private fun secretOf(device: Device) = device.client.returnInfo!!.secret

    /** A room for [playerCount] with participants on connections 1, 2, … and the given seats turned into CPU seats. */
    private fun startedGame(playerCount: Int, seed: Int, cpuSeats: Set<Int> = emptySet()): Triple<Net, Table, List<Device>> {
        var room = WifiRoom.create(MATCH, playerCount)
        cpuSeats.forEach { room = room.withSeatKind(it, WifiSeatKind.CPU) }
        val net = Net(room)
        val devices = (1..room.openSeatCount).map { net.connect(it.toLong()) }
        val table = Table(net, seed)
        table.start()
        devices.forEach { it.show() }
        return Triple(net, table, devices)
    }

    @Test
    fun `a device that joins is greeted, seated and shown the room without any secret`() {
        val net = Net(WifiRoom.create(MATCH, 3))

        val first = net.connect(1)
        val second = net.connect(2)

        assertEquals(Hello(WIFI_PROTOCOL_VERSION, MATCH), first.received.first())
        assertEquals(WifiReturnInfo(MATCH, "%032x".format(0xa0)), first.client.returnInfo)
        assertEquals(Welcome(secretOf(first)), first.received[1])
        assertEquals(1, first.client.seat)
        assertEquals(2, second.client.seat)
        assertEquals(1, first.client.playerId)
        assertNotEquals(secretOf(first), secretOf(second))
        // Both devices hold the same view, and it shows the newcomer.
        assertEquals(net.host.room.view(), first.client.room)
        assertEquals(net.host.room.view(), second.client.room)
        assertTrue(first.client.room!!.seats[2].occupied)
        assertFalse(first.received.any { secretOf(second) in it.toString() }, "a secret goes to its own device only")
        assertNull(net.host.room.startBlocker)
        assertNull(first.client.ended)
    }

    @Test
    fun `a full room, a started game and another version turn a device away with the reason`() {
        val net = Net()
        net.connect(1)

        val late = net.connect(2)
        assertEquals(WifiEndReason.FULL, late.client.ended)
        assertFalse(late.open)
        assertNull(late.client.returnInfo)

        net.host.edit { it.started() }
        assertEquals(WifiEndReason.IN_GAME, net.connect(3).client.ended)

        // A newer host: the device reads the version and nothing else.
        val device = Device(9)
        val sent = mutableListOf<WifiClientMessage>()
        device.client = WifiClient(send = { sent += it })
        device.client.onMessage(Hello(WIFI_PROTOCOL_VERSION + 1, null))
        assertEquals(WifiEndReason.VERSION, device.client.ended)
        assertEquals(emptyList<WifiClientMessage>(), sent)

        // An older device: the host answers with the reason and closes.
        val old = net.silent(4)
        net.host.onMessage(4, WifiClientMessage.Join(WIFI_PROTOCOL_VERSION - 1, null))
        assertEquals(listOf(Hello(WIFI_PROTOCOL_VERSION, MATCH), Bye(WifiEndReason.VERSION)), old.received)
        assertFalse(old.open)
        assertEquals(2, net.host.room.seats.size)
    }

    @Test
    fun `the same device returns to its seat and replaces its old connection`() {
        val net = Net(WifiRoom.create(MATCH, 3))
        val first = net.connect(1)
        val second = net.connect(2)
        net.host.edit { it.withSeatsSwapped(1, 2) }
        assertEquals(2, first.client.seat)

        // The device lost its Wi-Fi without the host noticing, and comes back on a new connection.
        val back = net.connect(7, first.client.returnInfo)

        assertEquals(2, back.client.seat)
        assertEquals(first.client.returnInfo, back.client.returnInfo)
        assertFalse(first.open, "the old connection is closed")
        assertTrue(net.host.room.seats[2].connected)
        assertNull(back.client.ended)
        // The other device is not told anything new: nothing changed for it.
        assertEquals(2, second.all<Room>().size)

        net.drop(back)
        assertFalse(net.host.room.seats[2].connected, "the seat is kept for a disconnected device")
        assertEquals(secretOf(first), net.host.room.seats[2].secret)
        assertFalse(second.client.room!!.seats[2].connected)
        assertEquals(WifiStartBlocker.PARTICIPANT_DISCONNECTED, net.host.room.startBlocker)

        assertEquals(2, net.connect(8, first.client.returnInfo).client.seat)
        assertNull(net.host.room.startBlocker)
    }

    @Test
    fun `a device without the secret of a seat gets none`() {
        val net = Net()
        val first = net.connect(1)
        net.host.edit { it.withSeatVacated(1) }
        assertEquals(WifiEndReason.REMOVED, first.client.ended)

        // The seat was taken away, so its secret no longer works.
        val back = net.connect(2, first.client.returnInfo)
        assertEquals(WifiEndReason.NO_SEAT, back.client.ended)
        assertFalse(back.open)
        assertTrue(net.host.room.seats[1].isOpen)

        // A made-up secret after the start.
        val second = net.connect(3)
        net.host.edit { it.started() }
        val stranger = net.connect(4, WifiReturnInfo(MATCH, "9".repeat(32)))
        assertEquals(WifiEndReason.NO_SEAT, stranger.client.ended)
        assertNull(second.client.ended)
    }

    @Test
    fun `a device asks before it gives up the game it could return to`() {
        val net = Net()
        val elsewhere = WifiReturnInfo(OTHER_MATCH, "7".repeat(32))

        val asking = net.connect(1, elsewhere)

        assertEquals(WifiEndReason.OTHER_MATCH, asking.client.ended)
        assertEquals(listOf<WifiHostMessage>(Hello(WIFI_PROTOCOL_VERSION, MATCH)), asking.received)
        assertEquals(elsewhere, asking.client.returnInfo, "nothing is given up yet")
        assertTrue(net.host.room.seats[1].isOpen, "and the secret of the other game was not sent")
        net.drop(asking)

        val confirmed = net.connect(2, elsewhere, joinOther = true)
        assertNull(confirmed.client.ended)
        assertEquals(WifiReturnInfo(MATCH, secretOf(confirmed)), confirmed.client.returnInfo)
        assertNotEquals(elsewhere.secret, secretOf(confirmed))
    }

    @Test
    fun `leaving frees the seat before the start and keeps it during a game`() {
        val net = Net(WifiRoom.create(MATCH, 3))
        val first = net.connect(1)
        val second = net.connect(2)

        first.client.leave()

        assertFalse(first.open)
        assertTrue(net.host.room.seats[1].isOpen)
        assertFalse(second.client.room!!.seats[1].occupied)
        assertEquals(WifiEndReason.NO_SEAT, net.connect(3, first.client.returnInfo).client.ended)

        val third = net.connect(4)
        assertEquals(1, third.client.seat, "the freed seat is the first open one")
        net.host.edit { it.started() }
        third.client.leave()

        assertFalse(third.open)
        assertEquals(secretOf(third), net.host.room.seats[1].secret)
        assertFalse(net.host.room.seats[1].connected)
        assertEquals(1, net.connect(5, third.client.returnInfo).client.seat)
    }

    @Test
    fun `every change of the room reaches every device and a lost seat sends its device home`() {
        val net = Net(WifiRoom.create(MATCH, 4))
        val devices = (1L..3L).map { net.connect(it) }

        net.host.edit { it.withMole(0, 3).withNest(2, Position(0, 1)).withStartSeat(2) }
        for (device in devices) {
            assertEquals(net.host.room.view(), device.client.room)
            assertEquals(2, device.client.room!!.startSeat)
        }
        val before = devices.map { it.all<Room>().size }
        net.host.edit { it.withCpuDifficulty(1, CpuDifficulty.HARD) }
        assertEquals(before, devices.map { it.all<Room>().size }, "nothing is sent when nothing changed")

        // Three seats: the participant in the fourth loses it. A CPU seat: so does the one in the second.
        assertEquals(listOf(3), net.host.room.seatsLostBy(net.host.room.withPlayerCount(3)))
        net.host.edit { it.withPlayerCount(3) }
        assertEquals(WifiEndReason.REMOVED, devices[2].client.ended)
        assertFalse(devices[2].open)
        net.host.edit { it.withSeatKind(1, WifiSeatKind.CPU) }
        assertEquals(WifiEndReason.REMOVED, devices[0].client.ended)

        assertNull(devices[1].client.ended)
        assertEquals(2, devices[1].client.seat)
        assertEquals(net.host.room.view(), devices[1].client.room)
        assertEquals(WifiSeatKind.CPU, devices[1].client.room!!.seats[1].kind)
        assertNull(net.host.room.startBlocker)
    }

    @Test
    fun `closing the room tells every device`() {
        val net = Net(WifiRoom.create(MATCH, 3))
        val devices = listOf(net.connect(1), net.connect(2))
        val undecided = net.silent(3)

        net.host.close()

        for (device in devices) {
            assertEquals(WifiEndReason.CLOSED, device.client.ended)
            assertFalse(device.open)
        }
        // A connection without a seat is closed as well. It had no room to be told about.
        assertFalse(undecided.open)
        assertEquals(listOf<WifiHostMessage>(Hello(WIFI_PROTOCOL_VERSION, MATCH)), undecided.received)
        // A broken connection reported afterwards changes nothing.
        net.host.onDisconnected(1)
    }

    @Test
    fun `whole games played from the participants' devices look the same on every device`() {
        for (seed in 0..5) {
            val playerCount = 2 + seed % 3
            // Seeds 3 to 5 give the last seat to a CPU where there is room for one.
            val cpuSeats = if (seed >= 3 && playerCount > 2) setOf(playerCount - 1) else emptySet()
            val (net, table, devices) = startedGame(playerCount, seed, cpuSeats)

            val sent = table.play()

            val engine = table.controller.engine!!
            assertEquals(GameState.FINISHED, engine.gameState, "seed $seed")
            assertTrue(sent > 20, "seed $seed: participants played ($sent operations)")
            assertEquals(sent, devices.sumOf { it.operations })
            val final = table.controller.exportSnapshot()
            for (device in devices) {
                // Every result, once and in order, and each exactly the host's game including its log.
                assertEquals((1..net.host.number).toList(), device.shown.map { it.first }, "seed $seed")
                for ((number, game) in device.shown) {
                    assertEquals(table.published.getValue(number), game, "seed $seed result $number")
                }
                assertEquals(final, device.shown.last().second)
                // Only new log lines travel.
                assertEquals(final.logs, device.all<Logs>().flatMap { it.lines }, "seed $seed")
                // One answer for each operation, in the order they were sent, and no reason on screen for an accepted one.
                assertTrue(device.operations > 0)
                assertEquals((0 until device.operations).toList(), device.all<Reply>().map { it.id }, "seed $seed")
                assertTrue(device.all<Reply>().none { it.outcome == WifiOutcome.REJECTED })
                assertNull(device.client.takeRefusal())
                assertFalse(device.client.canOperate, "nobody operates a finished game")
                assertNull(device.client.ended)
                // An operation sent anyway is answered at once: the host does not come back to it.
                net.host.onMessage(device.connection, WifiClientMessage.Operation(7_000, net.host.number, WifiOperation.Skip))
                assertEquals(Reply(7_000, WifiOutcome.REJECTED, null), device.received.last())
            }
            // What was played back on the host was played back on every device, in the same order.
            for (device in devices) {
                assertEquals(table.playback, device.steps.flatMap { listOfNotNull(it.eat, it.capture, it.consumption) }, "seed $seed")
                assertTrue(device.steps.all { (it.consumption == null) == (it.before == null) })
            }
            val kinds = table.playback.groupingBy { it::class }.eachCount()
            assertEquals(
                setOf(EatAnimationEvent::class, CaptureAnimationEvent::class, TurnConsumptionAnimationEvent::class), kinds.keys,
                "seed $seed: $kinds",
            )
        }
    }

    @Test
    fun `the kept display of a finished turn is the game before the turn passed on`() {
        val (_, table, devices) = startedGame(2, seed = 1)
        table.play { table.playback.any { it is TurnConsumptionAnimationEvent } }
        devices[0].show()

        val step = devices[0].steps.first { it.consumption != null }
        val before = step.before!!.controller
        val event = step.consumption!!

        assertEquals(event.playerId, before.currentPlayer!!.id, "the display still shows the player whose turn ended")
        assertEquals(event.healthBefore, before.currentPlayer!!.health)
        assertEquals(event.healthAfter, step.game.controller.engine!!.players.first { it.id == event.playerId }.health)
        assertTrue(before.logs.size < step.game.controller.logs.size)
        assertEquals(before.logs, step.game.controller.logs.take(before.logs.size))
    }

    @Test
    fun `a device that comes back gets the latest state and every log line without playback`() {
        val (net, table, devices) = startedGame(3, seed = 4)
        table.play { net.host.number >= 30 }
        val away = devices[0]
        val stayed = devices[1]
        net.drop(away)
        assertEquals(setOf(away.client.playerId), net.host.awayPlayerIds)
        assertTrue(net.host.paused)
        assertEquals(setOf(WifiWaitReason.PARTICIPANT_AWAY), stayed.client.waiting)
        assertFalse(stayed.client.canOperate, "nobody operates while a participant is away")

        val back = net.connect(9, away.client.returnInfo)
        back.show()

        assertFalse(net.host.paused)
        assertEquals(emptySet<WifiWaitReason>(), stayed.client.waiting)
        assertEquals(1, back.steps.size)
        val step = back.steps.single()
        assertTrue(step.resync)
        assertEquals(net.host.number, step.number)
        assertNull(step.eat ?: step.capture ?: step.consumption ?: step.before)
        assertEquals(table.controller.exportSnapshot(), back.shown.single().second)
        assertEquals(table.controller.logs, back.all<Logs>().flatMap { it.lines })
        assertEquals(0, back.all<Result>().size)
        assertEquals(1, back.all<Sync>().size)

        // The game goes on from there, on all devices.
        table.play()
        assertEquals(GameState.FINISHED, table.controller.engine!!.gameState)
        assertEquals(table.controller.exportSnapshot(), back.shown.last().second)
        assertEquals(table.controller.exportSnapshot(), stayed.shown.last().second)
        assertEquals((step.number..net.host.number).toList(), back.shown.map { it.first })
    }

    @Test
    fun `the host checks seat, freshness and turn before the rules, and answers every operation`() {
        val (net, table, devices) = startedGame(3, seed = 2)
        table.play { table.controller.currentPlayer!!.id == devices[0].client.playerId && table.controller.engine!!.currentPhase == TurnPhase.DIG }
        val mover = devices[0]
        val waiter = devices[1]
        val before = table.controller.exportSnapshot()
        val number = net.host.number
        fun send(device: Device, id: Int, basedOn: Int, operation: WifiOperation) =
            net.host.onMessage(device.connection, WifiClientMessage.Operation(id, basedOn, operation))
        val tap = table.nextOperations().single()

        // Not this seat's turn.
        assertFalse(waiter.client.canOperate)
        assertFalse(waiter.client.operate(tap))
        assertFalse(send(waiter, 50, number, tap), "nothing waits for the host's owner")
        assertEquals(Reply(50, WifiOutcome.REJECTED, null), waiter.received.last(), "answered at once, however busy the host is")

        // Based on an older result, and on one that does not exist yet.
        assertFalse(send(mover, 51, number - 1, tap))
        assertEquals(Reply(51, WifiOutcome.REJECTED, null), mover.received.last())
        assertFalse(send(mover, 52, number + 1, tap))
        assertEquals(Reply(52, WifiOutcome.REJECTED, null), mover.received.last())
        assertNull(net.host.takeOperation())

        // The rules refuse: the reason goes to the device that asked, and only there, to be shown once.
        val others = waiter.received.size
        assertTrue(mover.client.operate(WifiOperation.Eat))
        assertNull(mover.client.takeRefusal())
        table.drain()
        val refusal = mover.last<Reply>()
        assertEquals(WifiOutcome.REJECTED, refusal.outcome)
        assertFalse(refusal.message.isNullOrBlank())
        assertEquals(refusal.message, mover.client.takeRefusal())
        assertNull(mover.client.takeRefusal())
        assertEquals(others, waiter.received.size)
        assertTrue(mover.client.canOperate, "the device may try something else")

        // Nothing above touched the game, its log or the number.
        assertEquals(before, table.controller.exportSnapshot())
        assertEquals(number, net.host.number)

        // Values no screen would send are refused like any other illegal operation.
        for ((index, hostile) in listOf(
            WifiOperation.TapCell(Position(Int.MAX_VALUE, Int.MIN_VALUE)), WifiOperation.TapCell(Position(-1, 0)),
            WifiOperation.SelectMove(Position(99, 99)), WifiOperation.SelectCaptureTarget(-1),
            WifiOperation.SelectCaptureTarget(Int.MAX_VALUE), WifiOperation.SelectRobberyTarget(Int.MIN_VALUE),
            WifiOperation.SelectRotation(Rotation.DEG_180), WifiOperation.StopDice, WifiOperation.ConfirmCapture,
        ).withIndex()) {
            send(mover, 60 + index, number, hostile)
            table.drain()
            assertEquals(60 + index, mover.last<Reply>().id)
            assertEquals(WifiOutcome.REJECTED, mover.last<Reply>().outcome, "$hostile")
        }
        assertEquals(before, table.controller.exportSnapshot())

        // The real operation, and another one before the host got to it: that one is a duplicate, answered at once.
        assertTrue(mover.client.operate(tap))
        send(mover, 80, number, tap)
        assertEquals(Reply(80, WifiOutcome.REJECTED, null), mover.received.last())
        // The first is applied: the result reaches everyone, then the answer.
        table.drain()
        assertEquals(WifiOutcome.APPLIED, mover.last<Reply>().outcome)
        assertEquals(number + 1, net.host.number)
        assertTrue(mover.received.indexOfLast { it is Result } < mover.received.indexOfLast { it is Reply })
        assertEquals(number + 1, waiter.last<Result>().number)
        assertFalse(mover.client.canOperate, "not before the new result is shown")
        mover.show()
        assertTrue(mover.client.canOperate)

        // The same again, later: it was based on the result before, so it is out of date.
        send(mover, 70, number, tap)
        assertEquals(Reply(70, WifiOutcome.REJECTED, null), mover.received.last())
        assertEquals(number + 1, net.host.number)
    }

    @Test
    fun `an operation that waited while the host moved on is not applied`() {
        val (net, table, devices) = startedGame(2, seed = 3)
        val device = devices[0]
        table.play { table.controller.currentPlayer!!.id == device.client.playerId }
        val before = table.controller.exportSnapshot()
        val number = net.host.number
        val answers = device.all<Reply>().size

        // The host is still busy when the operation arrives, and its own progress brings another result first.
        assertTrue(device.client.operate(table.nextOperations().first()))
        net.host.publish(before, null, null, awaitsChoice = false)
        assertEquals(number + 1, net.host.number)
        assertEquals(answers, device.all<Reply>().size, "the operation still waits")
        table.drain()

        assertEquals(answers + 1, device.all<Reply>().size)
        assertEquals(WifiOutcome.REJECTED, device.last<Reply>().outcome)
        assertNull(device.last<Reply>().message)
        assertNull(device.client.takeRefusal())
        assertEquals(before, table.controller.exportSnapshot())
        assertEquals(number + 1, net.host.number)
    }

    @Test
    fun `the operation of a connection that is gone is dropped while it waits and not answered once it is taken`() {
        val (net, table, devices) = startedGame(2, seed = 3)
        val device = devices[0]
        table.play { table.controller.currentPlayer!!.id == device.client.playerId }
        val before = table.controller.exportSnapshot()
        val operation = table.nextOperations().first()

        // The operation waits for the host when the same device comes back on a new connection.
        assertTrue(device.client.operate(operation))
        val back = net.connect(8, device.client.returnInfo)
        assertNull(net.host.takeOperation())
        assertEquals(before, table.controller.exportSnapshot())
        assertEquals(emptyList<Reply>(), back.all<Reply>())

        // The new connection starts afresh. This time the host has taken the operation when the connection breaks.
        back.show()
        assertTrue(back.client.operate(operation))
        assertEquals(operation, net.host.takeOperation())
        net.drop(back)
        assertNull(table.perform(operation))

        // It is applied, and no answer is sent to a connection that is gone. The device finds the result when it returns.
        assertNotEquals(before, table.controller.exportSnapshot())
        val again = net.connect(9, device.client.returnInfo)
        again.show()
        assertEquals(table.controller.exportSnapshot(), again.shown.single().second)
        assertEquals(emptyList<Reply>(), again.all<Reply>())
        assertNull(net.host.takeOperation())
    }

    @Test
    fun `the host says when an operation waits to be taken, and only then`() {
        val (net, table, devices) = startedGame(2, seed = 3)
        val connection = devices[0].connection
        table.play { table.controller.currentPlayer!!.id == devices[0].client.playerId }
        val operation = table.nextOperations().first()
        fun send(id: Int) = net.host.onMessage(connection, WifiClientMessage.Operation(id, net.host.number, operation))

        assertTrue(send(1))
        // Another one before the answer is a duplicate, while the first one waits and while it is applied.
        assertFalse(send(2))
        assertEquals(operation, net.host.takeOperation())
        assertFalse(send(3))
        net.host.reject(null)
        assertTrue(send(4))
        // Whatever else a device sends is dealt with at once.
        assertFalse(net.host.onMessage(connection, WifiClientMessage.Ping))
        assertFalse(net.host.onMessage(connection, WifiClientMessage.Leave))
        net.silent(7)
        assertFalse(net.host.onMessage(7, WifiClientMessage.Join(WIFI_PROTOCOL_VERSION, devices[0].client.returnInfo!!.secret)))
        assertNull(net.host.takeOperation())
    }

    @Test
    fun `a result that cannot be shown is refused before anything of it goes out`() {
        val (net, table, devices) = startedGame(2, seed = 1)
        table.play { net.host.number >= 8 }
        val device = devices[0]
        val number = net.host.number
        val received = device.received.size
        val next = table.controller.exportSnapshot().let { it.copy(logs = it.logs + "次の記録") }
        val loss = TurnConsumptionAnimationEvent(1, 0, 1, 1, 5, 4, false)

        // A health loss without the display to keep meanwhile, and two kinds of playback at once.
        assertThrows(IllegalArgumentException::class.java) {
            net.host.publish(next, null, null, awaitsChoice = true, consumption = loss)
        }
        assertThrows(IllegalArgumentException::class.java) {
            net.host.publish(
                next, null, null, awaitsChoice = true,
                eat = EatAnimationEvent(1, 0, com.moguru.game.model.FoodType.EARTHWORM, 2, 2, 5, 7),
                consumption = loss, before = WifiGame.of(next, null, null, awaitsChoice = false),
            )
        }

        assertEquals(number, net.host.number)
        assertEquals(received, device.received.size)
        // The devices notice nothing, and the game goes on.
        table.play()
        assertEquals(GameState.FINISHED, table.controller.engine!!.gameState)
        assertNull(device.client.ended)
        assertEquals(table.controller.exportSnapshot(), device.shown.last().second)
    }

    @Test
    fun `the dice is not rolled for a food that cannot escape`() {
        val (_, table, devices) = startedGame(2, seed = NO_DICE_SEED)
        val device = devices[0]
        table.play {
            val pending = table.controller.pendingCaptureRoll
            pending != null && pending.food.escapeMap.isEmpty() && table.controller.currentPlayer!!.id == device.client.playerId
        }
        val before = table.controller.exportSnapshot()
        assertNotNull(before.pendingCaptureRoll, "the participant found a food that cannot escape")
        device.show()

        assertTrue(device.client.operate(WifiOperation.StopDice))
        table.drain()

        assertEquals(WifiOutcome.REJECTED, device.last<Reply>().outcome)
        assertEquals(before, table.controller.exportSnapshot())
        assertTrue(device.client.operate(WifiOperation.ConfirmCapture))
        table.drain()
        assertEquals(WifiOutcome.APPLIED, device.last<Reply>().outcome)
    }

    @Test
    fun `an operation that changes nothing is answered as such and gets no number`() {
        val (net, table, devices) = startedGame(2, seed = 3)
        table.play { table.controller.engine!!.currentPhase == TurnPhase.MOVE && table.controller.currentPlayer!!.id == devices[0].client.playerId }
        val device = devices[0]
        device.show()
        val target = table.controller.moveTargets().first()

        assertTrue(device.client.operate(WifiOperation.SelectMove(target)))
        table.drain()
        device.show()
        assertEquals(WifiOutcome.APPLIED, device.last<Reply>().outcome)
        assertEquals(target, device.steps.last().game.selectedMovePosition)
        val number = net.host.number

        assertTrue(device.client.operate(WifiOperation.SelectMove(target)))
        table.drain()
        assertEquals(WifiOutcome.UNCHANGED, device.last<Reply>().outcome)
        assertEquals(number, net.host.number)
        assertTrue(device.client.canOperate, "the device may go on after the answer")
    }

    @Test
    fun `a pause hands held operations back, refuses new ones and ends by itself`() {
        val (net, table, devices) = startedGame(3, seed = 2)
        table.play { table.controller.currentPlayer!!.id == devices[0].client.playerId && table.controller.engine!!.currentPhase == TurnPhase.DIG }
        val mover = devices[0]
        val other = devices[1]
        val tap = table.nextOperations().single()
        val before = table.controller.exportSnapshot()

        // The host is still playing back, so the operation waits. Then the other participant's device goes away.
        assertTrue(mover.client.operate(tap))
        net.drop(other)
        assertEquals(WifiOutcome.REJECTED, mover.last<Reply>().outcome)
        assertNull(mover.last<Reply>().message)
        assertNull(net.host.takeOperation())
        assertEquals(setOf(WifiWaitReason.PARTICIPANT_AWAY), mover.client.waiting)
        assertFalse(mover.client.room!!.seats[other.client.seat!!].connected)

        // While paused: refused at once.
        net.host.onMessage(mover.connection, WifiClientMessage.Operation(90, net.host.number, tap))
        assertEquals(Reply(90, WifiOutcome.REJECTED, null), mover.received.last())
        assertEquals(before, table.controller.exportSnapshot())

        // The host opens its menu on top: both reasons are shown, and one going away is not enough.
        net.host.setWaiting(setOf(WifiWaitReason.HOST_SCREEN))
        assertEquals(setOf(WifiWaitReason.PARTICIPANT_AWAY, WifiWaitReason.HOST_SCREEN), mover.client.waiting)
        net.connect(9, other.client.returnInfo)
        assertEquals(setOf(WifiWaitReason.HOST_SCREEN), mover.client.waiting)
        assertTrue(net.host.paused)
        assertFalse(mover.client.canOperate)
        net.host.setWaiting(emptySet())

        assertFalse(net.host.paused)
        assertEquals(emptySet<WifiWaitReason>(), mover.client.waiting)
        assertTrue(mover.client.operate(tap))
        table.drain()
        assertEquals(WifiOutcome.APPLIED, mover.last<Reply>().outcome)
    }

    @Test
    fun `a save to retry pauses and a stopped CPU only makes the devices wait`() {
        val (net, table, devices) = startedGame(2, seed = 0)
        val device = devices[0]
        table.play { table.controller.currentPlayer!!.id == device.client.playerId }
        assertTrue(device.client.canOperate)

        net.host.setWaiting(setOf(WifiWaitReason.HOST_SAVE))
        assertTrue(net.host.paused)
        assertEquals(setOf(WifiWaitReason.HOST_SAVE), device.client.waiting)
        assertFalse(device.client.canOperate)

        net.host.setWaiting(setOf(WifiWaitReason.HOST_CPU))
        assertFalse(net.host.paused)
        assertEquals(setOf(WifiWaitReason.HOST_CPU), device.client.waiting)
        assertFalse(device.client.canOperate)

        net.host.setWaiting(emptySet())
        assertTrue(device.client.canOperate)
    }

    @Test
    fun `a participant who is out of the game or a finished game does not pause`() {
        val (net, table, devices) = startedGame(3, seed = 4)
        val (stays, out) = devices
        // The second participant's mole has run out of health, and the game goes on without it.
        val game = table.controller.exportSnapshot()
        val players = game.engine.players.map { if (it.id == out.client.playerId) it.copy(health = 0) else it }
        net.host.publish(game.copy(engine = game.engine.copy(players = players)), null, null, awaitsChoice = true)

        net.drop(out)
        assertEquals(emptySet<Int>(), net.host.awayPlayerIds)
        assertFalse(net.host.paused)
        assertEquals(emptySet<WifiWaitReason>(), stays.client.waiting)
        assertFalse(stays.client.room!!.seats[out.client.seat!!].connected, "the room still shows who is connected")

        // It can come back and watch.
        val back = net.connect(9, out.client.returnInfo)
        back.show()
        assertEquals(0, back.shown.single().second.engine.players.first { it.id == out.client.playerId }.health)

        // A participant who is still in the game is waited for.
        net.drop(stays)
        assertEquals(setOf(stays.client.playerId), net.host.awayPlayerIds)
        assertTrue(net.host.paused)
        assertEquals(setOf(WifiWaitReason.PARTICIPANT_AWAY), back.client.waiting)

        // Nobody is waited for once the game is over.
        val (finishedNet, finished, others) = startedGame(3, seed = 4)
        finished.play()
        assertEquals(GameState.FINISHED, finished.controller.engine!!.gameState)
        // Not for the host either, whatever it has open: every device goes on showing the result.
        val told = others[0].all<Room>().size
        finishedNet.host.setWaiting(setOf(WifiWaitReason.HOST_SCREEN, WifiWaitReason.HOST_SAVE, WifiWaitReason.HOST_CPU))
        assertFalse(finishedNet.host.paused)
        assertEquals(emptySet<WifiWaitReason>(), others[0].client.waiting)
        assertEquals(told, others[0].all<Room>().size)
        others.forEach { finishedNet.drop(it) }
        assertEquals(emptySet<Int>(), finishedNet.host.awayPlayerIds)
        assertFalse(finishedNet.host.paused)
    }

    @Test
    fun `a reopened game waits for its participants and goes on when all are back`() {
        val (net, table, devices) = startedGame(3, seed = 5, cpuSeats = setOf(2))
        table.play { net.host.number >= 12 }
        val saved = table.controller.exportSnapshot()
        val room = net.host.room

        // The host app was closed and reopens the room from its save.
        val reopened = Net(
            WifiRoom.restored(
                room.matchId, saved.engine.players.map { it.id to it.nestPosition }, room.cpuDifficulties, room.remoteSecrets,
            ),
            firstSecret = 0xb0,
        )
        reopened.host.publish(saved, null, null, awaitsChoice = true)

        assertTrue(reopened.host.paused)
        assertEquals(room.remoteSecrets.keys, reopened.host.awayPlayerIds)
        val back = reopened.connect(1, devices[0].client.returnInfo)
        back.show()

        assertFalse(reopened.host.paused)
        assertEquals(devices[0].client.seat, back.client.seat)
        assertEquals(saved, back.shown.single().second)
        assertEquals(WifiEndReason.IN_GAME, reopened.connect(2).client.ended, "nobody new joins a reopened game")
    }

    @Test
    fun `a participant that breaks the order of messages is disconnected and told not to come back by itself`() {
        val net = Net(WifiRoom.create(MATCH, 3))
        val first = net.connect(1)
        val second = net.connect(2)

        // A second request for a seat on the same connection.
        net.host.onMessage(1, WifiClientMessage.Join(WIFI_PROTOCOL_VERSION, null))

        assertEquals(WifiEndReason.INVALID, first.client.ended)
        assertFalse(first.open)
        assertFalse(net.host.room.seats[1].connected)
        assertEquals(secretOf(first), net.host.room.seats[1].secret, "the seat stays for the user to return to")
        assertFalse(second.client.room!!.seats[1].connected)

        // An operation from a connection that never got a seat. The transport reports unreadable data the same way.
        val stranger = net.silent(5)
        assertFalse(net.host.onMessage(5, WifiClientMessage.Operation(1, 0, WifiOperation.Eat)))
        assertEquals(listOf(Hello(WIFI_PROTOCOL_VERSION, MATCH), Bye(WifiEndReason.INVALID)), stranger.received)
        assertFalse(stranger.open)

        net.host.onInvalid(2)
        assertEquals(WifiEndReason.INVALID, second.client.ended)
        assertFalse(net.host.room.seats[2].connected)

        // Operations before the start are answered, not applied.
        val third = net.connect(6, first.client.returnInfo)
        net.host.onMessage(6, WifiClientMessage.Operation(3, 0, WifiOperation.Skip))
        assertEquals(Reply(3, WifiOutcome.REJECTED, null), third.received.last())
        assertNull(net.host.takeOperation())
    }

    @Test
    fun `what a connection sent before the host closed it is ignored`() {
        val net = Net(WifiRoom.create(MATCH, 3))
        val first = net.connect(1)
        val second = net.connect(2)
        val told = second.all<Room>().size

        // Unreadable data: the host closes the connection. What was read from it before that still arrives.
        net.host.onInvalid(1)
        assertFalse(first.open)
        net.host.onMessage(1, WifiClientMessage.Join(WIFI_PROTOCOL_VERSION, secretOf(first)))
        assertFalse(net.host.onMessage(1, WifiClientMessage.Operation(1, 0, WifiOperation.Skip)))
        net.host.onInvalid(1)

        assertFalse(net.host.room.seats[1].connected, "the closed connection does not get the seat back")
        assertEquals(listOf(Bye(WifiEndReason.INVALID)), first.all<Bye>())
        assertEquals(told + 1, second.all<Room>().size, "the others heard of one change only")

        // The same for a connection that a returning device replaced, and for one that was never reported.
        val back = net.connect(3, first.client.returnInfo)
        val again = net.connect(4, first.client.returnInfo)
        assertFalse(back.open)
        net.host.onMessage(3, WifiClientMessage.Operation(1, 0, WifiOperation.Skip))
        net.host.onMessage(77, WifiClientMessage.Join(WIFI_PROTOCOL_VERSION, null))
        assertEquals(emptyList<Bye>(), back.all<Bye>())
        assertTrue(net.host.room.seats[1].connected)
        assertNull(again.client.ended)
        assertNull(second.client.ended)
    }

    @Test
    fun `a goodbye or a seat that does not fit the moment is not believed`() {
        fun greeted(returnInfo: WifiReturnInfo? = null) =
            WifiClient(send = {}, returnInfo = returnInfo).apply { onMessage(Hello(WIFI_PROTOCOL_VERSION, MATCH)) }
        fun seated() = Net().connect(1).client
        val refusals = listOf(WifiEndReason.FULL, WifiEndReason.IN_GAME, WifiEndReason.VERSION, WifiEndReason.NO_SEAT)
        val removals = listOf(WifiEndReason.REMOVED, WifiEndReason.CLOSED)
        val neverSent = listOf(WifiEndReason.OTHER_MATCH, WifiEndReason.BEHIND)
        assertEquals(WifiEndReason.entries.toSet(), (refusals + removals + neverSent + WifiEndReason.INVALID).toSet())

        // What a host sends is taken as it is: a refusal answers the request for a seat, only a seat can be lost.
        for (reason in refusals + WifiEndReason.INVALID) {
            assertEquals(reason, greeted().apply { onMessage(Bye(reason)) }.ended)
        }
        for (reason in removals + WifiEndReason.INVALID) {
            assertEquals(reason, seated().apply { onMessage(Bye(reason)) }.ended)
        }

        // Anything else is not: a device without a seat is not removed, a device with a seat is not refused one.
        for (reason in removals + neverSent) {
            assertEquals(WifiEndReason.INVALID, greeted().apply { onMessage(Bye(reason)) }.ended, "$reason without a seat")
        }
        for (reason in refusals + neverSent) {
            assertEquals(WifiEndReason.INVALID, seated().apply { onMessage(Bye(reason)) }.ended, "$reason with a seat")
        }
        assertEquals(WifiEndReason.INVALID, WifiClient(send = {}).apply { onMessage(Bye(WifiEndReason.FULL)) }.ended, "before the greeting")

        // A device that came back keeps the secret it came back with, and what it can return to.
        val info = WifiReturnInfo(MATCH, "1".repeat(32))
        val back = greeted(info)
        back.onMessage(Welcome("2".repeat(32)))
        assertEquals(WifiEndReason.INVALID, back.ended)
        assertEquals(info, back.returnInfo)
        assertNull(greeted(info).apply { onMessage(Welcome(info.secret)) }.ended)
    }

    @Test
    fun `unreadable data from the host ends the connection and nothing more of it is shown`() {
        val (net, table, devices) = startedGame(2, seed = 1)
        table.play { net.host.number >= 8 }
        val device = devices[0]
        val shown = device.steps.size
        // One more result arrives and waits to be shown.
        device.client.onMessage(device.last<Result>().let { Result(it.number + 1, it.game) })
        assertNull(device.client.ended)

        // The transport could not read what came next, or it was too large or came too often.
        device.client.onInvalid()

        assertEquals(WifiEndReason.INVALID, device.client.ended)
        assertNull(device.client.take())
        assertEquals(shown, device.steps.size)
        assertFalse(device.client.canOperate)

        // A connection that has already ended keeps its reason.
        val closed = startedGame(2, seed = 1).third[0]
        closed.client.onMessage(Bye(WifiEndReason.CLOSED))
        closed.client.onInvalid()
        assertEquals(WifiEndReason.CLOSED, closed.client.ended)
    }

    @Test
    fun `moles, nests, turn order and first player reach the devices as the host set them`() {
        val net = Net(WifiRoom.create(MATCH, 4))
        val devices = (1L..3L).map { net.connect(it) }
        net.host.edit { it.withMole(0, 3).withNest(0, Position(5, 4)).withSeatsSwapped(1, 3).withStartSeat(2) }
        val table = Table(net, seed = 6)

        table.start()
        devices.forEach { it.show() }

        val seats = net.host.room.seats
        val engine = table.controller.engine!!
        assertEquals(listOf(3, 0, 2, 1), seats.map { it.playerId })
        assertEquals(listOf(Position(5, 4), Position(0, 1), Position(0, 4), Position(5, 1)), seats.map { it.nestPosition })
        assertEquals(seats.map { it.playerId to it.nestPosition }, engine.players.map { it.id to it.nestPosition })
        assertEquals(2, table.controller.currentPlayer!!.id, "the third seat moves first")
        assertEquals(listOf(3, 2, 1), devices.map { it.client.seat })
        assertEquals(listOf(1, 2, 0), devices.map { it.client.playerId })
        assertEquals(listOf(false, true, false), devices.map { it.client.canOperate })
        for (device in devices) {
            assertEquals(net.host.room.view(), device.client.room)
            assertEquals(table.published.getValue(1), device.shown.single().second)
        }

        table.play()

        assertEquals(GameState.FINISHED, engine.gameState)
        for (device in devices) {
            assertNull(device.client.ended)
            assertTrue(device.operations > 0)
            assertEquals(table.controller.exportSnapshot(), device.shown.last().second)
        }
    }

    @Test
    fun `a device refuses a game that would not load as a save and shows none of it`() {
        fun refused(change: (Result) -> WifiHostMessage) {
            val (net, table, devices) = startedGame(2, seed = 1)
            table.play { net.host.number >= 8 }
            val device = devices[0]
            device.show()
            val shown = device.steps.size
            val last = device.last<Result>()

            // The next result, without playback of its own.
            device.client.onMessage(change(Result(last.number + 1, last.game)))

            assertEquals(WifiEndReason.INVALID, device.client.ended)
            assertNull(device.client.take())
            assertEquals(shown, device.steps.size)
            assertFalse(device.client.canOperate)
        }
        fun Result.withGame(change: (GameSnapshot) -> GameSnapshot) = copy(game = game.copy(game = change(game.game)))

        // A roll no dice has, a player too many, a board with a tile missing, a health out of range.
        refused { it.withGame { game -> game.copy(lastDiceRoll = 7) } }
        refused { it.withGame { game -> game.copy(engine = game.engine.copy(players = game.engine.players + game.engine.players)) } }
        refused { it.withGame { game -> game.copy(engine = game.engine.copy(tiles = game.engine.tiles - game.engine.tiles.keys.first())) } }
        refused {
            it.withGame { game ->
                val players = game.engine.players
                game.copy(engine = game.engine.copy(players = listOf(players[0].copy(health = 14)) + players.drop(1)))
            }
        }
        // A destination that is not a legal move, and more log lines than were sent.
        refused { it.copy(game = it.game.copy(selectedMovePosition = Position(0, 2))) }
        refused { it.copy(game = it.game.copy(logCount = it.game.logCount + 1)) }
        refused { it.copy(game = it.game.copy(logCount = it.game.logCount - 1)) }
        // Players that are not the seats of this room.
        refused {
            it.withGame { game ->
                val players = game.engine.players
                game.copy(engine = game.engine.copy(players = listOf(players[0].copy(name = "x")) + players.drop(1)))
            }
        }
        // Playback with values the game cannot produce.
        refused { it.copy(eat = EatAnimationEvent(1, 0, com.moguru.game.model.FoodType.EARTHWORM, 2_000_000_000, 2, 5, 7)) }
        refused { it.copy(eat = EatAnimationEvent(1, 3, com.moguru.game.model.FoodType.EARTHWORM, 2, 2, 5, 7)) }
        refused {
            it.copy(consumption = TurnConsumptionAnimationEvent(1, 0, 1, 1, 99, 98, false), before = it.game)
        }
        refused {
            it.copy(
                capture = CaptureAnimationEvent(
                    1, com.moguru.game.presenter.CaptureOutcomeKind.ESCAPED, 0,
                    com.moguru.game.model.FoodType.EARTHWORM, Position(2, 2), 0, Position(0, 2),
                ),
            )
        }
        // A kept display that is not a possible game.
        refused {
            it.copy(
                consumption = TurnConsumptionAnimationEvent(1, 0, 1, 1, 5, 4, false),
                before = it.game.copy(game = it.game.game.copy(lastDiceRoll = 0)),
            )
        }
    }

    @Test
    fun `a device takes results only in order and only after the room and a first state`() {
        val (net, table, devices) = startedGame(2, seed = 1)
        table.play { net.host.number >= 8 }
        val last = devices[0].last<Result>()

        fun fresh(): Device {
            val (otherNet, other, others) = startedGame(2, seed = 1)
            other.play { otherNet.host.number >= last.number }
            return others[0]
        }

        // The same result twice, one skipped, an old one.
        for (number in listOf(last.number, last.number + 2, 1)) {
            val device = fresh()
            device.client.onMessage(last.copy(number = number))
            assertEquals(WifiEndReason.INVALID, device.client.ended, "result $number after ${last.number}")
        }
        // The next one is fine.
        val device = fresh()
        device.client.onMessage(last.copy(number = last.number + 1))
        assertNull(device.client.ended)
        // A state without playback comes first and only once.
        val again = fresh()
        again.client.onMessage(Sync(last.number + 1, last.game))
        assertEquals(WifiEndReason.INVALID, again.client.ended)

        // Before a seat, a room or a first state there is nothing to show a game in.
        fun unseated() = WifiClient(send = {})
        for (early in listOf(devices[0].last<Sync>(), last, devices[0].last<Room>(), Logs(0, listOf("x")), Welcome("a".repeat(32)))) {
            val client = unseated()
            client.onMessage(early)
            assertEquals(WifiEndReason.INVALID, client.ended, "$early")
        }
        val greetedTwice = unseated()
        greetedTwice.onMessage(Hello(WIFI_PROTOCOL_VERSION, MATCH))
        greetedTwice.onMessage(Hello(WIFI_PROTOCOL_VERSION, MATCH))
        assertEquals(WifiEndReason.INVALID, greetedTwice.ended)

        val lobby = Net()
        val waiting = lobby.connect(1)
        waiting.client.onMessage(devices[0].last<Sync>())
        assertEquals(WifiEndReason.INVALID, waiting.client.ended, "a game before the room has started")

        // After the end nothing more is taken in.
        val ended = fresh()
        ended.client.onMessage(Bye(WifiEndReason.CLOSED))
        ended.client.onMessage(last.copy(number = last.number + 1))
        assertEquals(WifiEndReason.CLOSED, ended.client.ended)
        assertNull(ended.client.take())
    }

    @Test
    fun `the seats of a started game do not change`() {
        fun started(): Pair<Device, Room> {
            val (_, _, devices) = startedGame(3, seed = 0)
            return devices[0] to devices[0].last<Room>()
        }

        // Who is connected may change, and why play waits.
        val (watching, shown) = started()
        val seats = shown.view.seats.mapIndexed { index, seat -> if (index == 2) seat.copy(connected = false) else seat }
        watching.client.onMessage(shown.copy(view = shown.view.copy(seats = seats), waiting = setOf(WifiWaitReason.PARTICIPANT_AWAY)))
        assertNull(watching.client.ended)
        assertFalse(watching.client.room!!.seats[2].connected)
        assertEquals(setOf(WifiWaitReason.PARTICIPANT_AWAY), watching.client.waiting)

        // Not the order of the seats, this device's seat, the first player, or that the game has started.
        val changes = listOf<(Room) -> Room>(
            { it.copy(view = it.view.copy(seats = it.view.seats.reversed())) },
            { it.copy(yourSeat = 2) },
            { it.copy(view = it.view.copy(startSeat = 1)) },
            { it.copy(view = it.view.copy(started = false)) },
        )
        for ((index, change) in changes.withIndex()) {
            val (device, room) = started()
            device.client.onMessage(change(room))
            assertEquals(WifiEndReason.INVALID, device.client.ended, "change $index")
        }
    }

    @Test
    fun `log lines beyond what a game can have are refused`() {
        fun seated(): Device = Net().connect(1)
        val line = "x".repeat(1_000)

        val full = seated()
        repeat(WifiClient.MAX_LOG_CHARS / 1_000) { full.client.onMessage(Logs(it, listOf(line))) }
        assertNull(full.client.ended)
        full.client.onMessage(Logs(WifiClient.MAX_LOG_CHARS / 1_000, listOf("y")))
        assertEquals(WifiEndReason.INVALID, full.client.ended)

        val many = seated()
        val empty = List(10_000) { "" }
        repeat(WifiClient.MAX_LOG_LINES / 10_000) { many.client.onMessage(Logs(it * 10_000, empty)) }
        assertNull(many.client.ended)
        many.client.onMessage(Logs(WifiClient.MAX_LOG_LINES, listOf("")))
        assertEquals(WifiEndReason.INVALID, many.client.ended)

        // Lines follow the ones before: neither a gap nor a line sent again is accepted.
        for (start in listOf(2, 4)) {
            val device = seated()
            device.client.onMessage(Logs(0, listOf("a", "b", "c")))
            assertNull(device.client.ended)
            device.client.onMessage(Logs(start, listOf("d")))
            assertEquals(WifiEndReason.INVALID, device.client.ended, "line $start after three")
        }
    }

    @Test
    fun `a device that is not watching skips playback and shows the latest state`() {
        val (net, table, devices) = startedGame(4, seed = 4, cpuSeats = setOf(3))
        val other = devices[0]
        val reading = devices[1]
        reading.client.watching = false

        // The host and the other participant play on while this device shows the rules.
        table.play { table.controller.currentPlayer!!.id == reading.client.playerId }
        val behind = reading.shown.size
        assertEquals(1, behind, "nothing was shown meanwhile")
        reading.client.watching = true
        reading.show()

        val step = reading.steps.last()
        assertTrue(step.resync)
        assertEquals(net.host.number, step.number)
        assertNull(step.eat ?: step.capture ?: step.consumption ?: step.before)
        assertEquals(table.controller.exportSnapshot(), reading.shown.last().second)
        assertEquals(2, reading.shown.size)
        assertTrue(other.shown.size > 2)

        // Watching again, results are played back one by one.
        table.play()
        assertEquals(table.controller.exportSnapshot(), reading.shown.last().second)
        assertTrue(reading.steps.drop(2).none { it.resync })
    }

    @Test
    fun `a device that falls too far behind gives up the connection to come back for the latest state`() {
        val (net, table, devices) = startedGame(3, seed = 4, cpuSeats = setOf(2))
        table.play { net.host.number >= 6 }
        val device = devices[0]
        var next = device.last<Result>()
        fun another() {
            next = next.copy(number = next.number + 1)
            device.client.onMessage(next)
        }

        // The same game again and again, each time as the next result, and never shown. Up to the limit they wait.
        repeat(WifiClient.MAX_PENDING_STEPS) { another() }
        assertNull(device.client.ended)

        // One more and the device stops. The host did nothing wrong: the device reconnects, and skips playback then.
        another()
        assertEquals(WifiEndReason.BEHIND, device.client.ended)
        assertNull(device.client.take())
        assertFalse(device.client.canOperate)
    }

    @Test
    fun `a state awaits the player exactly while nothing advances it`() {
        val game = seededController(7)
        assertFalse(game.awaitsChoice, "no game yet")
        game.startNewGame(2)
        assertTrue(game.awaitsChoice)

        var rolled = false
        playSeededGame(7) { live, _ ->
            val pending = live.pendingCaptureRoll
            if (pending?.roll != null) {
                rolled = true
                assertFalse(live.awaitsChoice, "a rolled dice resolves by itself")
            }
            if (live.engine!!.gameState == GameState.FINISHED) assertFalse(live.awaitsChoice)
            if (live.awaitsChoice) assertNull(live.autoAdvanceWhileNoChoice(), "an awaited choice is never skipped")
        }
        assertTrue(rolled)
    }
}
