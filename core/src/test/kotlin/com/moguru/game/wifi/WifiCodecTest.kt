package com.moguru.game.wifi

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.model.FoodType
import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.CaptureOutcomeKind
import com.moguru.game.presenter.DigTileChoice
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.TurnConsumptionAnimationEvent
import com.moguru.game.wifi.WifiClientMessage.Join
import com.moguru.game.wifi.WifiClientMessage.Leave
import com.moguru.game.wifi.WifiClientMessage.Operation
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
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import kotlin.random.Random

class WifiCodecTest {
    private val token = "0123456789abcdef0123456789abcdef"
    private val secret = "f".repeat(32)

    /** Every state of a two-, a three- and a four-player game, so the frog and all pending choices appear. */
    private val games: List<WifiGame> by lazy {
        buildList {
            for (seed in 2..4) playSeededGame(seed) { game, _ ->
                val snapshot = game.exportSnapshot()
                add(WifiGame.of(snapshot, null, snapshot.logs.lastOrNull(), game.awaitsChoice))
            }
        }
    }

    private val operations = listOf(
        WifiOperation.TapCell(Position(2, 3)), WifiOperation.SelectMove(Position(-1, 400)),
        WifiOperation.SelectDigTile(DigTileChoice.DRAWN), WifiOperation.SelectRotation(Rotation.DEG_270),
        WifiOperation.ConfirmDig, WifiOperation.SelectCaptureTarget(1),
        WifiOperation.SelectRobberyTarget(Int.MIN_VALUE), WifiOperation.Capture, WifiOperation.Rob,
        WifiOperation.StopDice, WifiOperation.ConfirmCapture, WifiOperation.Eat, WifiOperation.Carry,
        WifiOperation.Skip, WifiOperation.FinishTurn,
    )

    private val clientMessages: List<WifiClientMessage> =
        listOf(Join(WIFI_PROTOCOL_VERSION, null), Join(WIFI_PROTOCOL_VERSION, secret), Leave, WifiClientMessage.Ping) +
            operations.mapIndexed { index, operation -> Operation(index - 1, 7 + index, operation) }

    private fun hostMessages(): List<WifiHostMessage> {
        val game = games[games.size / 2]
        val lobby = WifiRoom.create(token, 3)
            .withSeatKind(2, WifiSeatKind.CPU).withCpuDifficulty(2, CpuDifficulty.HARD).withStartSeat(2)
        val joined = (lobby.join(secret) as WifiJoinResult.Joined).room
        return listOf(
            Hello(WIFI_PROTOCOL_VERSION, token), Welcome(secret), WifiHostMessage.Ping,
            Room(joined.view(), 1, emptySet()),
            Room(joined.started().withConnection(1, connected = false).view(), 1, WifiWaitReason.entries.toSet()),
            Logs(0, emptyList()), Logs(12, listOf("モグオ の番です", "", "a\u0000b\uD83D\uDC39")),
            Sync(1, game),
            Sync(Int.MAX_VALUE, game.copy(selectedMovePosition = Position(4, 2), lastMessage = null)),
            Result(2, game),
            Result(3, game, eat = EatAnimationEvent(5, 2, FoodType.FROG, 5, 3, 10, 13)),
            Result(
                4, game,
                capture = CaptureAnimationEvent(9, CaptureOutcomeKind.ESCAPED, 1, FoodType.CENTIPEDE, Position(2, 2), 1, Position(1, 1)),
            ),
            Result(
                4, game,
                capture = CaptureAnimationEvent(Long.MAX_VALUE, CaptureOutcomeKind.CAPTURED, 0, FoodType.BEETLE_LARVA, Position(3, 3), 0, null),
            ),
            Result(5, game, consumption = TurnConsumptionAnimationEvent(3, 0, 2, 1, 1, 0, true), before = games.first()),
        ) + WifiEndReason.entries.map { Bye(it) } +
            WifiOutcome.entries.map { Reply(it.ordinal - 1, it, "そこへは移動できません。".takeIf { _ -> it == WifiOutcome.REJECTED }) }
    }

