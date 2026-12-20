package com.moguru.game.gui

import com.moguru.game.engine.GameState
import com.moguru.game.model.FoodCard
import com.moguru.game.model.FoodType
import com.moguru.game.presenter.MoguraGameController
import javax.swing.JLabel
import javax.swing.plaf.basic.BasicHTML
import javax.swing.text.View
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DesktopGameStatusTest {
    @Test
    fun `elimination result names the winner instead of requesting another turn`() {
        val controller = MoguraGameController().apply { startNewGame(2) }
        repeat(3) { controller.engine!!.advancePhase() }
        repeat(12) { controller.currentPlayer!!.reduceHealth(false) }
        assertTrue(controller.finishTurn().success)
        assertEquals(GameState.FINISHED, controller.engine!!.gameState)
        assertFinishedWinner(controller)
    }

    @Test
    fun `score result names the winner and removes the active turn title`() {
        val controller = MoguraGameController().apply { startNewGame(2) }
        controller.currentPlayer!!.apply {
            carryFood(FoodCard(FoodType.FROG, emptyMap(), isFaceDown = false))
            storeFood()
        }
        assertEquals(GameState.FINISHED, controller.engine!!.checkGameOver())
        assertFinishedWinner(controller)
    }

    @Test
    fun `own nest meal names only the choices that are available`() {
        val controller = MoguraGameController().apply { startNewGame(2) }
        controller.currentPlayer!!.carryFood(FoodCard(FoodType.BEETLE_LARVA, emptyMap(), isFaceDown = false))
        repeat(2) { controller.engine!!.advancePhase() }
        controller.resolveCurrentPlayerPositionEffects()
        assertTrue(controller.skipPhase().success)
        val actions = controller.playScreenUiState().actionAvailability
        assertTrue(actions.canEat && actions.canEndTurn)
        assertFalse(actions.canCarry || actions.canRob)

        assertEquals("巣のエサを食べるか、ターン終了を選んでください。", desktopGameStatusText(controller))
    }

    @Test
    fun `status hint wraps inside the side panel instead of running past its edge`() {
        val label = JLabel(desktopStatusHtml(desktopPendingDigStatus("めくったタイル", "L字タイル")))
        val view = label.getClientProperty(BasicHTML.propertyKey) as View
        assertTrue(view.getMinimumSpan(View.X_AXIS) <= 320f, "the hint needs ${view.getMinimumSpan(View.X_AXIS)} px")
    }

    @Test
    fun `all eliminated result shows draw instead of a player turn`() {
        val controller = MoguraGameController().apply { startNewGame(2) }
        controller.engine!!.players.forEach { player -> repeat(13) { player.reduceHealth(false) } }
        assertEquals(GameState.FINISHED, controller.engine!!.checkGameOver())
        assertTrue(desktopGameStatusText(controller).contains("ドロー"))
        assertEquals("ゲーム終了", desktopCurrentPlayerDisplay(controller).titleText)
        assertEquals(null, desktopCurrentPlayerDisplay(controller).playerId)
    }

    private fun assertFinishedWinner(controller: MoguraGameController) {
        val winner = controller.engine!!.checkWinCondition()!!
        assertTrue(desktopGameStatusText(controller).contains("${winner.name} の勝利"))
        assertFalse(desktopGameStatusText(controller).contains("ターンを終了"))
        val display = desktopCurrentPlayerDisplay(controller)
        assertEquals(winner.id, display.playerId)
        assertEquals("${winner.name} の勝利", display.titleText)
        assertEquals("ゲーム終了", display.phaseText)
    }
}
