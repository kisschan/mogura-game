package com.moguru.game.android

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.cpu.CpuStrategy
import com.moguru.game.engine.GameState
import com.moguru.game.model.FoodCard
import com.moguru.game.model.FoodType
import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.tutorial.TutorialLessonId
import com.moguru.game.util.DiceRoller
import com.moguru.game.util.FixedDiceRoller
import com.moguru.game.util.FixedShuffler
import com.moguru.game.util.Shuffler
import com.moguru.game.wifi.WIFI_PROTOCOL_VERSION
import com.moguru.game.wifi.WifiClientMessage
import com.moguru.game.wifi.WifiEndReason
import com.moguru.game.wifi.WifiHostMessage
import com.moguru.game.wifi.WifiOperation
import com.moguru.game.wifi.WifiReturnInfo
import com.moguru.game.wifi.WifiSeatKind
import com.moguru.game.wifi.WifiStartBlocker
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assertions.fail
import org.junit.jupiter.api.Test
import java.io.IOException
import kotlin.random.Random

/** Wi-Fi play (requirements 17) as two or three phones play it, over a network that only exists in the test. */
class AndroidWifiGameTest {
    private val wifi = FakeWifi()
    private val phones = mutableListOf<Phone>()

    private class Store : GameSaveRepository {
        var saved: SavedGame? = null
        var fail = false
        var saves = 0
        override fun load(): SavedGame? = saved
        override fun save(game: SavedGame) {
            if (fail) throw IOException("test")
            saved = game
            saves++
        }
    }

    /** Saves that take their time, as on a real device: each ends only when the test gets to it. */
    private class SlowIo : GameSaveIo {
        private val pending = ArrayDeque<() -> Unit>()
        val idle: Boolean get() = pending.isEmpty()
        override fun <T> execute(task: () -> T, complete: (Result<T>) -> Unit) {
            pending.addLast { complete(runCatching(task)) }
        }

        fun finish() {
            pending.removeFirstOrNull()?.invoke()
        }
    }

    /** The dice and the cards of a match, by chance and the same each time for the same seed. */
    private class Chance(private val random: Random) : DiceRoller, Shuffler {
        override fun roll(): Int = random.nextInt(1, 7)
        override fun <T> shuffle(list: List<T>): List<T> = list.shuffled(random)
    }

    /** One phone: its app, its place on the network, and what its screen does by itself. */
    private inner class Phone(
        private val address: String?,
        val store: Store = Store(),
        val returns: MemoryWifiReturnRepository = MemoryWifiReturnRepository(),
        strategy: CpuStrategy? = null,
        val io: SlowIo? = null,
        chance: Chance? = null,
    ) {
        val game = MoguraGameController(chance ?: FixedDiceRoller(listOf(6)), chance ?: FixedShuffler())
        val network = wifi.device(address)
        val scheduler = ManualCpuStepScheduler()
        val vm = AndroidGameViewModel(
            game, store, cpuStrategy = strategy, cpuScheduler = scheduler,
            wifiNetwork = network, wifiReturnRepository = returns, saveIo = io ?: ImmediateGameSaveIo,
        )
        val state get() = vm.uiState.value
        val room get() = requireNotNull(state.wifi.room)
        val play get() = requireNotNull(state.wifi.play)
        val join get() = requireNotNull(state.wifi.join)

        /** 「遊び方」, the volume, the history or the menu is open over the play screen. */
        var covered = false

        /** False: the test ends each playback itself. */
        var auto = true

        /** Every playback this screen showed, in order and each once. */
        val played = mutableListOf<String>()
        private var playing: List<String?> = emptyList()
        private var shown = false

        /** What the screen last told the app: nothing is open over the board. */
        private var clear = false

        /** The face whose landing this screen has reported: the app's dice report it once for as long as they show it. */
        private var landed: Int? = null

        init {
            phones += this
            show()
        }

        fun show() {
            shown = true
            vm.setCpuHostResumed(true)
        }

        fun hide() {
            shown = false
            vm.setCpuHostResumed(false)
        }

        /** Something that happens to a phone at any moment, or that is over again. */
        fun interrupt(random: Random) {
            when (random.nextInt(3)) {
                0 -> if (shown) hide() else show()
                1 -> network.moveTo(address.takeIf { network.address == null })
                else -> covered = !covered
            }
        }

        /** The match may not go on on this host now. Once it is over, nothing holds up its result (17.6). */
        val held: Boolean
            get() = game.engine?.gameState == GameState.PLAYING &&
                (!shown || !clear || network.address == null || play.pauses.isNotEmpty())

        /** The person touches whatever this screen offers, if there is anything to touch. */
        fun touch() {
            if (shown && clear) act()
        }

        fun endInterruptions() {
            covered = false
            if (!shown) show()
            if (network.address == null) network.moveTo(address)
        }

        fun observe() {
            val now = state
            val current = listOf(
                now.turnConsumptionAnimation?.let { "health ${it.id}" },
                now.eatAnimation?.let { "meal ${it.id}" },
                now.captureAnimation?.let { "capture ${it.event.id}" },
                now.playState.diceRouletteResult?.let { "dice ${now.diceRouletteEventId} lands on $it" },
            )
            current.forEachIndexed { index, value ->
                if (value != null && value != playing.getOrNull(index)) played += value
            }
            playing = current
            if (now.playState.diceRouletteResult == null) landed = null
        }

        /** What the screen does without anyone touching it. True if that changed what it shows. */
        fun screen(): Boolean {
            val before = state
            observe()
            clear = before.isGameStarted && !covered
            vm.setCpuPlayScreenClear(clear)
            if (auto && shown && !covered) finishPlayback()
            observe()
            return state != before
        }

        /** The playback on screen comes to its end and reports it. */
        fun finishPlayback() {
            val now = state
            if (!now.isGameStarted) return
            val consumption = now.turnConsumptionAnimation
            val eat = now.eatAnimation
            val capture = now.captureAnimation
            val face = now.playState.diceRouletteResult
            when {
                consumption != null -> vm.finishTurnConsumptionAnimation(consumption.id)
                eat != null -> vm.finishEatAnimation(eat.id)
                capture != null -> vm.finishCaptureAnimation(capture.event.id)
                face != null && face != landed -> {
                    landed = face
                    vm.finishDiceRoulette()
                }
            }
        }

        /** The person at this phone does the first thing the screen offers. False if it offers nothing. */
        fun act(): Boolean {
            val now = state
            val dice = now.playState
            when {
                dice.diceRouletteActive && dice.diceRouletteResult == null ->
                    if (dice.diceRouletteEscapeRolls.isEmpty()) vm.finishDiceRoulette() else vm.stopDiceRoulette()
                now.showDigControls -> vm.confirmDigPlacement()
                AndroidVisibleAction.CARRY in now.visibleActions -> vm.carry()
                AndroidVisibleAction.EAT in now.visibleActions -> vm.eat()
                AndroidVisibleAction.CAPTURE in now.visibleActions -> vm.capture()
                AndroidVisibleAction.ROB in now.visibleActions -> vm.rob()
                else -> {
                    val cell = now.boardState.cells.firstOrNull { it.highlight != null }
                    when {
                        cell != null -> vm.onCellClicked(cell.position)
                        AndroidVisibleAction.END_TURN in now.visibleActions -> vm.finishTurn()
                        AndroidVisibleAction.SKIP in now.visibleActions -> vm.skip()
                        else -> return false
                    }
                }
            }
            return true
        }

        /** Nothing of this phone is on the network (17.8). */
        fun assertOffTheNetwork() {
            assertFalse(network.listens, "listening")
            assertFalse(network.announces, "announcing")
            assertFalse(network.looksForRooms, "searching")
            assertFalse(network.watches, "watching the network")
            assertEquals(0, network.clients.size, "connections")
        }
    }

    /** Lets the network deliver, the saves end and the screens play until nothing moves any more. Time does not pass. */
    private fun settle() {
        repeat(5_000) {
            wifi.run()
            phones.forEach { it.io?.finish() }
            val moved = phones.map { it.screen() }.any { it }
            if (!moved && wifi.idle && phones.all { it.io?.idle != false }) return
        }
        fail<Unit>("the devices did not come to rest")
    }

    /** Lets [millis] pass on every phone. */
    private fun pass(millis: Long) {
        phones.forEach { it.scheduler.advanceBy(millis) }
        settle()
    }

    private fun enter(guest: Phone) {
        guest.vm.openWifiJoin()
        settle()
        guest.vm.joinWifiRoom(guest.join.rooms.single().key)
        settle()
    }

    /** A room with the host in it and [guests] joined, in the order of their seats. */
    private fun lobby(guests: Int = 1, seats: Int = guests + 1, strategy: CpuStrategy? = null): List<Phone> {
        val host = Phone("192.168.0.10", strategy = strategy)
        host.vm.createWifiRoom()
        if (seats != 2) host.vm.selectWifiPlayerCount(seats)
        return listOf(host) + (1..guests).map { number -> Phone("192.168.0.${10 + number}").also(::enter) }
    }

    /** A started match of the host and one participant. The host has the first turn unless [guestFirst]. */
    private fun match(guestFirst: Boolean = false): Pair<Phone, Phone> {
        val (host, guest) = lobby()
        if (guestFirst) host.vm.selectWifiStartSeat(1)
        host.vm.startWifiGame()
        settle()
        return host to guest
    }

    /** What every device of a match has to show alike once it has come to rest. */
    private fun shown(phone: Phone): List<Any?> = phone.state.let {
        listOf(
            // A roll's face is compared with the playbacks: a device may still show the spin. The event
            // of a capture travels with its result and is no part of the game that is sent or saved.
            it.playState.copy(
                diceRouletteResult = null,
                captureOutcome = it.playState.captureOutcome?.copy(animation = null),
            ),
            it.boardState, it.hungerMarkers, it.logs, it.selectedMovePosition, it.digPreviewPosition,
            it.gameResult, it.lastMessage,
        )
    }

