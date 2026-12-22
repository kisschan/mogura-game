package com.moguru.game.wifi

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.engine.CaptureResult
import com.moguru.game.engine.GameState
import com.moguru.game.engine.TurnPhase
import com.moguru.game.model.EscapeDirection
import com.moguru.game.model.FoodCard
import com.moguru.game.model.FoodType
import com.moguru.game.model.HoleTile
import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.model.TileShape
import com.moguru.game.persistence.EngineSnapshot
import com.moguru.game.persistence.FoodDecisionSnapshot
import com.moguru.game.persistence.GameSnapshot
import com.moguru.game.persistence.PlayerSnapshot
import com.moguru.game.persistence.RobberyVisitSnapshot
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.CaptureOutcomeDisplay
import com.moguru.game.presenter.CaptureOutcomeKind
import com.moguru.game.presenter.DigTileChoice
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.FoodDecisionSource
import com.moguru.game.presenter.PendingCaptureRoll
import com.moguru.game.presenter.PendingDigPlacement
import com.moguru.game.presenter.TurnConsumptionAnimationEvent
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** Something another device sent could not be read. The sender is disconnected (requirements 17.8). */
class InvalidWifiMessageException(cause: Throwable? = null) : IOException("Unreadable Wi-Fi message", cause)

/**
 * Counts the frames of one connection. More than [MAX_FRAMES] within [WINDOW_MILLIS] ends it (17.8).
 * The limit leaves room for the frames of a stalled connection arriving together.
 */
class WifiFrameRate {
    private var windowStart = 0L
    private var count = 0

    /** False once this frame is one too many. [nowMillis] must never go backwards. */
    fun allow(nowMillis: Long): Boolean {
        if (count == 0 || nowMillis - windowStart >= WINDOW_MILLIS) {
            windowStart = nowMillis
            count = 0
        }
        return ++count <= MAX_FRAMES
    }

    companion object {
        const val MAX_FRAMES = 600
        const val WINDOW_MILLIS = 10_000L
    }
}

/**
 * Messages as bytes. A frame is a four-byte length and that many bytes of payload; a payload starts with
 * the kind of message. Nothing read here is trusted: whatever cannot be a message of this version is
 * refused with [InvalidWifiMessageException], and no other failure leaves [decodeClient] or [decodeHost].
 * Whether a readable game is a possible one is checked afterwards, by [WifiClient].
 */
object WifiCodec {
    /** The largest payload either side accepts. Whole games need a small part of it. */
    const val MAX_FRAME_BYTES = 64 * 1024

    fun writeFrame(output: OutputStream, payload: ByteArray) {
        require(payload.size in 1..MAX_FRAME_BYTES)
        DataOutputStream(output).run {
            writeInt(payload.size)
            write(payload)
            flush()
        }
    }

    /** The next payload. The end of the stream is an [java.io.EOFException]; a length outside the limit is refused unread. */
    fun readFrame(input: InputStream): ByteArray {
        val data = DataInputStream(input)
        val size = data.readInt()
        if (size !in 1..MAX_FRAME_BYTES) throw InvalidWifiMessageException()
        return ByteArray(size).also(data::readFully)
    }

    /** [lines] from line [start] on, in as few frames as the limit allows. */
    fun logFrames(start: Int, lines: List<String>): List<WifiHostMessage.Logs> {
        val frames = mutableListOf<WifiHostMessage.Logs>()
        var from = 0
        var bytes = LOGS_HEADER_BYTES
        for ((index, line) in lines.withIndex()) {
            // At most three bytes for each character, after two for the length.
            val size = 2 + 3 * line.length
            if (index > from && bytes + size > MAX_FRAME_BYTES) {
                frames += WifiHostMessage.Logs(start + from, lines.subList(from, index).toList())
                from = index
                bytes = LOGS_HEADER_BYTES
            }
            bytes += size
        }
        if (from < lines.size) frames += WifiHostMessage.Logs(start + from, lines.subList(from, lines.size).toList())
        return frames
    }

