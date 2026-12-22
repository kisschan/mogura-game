package com.moguru.game.wifi

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.cpu.applyCpuAction
import com.moguru.game.cpu.cpuObservation
import com.moguru.game.engine.GameState
import com.moguru.game.engine.PlayerConfig
import com.moguru.game.presenter.GameActionResult
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.util.DiceRoller
import com.moguru.game.util.Shuffler
import kotlin.random.Random

/** A controller whose dice and shuffles follow [seed]. */
internal fun seededController(seed: Int): MoguraGameController {
    val dice = Random(seed)
    val cards = Random(seed)
    return MoguraGameController(
        object : DiceRoller { override fun roll() = dice.nextInt(1, 7) },
        object : Shuffler { override fun <T> shuffle(list: List<T>) = list.shuffled(cards) },
    )
}

/**
 * Plays a whole game with the standard CPU, one operation at a time, and hands every state to [onState]
 * together with the result that led to it (null for the opening state).
 */
internal fun playSeededGame(
    seed: Int,
    configs: List<PlayerConfig> = MoguraGameController.defaultConfigs(2 + seed % 3),
    startPlayerIndex: Int = 0,
    onState: (MoguraGameController, GameActionResult?) -> Unit,
) {
    val game = seededController(seed)
    check(game.startNewGame(configs, startPlayerIndex).success)
    val policy = CpuDifficulty.NORMAL.createStrategy()
    onState(game, null)
    var steps = 0
    while (game.engine!!.gameState == GameState.PLAYING && steps++ < 3000) {
        val pending = game.pendingCaptureRoll
        val result = when {
            pending == null -> game.applyCpuAction(policy.choose(game.cpuObservation())!!)
            pending.roll == null && pending.food.escapeMap.isNotEmpty() -> game.rollCaptureDice()
            else -> game.resolveCaptureRoll()
        }
        check(result.success) { result.message }
        onState(game, result)
    }
    check(game.engine!!.gameState == GameState.FINISHED) { "seed $seed did not finish" }
}
