package com.moguru.game.android

import com.moguru.game.cpu.CpuDifficulty

import android.content.ClipData
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.inset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.imageResource
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupPositionProvider
import androidx.compose.ui.window.PopupProperties
import androidx.lifecycle.viewmodel.compose.viewModel
import com.moguru.game.engine.TurnPhase
import com.moguru.game.model.Direction
import com.moguru.game.model.FoodType
import com.moguru.game.model.Player
import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.model.TileShape
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.CaptureTargetDisplay
import com.moguru.game.presenter.CaptureOutcomeDisplay
import com.moguru.game.presenter.CaptureOutcomeKind
import com.moguru.game.presenter.DigCandidateDisplay
import com.moguru.game.presenter.DigTileChoice
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.FoodDecisionSource
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.presenter.RobberyTargetDisplay
import com.moguru.game.presenter.displayName
import com.moguru.game.tutorial.TutorialControl
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal const val BOARD_HIGHLIGHT_Z = 15f
internal const val BOARD_TILE_Z = 20f
internal const val BOARD_CONNECTION_PORT_Z = 32f
internal const val BOARD_FOOD_Z = 40f
internal const val BOARD_PLAYER_BASE_Z = 45f
internal const val BOARD_CURRENT_CELL_RING_Z = 72f
internal const val BOARD_SELECTED_MOVE_RING_Z = 74f
internal const val BOARD_CURRENT_PLAYER_OUTLINE_Z = 75f
/** Practice frames stay above every existing mark and below the click targets. */
internal const val BOARD_TUTORIAL_TARGET_Z = 77f
internal const val BOARD_CLICK_TARGET_Z = 80f

internal val MOBILE_PLAY_HUD_HEIGHT = 56.dp
internal val MOBILE_PLAY_HORIZONTAL_PADDING = 8.dp
internal val MOBILE_PLAY_VERTICAL_PADDING = 4.dp
internal val MOBILE_PLAY_GAP = 4.dp
internal val MOBILE_PLAY_MAX_BOARD_WIDTH = 420.dp
internal val ACTION_BAR_VERTICAL_PADDING = 5.dp
internal val ACTION_BAR_CONTENT_GAP = 4.dp
internal val COMPACT_ACTION_BUTTON_HEIGHT = 44.dp
internal val LOG_HISTORY_POPUP_MAX_HEIGHT = 420.dp
internal const val COMPACT_ACTION_CONTROL_MAX_ROWS = 1
internal const val ACTIVE_GAMEPLAY_USES_VERTICAL_SCROLL = false
internal const val LOG_HISTORY_COLLAPSED_BY_DEFAULT = true
internal const val LOG_HISTORY_LIST_TEST_TAG = "log-history-list"
internal const val LOG_HISTORY_ENTRY_TEST_TAG_PREFIX = "log-history-entry-"
internal const val LOG_HISTORY_COPY_TEST_TAG = "log-history-copy"
internal const val LOG_HISTORY_COPY_STATUS_TEST_TAG = "log-history-copy-status"
internal const val AUDIO_SETTINGS_BUTTON_TEST_TAG = "audio-settings-button"
internal const val GAME_MENU_BUTTON_TEST_TAG = "game-menu-button"
internal const val GAME_MENU_RULES_ITEM_TEST_TAG = "game-menu-rules-item"
internal const val GAME_MENU_AUDIO_ITEM_TEST_TAG = "game-menu-audio-item"
internal const val GAME_MENU_NEW_GAME_ITEM_TEST_TAG = "game-menu-new-game-item"
internal const val BOARD_PIECE_VISIBILITY_TOGGLE_TEST_TAG = "player-visibility-toggle"
internal const val HUNGER_MARKER_TEST_TAG_PREFIX = "hunger-marker-"
internal const val HUD_SCORE_TEST_TAG = "hud-score"
internal const val BGM_VOLUME_SLIDER_TEST_TAG = "bgm-volume-slider"
internal const val SOUND_EFFECT_VOLUME_SLIDER_TEST_TAG = "sound-effect-volume-slider"
internal const val HUD_CPU_BADGE_TEST_TAG = "hud-cpu-badge"
internal const val CPU_FAULT_RETRY_TEST_TAG = "cpu-fault-retry"
internal const val CPU_FAULT_SETUP_TEST_TAG = "cpu-fault-return-to-setup"
internal val AUDIO_SETTINGS_BUTTON_SIZE = 44.dp
internal val GAME_MENU_BUTTON_SIZE = 44.dp
internal val BOARD_PIECE_VISIBILITY_TOGGLE_SIZE = 44.dp
internal val HUD_SCORE_MIN_WIDTH = 40.dp
internal const val BOARD_PIECE_TRANSPARENT_ALPHA = 0.22f
internal val LOG_HISTORY_POPUP_GAP = 4.dp

internal enum class AndroidHighlightPattern {
    DASHED,
    SOLID,
    DOUBLE,
}

internal data class AndroidBoardHighlightStyle(
    val fillArgb: Int,
    val strokeArgb: Int,
    val strokeWidth: Dp,
    val pattern: AndroidHighlightPattern,
)

internal data class SelectedMoveTargetIndicatorStyle(
    val cellScale: Float,
    val underStrokeArgb: Int,
    val topStrokeArgb: Int,
    val underStrokeWidth: Dp,
    val topStrokeWidth: Dp,
    val armLength: Dp,
    val haloStrokeWidth: Dp,
    val haloMinAlpha: Float,
    val haloMaxAlpha: Float,
    val haloMinScale: Float,
    val haloMaxScale: Float,
    val pulseDurationMillis: Int,
)

private val SelectedMoveTargetIndicatorDefaults = SelectedMoveTargetIndicatorStyle(
    cellScale = 0.90f,
    underStrokeArgb = 0xFFFFFFFF.toInt(),
    topStrokeArgb = 0xFFD32F2F.toInt(),
    underStrokeWidth = 7.dp,
    topStrokeWidth = 4.dp,
    armLength = 12.dp,
    haloStrokeWidth = 4.dp,
    haloMinAlpha = 0.55f,
    haloMaxAlpha = 1f,
    haloMinScale = 0.94f,
    haloMaxScale = 1f,
    pulseDurationMillis = 800,
)

internal fun selectedMoveTargetIndicatorStyle(): SelectedMoveTargetIndicatorStyle =
    SelectedMoveTargetIndicatorDefaults

internal fun selectedMoveTargetIndicatorTestTag(position: Position): String =
    "selected-move-target-${position.col}-${position.row}"

internal fun selectedMoveTargetHaloTestTag(position: Position): String =
    "selected-move-target-halo-${position.col}-${position.row}"

private val LocalAndroidSoundEffectPlayer = staticCompositionLocalOf<AndroidSoundEffectPlayer> {
    NoOpAndroidSoundEffectPlayer
}

/** Counts the menu, dialog and history layers that hold CPU turns while they cover the board. */
private class CpuPauseLayers {
    var open by mutableIntStateOf(0)

    /** Those of them behind which a participant's device of a Wi-Fi match skips the playback (17.5). */
    var covering by mutableIntStateOf(0)
}

private val LocalCpuPauseLayers = staticCompositionLocalOf<CpuPauseLayers?> { null }

@Composable
private fun PauseCpuWhileShown(coversPlayback: Boolean = false) {
    val layers = LocalCpuPauseLayers.current ?: return
    DisposableEffect(layers) {
        layers.open++
        if (coversPlayback) layers.covering++
        onDispose {
            layers.open--
            if (coversPlayback) layers.covering--
        }
    }
}

@Composable
internal fun MoguraGameScreen(
    viewModel: AndroidGameViewModel = viewModel(),
    onBackgroundMusicStateChanged: (Boolean, Boolean) -> Unit = { _, _ -> },
    soundEffects: AndroidSoundEffectPlayer = NoOpAndroidSoundEffectPlayer,
    audioSettings: AndroidAudioSettings = AndroidAudioSettings(),
    onAudioSettingsChanged: (AndroidAudioSettings) -> Unit = {},
) {
    val state by viewModel.uiState.collectAsState()
    val playbackGeneration = state.playbackGeneration
    val diceRouletteEventId = state.diceRouletteEventId
    var showAudioSettings by remember { mutableStateOf(false) }
    var showRules by rememberSaveable(state.playbackGeneration, state.persistence.showEntry) { mutableStateOf(false) }
    val cpuPauseLayers = remember { CpuPauseLayers() }
    val wifiPlay = state.wifi.play
    val wifiPaused = wifiPlay?.pauses.orEmpty().isNotEmpty()
    // A participant's device of a Wi-Fi match goes on behind its menu and its questions. Only 「遊び方」,
    // the volume and the history make it skip what it did not show (17.5).
    val pauseLayers = if (wifiPlay?.host == false) cpuPauseLayers.covering else cpuPauseLayers.open
    val cpuPlayScreenClear = state.isGameStarted && !showRules && !showAudioSettings && pauseLayers == 0
    var confirmWifiLeave by remember(wifiPlay != null) { mutableStateOf(false) }
    // 「戻る」 during a Wi-Fi match asks before it leaves (17.6). It is the first handler here, so whatever
    // is open in front of the board (the rules, the dice, the playback, a save in progress) keeps its own.
    BackHandler(enabled = wifiPlay != null) { confirmWifiLeave = true }
    WifiKeepScreenOn(state.wifi.activity)

    val hasWinner = state.gameResult?.winnerPlayerId != null
    LaunchedEffect(state.isGameStarted, hasWinner) {
        onBackgroundMusicStateChanged(state.isGameStarted, hasWinner)
    }
    DisposableEffect(viewModel, cpuPlayScreenClear) {
        viewModel.setCpuPlayScreenClear(cpuPlayScreenClear)
        onDispose { viewModel.setCpuPlayScreenClear(false) }
    }

    // A restarted chapter, another lesson or a new match reuses event IDs: the sounds follow the
    // generation shown, so the same ID plays again there and a leftover effect stays silent.
    key(playbackGeneration) {
        CaptureFailureSoundEffect(
            event = state.captureAnimation?.event,
            soundEffects = soundEffects,
            soundEffectFor = { viewModel.captureFailureSoundEffectFor(it, playbackGeneration) },
        )
        EatRecoverySoundEffect(
            event = state.eatAnimation,
            soundEffects = soundEffects,
            soundEffectFor = { viewModel.eatRecoverySoundEffectFor(it, playbackGeneration) },
        )
    }

    val playbackShown = state.captureAnimation != null || state.eatAnimation != null ||
        state.turnConsumptionAnimation != null
    // 16.1: practice keeps the HUD menu's restart and exit reachable by touch and screen readers, so
    // the dice and playback layers cover only the area below the HUD. A Wi-Fi match keeps its menu in
    // reach the same way (17.5). Other matches keep full coverage.
    val hudKept = state.isGameStarted && (state.tutorial != null || wifiPlay != null)
    val safeDrawingTop = WindowInsets.safeDrawing.only(WindowInsetsSides.Top)
    val playLayerArea = if (hudKept) Modifier.belowPlayHud(safeDrawingTop) else Modifier
    // Behind the pause display (17.6) a screen reader finds nothing of the dice and the playback either.
    val playbackLayerArea = if (wifiPaused) playLayerArea.clearAndSetSemantics {} else playLayerArea

    MaterialTheme {
        CompositionLocalProvider(
            LocalAndroidSoundEffectPlayer provides soundEffects,
            LocalCpuPauseLayers provides cpuPauseLayers,
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = Color(0xFFFFF7E4),
            ) {
                Box {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .then(
                                if (
                                    showRules ||
                                    state.persistence.busy || state.persistence.saveFailed ||
                                    // With the HUD kept, PlayScreen hides only the board and action bar instead.
                                    (playbackShown && !hudKept)
                                ) {
                                    Modifier.clearAndSetSemantics {}
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        val tutorialMenu = state.tutorialMenu
                        val wifiRoom = state.wifi.room
                        val wifiJoin = state.wifi.join
                        if (state.isGameStarted) {
                            PlayScreen(
                                state = state,
                                viewModel = viewModel,
                                audioSettings = audioSettings,
                                onAudioSettingsClick = { showAudioSettings = true },
                                onRulesClick = { showRules = true },
                                onWifiLeave = { confirmWifiLeave = true },
                            )
                        } else if (wifiRoom != null) {
                            WifiRoomScreen(wifiRoom, viewModel)
                        } else if (wifiJoin != null) {
                            WifiJoinScreen(wifiJoin, viewModel)
                        } else if (tutorialMenu != null) {
                            TutorialMenuScreen(
                                menu = tutorialMenu,
                                onStart = { lesson, fromBeginning ->
                                    soundEffects.play(AndroidSoundEffect.BUTTON_PRESS)
                                    viewModel.startTutorial(lesson, fromBeginning)
                                },
                                onBack = viewModel::closeTutorialMenu,
                                onRetrySave = viewModel::retryTutorialProgressSave,
                            )
                        } else if (state.persistence.showEntry) {
                            GameResumeScreen(
                                state.persistence,
                                onResume = viewModel::resumeSavedGame,
                                onNewGame = viewModel::chooseNewGame,
                                onRetryLoad = viewModel::reloadSavedGame,
                                onRules = { showRules = true },
                                tutorialResume = state.tutorialResume,
                                onPractice = viewModel::openTutorialMenu,
                                onResumePractice = viewModel::resumeInterruptedTutorial,
                                wifiCanReturn = state.wifi.canReturn,
                                onWifiCreate = viewModel::createWifiRoom,
                                onWifiJoin = viewModel::openWifiJoin,
                            )
                        } else {
                            SetupScreen(
                                state = state,
                                viewModel = viewModel,
                                audioSettings = audioSettings,
                                onAudioSettingsClick = { showAudioSettings = true },
                                onRulesClick = { showRules = true },
                            )
                        }
                        val rouletteFood = state.playState.diceRouletteFood
                        if (state.isGameStarted && state.playState.diceRouletteActive && rouletteFood != null) {
                            DiceRouletteOverlay(
                                foodType = rouletteFood,
                                escapeRolls = state.playState.diceRouletteEscapeRolls,
                                targetFace = state.playState.diceRouletteResult,
                                onTap = soundEffectClick(onClick = viewModel::stopDiceRoulette),
                                onFinished = {
                                    viewModel.finishDiceRoulette(playbackGeneration, diceRouletteEventId)
                                },
                                // A roll that a person at another device stops is shown like a CPU's (17.5).
                                cpuControlled = state.cpuTurn || state.otherPersonTurn,
                                cpuSpinning = state.cpuRouletteSpinning,
                                modifier = playbackLayerArea,
                                cpuStatusLabel = if (state.otherPersonTurn) wifiRouletteStatusLabel() else rouletteCpuStatusLabel(),
                            )
                        }
                        val gameResult = state.gameResult
                        // Not over the question of leaving, which may have been open when the match ended.
                        if (state.showGameResultOverlay && gameResult != null && !confirmWifiLeave) {
                            GameResultOverlay(
                                result = gameResult,
                                onViewBoard = viewModel::dismissGameResultOverlay,
                                // 17.5: after a Wi-Fi match the question of leaving it, and no word of a rematch.
                                onNewGame = if (wifiPlay != null) ({ confirmWifiLeave = true }) else viewModel::returnToSetup,
                                newGameLabel = if (wifiPlay != null) "設定へ戻る" else "もう一度",
                            )
                        }
                        val completion = state.tutorialCompletion
                        if (state.isGameStarted && completion != null) {
                            PauseCpuWhileShown()
                            TutorialCompletionDialog(
                                completion = completion,
                                onRetry = soundEffectClick { viewModel.startTutorial(completion.lesson, fromBeginning = true) },
                                onLessons = soundEffectClick { viewModel.exitTutorial(TutorialExit.LESSONS) },
                                onSetup = soundEffectClick { viewModel.exitTutorial(TutorialExit.SETUP) },
                                onRetrySave = viewModel::retryTutorialProgressSave,
                            )
                        }
                        if (showAudioSettings) {
                            AudioSettingsDialog(
                                settings = audioSettings,
                                onSettingsChanged = { updatedSettings ->
                                    soundEffects.setVolume(updatedSettings.normalizedSoundEffectVolume)
                                    onAudioSettingsChanged(updatedSettings)
                                },
                                onSoundEffectPreview = {
                                    soundEffects.play(AndroidSoundEffect.BUTTON_PRESS)
                                },
                                onDismiss = { showAudioSettings = false },
                            )
                        }
                    }
                    if (!showRules) {
                        state.captureAnimation?.let { animation ->
                            CaptureAnimationInputBlocker(animation.event, playbackLayerArea)
                        }
                        state.eatAnimation?.let { event ->
                            EatAnimationInputBlocker(event, playbackLayerArea)
                        }
                        state.turnConsumptionAnimation?.let { event ->
                            TurnConsumptionAnimationInputBlocker(event, playbackLayerArea)
                        }
                        // After the layers above, so in front of the dice and the playback (17.6).
                        if (wifiPlay != null && wifiPaused) {
                            WifiPauseOverlay(wifiPlay, onLeave = { confirmWifiLeave = true }, modifier = playLayerArea)
                        }
                    }
                    if (showRules) {
                        InputBlockingLayer()
                        RulesScreen(
                            onBack = { showRules = false },
                            modifier = Modifier.zIndex(1f),
                            // Offered from setup and the resume screen only, never in the middle of play.
                            onPractice = if (state.isGameStarted) null else {
                                {
                                    showRules = false
                                    viewModel.openTutorialMenu()
                                }
                            },
                        )
                    }
                    GameSaveDialogs(state.persistence, viewModel)
                    // While a save has failed, the host is offered the retry alone (17.6 d).
                    if (wifiPlay != null && confirmWifiLeave && !state.persistence.saveFailed) {
                        // On the host this holds the match, as its menu does (17.6 c).
                        PauseCpuWhileShown()
                        WifiConfirmDialog(
                            title = wifiLeaveQuestion(wifiPlay.host),
                            // The screen is kept on for a room and a running match only: without it the match is over.
                            text = wifiLeaveConsequence(wifiPlay.host, finished = state.wifi.activity == null),
                            confirmLabel = wifiLeaveLabel(wifiPlay.host),
                            // Gone with the match. It stays if a save in progress keeps the device from leaving yet.
                            onConfirm = viewModel::returnToSetup,
                            onDismiss = { confirmWifiLeave = false },
                        )
                    }
                    state.wifi.notice?.let { WifiNoticeDialog(it, viewModel::dismissWifiNotice) }
                    if (state.persistence.busy) GameSaveInputBlocker()
                }
            }
        }
    }
}