    fun encode(message: WifiClientMessage): ByteArray = payload {
        when (message) {
            is WifiClientMessage.Join -> {
                writeByte(1)
                writeInt(message.version)
                optional(message.secret) { writeUTF(it) }
            }
            WifiClientMessage.Leave -> writeByte(2)
            is WifiClientMessage.Operation -> {
                writeByte(3)
                writeInt(message.id)
                writeInt(message.basedOn)
                operation(message.operation)
            }
            WifiClientMessage.Ping -> writeByte(4)
        }
    }

    fun decodeClient(payload: ByteArray): WifiClientMessage = decoding(payload) {
        when (input.readUnsignedByte()) {
            1 -> {
                val version = input.readInt()
                // Another version may have changed everything after this point.
                if (version != WIFI_PROTOCOL_VERSION) return@decoding WifiClientMessage.Join(version, null)
                WifiClientMessage.Join(version, optional { token() })
            }
            2 -> WifiClientMessage.Leave
            3 -> WifiClientMessage.Operation(input.readInt(), input.readInt(), operation())
            4 -> WifiClientMessage.Ping
            else -> throw InvalidWifiMessageException()
        }.also { finished() }
    }

    fun encode(message: WifiHostMessage): ByteArray = payload {
        when (message) {
            is WifiHostMessage.Hello -> {
                writeByte(1)
                writeInt(message.version)
                writeUTF(message.matchId.orEmpty())
            }
            is WifiHostMessage.Welcome -> {
                writeByte(2)
                writeUTF(message.secret)
            }
            is WifiHostMessage.Bye -> {
                writeByte(3)
                name(message.reason)
            }
            is WifiHostMessage.Room -> {
                writeByte(4)
                writeBoolean(message.view.started)
                writeInt(message.view.startSeat)
                list(message.view.seats) {
                    name(it.kind)
                    writeInt(it.playerId)
                    position(it.nestPosition)
                    name(it.cpuDifficulty)
                    writeBoolean(it.occupied)
                    writeBoolean(it.connected)
                }
                writeInt(message.yourSeat)
                list(message.waiting) { name(it) }
            }
            is WifiHostMessage.Logs -> {
                writeByte(5)
                writeInt(message.start)
                list(message.lines) { writeUTF(it) }
            }
            is WifiHostMessage.Sync -> {
                writeByte(6)
                writeInt(message.number)
                game(message.game)
            }
            is WifiHostMessage.Result -> {
                writeByte(7)
                writeInt(message.number)
                game(message.game)
                optional(message.eat) {
                    writeLong(it.id)
                    writeInt(it.playerId)
                    name(it.foodType)
                    writeInt(it.requestedRecovery)
                    writeInt(it.actualRecovery)
                    writeInt(it.healthBefore)
                    writeInt(it.healthAfter)
                }
                optional(message.capture) {
                    writeLong(it.id)
                    name(it.kind)
                    writeInt(it.playerId)
                    name(it.foodType)
                    position(it.source)
                    writeInt(it.foodIndex)
                    optional(it.destination) { to -> position(to) }
                }
                optional(message.consumption) {
                    writeLong(it.id)
                    writeInt(it.playerId)
                    writeInt(it.requestedConsumption)
                    writeInt(it.actualConsumption)
                    writeInt(it.healthBefore)
                    writeInt(it.healthAfter)
                    writeBoolean(it.isOnSurface)
                }
                optional(message.before) { game(it) }
            }
            is WifiHostMessage.Reply -> {
                writeByte(8)
                writeInt(message.id)
                name(message.outcome)
                optional(message.message) { writeUTF(it) }
            }
            WifiHostMessage.Ping -> writeByte(9)
        }
    }

