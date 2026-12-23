package com.moguru.game.android

import com.moguru.game.wifi.WifiReturnInfo
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

/** What a participant's device stores to return to its room (requirements 17.7), apart from the file itself. */
class WifiReturnRepositoryTest {
    private val info = WifiReturnInfo("%032x".format(1), "%032x".format(2))

    @Test
    fun `what is stored is read back, and nothing else is anything to return with`() {
        val text = encodeWifiReturn(info)
        assertEquals(info, decodeWifiReturn(text))
        // A file cut off anywhere while it was written is not taken for a complete one.
        for (length in text.indices) {
            assertNull(decodeWifiReturn(text.take(length)), "accepted the first $length characters")
        }
        val damaged = listOf(
            text + "\n", text + "x", " $text", text.replace("\n", "\r\n"), "2" + text.drop(1),
            text.replace(info.matchId, ""),
            text.replace(info.secret, "g" + info.secret.drop(1)),
            text.replace(info.secret, info.secret.replace('0', 'A')),
            // The secret of a seat is never the match ID, which is announced to everyone.
            text.replace(info.secret, info.matchId),
        )
        for (other in damaged) assertNull(decodeWifiReturn(other), "accepted \"$other\"")
    }
}
