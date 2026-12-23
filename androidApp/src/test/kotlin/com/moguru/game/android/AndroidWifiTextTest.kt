package com.moguru.game.android

import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.model.Position
import com.moguru.game.wifi.WifiSeatKind
import com.moguru.game.wifi.WifiStartBlocker
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** What the Wi-Fi screens say (requirements 17.2, 17.3, 17.5 to 17.7), apart from their layout. */
class AndroidWifiTextTest {
    private fun seat(
        kind: WifiSeatKind,
        occupied: Boolean = true,
        connected: Boolean = true,
        start: Boolean = false,
    ) = AndroidWifiSeatUiState(
        seatIndex = 1, kind = kind, playerId = 2, name = "モグミ", nestPosition = Position(5, 1),
        cpuDifficulty = CpuDifficulty.HARD, occupied = occupied, connected = connected, isStartPlayer = start,
    )

    @Test
    fun `every reason is told in words of its own`() {
        val texts = AndroidWifiNotice.entries.map(::wifiNoticeText) to AndroidWifiJoinFailure.entries.map(::wifiJoinFailureText)
        val pauses = AndroidWifiPause.entries.map(::wifiPauseText)
        for (list in listOf(texts.first, texts.second, pauses)) {
            assertTrue(list.none(String::isBlank))
            assertEquals(list.size, list.toSet().size)
        }
    }

    @Test
    fun `a room that cannot be entered says why and what to check`() {
        // 17.2.
        assertTrue("満員" in wifiJoinFailureText(AndroidWifiJoinFailure.FULL))
        assertTrue("対戦中" in wifiJoinFailureText(AndroidWifiJoinFailure.IN_GAME))
        assertTrue("更新" in wifiJoinFailureText(AndroidWifiJoinFailure.VERSION))
        val unreachable = wifiJoinFailureText(AndroidWifiJoinFailure.UNREACHABLE)
        assertTrue("同じWi-Fi" in unreachable && "ゲスト用Wi-Fi" in unreachable)
        assertTrue("Wi-Fiにつながっていません" in wifiNoticeText(AndroidWifiNotice.OFFLINE))
        assertTrue("更新" in wifiNoticeText(AndroidWifiNotice.VERSION))
    }

    @Test
    fun `a listed room shows its number, and its free seats or that this device is in it`() {
        val room = AndroidWifiFoundRoomUiState(key = "k", roomNumber = "0042", openSeats = 2, mine = false)
        assertEquals("部屋 0042　空き2席", wifiFoundRoomLabel(room))
        assertEquals("部屋 0042　参加中", wifiFoundRoomLabel(room.copy(openSeats = 0, mine = true)))

        val join = AndroidWifiJoinUiState(
            rooms = listOf(room), offline = false, connecting = false, returning = false, automatic = false,
            failure = null, confirmOtherMatch = false, canForget = false,
        )
        assertNull(wifiJoinStatusText(join))
        assertTrue("探しています" in requireNotNull(wifiJoinStatusText(join.copy(rooms = emptyList()))))
        assertTrue("接続しています" in requireNotNull(wifiJoinStatusText(join.copy(connecting = true))))
        // What a returning device is told when its room does not turn up (17.6), whatever else does.
        val waiting = join.copy(rooms = emptyList(), returning = true, automatic = true)
        val returning = requireNotNull(wifiJoinStatusText(waiting))
        assertTrue("自動で入ります" in returning && "親機が部屋を開いているか" in returning && "同じWi-Fi" in returning)
        assertEquals(returning, wifiJoinStatusText(waiting.copy(rooms = listOf(room), failure = AndroidWifiJoinFailure.UNREACHABLE)))
        // Its room was found and does not answer: nobody waits there for something that does not come by itself.
        val found = requireNotNull(wifiJoinStatusText(waiting.copy(rooms = listOf(room, room.copy(mine = true)))))
        assertTrue("「参加中」の部屋を選ぶと" in found)
        assertFalse("探しています" in found || "自動で" in found)
        // Once a host has refused, nothing is entered by itself any more: only the reason is left.
        val refused = join.copy(returning = true, failure = AndroidWifiJoinFailure.NO_SEAT)
        assertNull(wifiJoinStatusText(refused))
        assertFalse("戻る部屋" in requireNotNull(wifiJoinStatusText(refused.copy(rooms = emptyList()))))
        assertTrue("Wi-Fiにつながっていません" in requireNotNull(wifiJoinStatusText(join.copy(offline = true, connecting = true))))
    }

    @Test
    fun `the start button says what is still missing`() {
        // 17.3.
        assertNull(wifiStartBlockerText(null, offline = false))
        val reasons = WifiStartBlocker.entries.map { requireNotNull(wifiStartBlockerText(it, offline = false)) }
        assertEquals(reasons.size, reasons.toSet().size)
        assertTrue("1つ以上" in reasons[WifiStartBlocker.NO_PARTICIPANT_SEAT.ordinal])
        assertTrue("埋まる" in reasons[WifiStartBlocker.OPEN_SEAT.ordinal])
        assertTrue("切断中" in reasons[WifiStartBlocker.PARTICIPANT_DISCONNECTED.ordinal])
        assertTrue("Wi-Fi" in requireNotNull(wifiStartBlockerText(null, offline = true)))
        assertTrue("Wi-Fi" in requireNotNull(wifiStartBlockerText(WifiStartBlocker.OPEN_SEAT, offline = true)))
    }