    fun decodeHost(payload: ByteArray): WifiHostMessage = decoding(payload) {
        when (input.readUnsignedByte()) {
            1 -> {
                val version = input.readInt()
                if (version != WIFI_PROTOCOL_VERSION) return@decoding WifiHostMessage.Hello(version, null)
                WifiHostMessage.Hello(version, token())
            }
            2 -> WifiHostMessage.Welcome(token())
            3 -> WifiHostMessage.Bye(name())
            4 -> {
                val started = input.readBoolean()
                val startSeat = input.readInt()
                val seats = list {
                    WifiSeatView(name(), input.readInt(), position(), name<CpuDifficulty>(), input.readBoolean(), input.readBoolean())
                }
                WifiHostMessage.Room(WifiRoomView(seats, startSeat, started), input.readInt(), list { name<WifiWaitReason>() }.unique())
            }
            5 -> WifiHostMessage.Logs(input.readInt(), list { input.readUTF() })
            6 -> WifiHostMessage.Sync(input.readInt(), game())
            7 -> WifiHostMessage.Result(
                number = input.readInt(),
                game = game(),
                eat = optional {
                    EatAnimationEvent(
                        input.readLong(), input.readInt(), name(), input.readInt(), input.readInt(),
                        input.readInt(), input.readInt(),
                    )
                },
                capture = optional {
                    CaptureAnimationEvent(
                        input.readLong(), name(), input.readInt(), name(), position(), input.readInt(),
                        optional { position() },
                    )
                },
                consumption = optional {
                    TurnConsumptionAnimationEvent(
                        input.readLong(), input.readInt(), input.readInt(), input.readInt(), input.readInt(),
                        input.readInt(), input.readBoolean(),
                    )
                },
                before = optional { game() },
            )
            8 -> WifiHostMessage.Reply(input.readInt(), name(), optional { input.readUTF() })
            9 -> WifiHostMessage.Ping
            else -> throw InvalidWifiMessageException()
        }.also { finished() }
    }

    /** Kind, first line and number of lines. */
    private const val LOGS_HEADER_BYTES = 9
}

private fun payload(write: DataOutputStream.() -> Unit): ByteArray {
    val bytes = ByteArrayOutputStream()
    DataOutputStream(bytes).write()
    return bytes.toByteArray().also {
        check(it.size <= WifiCodec.MAX_FRAME_BYTES) { "A message of ${it.size} bytes does not fit a frame" }
    }
}

private fun <T> DataOutputStream.optional(value: T?, write: DataOutputStream.(T) -> Unit) {
    writeBoolean(value != null)
    if (value != null) write(value)
}

private fun <T> DataOutputStream.list(values: Collection<T>, write: DataOutputStream.(T) -> Unit) {
    writeInt(values.size)
    values.forEach { write(it) }
}

/** Names rather than positions in the list, so that a reordered list cannot be misread. */
private fun DataOutputStream.name(value: Enum<*>) = writeUTF(value.name)

private fun DataOutputStream.position(value: Position) {
    writeInt(value.col)
    writeInt(value.row)
}

/** The escape table follows from the kind of food, so it is not sent. */
private fun DataOutputStream.food(value: FoodCard) {
    name(value.type)
    writeBoolean(value.isFaceDown)
}

private fun DataOutputStream.tile(value: HoleTile) {
    name(value.shape)
    name(value.canonicalRotation())
    writeBoolean(value.isFaceDown)
}

private fun DataOutputStream.operation(value: WifiOperation) {
    when (value) {
        is WifiOperation.TapCell -> {
            writeByte(1)
            position(value.position)
        }
        is WifiOperation.SelectMove -> {
            writeByte(2)
            position(value.position)
        }
        is WifiOperation.SelectDigTile -> {
            writeByte(3)
            name(value.choice)
        }
        is WifiOperation.SelectRotation -> {
            writeByte(4)
            name(value.rotation)
        }
        WifiOperation.ConfirmDig -> writeByte(5)
        is WifiOperation.SelectCaptureTarget -> {
            writeByte(6)
            writeInt(value.index)
        }
        is WifiOperation.SelectRobberyTarget -> {
            writeByte(7)
            writeInt(value.index)
        }
        WifiOperation.Capture -> writeByte(8)
        WifiOperation.Rob -> writeByte(9)
        WifiOperation.StopDice -> writeByte(10)
        WifiOperation.ConfirmCapture -> writeByte(11)
        WifiOperation.Eat -> writeByte(12)
        WifiOperation.Carry -> writeByte(13)
        WifiOperation.Skip -> writeByte(14)
        WifiOperation.FinishTurn -> writeByte(15)
    }
}