@Composable
internal fun CaptureFailureSoundEffect(
    event: CaptureAnimationEvent?,
    soundEffects: AndroidSoundEffectPlayer,
    soundEffectFor: (CaptureAnimationEvent?) -> AndroidSoundEffect?,
) {
    val currentSoundEffects by rememberUpdatedState(soundEffects)
    val currentSoundEffectFor by rememberUpdatedState(soundEffectFor)

    LaunchedEffect(event?.id, event?.kind) {
        currentSoundEffectFor(event)?.let(currentSoundEffects::play)
    }
}

@Composable
internal fun EatRecoverySoundEffect(
    event: EatAnimationEvent?,
    soundEffects: AndroidSoundEffectPlayer,
    soundEffectFor: (EatAnimationEvent?) -> AndroidSoundEffect?,
) {
    val currentSoundEffects by rememberUpdatedState(soundEffects)
    val currentSoundEffectFor by rememberUpdatedState(soundEffectFor)

    LaunchedEffect(event?.id) {
        currentSoundEffectFor(event)?.let(currentSoundEffects::play)
    }
}

@Composable
internal fun soundEffectClick(
    effect: AndroidSoundEffect = AndroidSoundEffect.BUTTON_PRESS,
    onClick: () -> Unit,
): () -> Unit {
    val soundEffects = LocalAndroidSoundEffectPlayer.current
    return {
        soundEffects.play(effect)
        onClick()
    }
}

/** The play screen below its HUD: the same [safeDrawingTop] inset and padding as [PlayScreen]. */
private fun Modifier.belowPlayHud(safeDrawingTop: WindowInsets): Modifier =
    windowInsetsPadding(safeDrawingTop)
        .padding(top = MOBILE_PLAY_VERTICAL_PADDING + MOBILE_PLAY_HUD_HEIGHT)

@Composable
private fun InputBlockingLayer() {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .zIndex(0.5f)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) {
                        awaitPointerEvent().changes.forEach { change ->
                            change.consume()
                        }
                    }
                }
            },
    )
}

@Composable
private fun AudioSettingsButton(
    settings: AndroidAudioSettings,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = soundEffectClick(onClick = onClick),
        modifier = modifier
            .size(AUDIO_SETTINGS_BUTTON_SIZE)
            .testTag(AUDIO_SETTINGS_BUTTON_TEST_TAG)
            .semantics {
                contentDescription = audioSettingsButtonContentDescription(settings)
            },
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(0.dp),
        border = BorderStroke(2.dp, Color(0xFF9A7A52)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2E2115)),
    ) {
        Text(
            text = "⚙️",
            fontSize = 20.sp,
            lineHeight = 20.sp,
            maxLines = 1,
        )
    }
}

@Composable
private fun CompactGameMenuButton(
    settings: AndroidAudioSettings,
    onRulesClick: () -> Unit,
    onAudioSettingsClick: () -> Unit,
    onNewGameClick: () -> Unit,
    modifier: Modifier = Modifier,
    practice: AndroidTutorialUiState? = null,
    onRestartPracticeChapter: () -> Unit = {},
    onExitPractice: () -> Unit = {},
    newGameLabel: String = "新規ゲーム",
) {
    var expanded by remember { mutableStateOf(false) }
    if (expanded) PauseCpuWhileShown()
    Box(modifier = modifier) {
        OutlinedButton(
            onClick = soundEffectClick { expanded = true },
            modifier = Modifier
                .size(GAME_MENU_BUTTON_SIZE)
                .testTag(GAME_MENU_BUTTON_TEST_TAG)
                .semantics {
                    contentDescription = "ゲームメニュー"
                    stateDescription = if (expanded) "開いています" else "閉じています"
                },
            shape = RoundedCornerShape(8.dp),
            contentPadding = PaddingValues(0.dp),
            border = BorderStroke(2.dp, Color(0xFF9A7A52)),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2E2115)),
        ) {
            Text(
                text = "☰",
                fontSize = 19.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
            )
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            practice?.let {
                Text(
                    text = tutorialMenuInfoText(it),
                    modifier = Modifier
                        .padding(horizontal = 16.dp, vertical = 8.dp)
                        .testTag(GAME_MENU_PRACTICE_INFO_TEST_TAG),
                    color = Color(0xFF6F5943),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
            DropdownMenuItem(
                text = {
                    Text(
                        text = "遊び方",
                        fontWeight = FontWeight.Bold,
                    )
                },
                onClick = soundEffectClick {
                    expanded = false
                    onRulesClick()
                },
                modifier = Modifier.testTag(GAME_MENU_RULES_ITEM_TEST_TAG),
            )
            DropdownMenuItem(
                text = {
                    Column {
                        Text(
                            text = "音量設定",
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = audioSettingsButtonContentDescription(settings)
                                .removePrefix("音量設定: "),
                            color = Color(0xFF6F5943),
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                    }
                },
                onClick = soundEffectClick {
                    expanded = false
                    onAudioSettingsClick()
                },
                modifier = Modifier.testTag(GAME_MENU_AUDIO_ITEM_TEST_TAG),
            )
            if (practice != null) {
                // Always reachable from here, so the action bar needs no extra permanent buttons.
                DropdownMenuItem(
                    text = { Text(text = "この章をやり直す", fontWeight = FontWeight.Bold) },
                    onClick = soundEffectClick {
                        expanded = false
                        onRestartPracticeChapter()
                    },
                    modifier = Modifier.testTag(GAME_MENU_RESTART_CHAPTER_ITEM_TEST_TAG),
                )
                DropdownMenuItem(
                    text = { Text(text = "練習を終了", fontWeight = FontWeight.Bold) },
                    onClick = soundEffectClick {
                        expanded = false
                        onExitPractice()
                    },
                    modifier = Modifier.testTag(GAME_MENU_EXIT_PRACTICE_ITEM_TEST_TAG),
                )
            } else {
                DropdownMenuItem(
                    text = {
                        Text(
                            text = newGameLabel,
                            fontWeight = FontWeight.Bold,
                        )
                    },
                    onClick = soundEffectClick {
                        expanded = false
                        onNewGameClick()
                    },
                    modifier = Modifier.testTag(GAME_MENU_NEW_GAME_ITEM_TEST_TAG),
                )
            }
        }
    }
}

@Composable
private fun BoardPieceVisibilityToggle(
    isTransparent: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedButton(
        onClick = soundEffectClick(onClick = onToggle),
        modifier = modifier
            .size(BOARD_PIECE_VISIBILITY_TOGGLE_SIZE)
            .testTag(BOARD_PIECE_VISIBILITY_TOGGLE_TEST_TAG)
            .semantics {
                contentDescription = "駒とエサ表示の切り替え"
                selected = isTransparent
                stateDescription = boardPieceVisibilityStateDescription(isTransparent)
            },
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(0.dp),
        border = BorderStroke(
            2.dp,
            if (isTransparent) Color(0xFF158A45) else Color(0xFF9A7A52),
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (isTransparent) Color(0xFFE8FFF0) else Color.Transparent,
            contentColor = Color(0xFF2E2115),
        ),
    ) {
        Text(
            text = "透過",
            fontSize = 10.sp,
            lineHeight = 11.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
        )
    }
}

@Composable
private fun AudioSettingsDialog(
    settings: AndroidAudioSettings,
    onSettingsChanged: (AndroidAudioSettings) -> Unit,
    onSoundEffectPreview: () -> Unit,
    onDismiss: () -> Unit,
) {
    val normalizedSettings = settings.normalized()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text("音量設定", fontWeight = FontWeight.Black)
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(18.dp)) {
                AudioVolumeControl(
                    label = "BGM",
                    volume = normalizedSettings.normalizedBgmVolume,
                    testTag = BGM_VOLUME_SLIDER_TEST_TAG,
                    onValueChange = { volume ->
                        onSettingsChanged(normalizedSettings.copy(bgmVolume = volume).normalized())
                    },
                )
                AudioVolumeControl(
                    label = "効果音",
                    volume = normalizedSettings.normalizedSoundEffectVolume,
                    testTag = SOUND_EFFECT_VOLUME_SLIDER_TEST_TAG,
                    onValueChange = { volume ->
                        onSettingsChanged(normalizedSettings.copy(soundEffectVolume = volume).normalized())
                    },
                    onValueChangeFinished = onSoundEffectPreview,
                )
            }
        },
        confirmButton = {
            TextButton(onClick = soundEffectClick(onClick = onDismiss)) {
                Text("閉じる", fontWeight = FontWeight.Black)
            }
        },
    )
}

@Composable
private fun AudioVolumeControl(
    label: String,
    volume: Float,
    testTag: String,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: (() -> Unit)? = null,
) {
    val percentLabel = audioVolumePercentLabel(volume)
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = label,
                color = Color(0xFF2E2115),
                fontSize = 15.sp,
                fontWeight = FontWeight.Bold,
            )
            Text(
                text = percentLabel,
                color = Color(0xFF4B3826),
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
                style = LocalTextStyle.current.copy(fontFeatureSettings = "tnum"),
            )
        }
        Slider(
            value = volume,
            onValueChange = onValueChange,
            modifier = Modifier
                .fillMaxWidth()
                .testTag(testTag)
                .semantics {
                    contentDescription = "${label}音量"
                    stateDescription = percentLabel
                },
            onValueChangeFinished = onValueChangeFinished,
            valueRange = AndroidAudioSettings.MIN_VOLUME..AndroidAudioSettings.MAX_VOLUME,
            steps = 19,
        )
    }
}

@Composable
private fun SetupScreen(
    state: AndroidGameUiState,
    viewModel: AndroidGameViewModel,
    audioSettings: AndroidAudioSettings,
    onAudioSettingsClick: () -> Unit,
    onRulesClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = stringResource(R.string.app_name),
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(horizontal = 48.dp),
                color = Color(0xFF2E2115),
                fontSize = 30.sp,
                lineHeight = 32.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                maxLines = 2,
            )
            AudioSettingsButton(
                settings = audioSettings,
                onClick = onAudioSettingsClick,
                modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        OutlinedButton(
            onClick = soundEffectClick(onClick = onRulesClick),
            modifier = Modifier
                .padding(top = 16.dp)
                .fillMaxWidth(0.82f)
                .heightIn(min = 48.dp)
                .testTag(RULES_SETUP_BUTTON_TEST_TAG),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            border = BorderStroke(1.dp, Color.Black.copy(alpha = 0.12f)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color.White.copy(alpha = 0.72f),
                contentColor = Color(0xFF2E2115),
            ),
        ) {
            Text(
                text = "はじめての方へ　遊び方",
                fontSize = 15.sp,
                fontWeight = FontWeight.Black,
            )
        }
        TutorialEntryButtons(
            resume = state.tutorialResume,
            onPractice = soundEffectClick(onClick = viewModel::openTutorialMenu),
            onResume = soundEffectClick(onClick = viewModel::resumeInterruptedTutorial),
            modifier = Modifier
                .padding(top = 8.dp)
                .fillMaxWidth(0.82f),
        )
        WifiEntryButtons(
            canReturn = state.wifi.canReturn,
            onCreate = viewModel::createWifiRoom,
            onJoin = viewModel::openWifiJoin,
            modifier = Modifier
                .padding(top = 12.dp)
                .fillMaxWidth(0.82f),
        )
        if (state.persistence.hasSavedGame || state.persistence.loadIssue != null) {
            TextButton(onClick = viewModel::returnToSetup, modifier = Modifier.heightIn(min = 48.dp)) {
                Text("前のゲームに戻る")
            }
        }
        Text(
            text = "プレイヤー人数",
            modifier = Modifier.padding(top = 20.dp, bottom = 10.dp),
            color = Color(0xFF4B3826),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            listOf(2, 3, 4).forEach { count ->
                PlayerCountButton(
                    count = count,
                    selected = state.selectedPlayerCount == count,
                    onClick = soundEffectClick { viewModel.selectPlayerCount(count) },
                )
            }
        }
        Text(
            text = "モグラ・巣・先手",
            modifier = Modifier.padding(top = 22.dp, bottom = 8.dp),
            color = Color(0xFF4B3826),
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.setupPlayers.forEach { player ->
                SetupPlayerRow(
                    player = player,
                    setupPlayers = state.setupPlayers,
                    onMoleSelected = viewModel::selectPlayerMole,
                    onNestSelected = viewModel::selectPlayerNest,
                    onStartSelected = viewModel::selectStartPlayer,
                    onKindSelected = viewModel::selectPlayerKind,
                    onDifficultySelected = viewModel::selectCpuDifficulty,
                )
            }
        }
        Button(
            onClick = soundEffectClick(onClick = viewModel::startSelectedGame),
            enabled = state.canStartGame,
            modifier = Modifier
                .padding(top = 24.dp)
                .fillMaxWidth(0.72f)
                .height(52.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF35BC67),
                contentColor = Color(0xFF102F1B),
            ),
        ) {
            Text("ゲームスタート", fontSize = 17.sp, fontWeight = FontWeight.Black)
        }
    }
}

/**
 * One seat's choices on the setup screen. A Wi-Fi room uses the same row (17.3) with its own [title],
 * its own names for the two kinds ([kindLabel]; null for the host's seat, which has none) and [extra].
 */