    @Test
    fun `every message from a participant is read back unchanged`() {
        assertEquals(WifiOperation::class.java.permittedSubclasses.size, operations.map { it::class }.distinct().size)
        for (message in clientMessages) {
            assertEquals(message, WifiCodec.decodeClient(WifiCodec.encode(message)))
        }
    }

    @Test
    fun `every message from the host is read back unchanged`() {
        val messages = hostMessages()
        assertEquals(WifiHostMessage::class.java.permittedSubclasses.size, messages.map { it::class }.distinct().size)
        for (message in messages) {
            assertEquals(message, WifiCodec.decodeHost(WifiCodec.encode(message)))
        }
    }

    @Test
    fun `every state of whole games is read back unchanged and stays far below the frame limit`() {
        assertTrue(games.size > 300)
        var largest = 0
        for ((index, game) in games.withIndex()) {
            val message = Result(
                index + 1, game,
                consumption = TurnConsumptionAnimationEvent(index.toLong(), 0, 1, 1, 5, 4, false),
                before = games[maxOf(0, index - 1)],
            )
            val payload = WifiCodec.encode(message)
            largest = maxOf(largest, payload.size)
            assertEquals(message, WifiCodec.decodeHost(payload))
        }
        assertTrue(largest < WifiCodec.MAX_FRAME_BYTES / 4, "largest result: $largest bytes")
    }