private fun DataOutputStream.game(value: WifiGame) {
    val game = value.game
    val engine = game.engine
    name(engine.gameState)
    name(engine.currentPhase)
    writeInt(engine.currentPlayerIndex)
    list(engine.players) {
        writeInt(it.id)
        writeUTF(it.name)
        position(it.nestPosition)
        position(it.position)
        writeInt(it.health)
        optional(it.carriedFood) { card -> food(card) }
        list(it.storedFoods) { card -> food(card) }
    }
    list(engine.tiles.entries) {
        position(it.key)
        tile(it.value)
    }
    list(engine.foods.entries) {
        position(it.key)
        list(it.value) { card -> food(card) }
    }
    list(engine.tileDrawPile) { tile(it) }
    list(engine.tileDiscardPile) { tile(it) }
    list(engine.foodStock) { food(it) }
    list(engine.foodDiscard) { food(it) }
    writeBoolean(engine.lastCaptureSuccess)
    optional(game.lastCaptureResult) {
        when (it) {
            is CaptureResult.Success -> {
                writeByte(0)
                optional(it.diceRoll) { roll -> writeInt(roll) }
            }
            is CaptureResult.Escaped -> {
                writeByte(1)
                name(it.direction)
                writeInt(it.diceRoll)
                optional(it.to) { to -> position(to) }
            }
        }
    }
    optional(game.lastDiceRoll) { writeInt(it) }
    // The playback of a capture travels with its result, never inside the game.
    optional(game.captureOutcome) {
        name(it.kind)
        optional(it.diceRoll) { roll -> writeInt(roll) }
        writeUTF(it.message)
    }
    writeLong(game.captureAnimationId)
    writeLong(game.eatAnimationId)
    writeLong(game.turnConsumptionAnimationId)
    optional(game.pendingDecision) {
        food(it.food)
        name(it.source)
        optional(it.victimPlayerId) { id -> writeInt(id) }
    }
    optional(game.pendingCaptureRoll) {
        position(it.position)
        writeInt(it.foodIndex)
        food(it.food)
        optional(it.roll) { roll -> writeInt(roll) }
    }
    optional(game.pendingDigPlacement) {
        position(it.position)
        optional(it.revealedTile) { value -> tile(value) }
        optional(it.drawnTile) { value -> tile(value) }
    }
    optional(game.pendingDigDrawnTile) { tile(it) }
    optional(game.pendingDigRotation) { name(it) }
    optional(game.pendingDigTileChoice) { name(it) }
    list(game.pendingDigRotations.entries) {
        name(it.key)
        name(it.value)
    }
    optional(game.selectedCaptureFoodIndex) { writeInt(it) }
    optional(game.selectedRobberyFoodIndex) { writeInt(it) }
    list(game.robberyVisits.entries) {
        writeInt(it.key)
        position(it.value.nestPosition)
        writeBoolean(it.value.eligible)
    }
    list(game.ownNestEatEligiblePlayers) { writeInt(it) }
    writeInt(value.logCount)
    optional(value.selectedMovePosition) { position(it) }
    optional(value.lastMessage) { writeUTF(it) }
    writeBoolean(value.awaitsChoice)
}

/** Reads one payload. Every failure in [read] becomes an [InvalidWifiMessageException]. */
private fun <T> decoding(payload: ByteArray, read: WifiReader.() -> T): T = try {
    WifiReader(payload).read()
} catch (e: InvalidWifiMessageException) {
    throw e
} catch (e: IOException) {
    throw InvalidWifiMessageException(e)
} catch (e: RuntimeException) {
    throw InvalidWifiMessageException(e)
}

private class WifiReader(payload: ByteArray) {
    private val bytes = ByteArrayInputStream(payload)
    val input = DataInputStream(bytes)

    /** A message ends where its payload ends. */
    fun finished() {
        if (bytes.available() != 0) throw InvalidWifiMessageException()
    }

    fun <T> optional(read: () -> T): T? = if (input.readBoolean()) read() else null

    fun <T> list(read: () -> T): List<T> {
        val size = input.readInt()
        // Every element takes at least one byte, so a larger count is false and nothing is reserved for it.
        if (size !in 0..bytes.available()) throw InvalidWifiMessageException()
        return List(size) { read() }
    }

    fun <T> List<T>.unique(): Set<T> = toSet().also { require(it.size == size) }