@Composable
internal fun SetupPlayerRow(
    player: AndroidSetupPlayerUiState,
    setupPlayers: List<AndroidSetupPlayerUiState>,
    onMoleSelected: (Int, Int) -> Unit,
    onNestSelected: (Int, Position) -> Unit,
    onStartSelected: (Int) -> Unit,
    onKindSelected: (Int, Boolean) -> Unit,
    onDifficultySelected: (Int, CpuDifficulty) -> Unit,
    title: String = "P${player.seatIndex + 1}: ${player.name}",
    kindLabel: ((Boolean) -> String)? = ::seatKindLabel,
    extra: @Composable () -> Unit = {},
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFFFF8E8))
            .border(2.dp, Color(0xFFD0AD78), RoundedCornerShape(8.dp))
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 8.dp),
                color = Color(0xFF2E2115),
                fontSize = 15.sp,
                lineHeight = 17.sp,
                fontWeight = FontWeight.Black,
                maxLines = 2,
            )
            OutlinedButton(
                onClick = soundEffectClick { onStartSelected(player.seatIndex) },
                modifier = Modifier
                    .widthIn(min = 84.dp)
                    .heightIn(min = 48.dp)
                    .semantics {
                        contentDescription = startPlayerSemanticsLabel(
                            seatIndex = player.seatIndex,
                            name = player.name,
                            selected = player.isStartPlayer,
                        )
                        selected = player.isStartPlayer
                        stateDescription = if (player.isStartPlayer) "先手に選択中" else "先手ではありません"
                    },
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(2.dp, if (player.isStartPlayer) Color(0xFF158A45) else Color(0xFF9A7A52)),
                colors = if (player.isStartPlayer) {
                    ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF35BC67),
                        contentColor = Color(0xFF102F1B),
                    )
                } else {
                    ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2E2115))
                },
            ) {
                Text("先手", fontSize = 13.sp, fontWeight = FontWeight.Black)
            }
        }

        if (kindLabel != null) Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            listOf(false, true).forEach { isCpu ->
                SeatKindButton(
                    seatIndex = player.seatIndex,
                    isCpu = isCpu,
                    label = kindLabel(isCpu),
                    selected = player.isCpu == isCpu,
                    onClick = soundEffectClick { onKindSelected(player.seatIndex, isCpu) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
        extra()

        if (player.isCpu) {
            Text("CPUの強さ", color = Color(0xFF4B3826), fontSize = 13.sp, fontWeight = FontWeight.Bold)
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                CpuDifficulty.entries.forEach { difficulty ->
                    CpuDifficultyButton(player, difficulty, soundEffectClick {
                        onDifficultySelected(player.seatIndex, difficulty)
                    })
                }
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            maxItemsInEachRow = 2,
        ) {
            MoguraGameController.moleOptions.forEach { option ->
                val selected = player.playerId == option.playerId
                val usedByOther = setupPlayers.firstOrNull {
                    it.seatIndex != player.seatIndex && it.playerId == option.playerId
                }
                MoleChoiceButton(
                    playerId = option.playerId,
                    name = option.name,
                    selected = selected,
                    usedByLabel = usedByOther?.let { setupUsedByLabel(it.seatIndex) },
                    enabled = true,
                    onClick = soundEffectClick { onMoleSelected(player.seatIndex, option.playerId) },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        FlowRow(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            maxItemsInEachRow = 4,
        ) {
            MoguraGameController.nestPositions.forEach { nest ->
                val selected = player.nestPosition == nest
                val usedByOther = setupPlayers.firstOrNull {
                    it.seatIndex != player.seatIndex && it.nestPosition == nest
                }
                NestChoiceButton(
                    position = nest,
                    selected = selected,
                    usedByLabel = usedByOther?.let { setupUsedByLabel(it.seatIndex) },
                    enabled = true,
                    onClick = soundEffectClick { onNestSelected(player.seatIndex, nest) },
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

internal fun cpuDifficultyLabel(difficulty: CpuDifficulty): String = when (difficulty) {
    CpuDifficulty.EASY -> "やさしい"
    CpuDifficulty.NORMAL -> "ふつう"
    CpuDifficulty.HARD -> "つよい"
}

internal fun setupCpuDifficultyTestTag(seat: Int, difficulty: CpuDifficulty) = "setup-cpu-difficulty-$seat-${difficulty.name}"

@Composable
private fun CpuDifficultyButton(player: AndroidSetupPlayerUiState, difficulty: CpuDifficulty, onClick: () -> Unit) {
    val isSelected = player.cpuDifficulty == difficulty
    val label = cpuDifficultyLabel(difficulty)
    val selectedColors = setupSelectedChoiceColors()
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier.heightIn(min = 48.dp)
            .testTag(setupCpuDifficultyTestTag(player.seatIndex, difficulty))
            .semantics {
                contentDescription = "P${player.seatIndex + 1}のCPUの強さ: $label"
                selected = isSelected
                stateDescription = if (isSelected) "選択中" else "未選択"
            },
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        border = BorderStroke(2.dp, if (isSelected) Color(selectedColors.borderArgb) else Color(0xFF9A7A52)),
        colors = if (isSelected) ButtonDefaults.buttonColors(
            containerColor = Color(selectedColors.containerArgb), contentColor = Color(selectedColors.contentArgb),
        ) else ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2E2115)),
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun SeatKindButton(
    seatIndex: Int,
    isCpu: Boolean,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedColors = setupSelectedChoiceColors()
    OutlinedButton(
        onClick = onClick,
        modifier = modifier
            .heightIn(min = 48.dp)
            .testTag(setupSeatKindTestTag(seatIndex, isCpu))
            .semantics {
                contentDescription = "P${seatIndex + 1}の操作: $label"
                this.selected = selected
                stateDescription = if (selected) "選択中" else "未選択"
            },
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        border = BorderStroke(2.dp, if (selected) Color(selectedColors.borderArgb) else Color(0xFF9A7A52)),
        colors = if (selected) {
            ButtonDefaults.buttonColors(
                containerColor = Color(selectedColors.containerArgb),
                contentColor = Color(selectedColors.contentArgb),
            )
        } else {
            ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2E2115))
        },
    ) {
        Text(label, fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1)
    }
}

@Composable
private fun MoleChoiceButton(
    playerId: Int,
    name: String,
    selected: Boolean,
    usedByLabel: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedColors = setupSelectedChoiceColors()
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 54.dp)
            .semantics {
                this.selected = selected
                stateDescription = setupChoiceStateDescription(selected, usedByLabel)
            },
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
        border = BorderStroke(2.dp, if (selected) Color(selectedColors.borderArgb) else Color(0xFF9A7A52)),
        colors = if (selected) {
            ButtonDefaults.buttonColors(
                containerColor = Color(selectedColors.containerArgb),
                contentColor = Color(selectedColors.contentArgb),
                disabledContainerColor = Color(selectedColors.containerArgb),
                disabledContentColor = Color(selectedColors.contentArgb),
            )
        } else {
            ButtonDefaults.outlinedButtonColors(
                contentColor = Color(0xFF2E2115),
                disabledContentColor = Color(0xFF5F5144),
            )
        },
    ) {
        Image(
            painter = painterResource(playerRes(playerId)),
            contentDescription = null,
            modifier = Modifier.size(30.dp),
            contentScale = ContentScale.Fit,
        )
        Column(
            modifier = Modifier.padding(start = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                text = name,
                fontSize = 13.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Black,
                maxLines = 2,
            )
            usedByLabel?.let { label ->
                Text(
                    text = label,
                    color = Color(0xFF5F5144),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun NestChoiceButton(
    position: Position,
    selected: Boolean,
    usedByLabel: String?,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = nestDisplayLabel(position)
    val selectedColors = setupSelectedChoiceColors()
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .heightIn(min = 62.dp)
            .semantics {
                this.selected = selected
                stateDescription = setupChoiceStateDescription(selected, usedByLabel)
                contentDescription = nestChoiceVisualLines(position, usedByLabel)
                    .plus(setupChoiceStateDescription(selected, usedByLabel))
                    .joinToString("、")
            },
        shape = RoundedCornerShape(8.dp),
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 3.dp),
        border = BorderStroke(2.dp, if (selected) Color(selectedColors.borderArgb) else Color(0xFF9A7A52)),
        colors = if (selected) {
            ButtonDefaults.buttonColors(
                containerColor = Color(selectedColors.containerArgb),
                contentColor = Color(selectedColors.contentArgb),
                disabledContainerColor = Color(selectedColors.containerArgb),
                disabledContentColor = Color(selectedColors.contentArgb),
            )
        } else {
            ButtonDefaults.outlinedButtonColors(
                contentColor = Color(0xFF2E2115),
                disabledContentColor = Color(0xFF5F5144),
            )
        },
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                text = label.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            nestChoiceVisualLines(position, usedByLabel)
                .drop(1)
                .forEach { line ->
                    Text(
                        text = line,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
        }
    }
}

@Composable
internal fun PlayerCountButton(
    count: Int,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val borderColor = if (selected) Color(0xFF158A45) else Color(0xFF9A7A52)
    val colors = if (selected) {
        ButtonDefaults.buttonColors(
            containerColor = Color(0xFF35BC67),
            contentColor = Color(0xFF102F1B),
        )
    } else {
        ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFF2E2115))
    }
    OutlinedButton(
        onClick = onClick,
        modifier = Modifier
            .widthIn(min = 78.dp)
            .heightIn(min = 48.dp)
            .semantics {
                this.selected = selected
                stateDescription = if (selected) "選択中" else "未選択"
            },
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(2.dp, borderColor),
        colors = colors,
    ) {
        Text("${count}人", fontSize = 15.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun stableActionAreaHeight(availableWidth: Dp): Dp {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()
    val baseStyle = LocalTextStyle.current
    val contentWidth = (availableWidth - 14.dp).coerceAtLeast(1.dp)
    val historyLabel = textMeasurer.measure(
        text = "履歴",
        style = baseStyle.copy(fontSize = 12.sp, fontWeight = FontWeight.Bold),
    )
    val historyWidth = maxOf(48.dp, with(density) { historyLabel.size.width.toDp() } + 12.dp)
    val historyHeight = maxOf(48.dp, with(density) { historyLabel.size.height.toDp() } + 8.dp)

    // Reserve full-width glyphs beyond the longest built-in guidance and event (20 / 57 chars). A Wi-Fi match
    // puts whose turn it is in front (17.5), up to 30 on one's own: one more line at large font sizes. It is not
    // reserved, because the board would then be smaller than in any other match.
    // These are sizing samples, never displayed or used as limits on the real text.
    // Only viewport/font metrics affect this reserve; current messages and phases do not.
    val instruction = textMeasurer.measure(
        text = "あ".repeat(26),
        style = baseStyle.copy(fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold),
        constraints = Constraints(maxWidth = with(density) {
            (contentWidth - historyWidth - 8.dp).roundToPx().coerceAtLeast(1)
        }),
    )
    val event = textMeasurer.measure(
        text = "あ".repeat(64),
        style = baseStyle.copy(fontSize = 12.sp, lineHeight = 18.sp, fontWeight = FontWeight.Normal),
        constraints = Constraints(maxWidth = with(density) {
            (contentWidth - 12.dp).roundToPx().coerceAtLeast(1)
        }),
    )
    val instructionHeight = maxOf(historyHeight, with(density) { instruction.size.height.toDp() })
    val eventHeight = maxOf(44.dp, with(density) { event.size.height.toDp() } + 12.dp)
    return ACTION_BAR_VERTICAL_PADDING * 2 + instructionHeight + 4.dp + eventHeight +
        ACTION_BAR_CONTENT_GAP + compactActionButtonHeight(hasEndTurnHint = true, density.fontScale) + 4.dp
}

@Composable
private fun PlayScreen(
    state: AndroidGameUiState,
    viewModel: AndroidGameViewModel,
    audioSettings: AndroidAudioSettings,
    onAudioSettingsClick: () -> Unit,
    onRulesClick: () -> Unit,
    onWifiLeave: () -> Unit,
) {
    val boardPiecesTransparent = state.boardPiecesTransparent
    val playbackGeneration = state.playbackGeneration
    var boardViewportHeight by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    val activePhase = state.playState.actionAvailability.activePhase
    val boardActionsForBar = primaryBoardActionsForBar(
        actions = primaryBoardActions(state.boardState.cells, activePhase),
        phase = activePhase,
    )
    var selectedOtherActionIndex by remember(
        activePhase,
        state.playState.currentPlayer.playerId,
        boardActionsForBar,
    ) { mutableStateOf(0) }
    val selectedBoardActionIndex = if (activePhase == TurnPhase.MOVE) {
        boardActionsForBar.indexOfFirst { it.position == state.selectedMovePosition }.coerceAtLeast(0)
    } else selectedOtherActionIndex
    val selectedMoveTargetPosition = selectedMoveActionPosition(
        actions = boardActionsForBar,
        selectedIndex = selectedBoardActionIndex,
        phase = activePhase,
    )
    // During practice and Wi-Fi playback the HUD menu stays readable; the board and controls are hidden as in a match.
    // So they are behind the pause display of a Wi-Fi match (17.6).
    val wifiPlay = state.wifi.play
    val playAreaSemantics = if (
        wifiPlay?.pauses.orEmpty().isNotEmpty() ||
        (state.tutorial != null || wifiPlay != null) &&
        (state.captureAnimation != null || state.eatAnimation != null || state.turnConsumptionAnimation != null)
    ) {
        Modifier.clearAndSetSemantics {}
    } else {
        Modifier
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding(),
    ) {
        val availableWidth = (maxWidth - MOBILE_PLAY_HORIZONTAL_PADDING * 2).coerceAtLeast(0.dp)
        val reservedActionHeight = stableActionAreaHeight(availableWidth)
        val boardWidth = fittedBoardWidth(
            availableWidth = availableWidth,
            availableHeight = maxHeight - MOBILE_PLAY_VERTICAL_PADDING * 2 -
                MOBILE_PLAY_HUD_HEIGHT - MOBILE_PLAY_GAP - reservedActionHeight,
        )
        val fixedBoardHeight = boardWidth / (BOARD_SOURCE_WIDTH / BOARD_SOURCE_HEIGHT)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("gameplay-shell")
                .padding(
                    horizontal = MOBILE_PLAY_HORIZONTAL_PADDING,
                    vertical = MOBILE_PLAY_VERTICAL_PADDING,
                ),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CompactPlayHud(
                state = state,
                onNewGame = viewModel::returnToSetup,
                onWifiLeave = onWifiLeave,
                onRestartPracticeChapter = viewModel::restartTutorialChapter,
                onExitPractice = { viewModel.exitTutorial() },
                audioSettings = audioSettings,
                onAudioSettingsClick = onAudioSettingsClick,
                onRulesClick = onRulesClick,
                boardPiecesTransparent = boardPiecesTransparent,
                onBoardPiecesTransparentChange = { viewModel.setBoardPiecesTransparent(!boardPiecesTransparent) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("top-hud")
                    .height(MOBILE_PLAY_HUD_HEIGHT),
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("board-viewport")
                    .then(playAreaSemantics)
                    .onSizeChanged { size ->
                        boardViewportHeight = with(density) { size.height.toDp() }
                    },
                contentAlignment = Alignment.TopCenter,
            ) {
                BoardViewport(
                    state = state,
                    onCellClicked = { position ->
                        if (activePhase == TurnPhase.MOVE) {
                            val targetIndex = boardActionsForBar.indexOfFirst { it.position == position }
                            if (targetIndex >= 0) viewModel.selectMoveTarget(position)
                        } else {
                            viewModel.onCellClicked(position)
                        }
                    },
                    boardPiecesTransparent = boardPiecesTransparent,
                    selectedMoveTargetPosition = selectedMoveTargetPosition,
                    onCaptureAnimationFinished = { viewModel.finishCaptureAnimation(it, playbackGeneration) },
                    onEatAnimationFinished = { viewModel.finishEatAnimation(it, playbackGeneration) },
                    onTurnConsumptionAnimationFinished = { viewModel.finishTurnConsumptionAnimation(it, playbackGeneration) },
                    modifier = Modifier.fillMaxWidth().height(fixedBoardHeight),
                )
            }
            Spacer(Modifier.height(MOBILE_PLAY_GAP))
            GameplayActionBar(
                state = state,
                viewModel = viewModel,
                // 17.5: in a Wi-Fi match, going back to setup is closing the room, after the question for that.
                onReturnToSetup = if (wifiPlay != null) onWifiLeave else viewModel::returnToSetup,
                boardActions = boardActionsForBar,
                selectedBoardActionIndex = selectedBoardActionIndex,
                onBoardActionSelected = {
                    if (activePhase == TurnPhase.MOVE) {
                        boardActionsForBar.getOrNull(it)?.let { action -> viewModel.selectMoveTarget(action.position) }
                    } else selectedOtherActionIndex = it
                },
                boardViewportHeight = boardViewportHeight,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("action-bar")
                    .then(playAreaSemantics),
            )
        }
    }
}

@Composable
private fun CompactPlayHud(
    state: AndroidGameUiState,
    onNewGame: () -> Unit,
    onWifiLeave: () -> Unit,
    onRestartPracticeChapter: () -> Unit,
    onExitPractice: () -> Unit,
    audioSettings: AndroidAudioSettings,
    onAudioSettingsClick: () -> Unit,
    onRulesClick: () -> Unit,
    boardPiecesTransparent: Boolean,
    onBoardPiecesTransparentChange: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val current = state.playState.currentPlayer
    val wifiPlay = state.wifi.play
    var showNewGameConfirmation by remember { mutableStateOf(false) }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFFFF6D8))
            .border(2.dp, Color(0xFFE8AD20), RoundedCornerShape(8.dp))
            .padding(horizontal = 5.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        current.playerId?.let { playerId ->
            Box(modifier = Modifier.size(42.dp)) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(999.dp))
                        .border(2.dp, playerAccentColor(playerId), RoundedCornerShape(999.dp))
                        .padding(2.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        painter = painterResource(playerRes(playerId)),
                        contentDescription = current.titleText,
                        modifier = Modifier.fillMaxSize(),
                        contentScale = ContentScale.Fit,
                    )
                }
                // Sits on the existing avatar, so the HUD keeps its size.
                if (state.cpuTurn) {
                    Text(
                        text = "CPU",
                        modifier = Modifier
                            .align(Alignment.BottomEnd)
                            .testTag(HUD_CPU_BADGE_TEST_TAG)
                            .background(Color(0xFF2E2115), RoundedCornerShape(4.dp))
                            .padding(horizontal = 2.dp),
                        color = Color.White,
                        fontSize = 8.sp,
                        lineHeight = 10.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                    )
                }
            }
        }
        Row(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            HudChip(
                text = compactPhaseLabel(state.playState.actionAvailability.activePhase),
                accent = Color(0xFFF2C94C),
                modifier = Modifier.weight(1f, fill = false),
            )
            HudChip(
                text = compactHealthText(current.healthText),
                accent = Color(0xFF35BC67),
                tabularNumbers = true,
            )
            HudChip(
                text = compactScoreText(current.scoreText),
                accent = Color(0xFF56A3E8),
                modifier = Modifier
                    .widthIn(min = HUD_SCORE_MIN_WIDTH)
                    .testTag(HUD_SCORE_TEST_TAG),
                tabularNumbers = true,
            )
        }
        BoardPieceVisibilityToggle(
            isTransparent = boardPiecesTransparent,
            onToggle = onBoardPiecesTransparentChange,
        )
        CompactGameMenuButton(
            settings = audioSettings,
            onRulesClick = onRulesClick,
            onAudioSettingsClick = onAudioSettingsClick,
            // 17.5: in a Wi-Fi match this item closes the room or leaves the match, after the question for that.
            onNewGameClick = if (wifiPlay != null) onWifiLeave else ({ showNewGameConfirmation = true }),
            practice = state.tutorial,
            onRestartPracticeChapter = onRestartPracticeChapter,
            onExitPractice = onExitPractice,
            newGameLabel = wifiPlay?.let { wifiLeaveLabel(it.host) } ?: "新規ゲーム",
        )
    }
    if (showNewGameConfirmation) {
        PauseCpuWhileShown()
        AlertDialog(
            onDismissRequest = { showNewGameConfirmation = false },
            title = {
                Text("設定画面に戻りますか？", fontWeight = FontWeight.Black)
            },
            text = {
                Text("進行中のゲームを中断します。")
            },
            confirmButton = {
                TextButton(
                    onClick = soundEffectClick {
                        showNewGameConfirmation = false
                        onNewGame()
                    },
                ) {
                    Text("戻る", fontWeight = FontWeight.Black)
                }
            },
            dismissButton = {
                TextButton(onClick = soundEffectClick { showNewGameConfirmation = false }) {
                    Text("続ける")
                }
            },
        )
    }
}

@Composable
private fun HudChip(
    text: String,
    accent: Color,
    modifier: Modifier = Modifier,
    tabularNumbers: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(8.dp),
        color = Color(0xFFFFFBF0),
        border = BorderStroke(1.dp, accent),
    ) {
        Text(
            text = text,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
            color = Color(0xFF2E2115),
            fontSize = 11.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.Black,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = if (tabularNumbers) {
                LocalTextStyle.current.copy(fontFeatureSettings = "tnum")
            } else {
                LocalTextStyle.current
            },
        )
    }
}

@Composable
private fun BoardViewport(
    state: AndroidGameUiState,
    onCellClicked: (Position) -> Unit,
    boardPiecesTransparent: Boolean,
    selectedMoveTargetPosition: Position?,
    onCaptureAnimationFinished: (Long) -> Unit,
    onEatAnimationFinished: (Long) -> Unit,
    onTurnConsumptionAnimationFinished: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(
        modifier = modifier,
        contentAlignment = Alignment.TopCenter,
    ) {
        val boardWidth = fittedBoardWidth(maxWidth, maxHeight)
        BoardView(
            state = state,
            boardWidth = boardWidth,
            onCellClicked = onCellClicked,
            boardPiecesTransparent = boardPiecesTransparent,
            selectedMoveTargetPosition = selectedMoveTargetPosition,
            onCaptureAnimationFinished = onCaptureAnimationFinished,
            onEatAnimationFinished = onEatAnimationFinished,
            onTurnConsumptionAnimationFinished = onTurnConsumptionAnimationFinished,
        )
    }
}

@Composable
private fun GameplayActionBar(
    state: AndroidGameUiState,
    viewModel: AndroidGameViewModel,
    onReturnToSetup: () -> Unit,
    boardActions: List<MobilePrimaryBoardAction>,
    selectedBoardActionIndex: Int,
    onBoardActionSelected: (Int) -> Unit,
    boardViewportHeight: Dp,
    modifier: Modifier = Modifier,
) {
    val activePhase = state.playState.actionAvailability.activePhase
    val selectedBoardAction = selectedPrimaryBoardAction(boardActions, selectedBoardActionIndex)
    val instruction = actionBarInstruction(state)
    val latestEvent = latestEventText(state)
    val captureOutcome = state.playState.captureOutcome
    var showLogHistory by remember { mutableStateOf(!LOG_HISTORY_COLLAPSED_BY_DEFAULT) }
    val practice = state.tutorial
    val practiceControls = practice?.controls.orEmpty()
    // An explanation waits for 「次へ」 once any playback has finished; the opponent waits with it.
    val explanation = practice?.takeIf {
        it.awaitingAcknowledgement && state.captureAnimation == null && state.eatAnimation == null &&
            state.turnConsumptionAnimation == null
    }
    BoxWithConstraints(modifier = modifier) {
        val historyPopupWidth = minOf(maxWidth, 360.dp)
        val historyPopupMaxHeight = logHistoryPopupHeightLimit(boardViewportHeight)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(8.dp),
            color = Color(0xFFFFF8E8),
            border = BorderStroke(2.dp, Color(0xFFD0AD78)),
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 7.dp, vertical = ACTION_BAR_VERTICAL_PADDING),
                verticalArrangement = Arrangement.spacedBy(ACTION_BAR_CONTENT_GAP),
            ) {
                EventStrip(
                    instruction = instruction,
                    text = latestEvent,
                    captureOutcome = captureOutcome,
                    hasHistory = state.logs.isNotEmpty(),
                    onHistoryClick = { showLogHistory = true },
                    instructionDescription = practice?.takeIf { instruction == tutorialInstruction(it) }
                        ?.let(::tutorialInstructionDescription),
                )
                when {
                    state.cpuFault != null -> CpuFaultControls(
                        onRetry = viewModel::retryCpuStep,
                        onReturnToSetup = onReturnToSetup,
                    )
                    explanation != null -> {
                        // Captured with the page on screen, so a late tap cannot confirm a newer attempt's page.
                        val generation = state.playbackGeneration
                        val serial = explanation.explanationSerial
                        TutorialNextButton(
                            practice = explanation,
                            buttonHeight = compactActionButtonHeight(hasEndTurnHint = false, LocalDensity.current.fontScale),
                            onNext = soundEffectClick { viewModel.acknowledgeTutorial(generation, serial) },
                        )
                    }
                    // The CPU's candidates stay visible on the board, without any human control.
                    // So do those of a person at another device (17.4).
                    state.cpuTurn || state.otherPersonTurn -> Unit
                    state.showDigControls -> CompactDigPlacementControls(
                        state = state,
                        onChoice = viewModel::selectDigChoice,
                        onRotation = viewModel::selectRotation,
                        onConfirm = viewModel::confirmDigPlacement,
                        practiceControls = practiceControls,
                    )
                    state.playState.captureTargets.size > 1 && state.visibleActions.contains(AndroidVisibleAction.CAPTURE) ->
                        CompactTargetActionRow(
                            phase = activePhase,
                            labels = state.playState.captureTargets.map { captureTargetLabel(it, state.playState.captureTargets.size) },
                            selectedIndex = state.playState.captureTargets.indexOfFirst { it.selected },
                            onSelect = viewModel::selectCaptureTarget,
                            action = AndroidVisibleAction.CAPTURE,
                            onAction = viewModel::capture,
                            extraActions = state.visibleActions.filter { it != AndroidVisibleAction.CAPTURE },
                            onExtraAction = { action -> viewModel.performVisibleAction(action) },
                            practiceControls = practiceControls,
                        )
                    state.playState.robberyTargets.size > 1 && state.visibleActions.contains(AndroidVisibleAction.ROB) ->
                        CompactTargetActionRow(
                            phase = activePhase,
                            labels = state.playState.robberyTargets.map {
                                "${robberyOwnerLabel(it)} ${robberyTargetLabel(it, state.playState.robberyTargets.size)}"
                            },
                            selectedIndex = state.playState.robberyTargets.indexOfFirst { it.selected },
                            onSelect = viewModel::selectRobberyTarget,
                            action = AndroidVisibleAction.ROB,
                            onAction = viewModel::rob,
                            extraActions = state.visibleActions.filter { it != AndroidVisibleAction.ROB },
                            onExtraAction = { action -> viewModel.performVisibleAction(action) },
                            practiceControls = practiceControls,
                        )
                    selectedBoardAction != null -> CompactBoardActionRow(
                        phase = activePhase,
                        boardActions = boardActions,
                        selectedIndex = selectedBoardActionIndex,
                        onSelect = onBoardActionSelected,
                        onBoardAction = { viewModel.onCellClicked(selectedBoardAction.position) },
                        extraActions = visibleActionsAfterBoardAction(activePhase, state.visibleActions),
                        onExtraAction = { action -> viewModel.performVisibleAction(action) },
                        practiceControls = practiceControls,
                    )
                    state.visibleActions.isNotEmpty() -> ActionControls(state = state, viewModel = viewModel)
                }
            }
        }
        if (showLogHistory && state.logs.isNotEmpty()) {
            PauseCpuWhileShown(coversPlayback = true)
            LogHistoryPopup(
                logs = state.logs,
                width = historyPopupWidth,
                maxHeight = historyPopupMaxHeight,
                onDismiss = { showLogHistory = false },
            )
        }
    }
}

