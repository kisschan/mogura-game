package com.moguru.game.android

import com.moguru.game.engine.TurnPhase
import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.model.*
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.util.FixedDiceRoller
import com.moguru.game.util.FixedShuffler
import org.json.JSONObject
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test

class GameSaveCodecTest {
    private fun saved(): SavedGame {
        val game = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler())
        game.startNewGame(4)
        game.digAt(game.digTargets().first(), Rotation.DEG_0)
        game.setPendingDigRotation(Rotation.DEG_270)
        return SavedGame(game.exportSnapshot(), 42, 1_000, boardPiecesTransparent = true,
            lastMessage = "タイルを選択しました。\n「回転」")
    }

    @Test
    fun roundTripKeepsOrderedPilesPendingDigAndJapaneseHistory() {
        val expected = saved().let { it.copy(game = it.game.copy(logs = List(200) { n -> "記録 " + n })) }
        assertEquals(expected, GameSaveCodec.decode(GameSaveCodec.encode(expected)))
    }

    @Test
    fun captureCheckpointsKeepPendingRollDecisionAndEscapeResult() {
        val source = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler())
            .apply { startNewGame(2) }.exportSnapshot()
        val position = Position(2, 2)
        val ready = source.copy(
            engine = source.engine.copy(currentPhase = TurnPhase.CAPTURE,
                tileDiscardPile = source.engine.tileDiscardPile + listOfNotNull(source.pendingDigDrawnTile),
                players = source.engine.players.mapIndexed { i, p -> if (i == 0) p.copy(position = position) else p },
                foods = mapOf(position to listOf(FoodCard.createDummyCards(FoodType.EARTHWORM).first())),
                foodStock = source.engine.foodStock.drop(1) + source.engine.foods.values.flatten()),
            pendingDigDrawnTile = null,
        )
        for (roll in listOf(1, 6)) {
            val controller = MoguraGameController.fromSnapshot(ready, FixedDiceRoller(listOf(roll)), FixedShuffler())
            val actions = listOf(controller::captureCurrentPosition, controller::rollCaptureDice, controller::resolveCaptureRoll)
            for (action in actions) {
                assertTrue(action().success)
                val expected = SavedGame(controller.exportSnapshot(), 2, 1_000)
                assertEquals(expected, GameSaveCodec.decode(GameSaveCodec.encode(expected)))
            }
        }
    }

    @Test
    fun futureVersionIsDistinguishedFromCorruption() {
        for (version in listOf(0, 5)) {
            val unknown = JSONObject(GameSaveCodec.encode(saved())).put("formatVersion", version).toString()
            try { GameSaveCodec.decode(unknown); fail("accepted unknown version") }
            catch (e: InvalidGameSaveException) { assertEquals(GameSaveLoadIssue.UNSUPPORTED, e.issue) }
        }
    }

    @Test
    fun cpuPlayersAndDifficultiesRoundTripInStableOrderAsVersionThree() {
        for (ids in listOf(emptySet(), setOf(2), setOf(3, 1, 0), setOf(0, 1, 2, 3))) {
            val expected = saved().copy(cpuPlayerIds = ids,
                cpuDifficulties = ids.associateWith { CpuDifficulty.entries[it % 3] })
            val text = GameSaveCodec.encode(expected)
            assertEquals(expected, GameSaveCodec.decode(text))
            val root = JSONObject(text)
            assertEquals(3, root.getInt("formatVersion"))
            val array = root.getJSONArray("cpuPlayerIds")
            assertEquals(ids.sorted(), (0 until array.length()).map { array.getInt(it) })
        }
    }

    private fun token(n: Int) = "%032x".format(n)

    /** A four-player Wi-Fi match: player 0 at this device, 1 and 3 at other devices, 2 a CPU. */
    private fun wifiSaved() = saved().copy(
        cpuPlayerIds = setOf(2), cpuDifficulties = mapOf(2 to CpuDifficulty.HARD),
        wifi = SavedWifiMatch(token(1), mapOf(3 to token(13), 1 to token(11))),
    )

    @Test
    fun wifiMatchRoundTripsAsVersionFourAndOrdinaryMatchesStayVersionThree() {
        val expected = wifiSaved()
        val text = GameSaveCodec.encode(expected)
        assertEquals(expected, GameSaveCodec.decode(text))
        val root = JSONObject(text)
        assertEquals(4, root.getInt("formatVersion"))
        assertEquals(token(1), root.getString("matchId"))
        val remote = root.getJSONArray("remotePlayers")
        assertEquals(listOf(1, 3), (0 until remote.length()).map { remote.getJSONObject(it).getInt("playerId") })
        val ordinary = JSONObject(GameSaveCodec.encode(expected.copy(wifi = null)))
        assertEquals(3, ordinary.getInt("formatVersion"))
        assertFalse(ordinary.has("matchId"))
        assertFalse(ordinary.has("remotePlayers"))
    }

    @Test
    fun earlierVersionsLoadAsOrdinaryMatchesWhateverElseTheyHold() {
        val v3 = JSONObject(GameSaveCodec.encode(wifiSaved())).put("formatVersion", 3).toString()
        assertEquals(wifiSaved().copy(wifi = null), GameSaveCodec.decode(v3))
    }

    @Test
    fun versionFourRejectsARoomThatCannotBeReopened() {
        fun remote(vararg players: Pair<Any, Any>) = JSONArray().apply {
            players.forEach { (id, secret) -> put(JSONObject().put("playerId", id).put("secret", secret)) }
        }
        val invalid = listOf<JSONObject.() -> Unit>(
            { remove("matchId") },
            { put("matchId", JSONObject.NULL) },
            { put("matchId", 1) },
            { put("matchId", "") },
            // The match ID is never one of the secrets.
            { put("matchId", token(11)) },
            { remove("remotePlayers") },
            { put("remotePlayers", JSONObject.NULL) },
            // No other device.
            { put("remotePlayers", remote()) },
            // Nobody at this device, then two people at it.
            { put("remotePlayers", remote(1 to token(11), 3 to token(13), 0 to token(10))) },
            { put("remotePlayers", remote(1 to token(11))) },
            // A CPU's player, and a player who is not in the game. Nothing else is wrong with these.
            { put("remotePlayers", remote(1 to token(11), 3 to token(13), 2 to token(12))) },
            { put("remotePlayers", remote(1 to token(11), 3 to token(13), 9 to token(19))) },
            // A shared secret, a repeated player, and secrets that are missing or not secrets.
            { put("remotePlayers", remote(1 to token(11), 3 to token(11))) },
            { put("remotePlayers", remote(1 to token(11), 3 to token(13), 3 to token(14))) },
            { put("remotePlayers", remote(1 to token(11), 3 to JSONObject.NULL)) },
            { put("remotePlayers", remote(1 to token(11), 3 to "")) },
            { put("remotePlayers", remote(1 to token(11), 3 to 13)) },
            { put("remotePlayers", remote(1 to token(11), "3" to token(13))) },
            { put("remotePlayers", remote(1 to token(11)).put(JSONObject().put("playerId", 3))) },
        )
        for ((index, change) in invalid.withIndex()) {
            val text = JSONObject(GameSaveCodec.encode(wifiSaved())).apply(change).toString()
            try { GameSaveCodec.decode(text); fail("accepted invalid Wi-Fi save #$index") }
            catch (e: InvalidGameSaveException) { assertEquals(GameSaveLoadIssue.CORRUPT, e.issue) }
        }
    }

    @Test
    fun versionOneSavesLoadWithEveryPlayerHuman() {
        val expected = saved()
        val v1 = JSONObject(GameSaveCodec.encode(expected.copy(cpuPlayerIds = setOf(1),
            cpuDifficulties = mapOf(1 to CpuDifficulty.NORMAL)))).apply {
            put("formatVersion", 1)
            remove("cpuPlayerIds")
        }.toString()

        val decoded = GameSaveCodec.decode(v1)

        assertTrue(decoded.cpuPlayerIds.isEmpty())
        assertEquals(expected, decoded)
    }

    @Test
    fun versionTwoDefaultsToNormalAndVersionThreeRejectsInvalidDifficulties() {
        val base = saved().copy(cpuPlayerIds = setOf(1), cpuDifficulties = mapOf(1 to CpuDifficulty.HARD))
        val v2 = JSONObject(GameSaveCodec.encode(base)).apply {
            put("formatVersion", 2)
            remove("cpuDifficulties")
        }
        assertEquals(mapOf(1 to CpuDifficulty.NORMAL), GameSaveCodec.decode(v2.toString()).cpuDifficulties)
        val invalid = listOf(
            null, JSONObject.NULL, JSONArray(),
            JSONArray().put(JSONObject().put("playerId", 1).put("difficulty", "UNKNOWN")),
            JSONArray().put(JSONObject().put("playerId", 0).put("difficulty", "HARD")),
            JSONArray().put(JSONObject().put("playerId", 1).put("difficulty", 2)),
            JSONArray().put(JSONObject().put("playerId", "1").put("difficulty", "HARD")),
            JSONArray().put(JSONObject().put("playerId", 1).put("difficulty", "HARD"))
                .put(JSONObject().put("playerId", 1).put("difficulty", "EASY")),
        )
        for (value in invalid) {
            val root = JSONObject(GameSaveCodec.encode(base)).apply {
                if (value == null) remove("cpuDifficulties") else put("cpuDifficulties", value)
            }
            try { GameSaveCodec.decode(root.toString()); fail("accepted invalid difficulty") }
            catch (e: InvalidGameSaveException) { assertEquals(GameSaveLoadIssue.CORRUPT, e.issue) }
        }
    }

    @Test
    fun versionTwoCpuPlayerIdsAreValidatedStrictly() {
        val twoPlayers = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler()).apply { startNewGame(2) }
        val base = JSONObject(GameSaveCodec.encode(SavedGame(twoPlayers.exportSnapshot(), 1, 1, cpuPlayerIds = setOf(1))))
            .put("formatVersion", 2).toString()
        fun withIds(value: Any?) = JSONObject(base).apply {
            if (value == null) remove("cpuPlayerIds") else put("cpuPlayerIds", value)
        }.toString()
        val invalid = listOf(
            withIds(null),
            withIds(JSONObject.NULL),
            withIds(1),
            withIds("1"),
            withIds(JSONArray().put("1")),
            withIds(JSONArray().put(0.5)),
            withIds(JSONArray().put(true)),
            withIds(JSONArray().put(JSONObject.NULL)),
            withIds(JSONArray().put(1).put(1)),
            withIds(JSONArray().put(2)),
            withIds(JSONArray().put(-1)),
            withIds(JSONArray().put(1L shl 32)),
        )
        for (text in invalid) {
            try { GameSaveCodec.decode(text); fail("accepted invalid CPU players: $text".take(120)) }
            catch (e: InvalidGameSaveException) { assertEquals(GameSaveLoadIssue.CORRUPT, e.issue) }
        }
        assertEquals(setOf(0, 1), GameSaveCodec.decode(withIds(JSONArray().put(1).put(0))).cpuPlayerIds)
    }

    @Test
    fun malformedAndIncompleteSavesAreRejectedWithoutDefaults() {
        val missing = JSONObject(GameSaveCodec.encode(saved())).apply { remove("game") }.toString()
        val invalidPlayer = JSONObject(GameSaveCodec.encode(saved())).apply {
            getJSONObject("game").getJSONObject("engine").put("currentPlayerIndex", 99)
        }.toString()
        val invalidPhase = JSONObject(GameSaveCodec.encode(saved())).apply {
            getJSONObject("game").getJSONObject("engine").put("currentPhase", "UNKNOWN")
        }.toString()
        val invalidEscapes = listOf(
            JSONArray(),
            JSONArray().put(JSONObject().put("roll", 1).put("direction", "LEFT"))
                .put(JSONObject().put("roll", 2).put("direction", "BOTTOM")),
        ).map { escapeMap ->
            JSONObject(GameSaveCodec.encode(saved())).apply {
                getJSONObject("game").getJSONObject("engine").getJSONArray("foodStock").getJSONObject(0)
                    .put("type", "EARTHWORM").put("escapeMap", escapeMap)
            }.toString()
        }
        val extraFood = JSONObject(GameSaveCodec.encode(saved())).apply {
            val stock = getJSONObject("game").getJSONObject("engine").getJSONArray("foodStock")
            stock.put(stock.getJSONObject(0))
        }.toString()
        val missingTile = JSONObject(GameSaveCodec.encode(saved())).apply {
            val engine = getJSONObject("game").getJSONObject("engine")
            val tiles = engine.getJSONArray("tiles")
            engine.put("tiles", JSONArray().apply { for (index in 0 until tiles.length() - 1) put(tiles.get(index)) })
        }.toString()
        val extraTile = JSONObject(GameSaveCodec.encode(saved())).apply {
            val pile = getJSONObject("game").getJSONObject("engine").getJSONArray("tileDrawPile")
            pile.put(pile.getJSONObject(0))
        }.toString()
        val nestFood = JSONObject(GameSaveCodec.encode(saved())).apply {
            val engine = getJSONObject("game").getJSONObject("engine")
            engine.getJSONArray("foods").getJSONObject(0)
                .put("position", engine.getJSONArray("players").getJSONObject(0).getJSONObject("nestPosition"))
        }.toString()
        val opening = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler()).apply { startNewGame(2) }
        val unpreparedDig = JSONObject(GameSaveCodec.encode(SavedGame(opening.exportSnapshot(), 1, 1))).apply {
            val game = getJSONObject("game")
            game.getJSONObject("engine").getJSONArray("tileDiscardPile").put(game.getJSONObject("pendingDigDrawnTile"))
            game.put("pendingDigDrawnTile", JSONObject.NULL)
        }.toString()
        for (text in listOf("{", missing, invalidPlayer, invalidPhase, extraFood, missingTile, extraTile, nestFood, unpreparedDig) + invalidEscapes) {
            try { GameSaveCodec.decode(text); fail("accepted corrupt save") }
            catch (e: InvalidGameSaveException) { assertEquals(GameSaveLoadIssue.CORRUPT, e.issue) }
        }
    }
}
