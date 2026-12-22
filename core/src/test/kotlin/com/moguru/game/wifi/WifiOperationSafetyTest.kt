package com.moguru.game.wifi

import com.moguru.game.model.Board
import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.presenter.DigTileChoice
import com.moguru.game.presenter.GameActionResult
import com.moguru.game.presenter.MoguraGameController
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * An operation from another device reaches the same game calls as a tap on the host, with whatever
 * values that device sent (17.4, 17.8). So none of these calls may throw, and a refused one may not
 * change the game or its log.
 */
class WifiOperationSafetyTest {
    private val positions = (0 until Board.COLS).flatMap { col -> (0 until Board.ROWS).map { row -> Position(col, row) } } + listOf(
        Position(-1, 0), Position(0, -1), Position(Board.COLS, 0), Position(0, Board.ROWS),
        Position(Int.MAX_VALUE, Int.MIN_VALUE), Position(Int.MIN_VALUE, Int.MAX_VALUE),
    )
    // Not "indices": inside buildList that name is the list's own index range.
    private val foodIndices = listOf(Int.MIN_VALUE, -1, 0, 1, 2, 13, Int.MAX_VALUE)

    private val calls: List<Pair<String, (MoguraGameController) -> GameActionResult>> = buildList {
        for (position in positions) {
            add("digAt $position" to { it.digAt(position, Rotation.DEG_270) })
            add("moveTo $position" to { it.moveTo(position) })
        }
        for (index in foodIndices) {
            add("selectCaptureTarget $index" to { it.selectCaptureTarget(index) })
            add("selectRobberyTarget $index" to { it.selectRobberyTarget(index) })
        }
        for (choice in DigTileChoice.entries) add("selectPendingDigTile $choice" to { it.selectPendingDigTile(choice) })
        for (rotation in Rotation.entries) add("setPendingDigRotation $rotation" to { it.setPendingDigRotation(rotation) })
        add("confirmPendingDig" to { it.confirmPendingDig() })
        add("captureCurrentPosition" to { it.captureCurrentPosition() })
        add("robSelectedFood" to { it.robSelectedFood() })
        add("rollCaptureDice" to { it.rollCaptureDice() })
        add("resolveCaptureRoll" to { it.resolveCaptureRoll() })
        add("eatPendingFood" to { it.eatPendingFood() })
        add("carryPendingFood" to { it.carryPendingFood() })
        add("skipPhase" to { it.skipPhase() })
        add("finishTurn" to { it.finishTurn() })
    }

    @Test
    fun `no operation stops the game, and a refused one leaves it as it was`() {
        assertEquals(2 * positions.size + 2 * foodIndices.size + 15, calls.size)
        var withoutDice = 0
        for (seed in listOf(0, 2)) {
            var states = 0
            var refused = 0
            playSeededGame(seed) { live, _ ->
                val before = live.exportSnapshot()
                states++
                for ((name, call) in calls) {
                    val game = MoguraGameController.fromSnapshot(before)
                    val result = try {
                        call(game)
                    } catch (failure: RuntimeException) {
                        throw AssertionError("$name threw in state $states of seed $seed", failure)
                    }
                    if (name == "rollCaptureDice" && before.pendingCaptureRoll?.food?.escapeMap?.isEmpty() == true) {
                        // A food that cannot escape is confirmed. No dice is rolled for it, whoever asks.
                        withoutDice++
                        assertFalse(result.success, "a roll for a food that cannot escape in state $states of seed $seed")
                    }
                    if (!result.success) {
                        refused++
                        assertEquals(before, game.exportSnapshot(), "$name was refused in state $states of seed $seed")
                    }
                }
            }
            assertTrue(states > 90 && refused > states * calls.size / 2, "seed $seed: $refused refusals in $states states")
        }
        assertTrue(withoutDice > 0, "a food that cannot escape was found")
    }
}
