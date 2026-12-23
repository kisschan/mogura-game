package com.moguru.game.android

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.util.FixedDiceRoller
import com.moguru.game.util.FixedShuffler
import com.moguru.game.wifi.WifiSeatKind
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** The Wi-Fi part of a save (requirements 17.7), apart from how it is written to the file. */
class AndroidWifiSaveTest {
    private fun token(n: Int) = "%032x".format(n)
    private val matchId = token(1)

    private fun game(players: Int) =
        MoguraGameController(FixedDiceRoller(listOf(6)), FixedShuffler()).apply { startNewGame(players) }.exportSnapshot()

    private fun save(
        players: Int,
        cpu: Set<Int> = emptySet(),
        remote: Map<Int, String>,
        id: String = matchId,
    ) = SavedGame(
        game(players), 1, 1, cpuPlayerIds = cpu, cpuDifficulties = cpu.associateWith { CpuDifficulty.HARD },
        wifi = SavedWifiMatch(id, remote),
    )

    @Test
    fun `a wifi save reopens its room with every seat as it was`() {
        val saved = save(4, cpu = setOf(2), remote = mapOf(1 to token(11), 3 to token(13)))
        saved.requireOperators()

        val room = requireNotNull(saved.wifiRoom())

        assertEquals(matchId, room.matchId)
        assertTrue(room.started)
        assertEquals(saved.game.engine.players.map { it.id }, room.seats.map { it.playerId })
        assertEquals(saved.game.engine.players.map { it.nestPosition }, room.seats.map { it.nestPosition })
        assertEquals(
            listOf(WifiSeatKind.HOST, WifiSeatKind.PARTICIPANT, WifiSeatKind.CPU, WifiSeatKind.PARTICIPANT),
            room.seats.map { it.kind },
        )
        assertEquals(mapOf(1 to token(11), 3 to token(13)), room.remoteSecrets)
        assertEquals(mapOf(2 to CpuDifficulty.HARD), room.cpuDifficulties)
        // Every participant still has to come back.
        assertTrue(room.seats.none { it.connected })
    }

    @Test
    fun `a save without the wifi part is an ordinary match`() {
        val saved = SavedGame(game(2), 1, 1, cpuPlayerIds = setOf(1))
        saved.requireOperators()
        assertNull(saved.wifiRoom())
    }

    @Test
    fun `a wifi save that describes no possible room is damaged`() {
        val damaged = mapOf(
            // Each of these has exactly one person at this device, so only the named fault is wrong.
            "no other device" to save(2, cpu = setOf(1), remote = emptyMap()),
            "another device's player is not in the game" to save(2, remote = mapOf(1 to token(11), 3 to token(13))),
            "another device's player is also a CPU" to save(2, cpu = setOf(1), remote = mapOf(1 to token(11))),
            "nobody is at this device" to save(2, cpu = setOf(0), remote = mapOf(1 to token(11))),
            "two people are at this device" to save(3, remote = mapOf(1 to token(11))),
            "two seats share a secret" to save(3, remote = mapOf(1 to token(11), 2 to token(11))),
            "a secret is missing" to save(2, remote = mapOf(1 to "")),
            "a secret is too short" to save(2, remote = mapOf(1 to token(11).drop(1))),
            "a secret is not hexadecimal" to save(2, remote = mapOf(1 to "g" + token(11).drop(1))),
            "a secret is the match id" to save(2, remote = mapOf(1 to matchId)),
            "the match id is missing" to save(2, remote = mapOf(1 to token(11)), id = ""),
            "the match id is in upper case" to save(2, remote = mapOf(1 to token(11)), id = "A" + matchId.drop(1)),
        )
        for ((why, saved) in damaged) {
            assertThrows(IllegalArgumentException::class.java, { saved.requireOperators() }, why)
        }
        // The same game with a possible room is accepted.
        save(2, remote = mapOf(1 to token(11))).requireOperators()
        save(3, cpu = setOf(2), remote = mapOf(1 to token(11))).requireOperators()
    }
}