@Composable
private fun EventStrip(
    instruction: String,
    text: String?,
    captureOutcome: CaptureOutcomeDisplay?,
    hasHistory: Boolean,
    onHistoryClick: () -> Unit,
    /** Read aloud instead of [instruction] when set, such as the practice stage and targets. */
    instructionDescription: String? = null,
) {
    val presentation = eventStripPresentation(outcome = captureOutcome)
    val containerColor = presentation.containerArgb?.let(::Color) ?: Color(0xFFFFFBF0)
    val border = presentation.borderArgb?.let { BorderStroke(1.dp, Color(it)) }

    // Text determines the bar height; only the empty space below the fixed board absorbs changes.
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = instruction,
                modifier = Modifier
                    .weight(1f)
                    .testTag("next-action-instruction")
                    .then(
                        if (instructionDescription != null) {
                            Modifier.semantics { contentDescription = instructionDescription }
                        } else {
                            Modifier
                        },
                    ),
                color = Color(0xFF2E2115),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                fontWeight = FontWeight.Bold,
            )
            if (hasHistory) {
                TextButton(
                    onClick = soundEffectClick(onClick = onHistoryClick),
                    modifier = Modifier.heightIn(min = 44.dp).widthIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp),
                ) {
                    Text("履歴", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        if (!text.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(
                        enabled = hasHistory,
                        role = Role.Button,
                        onClickLabel = "ログ履歴を開く",
                        onClick = soundEffectClick(onClick = onHistoryClick),
                    ),
                shape = RoundedCornerShape(6.dp),
                color = containerColor,
                border = border,
            ) {
                Text(
                    text = text,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp)
                        .padding(horizontal = 6.dp, vertical = 6.dp)
                        .testTag("latest-event"),
                    color = Color(presentation.contentArgb),
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    fontWeight = FontWeight.Normal,
                )
            }
        }
    }
}

internal fun logHistoryPopupHeightLimit(boardViewportHeight: Dp): Dp = minOf(
    LOG_HISTORY_POPUP_MAX_HEIGHT,
    (boardViewportHeight - LOG_HISTORY_POPUP_GAP).coerceAtLeast(1.dp),
)

internal class AboveAnchorPopupPositionProvider(
    private val safeLeftInsetPx: Int,
    private val safeTopInsetPx: Int,
    private val safeRightInsetPx: Int,
    private val verticalGapPx: Int,
) : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset {
        val maximumX = (windowSize.width - safeRightInsetPx - popupContentSize.width)
            .coerceAtLeast(0)
        val minimumX = safeLeftInsetPx.coerceAtMost(maximumX)
        val centeredX = anchorBounds.left + (anchorBounds.width - popupContentSize.width) / 2
        val maximumY = (windowSize.height - popupContentSize.height).coerceAtLeast(0)
        val minimumY = safeTopInsetPx.coerceAtMost(maximumY)
        val desiredY = anchorBounds.top - popupContentSize.height - verticalGapPx
        return IntOffset(
            x = centeredX.coerceIn(minimumX, maximumX),
            y = desiredY.coerceIn(minimumY, maximumY),
        )
    }
}

/** What 全件コピー reports in the history; [failed] when the platform refused the clip. */
private data class LogCopyFeedback(val message: String, val failed: Boolean)