    private fun assertSameDisplay(host: Phone, vararg guests: Phone) {
        val expected = shown(host)
        guests.forEachIndexed { number, guest -> assertSame(expected, shown(guest), "device ${number + 1}") }
    }

    /** Names the part that is not as [expected], and where in it the two long texts part. */
    private fun assertSame(expected: List<Any?>, actual: List<Any?>, what: String) {
        val part = expected.indices.firstOrNull { expected[it] != actual[it] } ?: return
        val (wanted, found) = listOf(expected, actual).map { it[part].toString() }
        val at = wanted.commonPrefixWith(found).length
        val from = maxOf(0, at - 120)
        fun String.near() = "…" + substring(from, minOf(length, at + 240)) + "…"
        fail<Unit>("$what, part $part: ${wanted.near()} expected, but shows ${found.near()}")
    }

    /** The phone of the person whose turn the host shows; null on a CPU's turn. */
    private fun turnOf(all: List<Phone>): Phone? {
        val id = all.first().state.playState.currentPlayer.playerId
        return all.firstOrNull { it.state.wifi.play?.playerId == id }
    }

    /** A roll the host or a CPU made lands on the host at once. The others show the dice spin first (17.5). */
    private fun letDiceLand(all: List<Phone>) {
        while (all.drop(1).any { it.state.cpuRouletteSpinning }) pass(CPU_CAPTURE_STAGE_MILLIS)
    }

    /** Everyone plays on the own phone until [done]. Whenever the devices rest, they show the same. */
    private fun playUntil(all: List<Phone>, done: () -> Boolean) {
        val host = all.first()
        var stalled = 0
        repeat(5_000) {
            settle()
            letDiceLand(all)
            assertSameDisplay(host, *all.drop(1).toTypedArray())
            if (done()) return
            val before = all.map(::shown)
            turnOf(all)?.act()
            settle()
            // A CPU's step, or the spin shown for a roll that another device made.
            if (all.map(::shown) == before) pass(CPU_CAPTURE_STAGE_MILLIS)
            stalled = if (all.map(::shown) == before) stalled + 1 else 0
            assertTrue(stalled < 20, "nobody can go on: ${host.state.playState.currentPlayer}")
        }
        fail<Unit>("the match did not get there")
    }

    /**
     * The player whose turn it is digs the way the rules have it, and has the move still ahead. The
     * arranged games below start from here: every device checks a game it is sent like a save (17.8),
     * so nothing may be left over from the dig and no card may be missing or added.
     */
    private fun dig(host: Phone) {
        val game = host.game
        assertTrue(game.digAt(game.digTargets().first(), Rotation.DEG_0).success)
        assertTrue(game.confirmPendingDig().success)
    }

    /** Puts the mole whose turn it is on a card of [type], ready to capture it. Cards only change places. */
    private fun prepareCapture(host: Phone, type: FoodType) {
        dig(host)
        val engine = requireNotNull(host.game.engine)
        requireNotNull(host.game.currentPlayer).moveTo(SOURCE)
        repeat(FoodCard.createDeck(includeFrog = true).size) {
            if (engine.foodAt(SOURCE)?.type != type) {
                engine.discardFood(requireNotNull(engine.removeFoodAt(SOURCE, 0)))
                engine.replenishFood()
            }
        }
        assertEquals(type, engine.foodAt(SOURCE)?.type)
        engine.advancePhase()
        publish(host)
    }

    /** The player whose turn it is has finished digging and may end the turn. */
    private fun prepareTurnEnd(host: Phone) {
        dig(host)
        publish(host)
        assertTrue(AndroidVisibleAction.END_TURN in requireNotNull(turnOf(phones)).state.visibleActions)
    }

    /** Shows a game the test arranged on every device: any publication of the host does. */
    private fun publish(host: Phone) {
        host.vm.setBoardPiecesTransparent(true)
        settle()
    }

    @Test
    fun `a room is listed with its number and free seats, joined, and shown alike on both devices`() {
        val host = Phone("192.168.0.10")
        val guest = Phone("192.168.0.11")
        host.vm.createWifiRoom()
        guest.vm.openWifiJoin()
        settle()

        val listed = guest.join.rooms.single()
        assertEquals(host.room.roomNumber, listed.roomNumber)
        assertEquals(4, listed.roomNumber.length)
        assertEquals(1, listed.openSeats)
        assertFalse(listed.mine)
        assertEquals("192.168.0.10", host.room.address)
        assertEquals(WifiStartBlocker.OPEN_SEAT, host.room.startBlocker)

        guest.vm.joinWifiRoom(listed.key)
        assertTrue(guest.join.connecting)
        settle()

        assertNull(guest.state.wifi.join)
        assertTrue(host.room.host)
        assertFalse(guest.room.host)
        assertEquals(0, host.room.mySeat)
        assertEquals(1, guest.room.mySeat)
        assertEquals(host.room.seats, guest.room.seats)
        assertEquals(listOf(true, true), host.room.seats.map { it.occupied && it.connected })
        assertNull(host.room.startBlocker)
        assertFalse(guest.room.waitingForHost)
        // What the device returns with is its own file; the match save is not touched (17.7).
        assertNotNull(guest.returns.load())
        assertNull(guest.store.saved)
        // The screen stays on in a room (17.5).
        assertNotNull(host.state.wifi.activity)
        assertNotNull(guest.state.wifi.activity)
    }

    @Test
    fun `nothing is on the network unless Wi-Fi play is used, and everything is released afterwards`() {
        val host = Phone("192.168.0.10")
        val guest = Phone("192.168.0.11")
        host.vm.startNewGame(2)
        settle()
        host.assertOffTheNetwork()
        guest.assertOffTheNetwork()
        host.vm.returnToSetup()
        // Not even the system is asked where the device is (17.1).
        assertEquals(listOf(0, 0), listOf(host, guest).map { it.network.asked })

        host.vm.createWifiRoom()
        guest.vm.openWifiJoin()
        settle()
        assertTrue(host.network.listens && host.network.announces && host.network.watches)
        assertTrue(guest.network.looksForRooms && guest.network.watches)
        assertEquals(0, guest.network.clients.size)

        guest.vm.joinWifiRoom(guest.join.rooms.single().key)
        settle()
        assertFalse(guest.network.looksForRooms)
        assertEquals(1, guest.network.clients.size)

        // A hidden app does not communicate (17.6).
        host.hide()
        guest.hide()
        settle()
        assertFalse(host.network.listens || host.network.announces)
        assertEquals(0, guest.network.clients.size)
        host.show()
        guest.show()
        settle()
        assertTrue(host.network.listens && host.network.announces)
        assertEquals(1, guest.room.mySeat)
        assertFalse(guest.room.waitingForHost)

        host.vm.returnToSetup()
        settle()
        host.assertOffTheNetwork()
        guest.assertOffTheNetwork()

        // Looking for rooms ends with its screen.
        guest.vm.dismissWifiNotice()
        guest.vm.openWifiJoin()
        settle()
        assertTrue(guest.network.looksForRooms)
        guest.vm.closeWifiJoin()
        guest.assertOffTheNetwork()
    }

    @Test
    fun `the host sets up the seats, and is asked before a change takes a participant out`() {
        val (host, first, second) = lobby(guests = 2)
        host.vm.selectWifiMole(1, host.room.seats[0].playerId)
        host.vm.selectWifiNest(2, host.room.seats[0].nestPosition)
        host.vm.selectWifiStartSeat(2)
        host.vm.swapWifiSeats(1, 2)
        settle()
        assertEquals(host.room.seats, first.room.seats)
        assertEquals(host.room.seats, second.room.seats)
        assertEquals(3, host.room.seats.map { it.playerId }.toSet().size)
        assertEquals(3, host.room.seats.map { it.nestPosition }.toSet().size)
        // The seats changed places with their people, and whoever plays first still does.
        assertEquals(2, first.room.mySeat)
        assertEquals(1, second.room.mySeat)
        assertEquals(listOf(false, true, false), host.room.seats.map { it.isStartPlayer })

        host.vm.selectWifiPlayerCount(2)
        assertEquals(listOf(2), host.room.confirmRemoval)
        settle()
        assertEquals(3, first.room.seats.size)
        host.vm.cancelWifiRoomChange()
        assertEquals(emptyList<Int>(), host.room.confirmRemoval)
        assertEquals(3, host.room.seats.size)

        host.vm.selectWifiPlayerCount(2)
        host.vm.confirmWifiRoomChange()
        settle()
        assertEquals(2, host.room.seats.size)
        assertEquals(1, second.room.mySeat)
        assertNull(first.state.wifi.room)
        assertEquals(AndroidWifiNotice.REMOVED, first.state.wifi.notice)
        assertNull(first.returns.load())
        assertFalse(first.state.wifi.canReturn)
        first.assertOffTheNetwork()

        host.vm.selectWifiSeatKind(1, WifiSeatKind.CPU)
        assertEquals(listOf(1), host.room.confirmRemoval)
        assertEquals(WifiSeatKind.PARTICIPANT, host.room.seats[1].kind)
        host.vm.confirmWifiRoomChange()
        settle()
        assertEquals(WifiSeatKind.CPU, host.room.seats[1].kind)
        assertEquals(AndroidWifiNotice.REMOVED, second.state.wifi.notice)
        host.vm.selectWifiCpuDifficulty(1, CpuDifficulty.HARD)
        assertEquals(CpuDifficulty.HARD, host.room.seats[1].cpuDifficulty)

        // A match needs someone at another device (17.3).
        assertEquals(WifiStartBlocker.NO_PARTICIPANT_SEAT, host.room.startBlocker)
        host.vm.startWifiGame()
        assertFalse(host.state.isGameStarted)
    }