    @Test
    fun `a seat shows whose it is, who is in it and whether that device is connected`() {
        // 17.3.
        assertEquals("P2: モグミ（自分）", wifiSeatTitle(seat(WifiSeatKind.PARTICIPANT), mine = true))
        assertEquals("P2: モグミ", wifiSeatTitle(seat(WifiSeatKind.PARTICIPANT), mine = false))
        assertEquals("親機", wifiSeatStatusText(seat(WifiSeatKind.HOST)))
        assertEquals("CPU（つよい）", wifiSeatStatusText(seat(WifiSeatKind.CPU)))
        assertEquals("参加者の席：参加待ち", wifiSeatStatusText(seat(WifiSeatKind.PARTICIPANT, occupied = false, connected = false)))
        assertEquals("参加者：接続中", wifiSeatStatusText(seat(WifiSeatKind.PARTICIPANT)))
        assertEquals("参加者：切断中", wifiSeatStatusText(seat(WifiSeatKind.PARTICIPANT, connected = false)))
        assertEquals("参加者：接続中・巣B（右上）・先手", wifiSeatSummaryText(seat(WifiSeatKind.PARTICIPANT, start = true)))
        assertEquals("CPU（つよい）・巣B（右上）", wifiSeatSummaryText(seat(WifiSeatKind.CPU)))
        // The two kinds the host chooses between, in the words of 17.3.
        assertEquals(listOf("参加者の席", "CPU"), listOf(false, true).map(::wifiSeatKindLabel))
    }

    @Test
    fun `a room tells the host its address and a participant whom it waits for`() {
        val room = AndroidWifiRoomUiState(
            host = true, roomNumber = "0042", address = "192.168.0.10", seats = emptyList(), mySeat = 0,
            startBlocker = null, offline = false, waitingForHost = false, confirmRemoval = emptyList(),
        )
        assertEquals("接続先 192.168.0.10", wifiRoomAddressText(room))
        assertTrue("準備" in wifiRoomAddressText(room.copy(address = null)))
        assertTrue("Wi-Fiにつながっていません" in wifiRoomAddressText(room.copy(address = null, offline = true)))

        val joined = room.copy(host = false, roomNumber = null, address = null)
        assertTrue("始めるのを待っています" in wifiRoomWaitingText(joined))
        assertTrue("親機を待っています" in wifiRoomWaitingText(joined.copy(waitingForHost = true)))
        assertTrue("Wi-Fiにつながっていません" in wifiRoomWaitingText(joined.copy(waitingForHost = true, offline = true)))
    }

    @Test
    fun `leaving is closing the room on the host and leaving the match on a participant's device`() {
        // 17.5, 17.6.
        assertEquals("部屋を閉じる", wifiLeaveLabel(host = true))
        assertEquals("対戦を抜ける", wifiLeaveLabel(host = false))
        assertEquals("部屋を閉じる", wifiRoomLeaveLabel(host = true))
        assertEquals("部屋を出る", wifiRoomLeaveLabel(host = false))
        assertTrue(wifiLeaveQuestion(host = true).startsWith("部屋を閉じ"))
        assertTrue(wifiLeaveQuestion(host = false).startsWith("対戦を抜け"))
        // The host keeps its save, and the participant its seat (17.6, 17.7).
        assertTrue("続きから" in wifiLeaveConsequence(host = true, finished = false))
        assertTrue("戻れます" in wifiLeaveConsequence(host = false, finished = false))
        // Nothing of that is left once the match is over.
        assertEquals(wifiLeaveConsequence(host = true, finished = true), wifiLeaveConsequence(host = false, finished = true))
        assertNotEquals(wifiLeaveConsequence(host = true, finished = false), wifiLeaveConsequence(host = true, finished = true))
    }

    @Test
    fun `a waiting match says whom it waits for`() {
        // 17.6: the host's own reasons read differently on a participant's device.
        assertTrue("親機を待って" in wifiPauseText(AndroidWifiPause.HOST_AWAY))
        assertTrue("親機の操作" in wifiPauseText(AndroidWifiPause.HOST_SCREEN))
        assertTrue("親機の保存" in wifiPauseText(AndroidWifiPause.HOST_SAVE))
        assertTrue("親機の対応" in wifiPauseText(AndroidWifiPause.HOST_CPU))
        assertTrue("切断中の参加者" in wifiPauseText(AndroidWifiPause.PARTICIPANT_AWAY))
        assertTrue("この端末" in wifiPauseText(AndroidWifiPause.OFFLINE))
    }

    @Test
    fun `nothing after a Wi-Fi match reads as a rematch`() {
        // 17.5.
        for (host in listOf(true, false)) {
            val text = wifiResultInstruction(host)
            assertTrue(wifiLeaveLabel(host) in text, text)
            assertFalse("再戦" in text || "もう一度" in text, text)
            // No longer than the room kept for it, so the board stays where it is.
            assertTrue(text.length <= 26, text)
        }
    }

    @Test
    fun `the resume screen names a saved Wi-Fi match as one`() {
        // 17.7.
        val saved = GamePersistenceUiState(hasSavedGame = true, playerCount = 3, currentPlayerName = "モグタ")
        assertEquals("3人プレイ・モグタ の番", savedGameStatusText(saved))
        assertEquals("Wi-Fi対戦・3人プレイ・モグタ の番", savedGameStatusText(saved.copy(wifi = true)))
        assertEquals("前回のゲームが終了しました", savedGameStatusText(saved.copy(finished = true)))
        assertEquals("Wi-Fi対戦・前回のゲームが終了しました", savedGameStatusText(saved.copy(wifi = true, finished = true)))
    }

    @Test
    fun `the screen stays on for ten minutes after the last thing that happened`() {
        // 17.5.
        assertEquals(600_000L, WIFI_SCREEN_ON_MILLIS)
    }
}