@Composable
private fun LogHistoryPopup(
    logs: List<String>,
    width: Dp,
    maxHeight: Dp,
    onDismiss: () -> Unit,
) {
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val safeDrawingInsets = WindowInsets.safeDrawing
    val safeLeftInsetPx = safeDrawingInsets.getLeft(density, layoutDirection)
    val safeTopInsetPx = safeDrawingInsets.getTop(density)
    val safeRightInsetPx = safeDrawingInsets.getRight(density, layoutDirection)
    val verticalGapPx = with(density) { LOG_HISTORY_POPUP_GAP.roundToPx() }
    val positionProvider = remember(
        safeLeftInsetPx,
        safeTopInsetPx,
        safeRightInsetPx,
        verticalGapPx,
    ) {
        AboveAnchorPopupPositionProvider(
            safeLeftInsetPx = safeLeftInsetPx,
            safeTopInsetPx = safeTopInsetPx,
            safeRightInsetPx = safeRightInsetPx,
            verticalGapPx = verticalGapPx,
        )
    }
    // Read before the popup, whose own window may provide platform values instead of this screen's.
    val clipboard = LocalClipboard.current
    val copyScope = rememberCoroutineScope()
    // Describes the copied snapshot only; new log entries clear it.
    var copyFeedback by remember(logs) { mutableStateOf<LogCopyFeedback?>(null) }
    val copyAll = soundEffectClick {
        val copiedLogs = logs
        copyScope.launch {
            copyFeedback = try {
                // Oldest first, as the game recorded them, unlike the newest-first list.
                clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("ログ履歴", copiedLogs.joinToString("\n"))))
                LogCopyFeedback("全${copiedLogs.size}件をコピーしました", failed = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The platform may refuse the clip, for example when it is too large to transfer.
                LogCopyFeedback("コピーできませんでした", failed = true)
            }
        }
    }

    Popup(
        popupPositionProvider = positionProvider,
        onDismissRequest = onDismiss,
        properties = PopupProperties(
            focusable = true,
            dismissOnBackPress = true,
            dismissOnClickOutside = true,
            clippingEnabled = true,
        ),
    ) {
        Surface(
            modifier = Modifier
                .width(width)
                .heightIn(max = maxHeight)
                .testTag("log-history-drawer")
                .semantics { paneTitle = "ログ履歴" },
            shape = RoundedCornerShape(8.dp),
            color = Color(0xFFFFFBF0),
            border = BorderStroke(2.dp, Color(0xFFD0AD78)),
            shadowElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                // The buttons move below the title together when large text leaves no room beside it.
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "履歴（${logs.size}件）",
                        modifier = Modifier
                            .align(Alignment.CenterVertically)
                            .testTag("log-history-count")
                            .semantics { heading() },
                        color = Color(0xFF2E2115),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Black,
                    )
                    Row {
                        TextButton(
                            onClick = copyAll,
                            modifier = Modifier
                                .widthIn(min = 44.dp)
                                .heightIn(min = 44.dp)
                                .testTag(LOG_HISTORY_COPY_TEST_TAG),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("全件コピー", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                        TextButton(
                            onClick = soundEffectClick(onClick = onDismiss),
                            modifier = Modifier
                                .widthIn(min = 44.dp)
                                .heightIn(min = 44.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
                        ) {
                            Text("閉じる", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
                copyFeedback?.let { feedback ->
                    Text(
                        text = feedback.message,
                        modifier = Modifier
                            .testTag(LOG_HISTORY_COPY_STATUS_TEST_TAG)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                        color = if (feedback.failed) Color(0xFF8A302A) else Color(0xFF2F5A26),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
                Text("新しい順・スクロールで過去のログを表示", fontSize = 11.sp, color = Color(0xFF6A543C))
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .testTag(LOG_HISTORY_LIST_TEST_TAG),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(logs.asReversed()) { index, log ->
                        Text(
                            text = log,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("$LOG_HISTORY_ENTRY_TEST_TAG_PREFIX$index"),
                            color = Color(0xFF4B3826),
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            fontWeight = FontWeight.Normal,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun GameResultOverlay(
    result: AndroidGameResultUiState,
    onViewBoard: () -> Unit,
    onNewGame: () -> Unit,
    newGameLabel: String,
) {
    AlertDialog(
        onDismissRequest = onViewBoard,
        modifier = Modifier.testTag("game-result-overlay"),
        shape = RoundedCornerShape(8.dp),
        containerColor = Color(0xFFFFFBF0),
        titleContentColor = Color(0xFF2E2115),
        textContentColor = Color(0xFF4B3826),
        title = {
            Text(
                text = gameResultTitle(result),
                fontSize = 20.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.Black,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "全員の成績",
                    color = Color(0xFF4B3826),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Black,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    result.players.forEach { player ->
                        GameResultPlayerRow(player)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = soundEffectClick(onClick = onNewGame),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color(0xFF35BC67),
                    contentColor = Color(0xFF102F1B),
                ),
                shape = RoundedCornerShape(8.dp),
            ) {
                Text(newGameLabel, fontWeight = FontWeight.Black)
            }
        },
        dismissButton = {
            TextButton(
                onClick = soundEffectClick(onClick = onViewBoard),
                colors = ButtonDefaults.textButtonColors(contentColor = Color(0xFF2E2115)),
            ) {
                Text("盤面を見る", fontWeight = FontWeight.Black)
            }
        },
    )
}

@Composable
private fun GameResultPlayerRow(player: AndroidGameResultPlayerUiState) {
    val rowColor = if (player.isWinner) Color(0xFFE8FFF0) else Color.Transparent
    val textColor = if (player.isEliminated) Color(0xFF7A4A36) else Color(0xFF2E2115)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(rowColor)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = player.name,
            modifier = Modifier.weight(1f),
            color = textColor,
            fontSize = 13.sp,
            lineHeight = 15.sp,
            fontWeight = if (player.isWinner) FontWeight.Black else FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${player.score}点",
            modifier = Modifier.width(42.dp),
            color = textColor,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        Text(
            text = "HP ${player.health}",
            modifier = Modifier.width(50.dp),
            color = textColor,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
        Text(
            text = gameResultPlayerStatus(player),
            modifier = Modifier.width(36.dp),
            color = textColor,
            fontSize = 12.sp,
            lineHeight = 14.sp,
            fontWeight = FontWeight.Black,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

@Composable
private fun CompactDigPlacementControls(
    state: AndroidGameUiState,
    onChoice: (DigTileChoice) -> Unit,
    onRotation: (Rotation) -> Unit,
    onConfirm: () -> Unit,
    practiceControls: Set<TutorialControl> = emptySet(),
) {
    val enabledCandidates = state.playState.digCandidates.filter { it.enabled }
    val rotationDegrees = state.playState.selectedRotation.steps * 90
    val buttonHeight = compactActionButtonHeight(hasEndTurnHint = false, LocalDensity.current.fontScale)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (enabledCandidates.size > 1) {
            enabledCandidates.forEach { candidate ->
                val candidateControl = when (candidate.choice) {
                    DigTileChoice.REVEALED -> TutorialControl.DIG_TILE_REVEALED
                    DigTileChoice.DRAWN -> TutorialControl.DIG_TILE_DRAWN
                }
                val candidateTarget = candidateControl in practiceControls
                OutlinedButton(
                    onClick = soundEffectClick { onChoice(candidate.choice) },
                    modifier = Modifier
                        .weight(0.72f)
                        .height(buttonHeight)
                        .tutorialFrame(candidateTarget)
                        .semantics {
                            contentDescription = digCandidateSemanticLabel(candidate)
                            selected = candidate.selected
                        },
                    contentPadding = PaddingValues(horizontal = 3.dp, vertical = 0.dp),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        2.dp,
                        if (candidate.selected) Color(0xFF158A45) else Color(0xFF9A7A52),
                    ),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = if (candidate.selected) Color(0xFFE8FFF0) else Color(0xFFFFFBF0),
                        contentColor = Color(0xFF2E2115),
                    ),
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        digCandidateTileRes(candidate)?.let { res ->
                            Image(
                                painter = painterResource(res),
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                contentScale = ContentScale.Fit,
                            )
                        }
                        Text(
                            digCandidateShortLabel(candidate.choice),
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            fontWeight = FontWeight.Black,
                        )
                    }
                }
            }
        }
        OutlinedButton(
            onClick = soundEffectClick(AndroidSoundEffect.TILE_ROTATE) {
                onRotation(state.playState.selectedRotation.nextClockwise())
            },
            modifier = Modifier
                .weight(0.9f)
                .height(buttonHeight)
                .testTag("dig-rotation-button")
                .tutorialFrame(TutorialControl.ROTATE in practiceControls)
                .semantics { contentDescription = "右に90度回転、現在の向き ${rotationDegrees}度" },
            contentPadding = PaddingValues(0.dp),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(2.dp, Color(0xFF9A7A52)),
            colors = ButtonDefaults.outlinedButtonColors(
                containerColor = Color(0xFFFFFBF0),
                contentColor = Color(0xFF2E2115),
            ),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = "↻",
                        fontSize = 20.sp,
                        lineHeight = 22.sp,
                        fontWeight = FontWeight.Black,
                        maxLines = 1,
                    )
                    Surface(
                        shape = RoundedCornerShape(5.dp),
                        border = BorderStroke(1.dp, Color(0xFF9A7A52)),
                        color = Color(0xFFFFE8A8),
                        contentColor = Color(0xFF2E2115),
                    ) {
                        Text(
                            text = "${rotationDegrees}°",
                            modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                            fontSize = 10.sp,
                            lineHeight = 12.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                        )
                    }
                }
                Text("右に90°", fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
        Button(
            onClick = soundEffectClick(onClick = onConfirm),
            modifier = Modifier
                .weight(1.05f)
                .height(buttonHeight)
                .tutorialFrame(TutorialControl.CONFIRM_DIG in practiceControls),
            contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF35BC67),
                contentColor = Color(0xFF102F1B),
            ),
        ) {
            Text("置く", fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1)
        }
    }
}

@Composable
private fun CpuFaultControls(
    onRetry: () -> Unit,
    onReturnToSetup: () -> Unit,
) {
    val buttonHeight = compactActionButtonHeight(hasEndTurnHint = false, LocalDensity.current.fontScale)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Button(
            onClick = soundEffectClick(onClick = onRetry),
            modifier = Modifier
                .weight(1f)
                .height(buttonHeight)
                .testTag(CPU_FAULT_RETRY_TEST_TAG),
            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF35BC67),
                contentColor = Color(0xFF102F1B),
            ),
        ) {
            Text("再試行", fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1)
        }
        Button(
            onClick = soundEffectClick(onClick = onReturnToSetup),
            modifier = Modifier
                .weight(1f)
                .height(buttonHeight)
                .testTag(CPU_FAULT_SETUP_TEST_TAG),
            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFFFFF1CF),
                contentColor = Color(0xFF2E2115),
            ),
        ) {
            Text("設定へ戻る", fontSize = 13.sp, fontWeight = FontWeight.Black, maxLines = 1)
        }
    }
}

@Composable
private fun CompactTargetActionRow(
    phase: TurnPhase?,
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    action: AndroidVisibleAction,
    onAction: () -> Unit,
    extraActions: List<AndroidVisibleAction> = emptyList(),
    onExtraAction: (AndroidVisibleAction) -> Unit = {},
    practiceControls: Set<TutorialControl> = emptySet(),
) {
    val selected = selectedIndex.takeIf { it in labels.indices } ?: 0
    val next = if (labels.isEmpty()) 0 else (selected + 1) % labels.size
    val showTargetCycler = labels.size > 1
    val buttonHeight = compactActionButtonHeight(
        hasEarlyEndTurnAction(phase, extraActions), LocalDensity.current.fontScale,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (showTargetCycler) {
            OutlinedButton(
                onClick = soundEffectClick { onSelect(next) },
                modifier = Modifier
                    .weight(1.35f)
                    .height(buttonHeight),
                contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(2.dp, Color(0xFF158A45)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFFE8FFF0),
                    contentColor = Color(0xFF2E2115),
                ),
            ) {
                Text(
                    text = compactTargetCyclerLabel(
                        selectedLabel = labels.getOrNull(selected).orEmpty(),
                        selectedIndex = selected,
                        total = labels.size,
                    ),
                    fontSize = 11.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        ActionButton(
            action = action,
            phase = phase,
            buttonHeight = buttonHeight,
            modifier = Modifier.weight(1f),
            testTag = "primary-action",
            highlighted = action.tutorialControl() in practiceControls,
            onClick = onAction,
        )
        extraActions.forEach { extraAction ->
            ActionButton(
                action = extraAction,
                phase = phase,
                buttonHeight = buttonHeight,
                modifier = Modifier.weight(1f),
                highlighted = extraAction.tutorialControl() in practiceControls,
                onClick = { onExtraAction(extraAction) },
            )
        }
    }
}

@Composable
private fun CompactBoardActionRow(
    phase: TurnPhase?,
    boardActions: List<MobilePrimaryBoardAction>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    onBoardAction: () -> Unit,
    extraActions: List<AndroidVisibleAction>,
    onExtraAction: (AndroidVisibleAction) -> Unit,
    practiceControls: Set<TutorialControl> = emptySet(),
) {
    val selectedBoardAction = selectedPrimaryBoardAction(boardActions, selectedIndex) ?: return
    val boardActionTarget = when (phase) {
        TurnPhase.MOVE -> TutorialControl.MOVE in practiceControls
        TurnPhase.CAPTURE -> TutorialControl.CAPTURE in practiceControls
        else -> false
    }
    val buttonHeight = compactActionButtonHeight(
        hasEarlyEndTurnAction(phase, extraActions), LocalDensity.current.fontScale,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (boardActions.size > 1) {
            val selectorDescription = primaryBoardActionSelectorDescription(
                action = selectedBoardAction,
                selectedIndex = selectedIndex,
                total = boardActions.size,
            )
            OutlinedButton(
                onClick = soundEffectClick {
                    onSelect(nextPrimaryBoardActionIndex(selectedIndex, boardActions.size))
                },
                modifier = Modifier
                    .weight(1f)
                    .height(buttonHeight)
                    .semantics {
                        contentDescription = selectorDescription
                    },
                contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp),
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(2.dp, Color(0xFF1F6FB2)),
                colors = ButtonDefaults.outlinedButtonColors(
                    containerColor = Color(0xFFE8F4FF),
                    contentColor = Color(0xFF173A5A),
                ),
            ) {
                Text(
                    text = "次の移動先",
                    fontSize = 10.sp,
                    lineHeight = 12.sp,
                    fontWeight = FontWeight.Black,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Button(
            onClick = soundEffectClick(onClick = onBoardAction),
            modifier = Modifier
                .weight(if (phase == TurnPhase.MOVE) 1.6f else 1.2f)
                .testTag("primary-action")
                .height(buttonHeight)
                .tutorialFrame(boardActionTarget),
            contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
            shape = RoundedCornerShape(8.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = Color(0xFF35BC67),
                contentColor = Color(0xFF102F1B),
            ),
        ) {
            Text(
                text = if (phase == TurnPhase.MOVE) {
                    "${selectedBoardAction.label}\n${selectedBoardAction.position.col + 1}列${selectedBoardAction.position.row + 1}行"
                } else {
                    selectedBoardAction.label
                },
                fontSize = 13.sp,
                lineHeight = 14.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        extraActions.forEach { action ->
            ActionButton(
                action = action,
                phase = phase,
                buttonHeight = buttonHeight,
                modifier = Modifier.weight(1f),
                highlighted = action.tutorialControl() in practiceControls,
                onClick = { onExtraAction(action) },
            )
        }
    }
}

@Composable
internal fun SelectedMoveTargetIndicator(
    position: Position,
    modifier: Modifier = Modifier,
) {
    val style = selectedMoveTargetIndicatorStyle()
    var haloAlpha = style.haloMaxAlpha
    var haloScale = style.haloMaxScale
    if (gameMotionEnabled()) {
        val haloTransition = rememberInfiniteTransition(label = "selected-move-target-halo")
        val animatedAlpha by haloTransition.animateFloat(
            initialValue = style.haloMinAlpha,
            targetValue = style.haloMaxAlpha,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = style.pulseDurationMillis),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "selected-move-target-halo-alpha",
        )
        val animatedScale by haloTransition.animateFloat(
            initialValue = style.haloMinScale,
            targetValue = style.haloMaxScale,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = style.pulseDurationMillis),
                repeatMode = RepeatMode.Reverse,
            ),
            label = "selected-move-target-halo-scale",
        )
        haloAlpha = animatedAlpha
        haloScale = animatedScale
    }

    Box(
        modifier = modifier.testTag(selectedMoveTargetIndicatorTestTag(position)),
    ) {
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .testTag(selectedMoveTargetHaloTestTag(position))
                .graphicsLayer {
                    alpha = haloAlpha
                    scaleX = haloScale
                    scaleY = haloScale
                },
        ) {
            drawSelectedMoveCornerReticle(
                color = Color(style.topStrokeArgb),
                strokeWidth = style.haloStrokeWidth,
                armLength = style.armLength,
            )
        }
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = style.cellScale
                    scaleY = style.cellScale
                },
        ) {
            drawSelectedMoveCornerReticle(
                color = Color(style.underStrokeArgb),
                strokeWidth = style.underStrokeWidth,
                armLength = style.armLength,
                edgeInset = style.underStrokeWidth / 2f,
            )
            drawSelectedMoveCornerReticle(
                color = Color(style.topStrokeArgb),
                strokeWidth = style.topStrokeWidth,
                armLength = style.armLength,
                edgeInset = style.underStrokeWidth / 2f,
            )
        }
    }
}

private fun DrawScope.drawSelectedMoveCornerReticle(
    color: Color,
    strokeWidth: Dp,
    armLength: Dp,
    edgeInset: Dp = strokeWidth / 2f,
) {
    val strokeWidthPx = strokeWidth.toPx()
    val edgeInsetPx = edgeInset.toPx()
    val left = edgeInsetPx
    val top = edgeInsetPx
    val right = size.width - edgeInsetPx
    val bottom = size.height - edgeInsetPx
    val armLengthPx = minOf(
        armLength.toPx(),
        ((size.minDimension - strokeWidthPx) / 2f).coerceAtLeast(0f),
    )

    fun segment(start: Offset, end: Offset) {
        drawLine(
            color = color,
            start = start,
            end = end,
            strokeWidth = strokeWidthPx,
            cap = StrokeCap.Round,
        )
    }

    segment(Offset(left, top + armLengthPx), Offset(left, top))
    segment(Offset(left, top), Offset(left + armLengthPx, top))
    segment(Offset(right - armLengthPx, top), Offset(right, top))
    segment(Offset(right, top), Offset(right, top + armLengthPx))
    segment(Offset(left, bottom - armLengthPx), Offset(left, bottom))
    segment(Offset(left, bottom), Offset(left + armLengthPx, bottom))
    segment(Offset(right - armLengthPx, bottom), Offset(right, bottom))
    segment(Offset(right, bottom - armLengthPx), Offset(right, bottom))
}

@Composable
private fun BoardView(
    state: AndroidGameUiState,
    boardWidth: Dp,
    onCellClicked: (Position) -> Unit,
    boardPiecesTransparent: Boolean,
    selectedMoveTargetPosition: Position?,
    onCaptureAnimationFinished: (Long) -> Unit,
    onEatAnimationFinished: (Long) -> Unit,
    onTurnConsumptionAnimationFinished: (Long) -> Unit,
) {
    val boardPieceAlpha by animateFloatAsState(
        targetValue = boardPieceImageAlpha(boardPiecesTransparent),
        animationSpec = tween(durationMillis = 150),
        label = "board-piece-transparency",
    )
    BoxWithConstraints(
        modifier = Modifier
            .width(boardWidth)
            .aspectRatio(BOARD_SOURCE_WIDTH / BOARD_SOURCE_HEIGHT)
            .testTag("game-board")
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFC88A4A))
            .border(2.dp, Color(0xFF6F4726), RoundedCornerShape(8.dp)),
    ) {
        Image(
            painter = painterResource(R.drawable.board_main),
            contentDescription = null,
            modifier = Modifier.fillMaxSize(),
            contentScale = ContentScale.FillBounds,
        )
        HungerMeterOverlay(
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            markers = state.hungerMarkers,
            hiddenPlayerId = state.eatAnimation?.playerId
                ?: state.turnConsumptionAnimation?.playerId,
        )

        state.boardState.cells.forEach { cell ->
            cell.highlight?.let { tone ->
                Box(
                    modifier = Modifier
                        .boardRect(maxWidth, maxHeight, cellRect(cell.position, scale = 0.98f))
                        .zIndex(BOARD_HIGHLIGHT_Z)
                        .boardHighlight(boardHighlightStyle(tone)),
                )
            }
        }

        state.boardState.cells.forEach { cell ->
            cell.tile?.let { tile ->
                // Only the preview image interpolates; ports and rules use the committed angle.
                val previewRotation = if (!tile.isFaceDown && state.digPreviewPosition == cell.position) {
                    rememberDigPreviewRotation(cell.position, tile.shape,
                        state.playState.digCandidates.firstOrNull { it.selected }?.choice,
                        state.playbackGeneration, digPreviewRotationFor(state, cell))
                } else null
                Image(
                    painter = painterResource(if (tile.isFaceDown) R.drawable.tile_back else tileRes(tile.shape)),
                    contentDescription = null,
                    modifier = Modifier
                        .boardRect(maxWidth, maxHeight, cellRect(cell.position, scale = 0.84f))
                        .zIndex(BOARD_TILE_Z)
                        .graphicsLayer {
                            if (!tile.isFaceDown) rotationZ = previewRotation?.value ?: (tile.rotation.steps * 90f)
                        },
                    contentScale = ContentScale.Fit,
                )
            }

            cell.connectionEdges.forEach { edge ->
                Box(
                    modifier = Modifier
                        .boardRect(maxWidth, maxHeight, connectionPortRect(cell.position, edge.direction))
                        .zIndex(BOARD_CONNECTION_PORT_Z)
                        .clip(RoundedCornerShape(999.dp))
                        .background(connectionPortColor(edge.tone))
                        .border(
                            width = connectionPortStrokeWidth(edge.tone),
                            color = connectionPortStrokeColor(edge.tone),
                            shape = RoundedCornerShape(999.dp),
                        ),
                )
            }

            cell.foods.forEachIndexed { index, food ->
                if (isAnimatedCaptureFood(state.captureAnimation, cell.position, index)) return@forEachIndexed
                val phase = state.playState.actionAvailability.activePhase
                val scale = if (phase == TurnPhase.DIG || phase == TurnPhase.MOVE) 0.58f else 0.76f
                Image(
                    painter = painterResource(if (food.isFaceDown) R.drawable.food_card_back else foodRes(food.type)),
                    contentDescription = null,
                    modifier = Modifier
                        .boardRect(maxWidth, maxHeight, foodRect(cell.position, scale, index, cell.foods.size))
                        .zIndex(BOARD_FOOD_Z + (cell.foods.size - index) * 0.01f)
                        .graphicsLayer { alpha = boardPieceAlpha },
                    contentScale = ContentScale.Fit,
                )
            }

            cell.players.forEachIndexed { index, player ->
                if (
                    state.captureAnimation?.event?.playerId == player.playerId ||
                    state.eatAnimation?.playerId == player.playerId
                ) return@forEachIndexed
                BoardPlayerToken(
                    player = player,
                    pieceAlpha = boardPieceAlpha,
                    modifier = Modifier
                        .boardRect(maxWidth, maxHeight, playerRect(cell.position, index, cell.players.size))
                        .zIndex(BOARD_PLAYER_BASE_Z + index),
                )
            }
        }

        state.boardState.cells
            .filter { it.isCurrentPlayerCell }
            .forEach { cell ->
                Box(
                    modifier = Modifier
                        .boardRect(maxWidth, maxHeight, cellRect(cell.position, scale = 1.03f))
                        .zIndex(BOARD_CURRENT_CELL_RING_Z)
                        .border(3.dp, Color(0xFF102F1B), RoundedCornerShape(6.dp)),
                )
            }

        selectedMoveTargetPosition?.let { position ->
            SelectedMoveTargetIndicator(
                position = position,
                modifier = Modifier
                    .boardRect(maxWidth, maxHeight, cellRect(position, scale = 1f))
                    .zIndex(BOARD_SELECTED_MOVE_RING_Z),
            )
        }

        // A static frame just outside the cell, so the dig, move, capture and selection marks stay visible.
        val practiceTargets = state.tutorial?.takeIf { !it.completed }?.targetCells.orEmpty()
        practiceTargets.forEach { position ->
            Box(
                modifier = Modifier
                    .boardRect(maxWidth, maxHeight, cellRect(position, scale = 1.06f))
                    .zIndex(BOARD_TUTORIAL_TARGET_Z)
                    .testTag(tutorialTargetTestTag(position.col, position.row))
                    .border(TUTORIAL_FRAME_WIDTH, Color(TUTORIAL_FRAME_ARGB), RoundedCornerShape(8.dp)),
            )
        }

        state.boardState.cells
            .forEach { cell ->
                cell.players.forEachIndexed { index, player ->
                    if (
                        player.isCurrent &&
                        state.captureAnimation?.event?.playerId != player.playerId &&
                        state.eatAnimation?.playerId != player.playerId
                    ) {
                        Box(
                            modifier = Modifier
                                .boardRect(maxWidth, maxHeight, playerRect(cell.position, index, cell.players.size))
                                .zIndex(BOARD_CURRENT_PLAYER_OUTLINE_Z)
                                .border(3.dp, Color(0xFF2E2115), RoundedCornerShape(999.dp))
                                .padding(2.dp)
                                .border(2.dp, Color.White, RoundedCornerShape(999.dp)),
                        )
                    }
                }
            }

        state.boardState.cells
            .filter {
                state.captureAnimation == null &&
                    state.eatAnimation == null &&
                    state.turnConsumptionAnimation == null &&
                    !state.cpuTurn &&
                    !state.otherPersonTurn &&
                    isBoardPrimaryActionCell(it, state.playState.actionAvailability.activePhase)
            }
            .forEach { cell ->
                Box(
                    modifier = Modifier
                        .boardRect(maxWidth, maxHeight, cellRect(cell.position, scale = 1f))
                        .zIndex(BOARD_CLICK_TARGET_Z)
                        .semantics {
                            contentDescription = cellDescription(state, cell) +
                                if (cell.position in practiceTargets) "、練習の対象" else ""
                            if (cell.position == selectedMoveTargetPosition) {
                                selected = true
                                stateDescription = "選択中の移動先。「このマスへ移動」で確定"
                            }
                        }
                        .clickable(
                            onClickLabel = cellClickLabel(cell),
                            role = Role.Button,
                        ) { onCellClicked(cell.position) },
                )
            }
        state.captureAnimation?.let { animation ->
            CaptureAnimationOverlay(
                animation = animation,
                maxWidth = maxWidth,
                maxHeight = maxHeight,
                pieceAlpha = boardPieceAlpha,
                onFinished = onCaptureAnimationFinished,
            )
        }
        state.eatAnimation?.let { event ->
            EatAnimationOverlay(
                state = state,
                event = event,
                maxWidth = maxWidth,
                maxHeight = maxHeight,
                pieceAlpha = boardPieceAlpha,
                onFinished = onEatAnimationFinished,
            )
        }
        state.turnConsumptionAnimation?.let { event ->
            TurnConsumptionAnimationOverlay(
                state = state,
                event = event,
                maxWidth = maxWidth,
                maxHeight = maxHeight,
                onFinished = onTurnConsumptionAnimationFinished,
            )
        }
    }
}

@Composable
internal fun BoardPlayerImage(
    playerId: Int,
    contentDescription: String?,
    modifier: Modifier = Modifier,
) {
    val image = ImageBitmap.imageResource(playerRes(playerId))
    val source = playerImageSourceRect(playerId)
    Image(
        painter = BitmapPainter(
            image = image,
            srcOffset = IntOffset(source.left, source.top),
            srcSize = IntSize(source.width, source.height),
        ),
        contentDescription = contentDescription,
        modifier = modifier,
        contentScale = ContentScale.Fit,
    )
}

@Composable
private fun HungerMeterOverlay(
    maxWidth: Dp,
    maxHeight: Dp,
    markers: List<AndroidHungerMarkerUiState>,
    hiddenPlayerId: Int? = null,
) {
    Image(
        painter = painterResource(R.drawable.hunger_meter_reference_transparent),
        contentDescription = null,
        modifier = Modifier
            .boardRect(maxWidth, maxHeight, BoardRectSpec(METER_LEFT, METER_TOP, METER_WIDTH, METER_HEIGHT))
            .zIndex(10f),
        contentScale = ContentScale.Fit,
    )
    markers.forEachIndexed { index, marker ->
        if (marker.playerId == hiddenPlayerId) return@forEachIndexed
        Box(
            modifier = Modifier
                .boardRect(maxWidth, maxHeight, hungerMarkerRect(marker.health, marker.layoutIndex))
                .zIndex(11f + index)
                .testTag("$HUNGER_MARKER_TEST_TAG_PREFIX${marker.playerId}"),
        ) {
            Image(
                painter = painterResource(playerRes(marker.playerId)),
                contentDescription = null,
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Fit,
            )
            if (marker.isCurrent) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .border(2.dp, Color(0xFF2E2115), RoundedCornerShape(999.dp))
                        .padding(1.dp)
                        .border(1.dp, Color.White, RoundedCornerShape(999.dp)),
                )
            }
        }
    }
}

