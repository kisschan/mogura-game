package com.moguru.game.cpu

import com.moguru.game.engine.TurnPhase
import com.moguru.game.model.*
import com.moguru.game.presenter.DigTileChoice
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.util.FixedDiceRoller
import com.moguru.game.util.FixedShuffler
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class CpuDifficultyTest {
    private fun caught(health: Int): CpuObservation {
        val game = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler())
        game.startNewGame(2)
        game.currentPlayer!!.moveTo(Position(1, 1))
        repeat(Player.MAX_HEALTH - health) { game.currentPlayer!!.reduceHealth(false) }
        game.engine!!.placeFoodAt(Position(1, 1), FoodCard.createDummyCards(FoodType.CENTIPEDE).first())
        game.engine!!.advancePhase()
        game.engine!!.advancePhase()
        check(game.captureCurrentPositionImmediately().success)
        return game.cpuObservation()
    }

    @Test fun `hard eats above four health when no public return route exists`() {
        val view = caught(5)
        assertEquals(CpuAction.Carry, StandardCpuStrategy().choose(view))
        assertEquals(CpuAction.Eat, HardCpuStrategy().choose(view))
    }

    @Test fun `hard does not waste a catch healing at maximum health`() {
        assertEquals(CpuAction.Carry, HardCpuStrategy().choose(caught(Player.MAX_HEALTH)))
    }

    @Test fun `public return route includes the future nest turn but not the current turn`() {
        val original = caught(3)
        assertNull(PublicBoard(original).returnRoute(Position(1, 1)))
        val view = original.copy(tiles = original.tiles +
            (Position(1, 1) to CpuTile(TileShape.CROSS, Direction.entries.toSet())))
        val board = PublicBoard(view)
        assertEquals(PublicBoard.ReturnRoute(1, 1), board.returnRoute(Position(1, 1)))
        assertEquals(PublicBoard.ReturnRoute(0, 0), board.returnRoute(view.currentPlayer!!.nestPosition))
    }

    @Test fun `hard carries a winning catch only with enough health to return alive`() {
        for (health in listOf(2, 3)) {
            val original = caught(health)
            val view = original.copy(
                players = original.players.mapIndexed { index, p ->
                    if (index == 0) p.copy(storedFoods = listOf(FoodType.BEETLE_LARVA)) else p
                },
                tiles = original.tiles + (Position(1, 1) to CpuTile(TileShape.CROSS, Direction.entries.toSet())),
            )
            assertEquals(if (health == 3) CpuAction.Carry else CpuAction.Eat, HardCpuStrategy().choose(view))
        }
    }

    @Test fun `normal delegates unchanged and every difficulty confirms its dig`() {
        for (difficulty in CpuDifficulty.entries) {
            val strategy = difficulty.createStrategy()
            val game = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler())
            game.startNewGame(2)
            val before = game.exportSnapshot()
            val action = strategy.choose(game.cpuObservation())!!
            assertEquals(before, game.exportSnapshot())
            assertEquals(action, strategy.choose(game.cpuObservation()))
            if (difficulty == CpuDifficulty.NORMAL) assertEquals(StandardCpuStrategy().choose(game.cpuObservation()), action)
            assertTrue(game.applyCpuAction(action).success)
            repeat(2) {
                if (game.engine!!.currentPhase == TurnPhase.DIG) {
                    assertTrue(game.applyCpuAction(strategy.choose(game.cpuObservation())!!).success)
                }
            }
            assertEquals(TurnPhase.MOVE, game.engine!!.currentPhase)
        }
    }

    @Test fun `easy turns any first tile so that it can leave every nest and keep digging`() {
        for (seat in 0..3) for (shape in TileShape.entries) {
            val game = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler())
            game.startNewGame(MoguraGameController.defaultConfigs(4), seat)
            val dig = game.digTargets().single()
            game.engine!!.boardState.placeTile(dig, HoleTile(shape))
            val actions = mutableListOf<CpuAction>()
            while (game.engine!!.currentPhase == TurnPhase.DIG && actions.size < 4) {
                actions += EasyCpuStrategy().choose(game.cpuObservation())!!
                assertTrue(game.applyCpuAction(actions.last()).success)
            }
            assertEquals(CpuAction.ConfirmDig, actions.last(), "seat=$seat shape=$shape $actions")
            assertTrue(dig in game.moveTargets(), "seat=$seat shape=$shape $actions")
            assertTrue(PublicBoard(game.cpuObservation()).digTargetsFrom(dig).isNotEmpty(), "seat=$seat shape=$shape $actions")
        }
    }

    private fun diggingL(
        seat: Int,
        mole: Position,
        dig: Position,
        selected: Rotation,
        carried: FoodType? = null,
        tiles: Map<Position, CpuTile> = emptyMap(),
        drawn: TileShape? = null,
    ): CpuObservation {
        val game = MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler())
        game.startNewGame(MoguraGameController.defaultConfigs(2), seat)
        val start = game.cpuObservation()
        val candidates = mapOf(DigTileChoice.REVEALED to TileShape.L_SHAPE) + listOfNotNull(drawn?.let { DigTileChoice.DRAWN to it })
        return start.copy(
            players = start.players.map {
                if (it.id == start.currentPlayerId) it.copy(position = mole, carriedFood = carried) else it
            },
            tiles = start.tiles + tiles +
                (dig to CpuTile(TileShape.L_SHAPE, HoleTile(TileShape.L_SHAPE).rotate(selected).openSides)),
            pendingDig = CpuDigPlacement(dig, candidates, DigTileChoice.REVEALED, selected),
            legalActions = candidates.keys.flatMap { choice -> Rotation.entries.map { CpuAction.PrepareDig(choice, it) } } -
                CpuAction.PrepareDig(DigTileChoice.REVEALED, selected) + CpuAction.ConfirmDig,
        )
    }

    @Test fun `easy turns the tile toward its nest while carrying food`() {
        val view = diggingL(1, Position(4, 2), Position(4, 1), Rotation.DEG_0, FoodType.CENTIPEDE)
        val action = EasyCpuStrategy().choose(view) as CpuAction.PrepareDig
        assertEquals(setOf(Direction.BOTTOM, Direction.RIGHT), HoleTile(TileShape.L_SHAPE).rotate(action.rotation).openSides)
    }

    @Test fun `easy does not cut a finished route to its nest while carrying food`() {
        val view = diggingL(1, Position(3, 1), Position(4, 1), Rotation.DEG_270, FoodType.CENTIPEDE, mapOf(
            Position(3, 1) to CpuTile(TileShape.T_SHAPE, setOf(Direction.TOP, Direction.RIGHT, Direction.BOTTOM)),
            Position(3, 2) to CpuTile(TileShape.T_SHAPE, setOf(Direction.TOP, Direction.LEFT, Direction.RIGHT)),
            Position(4, 2) to CpuTile(TileShape.L_SHAPE, setOf(Direction.TOP, Direction.LEFT)),
        ))
        assertTrue(view.currentPlayer!!.nestPosition in PublicBoard(view).reachableIncludingCurrent())
        assertEquals(CpuAction.ConfirmDig, EasyCpuStrategy().choose(view))
    }

    @Test fun `easy does not cut a finished route to food for a nearer closed one`() {
        val upright = CpuTile(TileShape.STRAIGHT, setOf(Direction.TOP, Direction.BOTTOM))
        val view = diggingL(0, Position(1, 1), Position(2, 1), Rotation.DEG_90, tiles = mapOf(
            Position(1, 1) to CpuTile(TileShape.STRAIGHT, setOf(Direction.LEFT, Direction.RIGHT)),
            Position(3, 1) to upright,
            Position(3, 2) to upright,
        ))
        assertTrue(Position(2, 2) in view.foods && Position(3, 2) in view.foods)
        assertTrue(Position(3, 2) in PublicBoard(view).reachableIncludingCurrent())
        assertEquals(CpuAction.ConfirmDig, EasyCpuStrategy().choose(view))
    }

    @Test fun `easy uses the drawn tile when the revealed one cannot open toward its goal`() {
        val view = diggingL(0, Position(2, 1), Position(1, 1), Rotation.DEG_0, FoodType.CENTIPEDE, drawn = TileShape.STRAIGHT)
        val action = EasyCpuStrategy().choose(view) as CpuAction.PrepareDig
        assertEquals(DigTileChoice.DRAWN, action.choice)
        assertEquals(setOf(Direction.LEFT, Direction.RIGHT), HoleTile(TileShape.STRAIGHT).rotate(action.rotation).openSides)
    }

    @Test fun `easy steps onto an equally near tile from which it can dig to food`() {
        val view = diggingL(0, Position(2, 1), Position(3, 1), Rotation.DEG_0, tiles = mapOf(
            Position(2, 1) to CpuTile(TileShape.STRAIGHT, setOf(Direction.LEFT, Direction.RIGHT))))
        val step = CpuAction.Move(Position(3, 1))
        assertEquals(step, EasyCpuStrategy().choose(
            view.copy(phase = TurnPhase.MOVE, pendingDig = null, legalActions = listOf(step, CpuAction.Skip))))
    }

    @Test fun `easy does not step onto a dead end beside its nest while carrying food`() {
        val view = diggingL(0, Position(2, 1), Position(1, 1), Rotation.DEG_180, FoodType.CENTIPEDE, mapOf(
            Position(2, 1) to CpuTile(TileShape.L_SHAPE, setOf(Direction.LEFT, Direction.BOTTOM))))
        assertEquals(CpuAction.Skip, EasyCpuStrategy().choose(view.copy(phase = TurnPhase.MOVE, pendingDig = null,
            legalActions = listOf(CpuAction.Move(Position(1, 1)), CpuAction.Skip))))
    }

    @Test fun `easy steps onto reachable food instead of waiting beside it`() {
        val food = Position(2, 2)
        val view = diggingL(0, Position(2, 1), food, Rotation.DEG_90, tiles = mapOf(
            Position(2, 1) to CpuTile(TileShape.STRAIGHT, setOf(Direction.TOP, Direction.BOTTOM))))
        assertEquals(CpuAction.Move(food), EasyCpuStrategy().choose(view.copy(phase = TurnPhase.MOVE, pendingDig = null,
            foods = view.foods.filterKeys { it == food }, legalActions = listOf(CpuAction.Move(food), CpuAction.Skip))))
    }
}