    fun <K, V> List<Pair<K, V>>.uniqueMap(): Map<K, V> = toMap().also { require(it.size == size) }

    inline fun <reified E : Enum<E>> name(): E = enumValueOf(input.readUTF())

    fun token(): String = input.readUTF().also { require(isWifiToken(it)) }

    fun position() = Position(input.readInt(), input.readInt())

    fun food(): FoodCard {
        val type = name<FoodType>()
        return FoodCard(type, FoodCard.createDummyCards(type).first().escapeMap, input.readBoolean())
    }

    fun tile(): HoleTile = HoleTile(name<TileShape>()).rotate(name<Rotation>()).copy(isFaceDown = input.readBoolean())

    fun operation(): WifiOperation = when (input.readUnsignedByte()) {
        1 -> WifiOperation.TapCell(position())
        2 -> WifiOperation.SelectMove(position())
        3 -> WifiOperation.SelectDigTile(name())
        4 -> WifiOperation.SelectRotation(name())
        5 -> WifiOperation.ConfirmDig
        6 -> WifiOperation.SelectCaptureTarget(input.readInt())
        7 -> WifiOperation.SelectRobberyTarget(input.readInt())
        8 -> WifiOperation.Capture
        9 -> WifiOperation.Rob
        10 -> WifiOperation.StopDice
        11 -> WifiOperation.ConfirmCapture
        12 -> WifiOperation.Eat
        13 -> WifiOperation.Carry
        14 -> WifiOperation.Skip
        15 -> WifiOperation.FinishTurn
        else -> throw InvalidWifiMessageException()
    }

    fun game(): WifiGame {
        val engine = EngineSnapshot(
            gameState = name<GameState>(),
            currentPhase = name<TurnPhase>(),
            currentPlayerIndex = input.readInt(),
            players = list {
                PlayerSnapshot(
                    input.readInt(), input.readUTF(), position(), position(), input.readInt(),
                    optional { food() }, list { food() },
                )
            },
            tiles = list { position() to tile() }.uniqueMap(),
            foods = list { position() to list { food() } }.uniqueMap(),
            tileDrawPile = list { tile() },
            tileDiscardPile = list { tile() },
            foodStock = list { food() },
            foodDiscard = list { food() },
            lastCaptureSuccess = input.readBoolean(),
        )
        val snapshot = GameSnapshot(
            engine = engine,
            lastCaptureResult = optional {
                when (input.readUnsignedByte()) {
                    0 -> CaptureResult.Success(optional { input.readInt() })
                    1 -> CaptureResult.Escaped(name<EscapeDirection>(), input.readInt(), optional { position() })
                    else -> throw InvalidWifiMessageException()
                }
            },
            lastDiceRoll = optional { input.readInt() },
            captureOutcome = optional {
                CaptureOutcomeDisplay(name<CaptureOutcomeKind>(), optional { input.readInt() }, input.readUTF())
            },
            captureAnimationId = input.readLong(),
            eatAnimationId = input.readLong(),
            turnConsumptionAnimationId = input.readLong(),
            pendingDecision = optional {
                FoodDecisionSnapshot(food(), name<FoodDecisionSource>(), optional { input.readInt() })
            },
            pendingCaptureRoll = optional {
                PendingCaptureRoll(position(), input.readInt(), food(), optional { input.readInt() })
            },
            pendingDigPlacement = optional {
                PendingDigPlacement(position(), optional { tile() }, optional { tile() })
            },
            pendingDigDrawnTile = optional { tile() },
            pendingDigRotation = optional { name<Rotation>() },
            pendingDigTileChoice = optional { name<DigTileChoice>() },
            pendingDigRotations = list { name<DigTileChoice>() to name<Rotation>() }.uniqueMap(),
            selectedCaptureFoodIndex = optional { input.readInt() },
            selectedRobberyFoodIndex = optional { input.readInt() },
            robberyVisits = list { input.readInt() to RobberyVisitSnapshot(position(), input.readBoolean()) }.uniqueMap(),
            ownNestEatEligiblePlayers = list { input.readInt() }.unique(),
            logs = emptyList(),
        )
        return WifiGame(snapshot, input.readInt(), optional { position() }, optional { input.readUTF() }, input.readBoolean())
    }
}