/**
 * 体力に応じた腹減りメーター上のマーカー位置を求める。
 * メーターは U 字で、満タン(13)が左上、空(0)が左下になるよう左上→右→下→左下へ進む。
 * モックアップ (mockups/android/index.html) の hungerPoint と同じ計算を移植したもの。
 */
internal fun hungerMarkerRect(health: Int, index: Int): BoardRectSpec =
    hungerMarkerRect(health.toFloat(), index)

internal fun hungerMarkerRect(health: Float, index: Int): BoardRectSpec {
    val w = BOARD_SOURCE_WIDTH
    val h = BOARD_SOURCE_HEIGHT
    val rectX = METER_LEFT * w
    val rectY = METER_TOP * h
    val rectW = METER_WIDTH * w
    val rectH = METER_HEIGHT * h
    val left = rectX + rectW * 0.13f
    val right = rectX + rectW * 0.88f
    val top = rectY + rectH * 0.27f
    val bottom = rectY + rectH * 0.78f
    val topLength = right - left
    val sideLength = bottom - top
    val progress = (Player.MAX_HEALTH - health.coerceIn(0f, Player.MAX_HEALTH.toFloat())) / Player.MAX_HEALTH
    val distance = progress * (topLength + sideLength + topLength)
    val pointX: Float
    val pointY: Float
    when {
        distance <= topLength -> {
            pointX = left + distance
            pointY = top
        }
        distance <= topLength + sideLength -> {
            pointX = right
            pointY = top + (distance - topLength)
        }
        else -> {
            pointX = right - (distance - topLength - sideLength)
            pointY = bottom
        }
    }
    val markerSize = rectH * 0.44f
    val leftPx = pointX - markerSize / 2f - index * markerSize * 0.12f
    val topPx = pointY - markerSize / 2f + index * markerSize * 0.08f
    return BoardRectSpec(
        left = leftPx / w,
        top = topPx / h,
        width = markerSize / w,
        height = markerSize / h,
    )
}

private fun digCandidateShortLabel(choice: DigTileChoice): String = when (choice) {
    DigTileChoice.REVEALED -> "めくり"
    DigTileChoice.DRAWN -> "山札"
}

@Composable
private fun ActionControls(
    state: AndroidGameUiState,
    viewModel: AndroidGameViewModel,
) {
    val phase = state.playState.actionAvailability.activePhase
    val buttonHeight = compactActionButtonHeight(
        hasEarlyEndTurnAction(phase, state.visibleActions), LocalDensity.current.fontScale,
    )
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val primaryTag = if (state.visibleActions.size == 1) "primary-action" else null
        val practiceControls = state.tutorial?.controls.orEmpty()
        state.visibleActions.forEach { action ->
            ActionButton(
                action = action,
                phase = phase,
                buttonHeight = buttonHeight,
                modifier = Modifier.weight(1f),
                testTag = primaryTag,
                decisionSource = state.playState.pendingDecisionSource,
                highlighted = action.tutorialControl() in practiceControls,
                onClick = { viewModel.performVisibleAction(action) },
            )
        }
    }
}

@Composable
private fun ActionButton(
    action: AndroidVisibleAction,
    phase: TurnPhase?,
    buttonHeight: Dp,
    modifier: Modifier,
    testTag: String? = null,
    decisionSource: FoodDecisionSource? = null,
    /** The practice lesson points at this button. */
    highlighted: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = when (action) {
        AndroidVisibleAction.CAPTURE,
        AndroidVisibleAction.EAT,
        AndroidVisibleAction.CARRY,
        -> ButtonDefaults.buttonColors(
            containerColor = Color(0xFF35BC67),
            contentColor = Color(0xFF102F1B),
        )
        AndroidVisibleAction.ROB -> ButtonDefaults.buttonColors(
            containerColor = Color(0xFFFFD9D3),
            contentColor = Color(0xFF5A180F),
        )
        AndroidVisibleAction.SKIP,
        AndroidVisibleAction.END_TURN,
        -> ButtonDefaults.buttonColors(
            containerColor = Color(0xFFFFF1CF),
            contentColor = Color(0xFF2E2115),
        )
    }
    val taggedModifier = testTag?.let { modifier.testTag(it) } ?: modifier
    Button(
        onClick = soundEffectClick(onClick = onClick),
        modifier = taggedModifier
            .height(buttonHeight)
            .tutorialFrame(highlighted)
            .semantics {
                contentDescription = action.accessibilityLabel(phase, decisionSource)
            },
        contentPadding = PaddingValues(horizontal = 5.dp, vertical = 0.dp),
        shape = RoundedCornerShape(8.dp),
        colors = colors,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                action.displayLabel(phase),
                fontSize = 13.sp,
                lineHeight = 15.sp,
                fontWeight = FontWeight.Black,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (action == AndroidVisibleAction.END_TURN && phase in listOf(TurnPhase.MOVE, TurnPhase.CAPTURE)) {
                Text(
                    "残りを省略", fontSize = 10.sp, lineHeight = 12.sp,
                    textAlign = TextAlign.Center, maxLines = 2,
                )
            }
        }
    }
}

internal fun AndroidVisibleAction.displayLabel(phase: TurnPhase? = null): String = when (this) {
    AndroidVisibleAction.CAPTURE -> "捕獲"
    AndroidVisibleAction.ROB -> "強奪"
    AndroidVisibleAction.EAT -> "タベる"
    AndroidVisibleAction.CARRY -> "レンコウ"
    AndroidVisibleAction.SKIP -> when (phase) {
        TurnPhase.DIG -> "移動へ進む"
        TurnPhase.MOVE -> "移動しない"
        TurnPhase.CAPTURE -> "捕獲しない"
        TurnPhase.DECIDE -> "タベずに終了"
        TurnPhase.END -> "手番終了"
        null -> "次へ進む"
    }
    AndroidVisibleAction.END_TURN -> "手番終了"
}