    @Test
    fun `before the start a participant leaves or is removed, and a closed room sends everyone back`() {
        val (host, guest) = lobby()
        guest.vm.returnToSetup()
        settle()
        assertNull(guest.state.wifi.room)
        assertNull(guest.state.wifi.notice)
        assertNull(guest.returns.load())
        assertFalse(host.room.seats[1].occupied)
        assertEquals(WifiStartBlocker.OPEN_SEAT, host.room.startBlocker)

        enter(guest)
        host.vm.removeWifiParticipant(1)
        settle()
        assertNull(guest.state.wifi.room)
        assertEquals(AndroidWifiNotice.REMOVED, guest.state.wifi.notice)
        assertNull(guest.returns.load())
        assertFalse(host.room.seats[1].occupied)
        guest.vm.dismissWifiNotice()
        assertNull(guest.state.wifi.notice)

        enter(guest)
        host.vm.returnToSetup()
        settle()
        assertNull(host.state.wifi.room)
        assertNull(guest.state.wifi.room)
        assertEquals(AndroidWifiNotice.CLOSED, guest.state.wifi.notice)
        assertNull(guest.returns.load())
        assertFalse(guest.state.wifi.canReturn)
    }

    @Test
    fun `a seat is kept for a device that is away, and the match cannot start without it`() {
        val (host, guest) = lobby()
        guest.hide()
        settle()
        assertEquals(listOf(true, false), host.room.seats.map { it.connected })
        assertTrue(host.room.seats[1].occupied)
        assertEquals(WifiStartBlocker.PARTICIPANT_DISCONNECTED, host.room.startBlocker)
        host.vm.startWifiGame()
        assertFalse(host.state.isGameStarted)

        guest.show()
        settle()
        assertEquals(1, guest.room.mySeat)
        assertNull(host.room.startBlocker)

        // The other way round the participant waits for the host (17.3).
        host.hide()
        settle()
        assertTrue(guest.room.waitingForHost)
        host.show()
        pass(WIFI_RECONNECT_MILLIS)
        assertFalse(guest.room.waitingForHost)
        assertNull(host.room.startBlocker)

        // A seat the host took away meanwhile is not given back (17.6).
        guest.hide()
        settle()
        host.vm.removeWifiParticipant(1)
        guest.show()
        settle()
        assertNull(guest.state.wifi.room)
        assertEquals(AndroidWifiNotice.NO_SEAT, guest.state.wifi.notice)
        assertNull(guest.returns.load())
        assertFalse(host.room.seats[1].occupied)
    }

    @Test
    fun `the match starts on every device with the same game and is saved by the host alone`() {
        val host = Phone("192.168.0.10")
        val guest = Phone("192.168.0.11")
        // Both phones hold a match of their own.
        listOf(host, guest).forEach {
            it.vm.startNewGame(2)
            it.vm.returnToSetup()
        }
        val own = requireNotNull(guest.store.saved)
        host.vm.createWifiRoom()
        enter(guest)

        // Starting replaces the host's save, so it asks first, as any new game does (17.7).
        host.vm.startWifiGame()
        assertTrue(host.state.persistence.confirmOverwrite)
        assertFalse(host.state.isGameStarted)
        host.vm.cancelOverwrite()
        assertNotNull(host.state.wifi.room)
        host.vm.startWifiGame()
        host.vm.confirmNewGame()
        settle()

        assertTrue(host.state.isGameStarted)
        assertTrue(guest.state.isGameStarted)
        assertNull(host.state.wifi.room)
        assertNull(guest.state.wifi.room)
        assertSameDisplay(host, guest)
        assertEquals(requireNotNull(host.game.engine).players.map { it.id }, listOf(host.play.playerId, guest.play.playerId))
        assertTrue(host.play.host)
        assertFalse(guest.play.host)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertNotNull(host.state.wifi.activity)
        assertNotNull(guest.state.wifi.activity)
        // The host has the first turn: it may act, and the participant watches a person play.
        assertFalse(host.state.otherPersonTurn)
        assertTrue(guest.state.otherPersonTurn)
        assertFalse(guest.state.cpuTurn)
        assertTrue(guest.state.visibleActions.isEmpty())

        val saved = requireNotNull(requireNotNull(host.store.saved).wifi)
        assertEquals(setOf(guest.play.playerId), saved.remoteSecrets.keys)
        assertEquals(requireNotNull(guest.returns.load()).matchId, saved.matchId)
        assertTrue(host.state.persistence.wifi)

        // The participant's own match is neither read nor written, and is there again afterwards (17.7).
        playUntil(listOf(host, guest)) { turnOf(listOf(host, guest)) == guest }
        assertEquals(own, guest.store.saved)
        assertFalse(guest.state.persistence.wifi)
        guest.vm.returnToSetup()
        settle()
        assertEquals(own, guest.store.saved)
        guest.vm.resumeSavedGame()
        assertTrue(guest.state.isGameStarted)
        assertNull(guest.state.wifi.play)
        assertEquals(own.game, guest.store.saved?.game)
    }

    @Test
    fun `closing the room takes the question about the old save with it`() {
        val host = Phone("192.168.0.10")
        host.vm.startNewGame(2)
        host.vm.returnToSetup()
        val own = requireNotNull(host.store.saved)
        host.vm.createWifiRoom()
        enter(Phone("192.168.0.11"))
        host.vm.startWifiGame()
        assertTrue(host.state.persistence.confirmOverwrite)

        host.vm.returnToSetup()
        settle()
        assertFalse(host.state.persistence.confirmOverwrite)
        // An answer that still arrives starts nothing in place of the room's match.
        host.vm.confirmNewGame()
        assertFalse(host.state.isGameStarted)
        assertEquals(own, host.store.saved)
    }

    @Test
    fun `what the participant does is applied by the host and shown on every device`() {
        val (host, guest) = match(guestFirst = true)
        assertTrue(host.state.otherPersonTurn)
        assertFalse(guest.state.otherPersonTurn)

        // Nobody plays for the person at the other device (17.4).
        val untouched = host.state
        host.vm.onCellClicked(requireNotNull(host.state.boardState.cells.first { it.highlight != null }).position)
        host.vm.skip()
        host.vm.finishTurn()
        assertEquals(untouched, host.state)

        val saves = host.store.saves
        assertTrue(guest.act())
        // Nothing changes on the participant's own device before the host has confirmed it.
        assertNull(guest.state.digPreviewPosition)
        settle()
        assertNotNull(host.state.digPreviewPosition)
        assertSameDisplay(host, guest)
        assertEquals(saves + 1, host.store.saves)
        assertTrue(guest.state.showDigControls)
        assertFalse(host.state.showDigControls)

        playUntil(listOf(host, guest)) { turnOf(listOf(host, guest)) == host }
        assertEquals(host.played, guest.played)
        assertTrue(host.played.any { it.startsWith("health") })
        assertFalse(host.state.otherPersonTurn)
        assertTrue(guest.state.otherPersonTurn)
    }

    @Test
    fun `a refusal by the rules is shown on the device that asked and nowhere else`() {
        val (host, guest) = match(guestFirst = true)
        val before = host.state
        val saves = host.store.saves

        guest.vm.onCellClicked(SURFACE)
        settle()
        val refusal = requireNotNull(guest.state.lastMessage)
        assertNotEquals(before.lastMessage, refusal)
        assertEquals(before.copy(wifi = host.state.wifi), host.state)
        assertEquals(saves, host.store.saves)

        // It goes with the next thing that is shown.
        guest.act()
        settle()
        assertSameDisplay(host, guest)
        assertNotEquals(refusal, guest.state.lastMessage)

        // The host's own refusals stay on the host as well.
        playUntil(listOf(host, guest)) { turnOf(listOf(host, guest)) == host }
        val shownToGuest = guest.state.lastMessage
        val savesBefore = host.store.saves
        host.vm.onCellClicked(SURFACE)
        settle()
        assertNotEquals(shownToGuest, host.state.lastMessage)
        assertEquals(shownToGuest, guest.state.lastMessage)
        assertEquals(savesBefore, host.store.saves)

        // Nor do they get into the save, from which a reopened room would send them to everyone (17.7).
        host.vm.setBoardPiecesTransparent(true)
        settle()
        assertEquals(savesBefore + 1, host.store.saves)
        assertEquals(shownToGuest, requireNotNull(host.store.saved).lastMessage)
        assertEquals(shownToGuest, guest.state.lastMessage)
    }

    @Test
    fun `a capture plays once on every device, and a roll spins elsewhere only after it is confirmed`() {
        val (host, roller, watcher) = lobby(guests = 2)
        host.vm.selectWifiStartSeat(1)
        host.vm.startWifiGame()
        settle()
        prepareCapture(host, FoodType.EARTHWORM)
        val all = listOf(host, roller, watcher)

        roller.vm.capture()
        settle()
        // The card is shown everywhere; nothing spins where nobody rolls (17.5).
        all.forEach {
            assertTrue(it.state.playState.diceRouletteActive)
            assertNull(it.state.playState.diceRouletteResult)
            assertFalse(it.state.cpuRouletteSpinning)
        }
        listOf(host, watcher).forEach { other ->
            assertTrue(other.state.otherPersonTurn)
            // Only the person whose turn it is stops the dice.
            other.vm.stopDiceRoulette()
            other.vm.finishDiceRoulette()
        }
        settle()
        assertNull(host.game.pendingCaptureRoll?.roll)

        roller.vm.stopDiceRoulette()
        settle()
        // The roller sees its roll land. The others see the dice spin first, with the face still hidden.
        assertEquals(6, roller.state.playState.diceRouletteResult)
        listOf(host, watcher).forEach { other ->
            assertTrue(other.state.cpuRouletteSpinning)
            assertNull(other.state.playState.diceRouletteResult)
        }
        assertNull(host.state.captureAnimation)

        pass(CPU_CAPTURE_STAGE_MILLIS)
        all.forEach {
            assertFalse(it.state.cpuRouletteSpinning)
            assertNull(it.state.captureAnimation)
            assertEquals(1, it.played.count { entry -> entry.startsWith("dice") }, it.played.toString())
            assertEquals(1, it.played.count { entry -> entry.startsWith("capture") }, it.played.toString())
        }
        assertSameDisplay(host, roller, watcher)
        assertEquals(listOf(AndroidVisibleAction.EAT, AndroidVisibleAction.CARRY), roller.state.visibleActions)
        assertTrue(host.state.visibleActions.isEmpty())

        roller.vm.eat()
        settle()
        all.forEach {
            assertEquals(1, it.played.count { entry -> entry.startsWith("meal") }, it.played.toString())
            assertEquals(1, it.played.count { entry -> entry.startsWith("health") }, it.played.toString())
        }
        assertEquals(host.played, roller.played)
        assertEquals(host.played, watcher.played)
        assertSameDisplay(host, roller, watcher)
        assertNotEquals(roller.play.playerId, host.state.playState.currentPlayer.playerId)
    }

