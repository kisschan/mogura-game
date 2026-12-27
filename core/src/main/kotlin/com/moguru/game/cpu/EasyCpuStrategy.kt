package com.moguru.game.cpu

import com.moguru.game.engine.GameState
import com.moguru.game.engine.TurnPhase
import com.moguru.game.model.*
import com.moguru.game.presenter.directionBetween

/** Local, deterministic decisions without comparing the moves after a dig or planning raids. */
class EasyCpuStrategy : CpuStrategy {
    override fun choose(observation: CpuObservation): CpuAction? {
        val player = observation.currentPlayer ?: return null
        if (observation.gameState != GameState.PLAYING || observation.waitingForCapture) return null
        val board = PublicBoard(observation)
        val goals = if (player.carriedFood != null) listOf(player.nestPosition)
            else observation.foods.filterValues { it.isNotEmpty() }.keys.toList()
        fun goalDistance(from: Position) = goals.minOfOrNull { board.distance(from, it) } ?: 0
        val action = when (observation.phase) {
            TurnPhase.DIG -> {
                val canReachGoal = board.reachableIncludingCurrent().any { it in goals }
                observation.pendingDig?.let { if (canReachGoal) CpuAction.ConfirmDig else chooseTile(it, player.position, ::goalDistance) }
                    ?: observation.legalActions.filterIsInstance<CpuAction.RevealDig>().minByOrNull { goalDistance(it.position) }
            }
            TurnPhase.MOVE -> {
                val choices = listOfNotNull(CpuAction.Skip.takeIf { it in observation.legalActions }) +
                    observation.legalActions.filterIsInstance<CpuAction.Move>()
                choices.maxByOrNull { choice ->
                    val position = (choice as? CpuAction.Move)?.position ?: player.position
                    // Where the next dig can lead comes before mere nearness, or a near dead end would hold the mole.
                    val nextDig = board.digTargetsFrom(position).minOfOrNull(::goalDistance) ?: (goalDistance(position) + 1)
                    CpuRank(
                        if (player.health > board.turnCost(position)) 1.0 else 0.0,
                        if (position in goals) 1.0 else 0.0,
                        -nextDig.toDouble(),
                        -goalDistance(position).toDouble(),
                        -board.turnCost(position).toDouble(),
                    )
                }
            }
            TurnPhase.CAPTURE -> observation.legalActions.filterIsInstance<CpuAction.Capture>().maxByOrNull {
                expectedFood(observation, observation.foods[player.position].orEmpty()[it.foodIndex]) { type ->
                    board.captureChance(type, player.position)
                }
            } ?: CpuAction.Skip
            TurnPhase.DECIDE -> when {
                observation.pendingFood != null -> if (player.health <= 4) CpuAction.Eat else CpuAction.Carry
                observation.legalActions.any { it is CpuAction.Rob } -> observation.legalActions.first { it is CpuAction.Rob }
                player.health <= 2 && CpuAction.Eat in observation.legalActions -> CpuAction.Eat
                else -> CpuAction.Skip
            }
            TurnPhase.END -> CpuAction.FinishTurn
            null -> null
        }
        return action?.takeIf { it in observation.legalActions } ?: observation.legalActions.firstOrNull()
    }

    /** Opens one of the two public tiles toward the mole, then toward the goal, without comparing the moves that follow. */
    private fun chooseTile(dig: CpuDigPlacement, mole: Position, goalDistance: (Position) -> Int): CpuAction {
        // The current tile and rotation come first, so an equally good one is confirmed instead of changed again.
        val options = dig.candidates.keys.sortedByDescending { it == dig.selectedChoice }.flatMap { choice ->
            Rotation.entries.sortedByDescending { it == dig.selectedRotation }.map { CpuAction.PrepareDig(choice, it) }
        }
        val best = options.maxBy { option ->
            val openSides = HoleTile(dig.candidates.getValue(option.choice)).rotate(option.rotation).openSides
            val exits = dig.position.neighbors().filter { directionBetween(dig.position, it) in openSides }
            CpuRank(
                if (mole in exits) 1.0 else 0.0,
                -((exits - mole).minOfOrNull(goalDistance) ?: 0).toDouble(),
            )
        }
        return if (best == CpuAction.PrepareDig(dig.selectedChoice, dig.selectedRotation)) CpuAction.ConfirmDig else best
    }
}

/** Lexicographic evaluation; equal choices retain the stable public action order. */
internal class CpuRank(private vararg val values: Double) : Comparable<CpuRank> {
    fun then(value: Double) = CpuRank(*values, value)

    override fun compareTo(other: CpuRank): Int {
        for (index in 0 until minOf(values.size, other.values.size)) {
            val comparison = values[index].compareTo(other.values[index])
            if (comparison != 0) return comparison
        }
        return values.size.compareTo(other.values.size)
    }
}

/** Fixed public prior, never the real stock contents or order. */
internal fun expectedFood(view: CpuObservation, food: CpuFood, evaluate: (FoodType) -> Double): Double {
    food.type?.let { return evaluate(it) }
    val types = FoodType.entries.filter { view.players.size == 4 || it != FoodType.FROG }
    return types.sumOf { it.cardCount * evaluate(it) } / types.sumOf { it.cardCount }
}