internal fun AndroidVisibleAction.accessibilityLabel(
    phase: TurnPhase? = null,
    decisionSource: FoodDecisionSource? = null,
): String = when (this) {
    AndroidVisibleAction.EAT -> "タベる（食べる）"
    AndroidVisibleAction.CARRY -> if (decisionSource == FoodDecisionSource.ROBBERY) {
        "レンコウ（エサをすぐ自分の巣へ移して得点）"
    } else {
        "レンコウ（巣へ持ち帰る）"
    }
    AndroidVisibleAction.SKIP -> when (phase) {
        TurnPhase.MOVE -> "移動しない。その場に残って次のフェーズへ進む"
        TurnPhase.CAPTURE -> "捕獲しない。捕獲を省略して次のフェーズへ進む"
        else -> displayLabel(phase)
    }
    AndroidVisibleAction.END_TURN -> if (phase in listOf(TurnPhase.MOVE, TurnPhase.CAPTURE)) {
        "手番終了。残りの行動を行わずに手番を終えて、次の人へ交代する"
    } else {
        "手番終了。次の人へ交代する"
    }
    else -> displayLabel(phase)
}

internal fun audioVolumePercentLabel(volume: Float): String =
    "${(normalizeAndroidAudioVolume(volume) * 100).roundToInt()}%"

internal fun audioVolumeSummaryLabel(volume: Float): String =
    if (normalizeAndroidAudioVolume(volume) <= AndroidAudioSettings.MIN_VOLUME) {
        "ミュート"
    } else {
        audioVolumePercentLabel(volume)
    }

internal fun audioSettingsButtonContentDescription(settings: AndroidAudioSettings): String {
    val normalized = settings.normalized()
    return "音量設定: BGM ${audioVolumeSummaryLabel(normalized.bgmVolume)}、" +
        "効果音 ${audioVolumeSummaryLabel(normalized.soundEffectVolume)}"
}

internal fun playBoardMaxWidthForHeight(availableHeight: Dp): Dp =
    when {
        availableHeight < 680.dp -> 300.dp
        availableHeight < 760.dp -> 340.dp
        else -> 420.dp
    }

/** Fit the complete board into the stable space reserved for this viewport and font setting. */
internal fun fittedBoardWidth(availableWidth: Dp, availableHeight: Dp): Dp = minOf(
    availableWidth.coerceAtLeast(0.dp),
    availableHeight.coerceAtLeast(0.dp) * (BOARD_SOURCE_WIDTH / BOARD_SOURCE_HEIGHT),
    MOBILE_PLAY_MAX_BOARD_WIDTH,
)

private fun hasEarlyEndTurnAction(phase: TurnPhase?, actions: List<AndroidVisibleAction>): Boolean =
    phase in listOf(TurnPhase.MOVE, TurnPhase.CAPTURE) && AndroidVisibleAction.END_TURN in actions

internal fun compactActionButtonHeight(hasEndTurnHint: Boolean, fontScale: Float = 1f): Dp =
    maxOf(COMPACT_ACTION_BUTTON_HEIGHT, (if (hasEndTurnHint) 54.dp else COMPACT_ACTION_BUTTON_HEIGHT) * fontScale)

internal fun compactTargetActionSlotCount(targetCount: Int): Int =
    if (targetCount > 1) 2 else 1

internal fun compactTargetCyclerLabel(
    selectedLabel: String,
    selectedIndex: Int,
    total: Int,
): String = "次対象 ${selectedIndex + 1}/$total: $selectedLabel"

private fun compactPhaseLabel(phase: TurnPhase?): String = when (phase) {
    TurnPhase.DIG -> "掘る"
    TurnPhase.MOVE -> "いどう"
    TurnPhase.CAPTURE -> "捕獲"
    TurnPhase.DECIDE -> "タベる/レンコウ"
    TurnPhase.END -> "終了"
    null -> "-"
}

private fun compactHealthText(text: String): String =
    text.replace("体力: ", "HP ")

private fun compactScoreText(text: String): String =
    text.replace("点: ", "点 ")

private fun latestEventText(state: AndroidGameUiState): String? =
    state.gameResult?.let(::gameResultEventText)
        ?: resultBannerText(state.playState.captureOutcome)
        ?: state.lastMessage
        ?: state.logs.lastOrNull()

internal fun drawnDigTargetInstruction(
    phase: TurnPhase?,
    candidates: List<DigCandidateDisplay>,
): String? {
    if (phase != TurnPhase.DIG) return null
    val drawn = candidates.firstOrNull { candidate ->
        candidate.choice == DigTileChoice.DRAWN &&
            candidate.shape != null &&
            !candidate.enabled
    } ?: return null
    val shape = drawn.shape ?: return null
    return "次：掘る場所を選択（山札：${shape.displayName()}）"
}

internal fun actionBarInstruction(state: AndroidGameUiState): String {
    val play = state.wifi.play ?: return matchInstruction(state)
    if (state.gameResult != null) return wifiResultInstruction(play.host)
    return wifiTurnInstruction(state, play, matchInstruction(state))
}

/** What a match played on this device alone says. A Wi-Fi match adds whose turn it is (17.5). */
private fun matchInstruction(state: AndroidGameUiState): String {
    if (state.gameResult != null) return gameResultActionInstruction()
    if (state.turnConsumptionAnimation != null) return "手番の消費体力を反映中"
    if (state.eatAnimation != null) return "タベる効果で体力を回復中"
    if (state.captureAnimation != null) return "捕獲の結果を表示中"
    if (state.cpuFault != null) return cpuFaultInstruction()
    // Practice replaces the instruction line, except on the opponent's turn, which reads like a CPU turn.
    state.tutorial?.let { practice ->
        if (practice.awaitingAcknowledgement || !practice.opponentTurn) return tutorialInstruction(practice)
    }
    if (state.cpuTurn) return cpuTurnInstruction(state)
    if (state.playState.diceRouletteActive) return "捕獲判定中：中央の表示を確認"
    if (state.showDigControls) return "次：タイルと向きを選び「置く」で確定"

    val actions = state.playState.actionAvailability
    val hasBoardTarget = state.boardState.cells.any { isBoardPrimaryActionCell(it, actions.activePhase) }
    return when (actions.activePhase) {
        TurnPhase.DIG -> if (hasBoardTarget) {
            drawnDigTargetInstruction(actions.activePhase, state.playState.digCandidates)
                ?: "次：黄色の候補から掘る場所を選択"
        } else if (actions.canSkip) {
            "掘れる隣接タイルなし。「移動へ進む」"
        } else {
            "掘れる隣接タイルなし"
        }
        TurnPhase.MOVE -> if (hasBoardTarget) {
            "次：移動先を選び「このマスへ移動」で確定"
        } else {
            "移動できるマスなし。「移動しない」で進む"
        }
        TurnPhase.CAPTURE -> if (actions.canCapture) {
            "次：エサを捕獲するか「捕獲しない」"
        } else {
            "捕獲できるエサなし。「捕獲しない」で進む"
        }
        TurnPhase.DECIDE -> when {
            actions.canRob -> "次：エサを選び「強奪」"
            actions.canEat && actions.canCarry -> if (state.playState.pendingDecisionSource == FoodDecisionSource.ROBBERY) {
                "次：「タベる」か「レンコウ」（即得点）"
            } else {
                "次：「タベる」か「レンコウ」を選択"
            }
            actions.canEat -> "次：巣のエサを「タベる」か「手番終了」"
            else -> "次：「手番終了」で次の人へ"
        }
        TurnPhase.END -> "次：「手番終了」で次の人へ"
        null -> ""
    }
}

internal fun cpuTurnInstruction(state: AndroidGameUiState): String {
    val name = state.playState.currentPlayer.playerId?.let { MoguraGameController.playerNameForId(it) }
    val who = if (name != null) "CPU（$name）" else "CPU"
    return if (state.playState.diceRouletteActive) "${who}が捕獲判定中" else "${who}が考えています"
}

internal fun cpuFaultInstruction(): String = "CPUの進行エラー。「再試行」か「設定へ戻る」"

internal fun seatKindLabel(isCpu: Boolean): String = if (isCpu) "CPU" else "人間"

internal fun setupSeatKindTestTag(seatIndex: Int, isCpu: Boolean): String =
    "setup-seat-kind-$seatIndex-${if (isCpu) "cpu" else "human"}"

internal fun gameResultTitle(result: AndroidGameResultUiState): String =
    result.winnerName?.let { "$it の勝利" } ?: "ゲーム終了"

internal fun gameResultEventText(result: AndroidGameResultUiState): String =
    result.winnerName?.let { "$it の勝利。全員の成績を確認してください。" }
        ?: "ゲーム終了。全員の成績を確認してください。"

internal fun gameResultActionInstruction(): String =
    "ゲーム終了。新規から再戦できます。"

internal fun gameResultPlayerStatus(player: AndroidGameResultPlayerUiState): String =
    when {
        player.isWinner -> "勝者"
        player.isEliminated -> "脱落"
        else -> "継続"
    }

internal data class BoardRectSpec(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float,
)

private data class SourceImageRect(
    val left: Int,
    val top: Int,
    val width: Int,
    val height: Int,
)

private fun sourceBoardRect(left: Float, top: Float, width: Float, height: Float): BoardRectSpec =
    BoardRectSpec(
        left = left / BOARD_SOURCE_WIDTH,
        top = top / BOARD_SOURCE_HEIGHT,
        width = width / BOARD_SOURCE_WIDTH,
        height = height / BOARD_SOURCE_HEIGHT,
    )

internal fun Modifier.boardRect(maxWidth: Dp, maxHeight: Dp, rect: BoardRectSpec): Modifier =
    offset(x = maxWidth * rect.left, y = maxHeight * rect.top)
        .width(maxWidth * rect.width)
        .height(maxHeight * rect.height)

internal fun cellRect(position: Position, scale: Float): BoardRectSpec {
    val x = GRID_LEFT + position.col * CELL_WIDTH + CELL_WIDTH * (1f - scale) / 2f
    val y = GRID_TOP + position.row * CELL_HEIGHT + CELL_HEIGHT * (1f - scale) / 2f
    return BoardRectSpec(
        left = x / BOARD_SOURCE_WIDTH,
        top = y / BOARD_SOURCE_HEIGHT,
        width = CELL_WIDTH * scale / BOARD_SOURCE_WIDTH,
        height = CELL_HEIGHT * scale / BOARD_SOURCE_HEIGHT,
    )
}

internal fun foodRect(
    position: Position,
    scale: Float,
    stackIndex: Int = 0,
    stackSize: Int = 1,
): BoardRectSpec {
    val cellLeft = GRID_LEFT + position.col * CELL_WIDTH
    val cellTop = GRID_TOP + position.row * CELL_HEIGHT
    val size = minOf(CELL_WIDTH, CELL_HEIGHT) * scale
    val maxOffset = (minOf(CELL_WIDTH, CELL_HEIGHT) - size - FOOD_CARD_BOARD_PADDING).coerceAtLeast(0f)
    val offset = ((stackSize - 1 - stackIndex).coerceAtLeast(0) * FOOD_CARD_STACK_OFFSET)
        .coerceAtMost(maxOffset)
    return sourceBoardRect(
        left = cellLeft + CELL_WIDTH - size - FOOD_CARD_BOARD_PADDING - offset,
        top = cellTop + CELL_HEIGHT - size - FOOD_CARD_BOARD_PADDING - offset,
        width = size,
        height = size,
    )
}

private fun connectionPortRect(position: Position, direction: Direction): BoardRectSpec {
    val cellLeft = GRID_LEFT + position.col * CELL_WIDTH
    val cellTop = GRID_TOP + position.row * CELL_HEIGHT
    val shortSide = minOf(CELL_WIDTH, CELL_HEIGHT)
    val portLong = shortSide * 0.28f
    val portShort = shortSide * 0.055f
    return when (direction) {
        Direction.TOP -> sourceBoardRect(
            left = cellLeft + (CELL_WIDTH - portLong) / 2f,
            top = cellTop + CELL_HEIGHT * 0.12f,
            width = portLong,
            height = portShort,
        )
        Direction.RIGHT -> sourceBoardRect(
            left = cellLeft + CELL_WIDTH * 0.86f,
            top = cellTop + (CELL_HEIGHT - portLong) / 2f,
            width = portShort,
            height = portLong,
        )
        Direction.BOTTOM -> sourceBoardRect(
            left = cellLeft + (CELL_WIDTH - portLong) / 2f,
            top = cellTop + CELL_HEIGHT * 0.84f,
            width = portLong,
            height = portShort,
        )
        Direction.LEFT -> sourceBoardRect(
            left = cellLeft + CELL_WIDTH * 0.11f,
            top = cellTop + (CELL_HEIGHT - portLong) / 2f,
            width = portShort,
            height = portLong,
        )
    }
}

private fun connectionPortColor(tone: AndroidConnectionTone): Color = when (tone) {
    AndroidConnectionTone.OPEN -> Color(0xCCFFF1A6)
    AndroidConnectionTone.CONNECTED -> Color(0xDD35BC67)
    AndroidConnectionTone.BLOCKED -> Color(0xDDA56E61)
}

internal fun connectionPortStrokeWidth(tone: AndroidConnectionTone): Dp = when (tone) {
    AndroidConnectionTone.OPEN -> 1.dp
    AndroidConnectionTone.CONNECTED -> 2.dp
    AndroidConnectionTone.BLOCKED -> 2.dp
}

private fun connectionPortStrokeColor(tone: AndroidConnectionTone): Color = when (tone) {
    AndroidConnectionTone.OPEN -> Color(0xFF8B6F1E)
    AndroidConnectionTone.CONNECTED -> Color.White
    AndroidConnectionTone.BLOCKED -> Color(0xFF5A180F)
}

internal fun cellDescription(state: AndroidGameUiState, cell: AndroidBoardCellUiState): String =
    buildList {
        add("マス ${cell.position.col + 1},${cell.position.row + 1}")
        cell.tile?.let { tile ->
            add(if (tile.isFaceDown) "裏向きタイル" else "${tile.shape.boardLabel()} ${digPreviewRotationFor(state, cell).steps * 90}度")
        }
        if (cell.foods.isNotEmpty()) {
            add(
                cell.foods.joinToString(prefix = "エサ ", separator = "、") { food ->
                    if (food.isFaceDown) "裏向き" else food.type.boardLabel()
                },
            )
        }
        if (cell.players.isNotEmpty()) {
            add("プレイヤー ${cell.players.joinToString { player ->
                listOfNotNull(
                    player.accessibilityLabel,
                    player.carriedFoodType?.let(::carriedFoodContentDescription),
                ).joinToString("、")
            }}")
        }
        cell.highlight?.let { tone ->
            add(tone.boardLabel())
        }
    }.joinToString("、")

private fun cellClickLabel(cell: AndroidBoardCellUiState): String =
    when (cell.highlight) {
        AndroidHighlightTone.DIG -> "このマスを掘る"
        AndroidHighlightTone.MOVE -> "移動先に選択"
        AndroidHighlightTone.CAPTURE -> "このマスで捕獲"
        null -> "このマスは選択できません"
    }

internal data class MobilePrimaryBoardAction(
    val label: String,
    val position: Position,
)

internal fun primaryBoardActions(
    cells: List<AndroidBoardCellUiState>,
    phase: TurnPhase?,
): List<MobilePrimaryBoardAction> =
    cells.mapNotNull { cell ->
        if (!isBoardPrimaryActionCell(cell, phase)) return@mapNotNull null
        val label = when (cell.highlight) {
            AndroidHighlightTone.DIG -> "このタイルを掘る"
            AndroidHighlightTone.MOVE -> "このマスへ移動"
            AndroidHighlightTone.CAPTURE -> "このマスで捕獲"
            null -> return@mapNotNull null
        }
        MobilePrimaryBoardAction(label, cell.position)
    }

internal fun singlePrimaryBoardAction(
    cells: List<AndroidBoardCellUiState>,
    phase: TurnPhase?,
): MobilePrimaryBoardAction? = primaryBoardActions(cells, phase).singleOrNull()

internal fun primaryBoardActionsForBar(
    actions: List<MobilePrimaryBoardAction>,
    phase: TurnPhase?,
): List<MobilePrimaryBoardAction> =
    if (phase == TurnPhase.MOVE || actions.size == 1) actions else emptyList()

internal fun selectedPrimaryBoardAction(
    actions: List<MobilePrimaryBoardAction>,
    selectedIndex: Int,
): MobilePrimaryBoardAction? = actions.getOrNull(normalizedPrimaryBoardActionIndex(selectedIndex, actions.size))

private fun normalizedPrimaryBoardActionIndex(selectedIndex: Int, actionCount: Int): Int =
    selectedIndex.takeIf { it in 0 until actionCount } ?: 0