    @Test
    fun `a device that comes back during a roll sees where it landed, without the spin`() {
        val (host, roller, watcher) = lobby(guests = 2)
        host.vm.selectWifiStartSeat(1)
        host.vm.startWifiGame()
        settle()
        prepareCapture(host, FoodType.EARTHWORM)
        roller.vm.capture()
        settle()
        roller.vm.stopDiceRoulette()
        settle()
        assertTrue(watcher.state.cpuRouletteSpinning)

        watcher.hide()
        settle()
        watcher.show()
        settle()
        assertFalse(watcher.state.cpuRouletteSpinning)
        assertEquals(6, watcher.state.playState.diceRouletteResult)

        pass(CPU_CAPTURE_STAGE_MILLIS)
        listOf(host, roller, watcher).forEach {
            assertEquals(1, it.played.count { entry -> entry.startsWith("dice") }, it.played.toString())
            assertEquals(1, it.played.count { entry -> entry.startsWith("capture") }, it.played.toString())
        }
        assertSameDisplay(host, roller, watcher)
        assertEquals(listOf(AndroidVisibleAction.EAT, AndroidVisibleAction.CARRY), roller.state.visibleActions)
    }

    @Test
    fun `a device that comes back to a roll it has already seen land goes on with the match`() {
        val (host, roller, watcher) = lobby(guests = 2)
        host.vm.selectWifiStartSeat(1)
        host.vm.startWifiGame()
        settle()
        prepareCapture(host, FoodType.EARTHWORM)
        roller.vm.capture()
        settle()
        roller.vm.stopDiceRoulette()
        settle()
        // The roller's dice have landed and have said so. The host still shows them spinning.
        assertEquals(6, roller.state.playState.diceRouletteResult)
        assertTrue(host.state.cpuRouletteSpinning)

        // Everyone loses the host for a moment and comes back to the same roll. No screen that has
        // shown it land reports that a second time (17.6).
        host.hide()
        settle()
        host.show()
        pass(WIFI_RECONNECT_MILLIS)
        pass(CPU_CAPTURE_STAGE_MILLIS)

        listOf(host, roller, watcher).forEach {
            assertEquals(1, it.played.count { entry -> entry.startsWith("dice") }, it.played.toString())
            assertEquals(1, it.played.count { entry -> entry.startsWith("capture") }, it.played.toString())
        }
        assertSameDisplay(host, roller, watcher)
        assertEquals(listOf(AndroidVisibleAction.EAT, AndroidVisibleAction.CARRY), roller.state.visibleActions)
    }

    @Test
    fun `the finished turn stays on every screen while its loss of health is shown`() {
        val (host, guest) = match()
        prepareTurnEnd(host)
        val turn = shown(host)
        listOf(host, guest).forEach { it.auto = false }

        host.vm.finishTurn()
        settle()
        val event = requireNotNull(host.state.turnConsumptionAnimation)
        assertEquals(event, guest.state.turnConsumptionAnimation)
        // Both still show the turn that ended, not the next player's.
        assertEquals(turn, shown(host))
        assertSameDisplay(host, guest)
        assertEquals(host.play.playerId, guest.state.playState.currentPlayer.playerId)

        // The next player cannot act before the playback is over on the own device: nothing is sent.
        guest.act()
        host.auto = true
        settle()
        assertNull(host.state.turnConsumptionAnimation)
        assertEquals(event, guest.state.turnConsumptionAnimation)
        assertNull(host.game.pendingDigPlacement)

        guest.auto = true
        settle()
        assertNull(guest.state.turnConsumptionAnimation)
        assertSameDisplay(host, guest)
        assertEquals(guest.play.playerId, host.state.playState.currentPlayer.playerId)
        assertTrue(guest.act())
        settle()
        assertNotNull(host.game.pendingDigPlacement)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `an operation waits until the host has finished its own playback`() {
        val (host, guest) = match()
        prepareTurnEnd(host)
        host.auto = false
        host.vm.finishTurn()
        settle()
        val event = requireNotNull(host.state.turnConsumptionAnimation)
        // The participant's screen is done, and its turn has come.
        assertNull(guest.state.turnConsumptionAnimation)
        assertFalse(guest.state.otherPersonTurn)

        assertTrue(guest.act())
        settle()
        assertEquals(event, host.state.turnConsumptionAnimation)
        assertNull(host.game.pendingDigPlacement)
        assertNull(guest.state.digPreviewPosition)

        host.auto = true
        settle()
        assertNull(host.state.turnConsumptionAnimation)
        assertNotNull(host.game.pendingDigPlacement)
        assertNotNull(guest.state.digPreviewPosition)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `a game that fails the checks is not shown, and the device leaves the match with the reason`() {
        val (host, guest) = match()
        // Behind the rules' back: one card more than the game has.
        requireNotNull(host.game.engine).placeFoodAt(SOURCE, FoodCard.createDummyCards(FoodType.EARTHWORM).first())
        publish(host)

        assertFalse(guest.state.isGameStarted)
        assertEquals(AndroidWifiNotice.INVALID, guest.state.wifi.notice)
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)
        // The device does not go back by itself to a host that sent it this (17.8).
        pass(WIFI_RECONNECT_MILLIS)
        guest.assertOffTheNetwork()
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)
        // Its seat is kept: the user may try again, or delete what the device returns with.
        assertTrue(guest.state.wifi.canReturn)
    }