    @Test
    fun `a frame is accepted up to the size limit and refused one byte above it`() {
        val largest = ByteArray(WifiCodec.MAX_FRAME_BYTES) { 7 }
        val framed = ByteArrayOutputStream().also { WifiCodec.writeFrame(it, largest) }.toByteArray()
        assertEquals(4 + WifiCodec.MAX_FRAME_BYTES, framed.size)
        assertArrayEquals(largest, WifiCodec.readFrame(ByteArrayInputStream(framed)))

        fun header(length: Int) = ByteBuffer.allocate(4).putInt(length).array()
        val tooLong = header(WifiCodec.MAX_FRAME_BYTES + 1) + ByteArray(WifiCodec.MAX_FRAME_BYTES + 1)
        assertThrows(InvalidWifiMessageException::class.java) { WifiCodec.readFrame(ByteArrayInputStream(tooLong)) }
        assertThrows(InvalidWifiMessageException::class.java) { WifiCodec.readFrame(ByteArrayInputStream(header(0))) }
        assertThrows(InvalidWifiMessageException::class.java) { WifiCodec.readFrame(ByteArrayInputStream(header(-1))) }
        assertThrows(InvalidWifiMessageException::class.java) {
            WifiCodec.readFrame(ByteArrayInputStream(header(Int.MAX_VALUE)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            WifiCodec.writeFrame(ByteArrayOutputStream(), ByteArray(WifiCodec.MAX_FRAME_BYTES + 1))
        }
    }

    @Test
    fun `frames follow each other on one stream and its end is reported as the end`() {
        val stream = ByteArrayOutputStream()
        val payloads = clientMessages.map { WifiCodec.encode(it) }
        payloads.forEach { WifiCodec.writeFrame(stream, it) }
        val input = ByteArrayInputStream(stream.toByteArray())

        assertEquals(clientMessages, payloads.map { WifiCodec.decodeClient(WifiCodec.readFrame(input)) })
        assertThrows(EOFException::class.java) { WifiCodec.readFrame(input) }
        // A connection that ends inside a frame.
        val cut = stream.toByteArray().copyOf(6)
        assertThrows(EOFException::class.java) { WifiCodec.readFrame(ByteArrayInputStream(cut)) }
    }

    @Test
    fun `a cut, extended or unknown message is refused`() {
        val payloads = clientMessages.map { WifiCodec.encode(it) to true } + hostMessages().map { WifiCodec.encode(it) to false }
        fun decode(payload: ByteArray, fromClient: Boolean): Any =
            if (fromClient) WifiCodec.decodeClient(payload) else WifiCodec.decodeHost(payload)

        for ((payload, fromClient) in payloads) {
            // Whole games are long; their ends and a spread of inner cuts are enough.
            val cuts = if (payload.size <= 200) payload.indices.toList()
            else (0 until 100) + (100 until payload.size step 37) + (payload.size - 40 until payload.size)
            for (length in cuts) {
                assertThrows(InvalidWifiMessageException::class.java, { decode(payload.copyOf(length), fromClient) }) {
                    "prefix of $length bytes of ${payload.size}"
                }
            }
            assertThrows(InvalidWifiMessageException::class.java) { decode(payload + 0, fromClient) }
        }
        for (kind in listOf(0, 5, 99, 255)) {
            assertThrows(InvalidWifiMessageException::class.java) { WifiCodec.decodeClient(byteArrayOf(kind.toByte())) }
        }
        for (kind in listOf(0, 10, 99, 255)) {
            assertThrows(InvalidWifiMessageException::class.java) { WifiCodec.decodeHost(byteArrayOf(kind.toByte())) }
        }
    }

    @Test
    fun `a count larger than the frame is refused before anything is reserved for it`() {
        val logs = WifiCodec.encode(Logs(0, listOf("a")))
        // kind, start, then the number of lines
        val lying = logs.copyOf().also { ByteBuffer.wrap(it).putInt(5, Int.MAX_VALUE) }

        assertThrows(InvalidWifiMessageException::class.java) { WifiCodec.decodeHost(lying) }
        assertThrows(InvalidWifiMessageException::class.java) {
            WifiCodec.decodeHost(logs.copyOf().also { ByteBuffer.wrap(it).putInt(5, -1) })
        }
    }

    @Test
    fun `changed and random bytes are either read or refused, never anything else`() {
        val random = Random(20261223)
        val valid = clientMessages.map { WifiCodec.encode(it) to true } + hostMessages().map { WifiCodec.encode(it) to false }
        fun mustNotFail(payload: ByteArray, fromClient: Boolean) {
            try {
                if (fromClient) WifiCodec.decodeClient(payload) else WifiCodec.decodeHost(payload)
            } catch (expected: InvalidWifiMessageException) {
                // Refused: the sender is disconnected.
            }
        }
        for ((payload, fromClient) in valid) {
            repeat(300) {
                val changed = payload.copyOf()
                repeat(1 + random.nextInt(3)) { changed[random.nextInt(changed.size)] = random.nextInt(256).toByte() }
                mustNotFail(changed, fromClient)
            }
        }
        repeat(20_000) {
            val payload = random.nextBytes(1 + random.nextInt(120))
            payload[0] = (1 + random.nextInt(9)).toByte()
            mustNotFail(payload, fromClient = it % 2 == 0)
        }
    }

    @Test
    fun `values that no room or device of this version sends are refused`() {
        fun refusedFromHost(message: WifiHostMessage, change: (ByteArray) -> ByteArray = { it }) =
            assertThrows(InvalidWifiMessageException::class.java) { WifiCodec.decodeHost(change(WifiCodec.encode(message))) }

        // A secret or match ID that is not 128 bits of hex.
        refusedFromHost(Welcome(secret)) { it.also { bytes -> bytes[bytes.lastIndex] = 'g'.code.toByte() } }
        refusedFromHost(Hello(WIFI_PROTOCOL_VERSION, token)) { it.also { bytes -> bytes[bytes.lastIndex] = 'G'.code.toByte() } }
        assertThrows(InvalidWifiMessageException::class.java) {
            WifiCodec.decodeClient(WifiCodec.encode(Join(WIFI_PROTOCOL_VERSION, secret)).also { it[it.lastIndex] = ' '.code.toByte() })
        }
        // An unknown name where one of a fixed set is expected.
        refusedFromHost(Bye(WifiEndReason.FULL)) { it.also { bytes -> bytes[bytes.lastIndex] = 'X'.code.toByte() } }
    }

    @Test
    fun `messages that cannot be right are not even built`() {
        val game = games.first()
        val view = (WifiRoom.create(token).join(secret) as WifiJoinResult.Joined).room.view()
        val consumption = TurnConsumptionAnimationEvent(1, 0, 1, 1, 5, 4, false)
        val eat = EatAnimationEvent(1, 0, FoodType.EARTHWORM, 2, 2, 5, 7)

        // The seat of the receiving device is a participant's, and taken.
        assertThrows(IllegalArgumentException::class.java) { Room(view, 0, emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { Room(view, 2, emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { Room(WifiRoom.create(token).view(), 1, emptySet()) }
        assertThrows(IllegalArgumentException::class.java) { Logs(-1, emptyList()) }
        assertThrows(IllegalArgumentException::class.java) { Sync(0, game) }
        assertThrows(IllegalArgumentException::class.java) { Result(0, game) }
        // The kept display belongs to a health loss, and a result plays back one thing.
        assertThrows(IllegalArgumentException::class.java) { Result(1, game, consumption = consumption) }
        assertThrows(IllegalArgumentException::class.java) { Result(1, game, before = game) }
        assertThrows(IllegalArgumentException::class.java) { Result(1, game, eat = eat, consumption = consumption, before = game) }
        // Log lines never travel inside a game.
        assertThrows(IllegalArgumentException::class.java) { game.copy(game = game.game.copy(logs = listOf("x"))) }
        assertThrows(IllegalArgumentException::class.java) { game.copy(logCount = -1) }
    }

    @Test
    fun `a device of another version is recognised whatever else it sends`() {
        fun otherVersion(kind: Int) = ByteBuffer.allocate(40).put(kind.toByte()).putInt(WIFI_PROTOCOL_VERSION + 1)
            .put(ByteArray(35) { 0x7f }).array()

        assertEquals(Hello(WIFI_PROTOCOL_VERSION + 1, null), WifiCodec.decodeHost(otherVersion(1)))
        assertEquals(Join(WIFI_PROTOCOL_VERSION + 1, null), WifiCodec.decodeClient(otherVersion(1)))
        assertEquals(
            Hello(WIFI_PROTOCOL_VERSION - 1, null),
            WifiCodec.decodeHost(ByteBuffer.allocate(5).put(1).putInt(WIFI_PROTOCOL_VERSION - 1).array()),
        )
    }

    @Test
    fun `log lines are split so that every frame stays within the limit`() {
        val lines = List(3000) { "モグカ".repeat(1 + it % 40) + it }

        val frames = WifiCodec.logFrames(5, lines)

        assertTrue(frames.size > 1)
        assertEquals(lines, frames.flatMap { it.lines })
        var next = 5
        for (frame in frames) {
            assertEquals(next, frame.start)
            next += frame.lines.size
            assertTrue(WifiCodec.encode(frame).size <= WifiCodec.MAX_FRAME_BYTES)
        }
        // Frames are filled: only the last may be less than half full.
        assertTrue(frames.dropLast(1).all { WifiCodec.encode(it).size > WifiCodec.MAX_FRAME_BYTES / 2 })
        assertEquals(listOf(Logs(3, listOf("a", "b"))), WifiCodec.logFrames(3, listOf("a", "b")))
        assertEquals(emptyList<Logs>(), WifiCodec.logFrames(9, emptyList()))
    }

    @Test
    fun `the log lines of whole games are short`() {
        var longest = ""
        for (seed in 0..8) playSeededGame(seed) { game, _ ->
            longest = (game.logs + longest).maxBy { it.length }
        }
        assertTrue(longest.length <= 120, "longest line: $longest")
    }

    @Test
    fun `frames are counted per window and one more than the limit is refused`() {
        val rate = WifiFrameRate()

        repeat(WifiFrameRate.MAX_FRAMES) { assertTrue(rate.allow(1_000), "frame ${it + 1}") }
        assertFalse(rate.allow(1_000 + WifiFrameRate.WINDOW_MILLIS - 1))

        // The next window starts with the first frame after the last one ended.
        val later = WifiFrameRate()
        assertTrue(later.allow(50))
        repeat(WifiFrameRate.MAX_FRAMES - 1) { assertTrue(later.allow(60)) }
        assertTrue(later.allow(50 + WifiFrameRate.WINDOW_MILLIS))
        repeat(WifiFrameRate.MAX_FRAMES - 1) { assertTrue(later.allow(50 + WifiFrameRate.WINDOW_MILLIS)) }
        assertFalse(later.allow(50 + WifiFrameRate.WINDOW_MILLIS))
    }
}