internal fun nextPrimaryBoardActionIndex(selectedIndex: Int, actionCount: Int): Int {
    if (actionCount <= 0) return 0
    val normalizedIndex = normalizedPrimaryBoardActionIndex(selectedIndex, actionCount)
    return (normalizedIndex + 1) % actionCount
}

internal fun selectedMoveActionPosition(
    actions: List<MobilePrimaryBoardAction>,
    selectedIndex: Int,
    phase: TurnPhase?,
): Position? =
    if (phase == TurnPhase.MOVE) {
        selectedPrimaryBoardAction(actions, selectedIndex)?.position
    } else {
        null
    }

internal fun primaryBoardActionTargetLabel(
    action: MobilePrimaryBoardAction,
    selectedIndex: Int,
    total: Int,
): String {
    val normalizedIndex = normalizedPrimaryBoardActionIndex(selectedIndex, total)
    return "移動先 ${normalizedIndex + 1}/$total: ${action.position.col + 1}列${action.position.row + 1}行"
}

internal fun primaryBoardActionSelectorDescription(
    action: MobilePrimaryBoardAction,
    selectedIndex: Int,
    total: Int,
): String =
    "選択中の${primaryBoardActionTargetLabel(action, selectedIndex, total)}。押すと次の移動先に切り替えます"

internal fun isBoardPrimaryActionCell(cell: AndroidBoardCellUiState, phase: TurnPhase?): Boolean =
    cell.highlight != null &&
        (phase == TurnPhase.DIG || phase == TurnPhase.MOVE || phase == TurnPhase.CAPTURE)

internal fun visibleActionsAfterBoardAction(
    phase: TurnPhase?,
    visibleActions: List<AndroidVisibleAction>,
): List<AndroidVisibleAction> {
    val consumedAction = when (phase) {
        TurnPhase.CAPTURE -> AndroidVisibleAction.CAPTURE
        else -> null
    }
    return visibleActions.filter { it != consumedAction }
}

private fun AndroidGameViewModel.performVisibleAction(action: AndroidVisibleAction) {
    when (action) {
        AndroidVisibleAction.CAPTURE -> capture()
        AndroidVisibleAction.ROB -> rob()
        AndroidVisibleAction.EAT -> eat()
        AndroidVisibleAction.CARRY -> carry()
        AndroidVisibleAction.SKIP -> skip()
        AndroidVisibleAction.END_TURN -> finishTurn()
    }
}

internal fun boardPlayerVisibleLabel(name: String): String? = null

internal fun boardPlayerContentDescription(name: String, isCurrent: Boolean): String =
    if (isCurrent) "${name}の駒、現在の手番" else "${name}の駒"

internal fun playerRect(position: Position, index: Int, count: Int): BoardRectSpec {
    val base = cellRect(position, 1f)
    val size = when (count) {
        1 -> minOf(base.width, base.height) * 0.95f
        2 -> minOf(base.width, base.height) * 0.70f
        3 -> minOf(base.width, base.height) * 0.64f
        else -> minOf(base.width, base.height) * 0.60f
    }
    val offsets = when (count) {
        1 -> listOf(0.5f to 0.5f)
        2 -> listOf(0.36f to 0.36f, 0.64f to 0.64f)
        3 -> listOf(0.35f to 0.35f, 0.65f to 0.35f, 0.5f to 0.68f)
        else -> listOf(0.35f to 0.35f, 0.65f to 0.35f, 0.35f to 0.65f, 0.65f to 0.65f)
    }
    val (centerX, centerY) = offsets.getOrElse(index) { 0.5f to 0.5f }
    return BoardRectSpec(
        left = base.left + base.width * centerX - size / 2f,
        top = base.top + base.height * centerY - size / 2f,
        width = size,
        height = size,
    )
}

internal fun boardHighlightStyle(tone: AndroidHighlightTone): AndroidBoardHighlightStyle = when (tone) {
    AndroidHighlightTone.DIG -> AndroidBoardHighlightStyle(
        fillArgb = 0x33F2C94C,
        strokeArgb = 0xFFE8AD20.toInt(),
        strokeWidth = 3.dp,
        pattern = AndroidHighlightPattern.DASHED,
    )
    AndroidHighlightTone.MOVE -> AndroidBoardHighlightStyle(
        fillArgb = 0x3356A3E8,
        strokeArgb = 0xFF1F6FB2.toInt(),
        strokeWidth = 3.dp,
        pattern = AndroidHighlightPattern.SOLID,
    )
    AndroidHighlightTone.CAPTURE -> AndroidBoardHighlightStyle(
        fillArgb = 0x33E64B3F,
        strokeArgb = 0xFFB3261E.toInt(),
        strokeWidth = 4.dp,
        pattern = AndroidHighlightPattern.DOUBLE,
    )
}

private fun Modifier.boardHighlight(style: AndroidBoardHighlightStyle): Modifier = drawWithCache {
    val strokeWidth = style.strokeWidth.toPx()
    val dashEffect = PathEffect.dashPathEffect(
        intervals = floatArrayOf(7.dp.toPx(), 5.dp.toPx()),
    )
    onDrawBehind {
        drawRect(Color(style.fillArgb))
        when (style.pattern) {
            AndroidHighlightPattern.DASHED -> drawRect(
                color = Color(style.strokeArgb),
                style = Stroke(width = strokeWidth, pathEffect = dashEffect),
            )
            AndroidHighlightPattern.SOLID -> drawRect(
                color = Color(style.strokeArgb),
                style = Stroke(width = strokeWidth),
            )
            AndroidHighlightPattern.DOUBLE -> {
                drawRect(
                    color = Color(style.strokeArgb),
                    style = Stroke(width = strokeWidth),
                )
                inset(5.dp.toPx()) {
                    drawRect(
                        color = Color(style.strokeArgb),
                        style = Stroke(width = 1.5.dp.toPx()),
                    )
                }
            }
        }
    }
}

internal fun AndroidHighlightTone.boardLabel(): String = when (this) {
    AndroidHighlightTone.DIG -> "掘る候補"
    AndroidHighlightTone.MOVE -> "移動候補"
    AndroidHighlightTone.CAPTURE -> "捕獲候補"
}

internal fun boardPieceImageAlpha(isTransparent: Boolean): Float =
    if (isTransparent) BOARD_PIECE_TRANSPARENT_ALPHA else 1f

internal fun boardPieceVisibilityStateDescription(isTransparent: Boolean): String =
    if (isTransparent) "半透明表示" else "通常表示"

private fun TileShape.boardLabel(): String = when (this) {
    TileShape.STRAIGHT -> "直線タイル"
    TileShape.L_SHAPE -> "L字タイル"
    TileShape.T_SHAPE -> "T字タイル"
    TileShape.CROSS -> "十字タイル"
}

private fun FoodType.boardLabel(): String = when (this) {
    FoodType.BEETLE_LARVA -> "カブトムシの幼虫"
    FoodType.EARTHWORM -> "ミミズ"
    FoodType.MOLE_CRICKET -> "ケラ"
    FoodType.CENTIPEDE -> "ムカデ"
    FoodType.FROG -> "カエル"
}

internal data class NestDisplayLabel(
    val name: String,
    val location: String,
)

internal fun nestDisplayLabel(position: Position): NestDisplayLabel = when (position) {
    Position(0, 1) -> NestDisplayLabel("巣A", "左上")
    Position(5, 1) -> NestDisplayLabel("巣B", "右上")
    Position(0, 4) -> NestDisplayLabel("巣C", "左下")
    Position(5, 4) -> NestDisplayLabel("巣D", "右下")
    else -> NestDisplayLabel("${position.col + 1},${position.row + 1}", "盤面")
}

private fun nestLabel(position: Position): String = nestDisplayLabel(position).name

internal fun setupUsedByLabel(seatIndex: Int): String = "P${seatIndex + 1}使用中"

internal data class SetupChoiceColors(
    val borderArgb: Int,
    val containerArgb: Int,
    val contentArgb: Int,
)

internal fun setupSelectedChoiceColors(): SetupChoiceColors =
    SetupChoiceColors(
        borderArgb = 0xFF158A45.toInt(),
        containerArgb = 0xFF35BC67.toInt(),
        contentArgb = 0xFF102F1B.toInt(),
    )

internal fun nestChoiceVisualLines(position: Position, usedByLabel: String?): List<String> =
    buildList {
        val label = nestDisplayLabel(position)
        add(label.name)
        add(label.location)
        usedByLabel?.let(::add)
    }

internal fun startPlayerSemanticsLabel(seatIndex: Int, name: String, selected: Boolean): String =
    "P${seatIndex + 1} ${name}を先手にする、${if (selected) "選択中" else "未選択"}"

internal fun setupChoiceStateDescription(selected: Boolean, usedByLabel: String?): String =
    when {
        selected -> "選択中"
        usedByLabel != null -> "$usedByLabel。選ぶと担当を入れ替えます"
        else -> "未選択"
    }

internal fun captureTargetLabel(target: CaptureTargetDisplay, total: Int): String =
    selectedPrefix(target.selected) + if (target.isFaceDown) {
        "裏向き ${target.index + 1}/$total"
    } else if (total > 1) {
        "${target.type.boardLabel()} ${target.index + 1}/$total"
    } else {
        target.type.boardLabel()
    }

internal fun captureTargetSummary(targets: List<CaptureTargetDisplay>): String? {
    val selected = targets.firstOrNull { it.selected } ?: return null
    return "捕獲対象: ${captureTargetLabel(selected, targets.size)}"
}

internal fun digCandidateSemanticLabel(candidate: DigCandidateDisplay): String {
    val tileName = candidate.shape?.displayName() ?: "裏向き"
    val state = if (candidate.selected) "選択中" else "未選択"
    return "${digCandidateShortLabel(candidate.choice)}、$tileName、$state"
}

internal fun digCandidateTileRes(candidate: DigCandidateDisplay): Int? =
    candidate.shape?.let(::tileRes)

internal fun digCandidateActionLabel(candidate: DigCandidateDisplay): String =
    "${digCandidateShortLabel(candidate.choice)}を選ぶ"

internal fun captureTargetSemanticLabel(target: CaptureTargetDisplay, total: Int): String =
    "捕獲対象、${captureTargetLabel(target, total)}、${if (target.enabled) "選択できます" else "選択できません"}"

internal fun captureTargetActionLabel(target: CaptureTargetDisplay, total: Int): String =
    "捕獲対象を選ぶ: ${captureTargetLabel(target, total)}"

internal fun robberyOwnerLabel(target: RobberyTargetDisplay): String = "${target.ownerName}の巣"

internal fun robberyTargetLabel(target: RobberyTargetDisplay, total: Int): String =
    selectedPrefix(target.selected) + if (total > 1) {
        "${target.type.boardLabel()} ${target.index + 1}/$total"
    } else {
        "${target.type.boardLabel()} 1/1"
    }

internal fun robberyTargetSummary(targets: List<RobberyTargetDisplay>): String? {
    val selected = targets.firstOrNull { it.selected } ?: return null
    return "強奪対象: ${robberyOwnerLabel(selected)} / ${robberyTargetLabel(selected, targets.size)}"
}

internal fun robberyTargetSemanticLabel(target: RobberyTargetDisplay, total: Int): String =
    "強奪対象、${robberyOwnerLabel(target)}、${robberyTargetLabel(target, total)}、${if (target.enabled) "選択できます" else "選択できません"}"

internal fun robberyTargetActionLabel(target: RobberyTargetDisplay, total: Int): String =
    "強奪対象を選ぶ: ${robberyOwnerLabel(target)} / ${robberyTargetLabel(target, total)}"

internal fun resultBannerText(outcome: CaptureOutcomeDisplay?): String? {
    outcome ?: return null
    val prefix = outcome.diceRoll?.let { "ダイス: $it" } ?: "逃走なし"
    return "$prefix　${outcome.message}"
}

internal data class ResultBannerColors(
    val containerArgb: Int,
    val borderArgb: Int,
    val contentArgb: Int,
)

internal data class EventStripPresentation(
    val containerArgb: Int?,
    val borderArgb: Int?,
    val contentArgb: Int,
)

internal fun eventStripPresentation(outcome: CaptureOutcomeDisplay?): EventStripPresentation =
    outcome?.let {
        val colors = resultBannerColors(it.kind)
        EventStripPresentation(
            containerArgb = colors.containerArgb,
            borderArgb = colors.borderArgb,
            contentArgb = colors.contentArgb,
        )
    } ?: EventStripPresentation(
        containerArgb = null,
        borderArgb = null,
        contentArgb = 0xFF4B3826.toInt(),
    )

internal fun resultBannerColors(kind: CaptureOutcomeKind): ResultBannerColors =
    when (kind) {
        CaptureOutcomeKind.CAPTURED -> ResultBannerColors(
            containerArgb = 0xFFE8FFF0.toInt(),
            borderArgb = 0xFF158A45.toInt(),
            contentArgb = 0xFF102F1B.toInt(),
        )
        CaptureOutcomeKind.ESCAPED -> ResultBannerColors(
            containerArgb = 0xFFFFF1CF.toInt(),
            borderArgb = 0xFFE8AD20.toInt(),
            contentArgb = 0xFF4B3826.toInt(),
        )
    }

internal fun rouletteRevealStatus(escapeRolls: List<Int>): String =
    if (escapeRolls.isEmpty()) "逃走なし" else "ダイスで逃走判定"

internal fun roulettePrimaryActionLabel(escapeRolls: List<Int>): String =
    if (escapeRolls.isEmpty()) "捕獲する" else "ダイスを振る"

private fun selectedPrefix(selected: Boolean): String = if (selected) "選択中: " else ""

private fun tileRes(shape: TileShape): Int = when (shape) {
    TileShape.STRAIGHT -> R.drawable.tile_straight
    TileShape.L_SHAPE -> R.drawable.tile_l_shape
    TileShape.T_SHAPE -> R.drawable.tile_t_shape
    TileShape.CROSS -> R.drawable.tile_cross
}

internal fun foodRes(type: FoodType): Int = when (type) {
    FoodType.BEETLE_LARVA -> R.drawable.food_beetle_larva
    FoodType.EARTHWORM -> R.drawable.food_earthworm
    FoodType.MOLE_CRICKET -> R.drawable.food_mole_cricket
    FoodType.CENTIPEDE -> R.drawable.food_centipede
    FoodType.FROG -> R.drawable.food_frog
}

internal fun playerRes(playerId: Int): Int = when (playerId) {
    0 -> R.drawable.player_moguo_blue
    1 -> R.drawable.player_moguta_orange
    2 -> R.drawable.player_mogumi_pink
    else -> R.drawable.player_moguka_yellow
}

internal fun playerAccentColor(playerId: Int): Color = when (playerId) {
    0 -> Color(0xFF2F80ED)
    1 -> Color(0xFFF2994A)
    2 -> Color(0xFFE88DB5)
    else -> Color(0xFFF2C94C)
}

private fun Rotation.nextClockwise(): Rotation =
    Rotation.entries[(ordinal + 1) % Rotation.entries.size]

private fun playerImageSourceRect(playerId: Int): SourceImageRect = when (playerId) {
    0 -> SourceImageRect(left = 264, top = 216, width = 726, height = 751)
    1 -> SourceImageRect(left = 196, top = 145, width = 856, height = 890)
    2 -> SourceImageRect(left = 159, top = 126, width = 934, height = 983)
    else -> SourceImageRect(left = 202, top = 158, width = 847, height = 882)
}

private const val BOARD_SOURCE_WIDTH = 1086f
private const val BOARD_SOURCE_HEIGHT = 1448f
private const val GRID_LEFT = 48f
private const val GRID_TOP = 488f
private const val GRID_RIGHT = 1038f
private const val GRID_BOTTOM = 1364f
private const val CELL_WIDTH = (GRID_RIGHT - GRID_LEFT) / 6f
private const val CELL_HEIGHT = (GRID_BOTTOM - GRID_TOP) / 5f
private const val FOOD_CARD_BOARD_PADDING = 4f
private const val FOOD_CARD_STACK_OFFSET = 6f

// 腹減りメーター画像の配置(盤面に対する比率)。高さは画像の自然比(1536:762)に
// 合わせ、ContentScale.Fit でレターボックスが出ないようにする(マーカー位置が合う)。
private const val METER_LEFT = 0.14f
private const val METER_TOP = 0.018f
private const val METER_WIDTH = 0.72f
private const val METER_HEIGHT = 0.268f