    @Test
    fun `whoever sends something unreadable is cut off, and the device does not come back by itself`() {
        val (host, guest) = match()
        val seat = guest.play.playerId
        // What only says that a device is still there changes nothing on either side.
        val before = listOf(host.state, guest.state)
        guest.network.clients.single().send(WifiClientMessage.Ping)
        host.network.rooms.single().let { room -> room.send(room.lines.keys.single(), WifiHostMessage.Ping) }
        settle()
        assertEquals(before, listOf(host.state, guest.state))

        guest.network.clients.single().garble()
        settle()
        // The host said why and cut the connection. The seat is waited for like any that is away (17.8).
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)
        assertEquals(listOf(seat), host.play.awayPlayerIds)
        assertFalse(guest.state.isGameStarted)
        assertEquals(AndroidWifiNotice.INVALID, guest.state.wifi.notice)
        pass(WIFI_RECONNECT_MILLIS)
        guest.assertOffTheNetwork()
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)

        // The person at the device can take it back to its seat.
        guest.vm.dismissWifiNotice()
        guest.vm.openWifiJoin(returning = true)
        settle()
        assertEquals(seat, guest.play.playerId)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertSameDisplay(host, guest)

        // The same when it is the host that cannot be read.
        host.network.rooms.single().let { room -> room.garble(room.lines.keys.single()) }
        settle()
        assertFalse(guest.state.isGameStarted)
        assertEquals(AndroidWifiNotice.INVALID, guest.state.wifi.notice)
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)
        pass(WIFI_RECONNECT_MILLIS)
        guest.assertOffTheNetwork()
        assertTrue(guest.state.wifi.canReturn)
    }

    @Test
    fun `the instruction names whose turn it is and the mole of the person at the device`() {
        // 17.5: in words, so that a screen reader says it too.
        val (host, guest, third) = lobby(guests = 2, seats = 4)
        host.vm.selectWifiSeatKind(3, WifiSeatKind.CPU)
        host.vm.selectWifiStartSeat(3)
        host.vm.startWifiGame()
        settle()
        val all = listOf(host, guest, third)
        fun mole(phone: Phone) = MoguraGameController.playerNameForId(phone.play.playerId)
        fun current() = MoguraGameController.playerNameForId(requireNotNull(host.state.playState.currentPlayer.playerId))

        // The CPU has the first turn. Nobody is asked to do anything.
        val cpu = current()
        assertTrue(all.none { mole(it) == cpu })
        for (phone in all) assertEquals("CPUの番（$cpu）。あなたは${mole(phone)}", actionBarInstruction(phone.state))

        playUntil(all) { turnOf(all) == guest }
        // The person whose turn it is reads what a match on one device says, after whose turn it is.
        val alone = actionBarInstruction(guest.state.copy(wifi = AndroidWifiUiState()))
        assertTrue(alone.startsWith("次：") || alone.startsWith("掘れる"), alone)
        assertEquals("自分の番（${mole(guest)}）。$alone", actionBarInstruction(guest.state))
        // Everyone else is not told to do what only that person can do.
        for (phone in listOf(host, third)) {
            val waiting = actionBarInstruction(phone.state)
            assertEquals("他の人の番（${mole(guest)}）。あなたは${mole(phone)}", waiting)
            // A capture another device rolls for is named.
            val rolling = phone.state.copy(playState = phone.state.playState.copy(diceRouletteActive = true))
            assertEquals("$waiting。捕獲判定中", actionBarInstruction(rolling))
            // What is played back is seen, and gets no words that would move the board: 26 fit beside it.
            val eating = phone.state.copy(
                eatAnimation = EatAnimationEvent(
                    id = 1, playerId = guest.play.playerId, foodType = FoodType.EARTHWORM,
                    requestedRecovery = 2, actualRecovery = 2, healthBefore = 5, healthAfter = 7,
                ),
            )
            assertEquals(waiting, actionBarInstruction(eating))
            assertTrue(actionBarInstruction(rolling).length <= 26)
        }
        // Outside Wi-Fi play nothing is added.
        assertFalse("の番（" in alone)

        // A stopped CPU is the host's to deal with, and says so there (17.6).
        val stopped = host.state.copy(cpuTurn = true, otherPersonTurn = false, cpuFault = AndroidCpuFault.NO_PROGRESS)
        assertEquals(
            "CPUの番（${mole(guest)}）。あなたは${mole(host)}。" + cpuFaultInstruction(),
            actionBarInstruction(stopped),
        )

        playUntil(all) { host.state.gameResult != null }
        assertEquals(wifiResultInstruction(host = true), actionBarInstruction(host.state))
        assertEquals(wifiResultInstruction(host = false), actionBarInstruction(guest.state))
    }

    @Test
    fun `play waits while a participant is away and goes on when the same device is back in its seat`() {
        val (host, guest) = match()
        val seat = guest.play.playerId
        guest.hide()
        settle()
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)
        assertEquals(listOf(seat), host.play.awayPlayerIds)

        // Nothing goes on, on the host's own turn either (17.6).
        val waiting = host.state
        assertTrue(host.act())
        settle()
        assertEquals(waiting, host.state)

        guest.show()
        settle()
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertEquals(seat, guest.play.playerId)
        assertSameDisplay(host, guest)
        assertTrue(host.act())
        settle()
        assertNotEquals(waiting.digPreviewPosition, host.state.digPreviewPosition)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `a playback that ends during a pause is taken once play goes on`() {
        val (host, guest) = match()
        prepareTurnEnd(host)
        listOf(host, guest).forEach { it.auto = false }
        host.vm.finishTurn()
        settle()
        val event = requireNotNull(host.state.turnConsumptionAnimation)
        assertEquals(event, guest.state.turnConsumptionAnimation)

        guest.hide()
        settle()
        host.vm.finishTurnConsumptionAnimation(event.id)
        host.vm.finishTurnConsumptionAnimation(event.id)
        assertEquals(event, host.state.turnConsumptionAnimation)

        guest.show()
        settle()
        assertNull(host.state.turnConsumptionAnimation)
        assertEquals(guest.play.playerId, host.state.playState.currentPlayer.playerId)
        // The device that was away shows the latest state. What it was playing back is over,
        // and what it missed is not played back (17.6).
        assertNull(guest.state.turnConsumptionAnimation)
        assertSameDisplay(host, guest)
        assertEquals(1, guest.played.size, guest.played.toString())
    }

    @Test
    fun `a turn that ends by itself stays on every screen as it was when it ended`() {
        val (host, guest) = match(guestFirst = true)
        assertTrue(guest.act())
        settle()
        val chosen = shown(host)
        listOf(host, guest).forEach { it.auto = false }

        // As it is turned up, the tile next to the nest leaves nowhere to move to: the dig ends the turn.
        guest.vm.confirmDigPlacement()
        settle()
        val event = requireNotNull(host.state.turnConsumptionAnimation) { "the dig left somewhere to move to" }
        assertEquals(event, guest.state.turnConsumptionAnimation)
        // Every screen shows the tile as it was placed: a state no device was sent on its own.
        assertNotEquals(chosen, shown(host))
        assertEquals(guest.play.playerId, host.state.playState.currentPlayer.playerId)
        assertSameDisplay(host, guest)

        listOf(host, guest).forEach { it.auto = true }
        settle()
        assertEquals(host.play.playerId, host.state.playState.currentPlayer.playerId)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `the host's open screens and a failed save hold play on every device`() {
        val (host, guest) = match(guestFirst = true)
        host.covered = true
        settle()
        assertEquals(listOf(AndroidWifiPause.HOST_SCREEN), guest.play.pauses)
        // The host looks at its own screen; nothing more is said there (17.6).
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        val waiting = shown(guest)
        guest.act()
        settle()
        assertEquals(waiting, shown(guest))
        assertNull(host.game.pendingDigPlacement)

        host.covered = false
        settle()
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)

        host.store.fail = true
        guest.act()
        settle()
        assertTrue(host.state.persistence.saveFailed)
        assertEquals(listOf(AndroidWifiPause.HOST_SAVE), guest.play.pauses)
        // Nothing is shown anywhere before it is saved (17.4).
        assertNull(host.state.digPreviewPosition)
        assertNull(guest.state.digPreviewPosition)
        // Only the retry is left to the host.
        host.vm.returnToSetup()
        assertTrue(host.state.isGameStarted)
        assertTrue(host.network.listens)

        host.store.fail = false
        host.vm.retrySave()
        settle()
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertNotNull(guest.state.digPreviewPosition)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `a participant looking at the rules or the history sees the latest state afterwards, without playback`() {
        val (host, guest) = match()
        prepareTurnEnd(host)
        guest.covered = true
        settle()
        // The host is not held up by a participant's own screens (17.5).
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        val played = guest.played.toList()

        host.vm.finishTurn()
        settle()
        assertEquals(guest.play.playerId, host.state.playState.currentPlayer.playerId)
        guest.covered = false
        settle()
        assertEquals(played, guest.played)
        assertSameDisplay(host, guest)
        assertFalse(guest.state.otherPersonTurn)
        assertTrue(guest.act())
        settle()
        assertNotNull(host.state.digPreviewPosition)
    }

    @Test
    fun `what arrived before the host went out of reach is shown when the rules are closed, the end of the match too`() {
        val (host, guest) = match()
        // The host's mole has one more turn in it, and with two players that ends the match.
        repeat(6) { requireNotNull(host.game.currentPlayer).reduceHealth(isOnSurface = true) }
        prepareTurnEnd(host)
        guest.covered = true
        settle()

        host.vm.finishTurn()
        settle()
        val result = requireNotNull(host.state.gameResult)
        assertNull(guest.state.gameResult)

        // The host's app is put away without a word, and the participant's device tries it in vain (17.6).
        host.hide()
        settle()
        pass(WIFI_RECONNECT_MILLIS)
        guest.covered = false
        settle()

        assertEquals(result, guest.state.gameResult)
        // The match is over on this device as well: nothing is tried or kept any longer (17.7).
        assertNull(guest.returns.load())
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        pass(WIFI_RECONNECT_MILLIS)
        assertEquals(0, guest.network.clients.size)
        guest.vm.returnToSetup()
        assertFalse(guest.state.wifi.canReturn)
        guest.assertOffTheNetwork()
    }

    @Test
    fun `the screen is kept on by what is done and shown, not by a device that keeps trying`() {
        // 17.5: ten minutes from the last operation or result. The screen counts them from each change.
        val (host, guest) = match()
        val all = listOf(host, guest)
        val started = all.map { requireNotNull(it.state.wifi.activity) }
        playUntil(all) { turnOf(all) == guest }
        // What the host did on its own turn was shown on both devices.
        all.forEachIndexed { index, phone -> assertNotEquals(started[index], phone.state.wifi.activity) }

        host.hide()
        settle()
        val waiting = guest.state.wifi.activity
        repeat(3) { pass(WIFI_RECONNECT_MILLIS) }
        assertEquals(listOf(AndroidWifiPause.HOST_AWAY), guest.play.pauses)
        assertEquals(waiting, guest.state.wifi.activity)

        host.show()
        pass(WIFI_RECONNECT_MILLIS)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertNotEquals(waiting, guest.state.wifi.activity)
    }

    @Test
    fun `a room that moves to another address shows it and is found there`() {
        // 17.2.
        val host = Phone("192.168.0.10")
        host.vm.createWifiRoom()
        val guest = Phone("192.168.0.11")
        guest.vm.openWifiJoin()
        settle()
        val first = guest.join.rooms.single().key
        assertEquals("192.168.0.10", host.room.address)

        host.network.moveTo("192.168.0.30")
        settle()
        assertEquals("192.168.0.30", host.room.address)
        val moved = guest.join.rooms.single().key
        assertNotEquals(first, moved)
        guest.vm.joinWifiRoom(moved)
        settle()
        assertEquals(1, guest.room.mySeat)
        assertNull(host.room.startBlocker)
    }

    @Test
    fun `a match that moves to another address is listed once and returned to, though its old name lingers`() {
        // 17.2, 17.6: a phone that changes its Wi-Fi network cannot take back what it announced on the one before.
        val (host, guest) = match()
        val seat = guest.play.playerId
        guest.vm.returnToSetup()
        settle()
        host.network.leavesNames = true
        host.network.moveTo("192.168.0.30")
        settle()

        guest.vm.openWifiJoin()
        settle()
        assertEquals("192.168.0.30", guest.join.rooms.single().key)
        guest.vm.closeWifiJoin()

        // The old name is found first, and nobody answers there.
        guest.vm.openWifiJoin(returning = true)
        settle()
        assertEquals(seat, guest.play.playerId)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertSameDisplay(host, guest)

        // Nor does anybody answer while the host is away: each announcement is tried once, not for ever.
        guest.vm.returnToSetup()
        settle()
        host.network.moveTo(null)
        settle()
        guest.vm.openWifiJoin(returning = true)
        settle()
        assertEquals(AndroidWifiJoinFailure.UNREACHABLE, guest.join.failure)
        assertFalse(guest.join.connecting)
        assertTrue(guest.join.automatic)
        assertTrue(guest.join.rooms.single().mine)

        // The host is back where it was, and announces its room anew.
        host.network.moveTo("192.168.0.30")
        settle()
        assertEquals(seat, guest.play.playerId)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `the way back is tried again once the device itself has another place on the network`() {
        val (host, guest) = match()
        val seat = guest.play.playerId
        // The host is there all the time and announces nothing new.
        fun askForSeat() {
            guest.vm.returnToSetup()
            settle()
            guest.vm.openWifiJoin(returning = true)
            repeat(20) { if (!guest.join.connecting) wifi.step() }
            assertTrue(guest.join.connecting)
        }

        // The device's own Wi-Fi drops while it asks for its seat.
        askForSeat()
        guest.network.moveTo(null)
        settle()
        assertTrue(guest.join.offline)
        assertFalse(guest.join.connecting)
        guest.network.moveTo("192.168.0.11")
        settle()
        assertEquals(seat, guest.play.playerId)
        assertSameDisplay(host, guest)

        // The host cannot be reached from here. From the router's other network it can, without a gap between the two.
        askForSeat()
        guest.network.clients.single().fail()
        settle()
        assertEquals(AndroidWifiJoinFailure.UNREACHABLE, guest.join.failure)
        assertTrue("選ぶと" in requireNotNull(wifiJoinStatusText(guest.join)))
        guest.network.moveTo("192.168.0.12")
        settle()
        assertEquals(seat, guest.play.playerId)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `whoever agrees to give up the match is not taken back into it`() {
        // 17.7.
        val (host, guest) = match()
        val seat = guest.play.playerId
        guest.vm.returnToSetup()
        host.hide()
        settle()
        val other = Phone("192.168.0.20")
        other.vm.createWifiRoom()
        guest.vm.openWifiJoin(returning = true)
        settle()
        guest.vm.joinWifiRoom(guest.join.rooms.single().key)
        settle()
        assertTrue(guest.join.confirmOtherMatch)

        // Behind the question the other room closes and the match turns up.
        other.vm.returnToSetup()
        host.show()
        settle()
        guest.vm.confirmWifiOtherMatch()
        settle()
        assertEquals(AndroidWifiJoinFailure.UNREACHABLE, guest.join.failure)
        assertFalse(guest.join.automatic)
        // The seat is still this device's, for as long as no other room has given it one.
        guest.vm.joinWifiRoom(guest.join.rooms.single { it.mine }.key)
        settle()
        assertEquals(seat, guest.play.playerId)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `the way back never asks to join the room that is now where the match was`() {
        // 17.7: whoever agrees to that gives up the seat, and nobody else can take it.
        val (host, guest) = match()
        val seat = guest.play.playerId
        guest.vm.returnToSetup()
        settle()
        host.network.leavesNames = true
        host.hide()
        settle()
        val other = Phone("192.168.0.10")

        // The match is still announced where the other phone opens a room.
        guest.vm.openWifiJoin(returning = true)
        other.vm.createWifiRoom()
        settle()
        assertEquals("192.168.0.10", other.room.address)
        assertEquals(AndroidWifiJoinFailure.UNREACHABLE, guest.join.failure)
        assertFalse(guest.join.confirmOtherMatch)
        assertFalse(other.room.seats[1].occupied)

        // Who picks the other room is asked. The match that turns up behind the question is entered after a no.
        guest.vm.joinWifiRoom(guest.join.rooms.single { !it.mine }.key)
        settle()
        assertTrue(guest.join.confirmOtherMatch)
        host.network.moveTo("192.168.0.30")
        host.show()
        settle()
        assertTrue(guest.join.confirmOtherMatch)
        guest.vm.cancelWifiOtherMatch()
        settle()
        assertEquals(seat, guest.play.playerId)
        assertSameDisplay(host, guest)
        assertFalse(other.room.seats[1].occupied)
    }

    @Test
    fun `a device without a seat does not keep the host's screen on, whatever it sends`() {
        // 17.5: ten minutes from the last operation or result.
        val (host) = match()
        val quiet = requireNotNull(host.state.wifi.activity)
        val heard = mutableListOf<WifiHostMessage>()
        lateinit var line: WifiClientTransport
        line = wifi.device("192.168.0.30").connect(
            requireNotNull(parseWifiEndpoint(requireNotNull(host.play.address))),
            object : WifiClientEvents {
                override fun onMessage(message: WifiHostMessage) {
                    heard += message
                    if (message is WifiHostMessage.Hello) line.send(WifiClientMessage.Operation(1, 0, WifiOperation.FinishTurn))
                }

                override fun onInvalid() = Unit
                override fun onDisconnected() = Unit
            },
        )
        settle()
        assertEquals(WifiHostMessage.Bye(WifiEndReason.INVALID), heard.last())
        assertEquals(quiet, host.state.wifi.activity)
    }

    @Test
    fun `a device that loses Wi-Fi while it looks for rooms is told so, and finds them again`() {
        // 17.2.
        Phone("192.168.0.10").vm.createWifiRoom()
        val guest = Phone("192.168.0.11")
        guest.vm.openWifiJoin()
        settle()
        val listed = guest.join.rooms.single()
        assertFalse(guest.join.offline)

        guest.network.moveTo(null)
        settle()
        assertTrue(guest.join.offline)
        assertEquals(emptyList<AndroidWifiFoundRoomUiState>(), guest.join.rooms)
        assertFalse(guest.network.looksForRooms)

        guest.network.moveTo("192.168.0.12")
        settle()
        assertFalse(guest.join.offline)
        assertEquals(listed, guest.join.rooms.single())
    }

    @Test
    fun `a host that is hidden or off the network is waited for and found again`() {
        val (host, guest) = match()
        host.hide()
        settle()
        assertEquals(listOf(AndroidWifiPause.HOST_AWAY), guest.play.pauses)
        assertFalse(host.network.listens)

        host.show()
        settle()
        // The host waits for the participant in turn, who tries again by itself (17.6).
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)
        pass(WIFI_RECONNECT_MILLIS)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertSameDisplay(host, guest)

        guest.network.moveTo(null)
        settle()
        assertEquals(listOf(AndroidWifiPause.OFFLINE), guest.play.pauses)
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)
        guest.network.moveTo("192.168.0.11")
        pass(WIFI_RECONNECT_MILLIS)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)

        host.network.moveTo(null)
        // Off the network the host applies nothing, even before it knows which connections are gone (17.6).
        val offline = host.state
        assertTrue(host.act())
        assertEquals(offline, host.state)
        settle()
        assertEquals(listOf(AndroidWifiPause.OFFLINE), host.play.pauses)
        assertEquals(listOf(AndroidWifiPause.HOST_AWAY), guest.play.pauses)
        host.network.moveTo("192.168.0.10")
        pass(WIFI_RECONNECT_MILLIS)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertTrue(host.act())
        settle()
        assertSameDisplay(host, guest)
    }

    @Test
    fun `the host resumes its saved match, and it goes on once everyone is back`() {
        val (host, guest) = match()
        playUntil(listOf(host, guest)) { turnOf(listOf(host, guest)) == guest }
        val seat = guest.play.playerId
        val position = shown(host)

        host.vm.returnToSetup()
        settle()
        // The room is closed, the save and the seat are kept (17.6, 17.7).
        assertFalse(guest.state.isGameStarted)
        assertEquals(AndroidWifiNotice.CLOSED, guest.state.wifi.notice)
        assertTrue(guest.state.wifi.canReturn)
        host.assertOffTheNetwork()
        guest.assertOffTheNetwork()
        guest.vm.dismissWifiNotice()

        // Without Wi-Fi the match cannot go on.
        phones -= host
        val offline = Phone(null, store = host.store)
        assertTrue(offline.state.persistence.wifi)
        offline.vm.resumeSavedGame()
        assertFalse(offline.state.isGameStarted)
        assertEquals(AndroidWifiNotice.OFFLINE, offline.state.wifi.notice)
        phones -= offline

        val again = Phone("192.168.0.10", store = host.store)
        again.vm.resumeSavedGame()
        settle()
        assertTrue(again.state.isGameStarted)
        assertEquals(position, shown(again))
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), again.play.pauses)
        assertEquals(listOf(seat), again.play.awayPlayerIds)
        assertTrue(again.network.listens)
        // What a device types in when its list does not find the match (17.6), wherever the host is now (17.2).
        assertEquals("192.168.0.10", again.play.address)
        again.network.moveTo("192.168.0.20")
        settle()
        assertEquals("192.168.0.20", again.play.address)

        // The match is listed for the device that belongs to it, and for nobody else.
        val stranger = Phone("192.168.0.12")
        stranger.vm.openWifiJoin()
        guest.vm.openWifiJoin()
        settle()
        assertEquals(emptyList<AndroidWifiFoundRoomUiState>(), stranger.join.rooms)
        assertTrue(guest.join.rooms.single().mine)
        stranger.vm.joinWifiAddress(requireNotNull(again.play.address))
        settle()
        assertEquals(AndroidWifiJoinFailure.IN_GAME, stranger.join.failure)
        guest.vm.closeWifiJoin()

        guest.vm.openWifiJoin(returning = true)
        settle()
        assertTrue(guest.state.isGameStarted)
        assertEquals(seat, guest.play.playerId)
        // A participant's device has no address to show: nobody connects to it.
        assertNull(guest.play.address)
        assertEquals(emptyList<AndroidWifiPause>(), again.play.pauses)
        assertSameDisplay(again, guest)
        assertTrue(guest.act())
        settle()
        assertNotEquals(position, shown(again))
        assertSameDisplay(again, guest)
    }

    @Test
    fun `nobody waits for the device of a player who is out, after the match is resumed either`() {
        // 17.6, 17.7.
        val (host, guest, third) = lobby(guests = 2)
        host.vm.selectWifiStartSeat(1)
        host.vm.startWifiGame()
        settle()
        val waited = third.play.playerId
        // The mole of the first participant has one more turn in it. With three players the match goes on.
        repeat(6) { requireNotNull(host.game.currentPlayer).reduceHealth(isOnSurface = true) }
        publish(host)
        playUntil(listOf(host, guest, third)) { host.state.playState.currentPlayer.playerId != guest.play.playerId }
        assertNull(host.state.gameResult)
        assertEquals(0, requireNotNull(host.game.engine).players.single { it.id == guest.play.playerId }.health)
        assertEquals(waited, host.state.playState.currentPlayer.playerId)

        guest.hide()
        settle()
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), third.play.pauses)
        val before = shown(host)
        assertTrue(third.act())
        settle()
        assertNotEquals(before, shown(host))
        assertSameDisplay(host, third)
        // Whoever is out may come back and watch.
        guest.show()
        settle()
        assertSameDisplay(host, guest)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)

        host.vm.returnToSetup()
        settle()
        phones -= host
        val again = Phone("192.168.0.10", store = host.store)
        again.vm.resumeSavedGame()
        settle()
        assertEquals(listOf(waited), again.play.awayPlayerIds)
        third.vm.dismissWifiNotice()
        third.vm.openWifiJoin(returning = true)
        settle()
        assertEquals(emptyList<AndroidWifiPause>(), again.play.pauses)
        assertSameDisplay(again, third)
    }

    @Test
    fun `a device whose host has moved leaves the room that is there now alone, and finds its match in the list`() {
        // 17.6.
        val (host, guest) = match()
        val seat = guest.play.playerId
        host.network.moveTo("192.168.0.30")
        settle()
        val stranger = Phone("192.168.0.10")
        stranger.vm.createWifiRoom()
        settle()
        assertEquals("192.168.0.10", stranger.room.address)
        repeat(3) { pass(WIFI_RECONNECT_MILLIS) }
        assertEquals(listOf(AndroidWifiPause.HOST_AWAY), guest.play.pauses)
        assertEquals("192.168.0.30", host.play.address)

        guest.vm.returnToSetup()
        settle()
        guest.vm.openWifiJoin(returning = true)
        settle()
        assertEquals(seat, guest.play.playerId)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertSameDisplay(host, guest)
        assertFalse(stranger.room.seats[1].occupied)
    }

    @Test
    fun `a match that cannot be saved begins nowhere until it is`() {
        // 17.4, 17.7.
        val (host, guest) = lobby()
        host.store.fail = true
        host.vm.startWifiGame()
        settle()
        assertTrue(host.state.persistence.saveFailed)
        assertFalse(guest.state.isGameStarted)
        assertTrue(guest.room.waitingForHost)

        host.store.fail = false
        host.vm.retrySave()
        settle()
        assertTrue(host.state.isGameStarted && guest.state.isGameStarted)
        assertNotNull(host.store.saved?.wifi)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertSameDisplay(host, guest)
        assertTrue(host.act())
        settle()
        assertSameDisplay(host, guest)
    }

    @Test
    fun `each device sees through the pieces by itself`() {
        // 17.5.
        val (host, guest) = match()
        guest.vm.setBoardPiecesTransparent(true)
        settle()
        assertTrue(guest.state.boardPiecesTransparent)
        assertFalse(host.state.boardPiecesTransparent)
        // It stays that way when the next result comes, whatever the host does with its own.
        assertTrue(host.act())
        settle()
        assertTrue(guest.state.boardPiecesTransparent)
        host.vm.setBoardPiecesTransparent(true)
        guest.vm.setBoardPiecesTransparent(false)
        settle()
        assertTrue(host.state.boardPiecesTransparent)
        assertFalse(guest.state.boardPiecesTransparent)
        assertSameDisplay(host, guest)
    }

    @Test
    fun `a participant who leaves a running match keeps the seat and can come back to it`() {
        val (host, guest) = match()
        val seat = guest.play.playerId
        guest.vm.returnToSetup()
        settle()
        assertFalse(guest.state.isGameStarted)
        assertTrue(guest.state.wifi.canReturn)
        assertEquals(listOf(AndroidWifiPause.PARTICIPANT_AWAY), host.play.pauses)

        guest.vm.openWifiJoin(returning = true)
        settle()
        assertEquals(seat, guest.play.playerId)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertSameDisplay(host, guest)

        // The way back is kept in a file of its own, so the app may be closed in between (17.7).
        guest.vm.returnToSetup()
        settle()
        phones -= guest
        val restarted = Phone("192.168.0.11", returns = guest.returns)
        assertTrue(restarted.state.wifi.canReturn)
        restarted.vm.openWifiJoin(returning = true)
        settle()
        assertEquals(seat, restarted.play.playerId)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertSameDisplay(host, restarted)
    }

    @Test
    fun `what a device returns with can be deleted when its room is not found`() {
        val (host, guest) = match()
        host.vm.returnToSetup()
        settle()
        guest.vm.dismissWifiNotice()

        guest.vm.openWifiJoin(returning = true)
        settle()
        assertTrue(guest.join.returning)
        assertEquals(emptyList<AndroidWifiFoundRoomUiState>(), guest.join.rooms)
        assertTrue(guest.join.canForget)
        guest.vm.forgetWifiReturn()
        assertNull(guest.state.wifi.join)
        assertFalse(guest.state.wifi.canReturn)
        assertNull(guest.returns.load())
        guest.assertOffTheNetwork()
    }

    @Test
    fun `joining another room asks before it gives up the match the device could return to`() {
        val (host, guest) = match()
        val kept = requireNotNull(guest.returns.load())
        host.vm.returnToSetup()
        settle()
        guest.vm.dismissWifiNotice()
        val other = Phone("192.168.0.20")
        other.vm.createWifiRoom()

        guest.vm.openWifiJoin()
        settle()
        val listed = guest.join.rooms.single()
        assertFalse(listed.mine)
        val quiet = requireNotNull(other.state.wifi.activity)
        guest.vm.joinWifiRoom(listed.key)
        settle()
        assertTrue(guest.join.confirmOtherMatch)
        assertEquals(WifiStartBlocker.OPEN_SEAT, other.room.startBlocker)
        assertEquals(kept, guest.returns.load())
        // A device that came and went without asking for a seat is nothing the screen stays on for (17.5).
        assertEquals(quiet, other.state.wifi.activity)

        guest.vm.cancelWifiOtherMatch()
        assertFalse(guest.join.confirmOtherMatch)
        assertEquals(kept, guest.returns.load())

        guest.vm.joinWifiRoom(listed.key)
        settle()
        guest.vm.confirmWifiOtherMatch()
        settle()
        assertEquals(1, guest.room.mySeat)
        assertNull(other.room.startBlocker)
        assertNotEquals(kept.matchId, requireNotNull(guest.returns.load()).matchId)
    }

    @Test
    fun `a typed address has to be a room on this device's own Wi-Fi network`() {
        val (host, guest) = lobby()
        val late = Phone("192.168.0.30")
        late.vm.openWifiJoin()
        settle()
        // A full room is not offered.
        assertEquals(emptyList<AndroidWifiFoundRoomUiState>(), late.join.rooms)

        late.vm.joinWifiAddress("モグラ")
        assertEquals(AndroidWifiJoinFailure.BAD_ADDRESS, late.join.failure)
        late.vm.joinWifiAddress("10.0.0.10")
        assertEquals(AndroidWifiJoinFailure.OTHER_NETWORK, late.join.failure)
        assertEquals(0, late.network.clients.size)
        late.vm.joinWifiAddress("192.168.0.99")
        assertNull(late.join.failure)
        settle()
        assertEquals(AndroidWifiJoinFailure.UNREACHABLE, late.join.failure)
        val quiet = requireNotNull(host.state.wifi.activity)
        late.vm.joinWifiAddress(requireNotNull(host.room.address))
        settle()
        assertEquals(AndroidWifiJoinFailure.FULL, late.join.failure)
        assertEquals(0, late.network.clients.size)
        assertNull(late.returns.load())
        // The host's screen does not stay on for a device that asked and got no seat (17.5).
        assertEquals(quiet, host.state.wifi.activity)

        guest.vm.returnToSetup()
        settle()
        // As a Japanese keyboard types it.
        late.vm.joinWifiAddress("１９２．１６８．０．１０")
        settle()
        assertEquals(1, late.room.mySeat)
        assertNull(host.room.startBlocker)
    }

    @Test
    fun `a room of another version of the app is not entered, and the app says so`() {
        // 17.2.
        val known = WifiReturnInfo("%032x".format(1), "%032x".format(2))
        val newer = wifi.device("192.168.0.10")
        var asked = 0
        val heard = mutableListOf<WifiClientMessage>()
        lateinit var room: WifiHostTransport
        room = newer.listen(
            object : WifiHostEvents {
                override fun onConnected(connection: Long) {
                    asked++
                    room.send(connection, WifiHostMessage.Hello(WIFI_PROTOCOL_VERSION + 1, null))
                }
                override fun onMessage(connection: Long, message: WifiClientMessage) {
                    heard += message
                }
                override fun onInvalid(connection: Long) = Unit
                override fun onDisconnected(connection: Long) = Unit
            },
            null,
        )
        fun announce() = newer.announce(room.port, WifiRoomNotice(roomNumber = 1, openSeats = 0, started = true, matchId = known.matchId))
        val before = announce()

        val guest = Phone("192.168.0.11", returns = MemoryWifiReturnRepository(known))
        fun assertRefused(times: Int) {
            assertEquals(times, asked)
            assertNull(guest.state.wifi.room)
            assertEquals(AndroidWifiJoinFailure.VERSION, guest.join.failure)
            assertFalse(guest.join.connecting || guest.join.automatic)
            assertEquals(emptyList<WifiClientMessage>(), heard)
            assertEquals(0, guest.network.clients.size)
        }
        guest.vm.openWifiJoin(returning = true)
        settle()
        assertRefused(1)
        // Once refused, the device does not come back by itself, whatever is announced. Its user may still try.
        before.close()
        announce()
        settle()
        assertRefused(1)
        guest.vm.joinWifiRoom(guest.join.rooms.single().key)
        settle()
        assertRefused(2)
        assertEquals(known, guest.returns.load())
    }

    @Test
    fun `a room that sends something unreadable is not tried again by itself, even if only its address was typed in`() {
        // 17.8.
        val known = WifiReturnInfo("%032x".format(1), "%032x".format(2))
        val broken = wifi.device("192.168.0.10")
        var asked = 0
        broken.listen(
            object : WifiHostEvents {
                override fun onConnected(connection: Long) {
                    asked++
                    broken.rooms.single().garble(connection)
                }
                override fun onMessage(connection: Long, message: WifiClientMessage) = Unit
                override fun onInvalid(connection: Long) = Unit
                override fun onDisconnected(connection: Long) = Unit
            },
            null,
        )
        val guest = Phone("192.168.0.11", returns = MemoryWifiReturnRepository(known))
        guest.vm.openWifiJoin(returning = true)
        guest.vm.joinWifiAddress("192.168.0.10")
        settle()
        assertEquals(AndroidWifiJoinFailure.INVALID, guest.join.failure)

        // The list finds the same room only now, as the one this device has its seat in.
        broken.announce(broken.rooms.single().port, WifiRoomNotice(roomNumber = 1, openSeats = 0, started = true, matchId = known.matchId))
        settle()
        assertTrue(guest.join.rooms.single().mine)
        assertEquals(1, asked)
        assertFalse(guest.join.connecting || guest.join.automatic)
    }

    @Test
    fun `nothing else is started from under the list of rooms`() {
        // The room a device returns to would otherwise take the place of whatever was started meanwhile.
        val guest = Phone("192.168.0.11")
        guest.vm.openWifiJoin()
        guest.vm.startNewGame(2)
        guest.vm.startTutorial(TutorialLessonId.BASIC)
        guest.vm.createWifiRoom()
        assertFalse(guest.state.isGameStarted)
        assertNull(guest.state.tutorial)
        assertNull(guest.state.wifi.room)
        assertNotNull(guest.state.wifi.join)

        guest.vm.closeWifiJoin()
        guest.vm.startNewGame(2)
        assertTrue(guest.state.isGameStarted)
        guest.assertOffTheNetwork()

        // Nor is the list opened under the question whether a new game may replace the save.
        guest.vm.returnToSetup()
        guest.vm.startSelectedGame()
        assertTrue(guest.state.persistence.confirmOverwrite)
        guest.vm.openWifiJoin()
        assertNull(guest.state.wifi.join)
        guest.vm.confirmNewGame()
        assertTrue(guest.state.isGameStarted)
        guest.assertOffTheNetwork()
    }

    @Test
    fun `without Wi-Fi no room is opened or looked for, and the reason is shown`() {
        val phone = Phone(null)
        phone.vm.createWifiRoom()
        assertNull(phone.state.wifi.room)
        assertEquals(AndroidWifiNotice.OFFLINE, phone.state.wifi.notice)
        phone.vm.dismissWifiNotice()
        phone.vm.openWifiJoin()
        assertNull(phone.state.wifi.join)
        assertEquals(AndroidWifiNotice.OFFLINE, phone.state.wifi.notice)
        phone.assertOffTheNetwork()
    }

    @Test
    fun `a finished match shows the same result everywhere and leaves nothing to return to`() {
        val (host, guest) = match()
        playUntil(listOf(host, guest)) { host.state.gameResult != null }

        assertNotNull(guest.state.gameResult)
        assertEquals(host.played, guest.played)
        // Nobody is waited for any more, and the screen may turn off again (17.5, 17.6).
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        assertNull(host.state.wifi.activity)
        assertNull(guest.state.wifi.activity)
        assertNull(guest.returns.load())
        assertEquals(0, guest.network.clients.size)

        // The participant may keep looking at the result after the host has closed the room (17.5).
        val result = requireNotNull(host.state.gameResult)
        host.vm.returnToSetup()
        settle()
        assertNotNull(guest.state.gameResult)
        assertNull(guest.state.wifi.notice)
        guest.vm.returnToSetup()
        assertFalse(guest.state.isGameStarted)
        assertFalse(guest.state.wifi.canReturn)
        host.assertOffTheNetwork()
        guest.assertOffTheNetwork()

        // The host's save shows the result again, without a room and without Wi-Fi (17.7).
        val saved = requireNotNull(host.store.saved)
        assertNotNull(saved.wifi)
        val later = Phone(null, store = host.store)
        assertTrue(later.state.persistence.wifi && later.state.persistence.finished)
        later.vm.resumeSavedGame()
        assertEquals(result, later.state.gameResult)
        assertNull(later.state.wifi.notice)
        later.assertOffTheNetwork()
        assertEquals(saved, later.store.saved)
    }

    @Test
    fun `a CPU seat is played by the host and followed on the participant's device`() {
        val (host, guest) = lobby(guests = 1, seats = 3)
        host.vm.selectWifiSeatKind(2, WifiSeatKind.CPU)
        host.vm.selectWifiStartSeat(2)
        host.vm.startWifiGame()
        settle()
        val cpu = host.state.playState.currentPlayer.playerId
        assertTrue(host.state.cpuTurn && guest.state.cpuTurn)
        assertFalse(host.state.otherPersonTurn || guest.state.otherPersonTurn)
        assertEquals(setOf(cpu), requireNotNull(host.store.saved).cpuPlayerIds)

        // The participant's device never moves the CPU: only the host has a step reserved (17.2).
        assertEquals(0, guest.scheduler.pendingCount)
        assertEquals(1, host.scheduler.pendingCount)

        var turns = 0
        var last = cpu
        playUntil(listOf(host, guest)) {
            val now = host.state.playState.currentPlayer.playerId
            if (now != last) turns++
            last = now
            turns >= 7 || host.state.gameResult != null
        }
        assertEquals(host.played, guest.played)
        assertTrue(host.played.isNotEmpty())
    }

    @Test
    fun `no CPU moves while play waits for a participant`() {
        val (host, guest) = lobby(guests = 1, seats = 3)
        host.vm.selectWifiSeatKind(2, WifiSeatKind.CPU)
        host.vm.selectWifiStartSeat(2)
        host.vm.startWifiGame()
        settle()
        assertTrue(host.state.cpuTurn)

        guest.hide()
        settle()
        val waiting = shown(host)
        repeat(3) { pass(CPU_STEP_DELAY_MILLIS) }
        assertEquals(waiting, shown(host))

        guest.show()
        settle()
        assertEquals(waiting, shown(host))
        pass(CPU_STEP_DELAY_MILLIS)
        assertNotEquals(waiting, shown(host))
        assertSameDisplay(host, guest)
    }

    @Test
    fun `whatever happens at any moment, the match goes on alike everywhere and nothing is played twice`() {
        // Messages arrive, saves end, screens go on, time passes, people touch their screens and phones are put
        // away in an order of chance (17.4, 17.6).
        for (seed in 1..SEEDS) {
            val random = Random(seed)
            phones.clear()
            val host = Phone("192.168.0.10", io = SlowIo(), chance = Chance(random))
            settle()
            host.vm.createWifiRoom()
            host.vm.selectWifiPlayerCount(3 + seed % 2)
            host.vm.selectWifiSeatKind(1, WifiSeatKind.CPU)
            val guests = (3..3 + seed % 2).map { Phone("192.168.0.1$it", io = SlowIo()).also { guest -> settle(); enter(guest) } }
            val all = listOf(host) + guests
            host.vm.startWifiGame()
            settle()

            // Whoever is left alone may find food for ever, so a match is followed for a while only.
            var rounds = 0
            var quiet = 0
            while (host.state.gameResult == null && rounds++ < ROUNDS) {
                val lines = host.state.logs.size
                turnOf(all)?.act()
                repeat(random.nextInt(40)) {
                    val phone = all.random(random)
                    val held = host.held
                    val game = host.game.exportSnapshot()
                    val display = shown(host)
                    val event = random.nextInt(12)
                    when (event) {
                        in 0..4 -> wifi.step()
                        in 5..6 -> phone.io?.finish()
                        in 7..8 -> phone.screen()
                        9 -> phone.interrupt(random)
                        10 -> phone.touch()
                        else -> random.nextLong(WIFI_RECONNECT_MILLIS).let { millis -> all.forEach { it.scheduler.advanceBy(millis) } }
                    }
                    if (held && host.held) {
                        assertEquals(game, host.game.exportSnapshot(), "seed $seed: the match went on while it was held up (event $event)")
                        // What was being saved when play was held up is shown once it is saved.
                        if (event !in 5..6) assertSame(display, shown(host), "seed $seed: the display went on while play was held up")
                    }
                }
                all.forEach { it.endInterruptions() }
                // A device tries again some time after it has noticed that its connection is gone.
                settle()
                pass(WIFI_RECONNECT_MILLIS)
                letDiceLand(all)
                assertSameDisplay(host, *guests.toTypedArray())
                quiet = if (host.state.logs.size > lines) 0 else quiet + 1
                assertTrue(quiet < 20, "seed $seed: nobody can go on: ${host.state.playState.currentPlayer}")
            }
            for (phone in all) {
                assertEquals(host.state.gameResult, phone.state.gameResult)
                // Dice that had landed are shown again to a device that comes back, but no result is played again.
                val played = phone.played.filterNot { it.startsWith("dice") }
                assertEquals(played.distinct(), played, "seed $seed")
            }
            all.reversed().forEach { it.vm.returnToSetup() }
            settle()
            all.forEach { it.assertOffTheNetwork() }
        }
    }

    @Test
    fun `a stopped CPU is the host's to restart, and the others wait for the host`() {
        var decide = false
        val strategy = CpuStrategy { observation -> if (decide) CpuDifficulty.NORMAL.createStrategy().choose(observation) else null }
        val (host, guest) = lobby(guests = 1, seats = 3, strategy = strategy)
        host.vm.selectWifiSeatKind(2, WifiSeatKind.CPU)
        host.vm.selectWifiStartSeat(2)
        host.vm.startWifiGame()
        settle()

        pass(CPU_STEP_DELAY_MILLIS)
        assertEquals(AndroidCpuFault.NO_DECISION, host.state.cpuFault)
        assertNull(guest.state.cpuFault)
        assertEquals(listOf(AndroidWifiPause.HOST_CPU), guest.play.pauses)
        assertEquals(emptyList<AndroidWifiPause>(), host.play.pauses)

        decide = true
        host.vm.retryCpuStep()
        settle()
        assertEquals(emptyList<AndroidWifiPause>(), guest.play.pauses)
        pass(CPU_STEP_DELAY_MILLIS)
        assertNull(host.state.cpuFault)
        assertSameDisplay(host, guest)
    }

    private companion object {
        val SOURCE = Position(2, 2)

        /** Orders of chance the interrupted matches are played in. */
        const val SEEDS = 12
        const val ROUNDS = 400

        /** No tile is ever placed on the surface, so digging there is refused. */
        val SURFACE = Position(0, 0)
    }
}
