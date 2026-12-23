package com.moguru.game.android

import android.view.View
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** What of the Wi-Fi screens only a device can show: touch and the screen's own timer (requirements 17.5, 17.6). */
class WifiScreensComposeTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun aPausedMatchIsLeftByATapContainingASmallPointerMoveAndNothingBehindItIsTapped() {
        var leaves = 0
        var behind = 0
        composeRule.setContent {
            MaterialTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.fillMaxSize().clickable { behind++ })
                    WifiPauseOverlay(
                        AndroidWifiPlayUiState(
                            host = true,
                            address = "192.168.0.10",
                            playerId = 0,
                            pauses = listOf(AndroidWifiPause.PARTICIPANT_AWAY),
                            awayPlayerIds = listOf(1),
                        ),
                        onLeave = { leaves++ },
                    )
                }
            }
        }
        // A device whose list does not find the match can type this in (17.2, 17.6).
        composeRule.onNodeWithText("接続先 192.168.0.10").assertIsDisplayed()

        composeRule.onNodeWithTag(WIFI_PAUSE_LEAVE_TEST_TAG).performTouchInput {
            down(center)
            moveBy(Offset(1f, 1f))
            up()
        }
        composeRule.onNodeWithTag(WIFI_PAUSE_TEST_TAG).performTouchInput { click(Offset(8f, 8f)) }
        composeRule.runOnIdle {
            assertEquals(1, leaves)
            assertEquals(0, behind)
        }
    }

    @Test
    fun theScreenStaysOnForTenMinutesAfterTheLastThingThatHappened() {
        lateinit var view: View
        var activity by mutableStateOf<Long?>(1L)
        composeRule.setContent {
            view = LocalView.current
            WifiKeepScreenOn(activity)
        }
        composeRule.runOnIdle { assertTrue(view.keepScreenOn) }

        // The ten minutes start again with everything that happens.
        composeRule.mainClock.advanceTimeBy(WIFI_SCREEN_ON_MILLIS / 2)
        composeRule.runOnIdle { activity = 2L }
        composeRule.waitForIdle()
        composeRule.mainClock.advanceTimeBy(WIFI_SCREEN_ON_MILLIS - 1_000)
        composeRule.runOnIdle { assertTrue(view.keepScreenOn) }
        composeRule.mainClock.advanceTimeBy(2_000)
        composeRule.runOnIdle { assertFalse(view.keepScreenOn) }

        // Once the match is over the device turns its screen off as usual.
        composeRule.runOnIdle { activity = 3L }
        composeRule.runOnIdle { assertTrue(view.keepScreenOn) }
        composeRule.runOnIdle { activity = null }
        composeRule.runOnIdle { assertFalse(view.keepScreenOn) }
    }
}
