package com.moguru.game.android

import androidx.lifecycle.ViewModel
import com.moguru.game.cpu.CpuAction
import com.moguru.game.cpu.CpuStrategy
import com.moguru.game.cpu.CpuDifficulty
import com.moguru.game.cpu.applyCpuAction
import com.moguru.game.cpu.cpuObservation
import com.moguru.game.engine.GameState
import com.moguru.game.engine.PlayerConfig
import com.moguru.game.engine.TurnPhase
import com.moguru.game.model.Board
import com.moguru.game.model.CellType
import com.moguru.game.model.Direction
import com.moguru.game.model.FoodType
import com.moguru.game.model.HoleTile
import com.moguru.game.model.Player
import com.moguru.game.model.Position
import com.moguru.game.model.Rotation
import com.moguru.game.model.TileShape
import com.moguru.game.presenter.DigTileChoice
import com.moguru.game.presenter.CaptureAnimationEvent
import com.moguru.game.presenter.EatAnimationEvent
import com.moguru.game.presenter.GameActionResult
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.presenter.PendingCaptureRoll
import com.moguru.game.presenter.PlayScreenUiState
import com.moguru.game.presenter.TurnConsumptionAnimationEvent
import com.moguru.game.persistence.validate
import com.moguru.game.tutorial.TutorialAction
import com.moguru.game.tutorial.TutorialControl
import com.moguru.game.tutorial.TutorialLessonId
import com.moguru.game.tutorial.TutorialProgress
import com.moguru.game.tutorial.TutorialScenarios
import com.moguru.game.tutorial.TutorialSession
import com.moguru.game.tutorial.TutorialStatus
import com.moguru.game.wifi.WifiClient
import com.moguru.game.wifi.WifiEndReason
import com.moguru.game.wifi.WifiGame
import com.moguru.game.wifi.WifiOperation
import com.moguru.game.wifi.WifiReplica
import com.moguru.game.wifi.WifiReturnInfo
import com.moguru.game.wifi.WifiRoom
import com.moguru.game.wifi.WifiRoomView
import com.moguru.game.wifi.WifiSeatKind
import com.moguru.game.wifi.WifiStep
import com.moguru.game.wifi.WifiWaitReason
import com.moguru.game.wifi.newWifiToken
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

data class AndroidGameUiState(
    val isGameStarted: Boolean,
    val selectedPlayerCount: Int,
    val setupPlayers: List<AndroidSetupPlayerUiState>,
    val selectedStartPlayerIndex: Int,
    val canStartGame: Boolean,
    val playState: PlayScreenUiState,
    val boardState: AndroidBoardUiState,
    val hungerMarkers: List<AndroidHungerMarkerUiState>,
    val visibleActions: List<AndroidVisibleAction>,
    val showDigControls: Boolean,
    val logs: List<String>,
    val lastMessage: String?,
    val gameResult: AndroidGameResultUiState?,
    val showGameResultOverlay: Boolean,
    val captureAnimation: AndroidCaptureAnimationUiState? = null,
    val eatAnimation: EatAnimationEvent? = null,
    val turnConsumptionAnimation: TurnConsumptionAnimationEvent? = null,
    val persistence: GamePersistenceUiState = GamePersistenceUiState(),
    val selectedMovePosition: Position? = null,
    val boardPiecesTransparent: Boolean = false,
    val playbackGeneration: Long = 0,
    val digPreviewPosition: Position? = null,
    /** The displayed current player is CPU-operated, so no human game input is offered. */
    val cpuTurn: Boolean = false,
    val cpuRouletteSpinning: Boolean = false,
    val cpuFault: AndroidCpuFault? = null,
    /** Identifies this capture within [playbackGeneration], including the reveal and landing. */
    val diceRouletteEventId: Long? = null,
    /** The practice lesson on the play screen. Practice never reads or writes the match save. */
    val tutorial: AndroidTutorialUiState? = null,
    /** The practice lesson list, while it is open. */
    val tutorialMenu: AndroidTutorialMenuUiState? = null,
    /** The completion screen of the lesson just finished, once its playback is over. */
    val tutorialCompletion: AndroidTutorialCompletionUiState? = null,
    /** A lesson interrupted when the app last stopped, offered on the entry screens. */
    val tutorialResume: AndroidTutorialLessonUiState? = null,
    /** The displayed current player is a person at another device (Wi-Fi play), so no game input is offered here. */
    val otherPersonTurn: Boolean = false,
    /** Wi-Fi play (requirements 17): its own screens, and what a Wi-Fi match adds to the play screen. */
    val wifi: AndroidWifiUiState = AndroidWifiUiState(),
)

data class AndroidTutorialUiState(
    val lesson: TutorialLessonId,
    val title: String,
    /** 1-based chapter number. */
    val chapter: Int,
    val chapterCount: Int,
    val stage: Int,
    val stageCount: Int,
    val text: String,
    /** Why the last operation was refused and what to do instead, until something is accepted. */
    val notice: String?,
    val targetCells: Set<Position>,
    val controls: Set<TutorialControl>,
    /** 1-based explanation page while an explanation waits for 「次へ」. */
    val page: Int?,
    val pageCount: Int?,
    /** Passed back with 「次へ」, so a repeated tap on an old page is ignored. */
    val explanationSerial: Long,
    val opponentTurn: Boolean,
    val completed: Boolean,
) {
    val awaitingAcknowledgement: Boolean get() = page != null
}

data class AndroidTutorialLessonUiState(
    val lesson: TutorialLessonId,
    val title: String,
    val summary: String,
    val chapterCount: Int,
    val completed: Boolean,
    /** 0-based chapter that can be resumed, or null. */
    val resumeChapter: Int?,
)

data class AndroidTutorialMenuUiState(
    val lessons: List<AndroidTutorialLessonUiState>,
    /** Progress could not be read, so the list starts from no record. */
    val progressLoadFailed: Boolean,
    val progressSaveFailed: Boolean,
)

data class AndroidTutorialCompletionUiState(
    val lesson: TutorialLessonId,
    val title: String,
    val text: String,
    val isBasic: Boolean,
    val progressSaveFailed: Boolean,
)

/** Where 「練習を終了」 and the completion screen lead. */
enum class TutorialExit {
    /** The screen the practice was opened from. */
    BACK,
    LESSONS,
    SETUP,
}

/** What the screen showed before practice began, restored when it ends. */
private data class TutorialReturn(
    val showResumeEntry: Boolean,
    val boardPiecesTransparent: Boolean,
    val selectedMovePosition: Position?,
)

/** Why CPU play stopped. It continues only after an explicit retry. */
enum class AndroidCpuFault {
    NO_DECISION,
    ILLEGAL_ACTION,
    NO_PROGRESS,
}

/** Keeps the original stack visible until the resolved capture has finished moving. */
data class AndroidCaptureAnimationUiState(
    val event: CaptureAnimationEvent,
    val boardBefore: AndroidBoardUiState,
    val boardAfter: AndroidBoardUiState,
)

data class AndroidGameResultUiState(
    val winnerPlayerId: Int?,
    val winnerName: String?,
    val players: List<AndroidGameResultPlayerUiState>,
)

data class AndroidGameResultPlayerUiState(
    val playerId: Int,
    val name: String,
    val score: Int,
    val health: Int,
    val isEliminated: Boolean,
    val isWinner: Boolean,
)

data class AndroidSetupPlayerUiState(
    val seatIndex: Int,
    val playerId: Int,
    val name: String,
    val nestPosition: Position,
    val isStartPlayer: Boolean,
    val isCpu: Boolean = false,
    val cpuDifficulty: CpuDifficulty = CpuDifficulty.NORMAL,
)

/** 腹減りメーターに表示する各プレイヤーの体力マーカー。 */
data class AndroidHungerMarkerUiState(
    val playerId: Int,
    val health: Int,
    val isCurrent: Boolean,
    /** Stable meter lane based on engine player order; draw order is handled separately. */
    val layoutIndex: Int,
)

private data class AndroidTurnConsumptionDisplaySnapshot(
    val playState: PlayScreenUiState,
    val boardState: AndroidBoardUiState,
    val hungerMarkers: List<AndroidHungerMarkerUiState>,
    val logs: List<String>,
    val lastMessage: String?,
    val selectedMovePosition: Position?,
    /** The same display for the other devices of a Wi-Fi match this device hosts. */
    val wifi: WifiGame? = null,
)

/** The room list of 「部屋に参加する」 or 「Wi-Fi対戦に戻る」 while it is open. */
private class WifiJoin(val returning: Boolean) {
    var search: AutoCloseable? = null
    /** The address the search runs from; it starts again when the device's place on the network changes. */
    var searchedFrom: WifiAddress? = null
    var rooms: List<WifiFoundRoom> = emptyList()
    var failure: AndroidWifiJoinFailure? = null
    /** This device's own room is entered when it is found. Over when a host has refused or the user has given it up. */
    var automatic = returning
    /** The room of the list that is asked for a seat, or was last. Null when an address or an answer led there. */
    var chosen: WifiFoundRoom? = null
    /** The names of the rooms that were asked: each is tried by itself only once, because it may be out of date. */
    val tried = mutableSetOf<String>()
    /** The device's own address [tried] belongs to. */
    var triedFrom: WifiAddress? = null
    /** A room of another match than the one this device can return to, waiting for the user's decision. */
    var askOther: WifiEndpoint? = null
}

/** A playback or dice landing the UI reported as finished. */
private sealed interface PresentationCompletion {
    /** The spin shown for a roll made on another device is over; the landing follows. */
    data class RemoteSpin(val token: Long) : PresentationCompletion
    data class DiceLanding(val eventId: Long, val roll: PendingCaptureRoll) : PresentationCompletion
    data class Capture(val eventId: Long) : PresentationCompletion
    data class Eat(val eventId: Long) : PresentationCompletion
    data class TurnConsumption(val eventId: Long) : PresentationCompletion
}

data class AndroidBoardUiState(
    val cells: List<AndroidBoardCellUiState>,
)

data class AndroidBoardCellUiState(
    val position: Position,
    val cellType: CellType,
    val tile: AndroidTileUiState?,
    val foods: List<AndroidFoodUiState>,
    val players: List<AndroidPlayerTokenUiState>,
    val highlight: AndroidHighlightTone?,
    val isCurrentPlayerCell: Boolean = false,
    val connectionEdges: List<AndroidConnectionEdgeUiState> = emptyList(),
)

data class AndroidTileUiState(
    val shape: TileShape,
    val rotation: Rotation,
    val isFaceDown: Boolean,
    val openSides: Set<Direction> = emptySet(),
)

data class AndroidFoodUiState(
    val type: FoodType,
    val isFaceDown: Boolean,
)

data class AndroidPlayerTokenUiState(
    val playerId: Int,
    val accessibilityLabel: String,
    val isCurrent: Boolean,
    val carriedFoodType: FoodType? = null,
)

data class AndroidConnectionEdgeUiState(
    val direction: Direction,
    val tone: AndroidConnectionTone,
)

enum class AndroidConnectionTone {
    OPEN,
    CONNECTED,
    BLOCKED,
}

enum class AndroidHighlightTone {
    DIG,
    MOVE,
    CAPTURE,
}

enum class AndroidVisibleAction {
    CAPTURE,
    ROB,
    EAT,
    CARRY,
    SKIP,
    END_TURN,
}

class AndroidGameViewModel(
    controller: MoguraGameController = MoguraGameController(),
    private val saveRepository: GameSaveRepository = MemoryGameSaveRepository(),
    private val saveIo: GameSaveIo = ImmediateGameSaveIo,
    private val cpuStrategy: CpuStrategy? = null,
    private val cpuScheduler: CpuStepScheduler = ManualCpuStepScheduler(),
    private val tutorialProgressRepository: TutorialProgressRepository = MemoryTutorialProgressRepository(),
    /** Null where Wi-Fi play is not available. Nothing is sent or listened to unless Wi-Fi play is used. */
    private val wifiNetwork: WifiNetwork? = null,
    private val wifiReturnRepository: WifiReturnRepository = MemoryWifiReturnRepository(),
) : ViewModel() {
    /** The match, with its own randomness. Practice and a joined Wi-Fi match never replace or play it. */
    private var gameController: MoguraGameController = controller
    private var tutorial: TutorialSession? = null
    /** The game on screen: the practice game during a lesson, the host's game in a joined room, otherwise the match. */
    private val controller: MoguraGameController
        get() = tutorial?.controller ?: wifiReplica?.controller ?: gameController
    /** Players moved automatically: the scripted opponent in practice (none alone), otherwise the CPU seats. */
    private val automatedPlayerIds: Set<Int>
        get() = tutorial?.let { setOfNotNull(it.opponentPlayerId) }
            ?: wifiClient?.let { link ->
                link.room?.seats.orEmpty().filter { it.kind == WifiSeatKind.CPU }.map { it.playerId }.toSet()
            }
            ?: cpuPlayerIds
    /** Players of a Wi-Fi match whom people at other devices operate. Nobody plays for them here (17.4). */
    private val remotePlayerIds: Set<Int>
        get() {
            if (tutorial != null) return emptySet()
            val link = wifiClient ?: return wifiMatch?.remoteSecrets?.keys.orEmpty()
            return link.room?.seats.orEmpty()
                .filterIndexed { index, seat -> seat.kind != WifiSeatKind.CPU && index != link.seat }
                .map { it.playerId }.toSet()
        }
    private var tutorialProgress = TutorialProgress()
    /** Counts local progress changes. A later load or an older save completion must not undo them. */
    private var tutorialProgressRevision = 0L
    private var tutorialProgressLoadFailed = false
    private var tutorialProgressSaveFailed = false
    private var showTutorialMenu = false
    private var tutorialReturn: TutorialReturn? = null
    private var tutorialRecordedChapter: Int? = null
    private var tutorialCompleted: TutorialLessonId? = null
    private var savedGame: SavedGame? = null
    private var persistenceBusy = false
    private var saveFailed = false
    private var loadIssue: GameSaveLoadIssue? = null
    private var showResumeEntry = false
    private var confirmOverwrite = false
    private var pendingSave: Pair<SavedGame, AndroidGameUiState>? = null
    private var selectedMovePosition: Position? = null
    private var boardPiecesTransparent = false
    private var playbackGeneration = 0L
    private var alive = true
    private var selectedPlayerCount = 2
    private var setupPlayerIds = defaultSetupPlayerIds(selectedPlayerCount)
    private var setupNestPositions = defaultSetupNestPositions(selectedPlayerCount)
    // The operator belongs to the seat during setup, so swapping moles does not move it.
    private var setupCpuSeats = List(selectedPlayerCount) { false }
    private var setupCpuDifficulties = List(selectedPlayerCount) { CpuDifficulty.NORMAL }
    private val difficultyStrategies = CpuDifficulty.entries.associateWith { it.createStrategy() }
    private var selectedStartPlayerIndex = 0
    private var gameResultOverlayDismissed = false
    private var captureAnimation: AndroidCaptureAnimationUiState? = null
    private val captureFailureSoundEffectTrigger = CaptureFailureSoundEffectTrigger()
    private var eatAnimation: EatAnimationEvent? = null
    private val eatRecoverySoundEffectTrigger = EatRecoverySoundEffectTrigger()
    private var turnConsumptionAnimation: TurnConsumptionAnimationEvent? = null
    private var turnConsumptionDisplaySnapshot: AndroidTurnConsumptionDisplaySnapshot? = null
    private var turnConsumptionPostMessage: String? = null
    // Fixed to player IDs once a game starts, and saved with it.
    private var cpuPlayerIds: Set<Int> = emptySet()
    private var cpuDifficulties: Map<Int, CpuDifficulty> = emptyMap()
    private var cpuHostResumed = false
    private var cpuPlayScreenClear = false
    private var cpuStep: CpuStepCancellation? = null
    private var cpuStepToken = 0L
    private var cpuFault: AndroidCpuFault? = null
    private var cpuMovePreview: Position? = null
    private var cpuRouletteSpinning = false
    private var deferredCompletion: PresentationCompletion? = null
    /** The Wi-Fi match [gameController] holds, saved with it (17.7); null for any other match. */
    private var wifiMatch: SavedWifiMatch? = null
    /** The room this device hosts, from 「部屋を作る」 or 「続きから」 until it is closed. */
    private var wifiHost: WifiHostLink? = null
    /** A change of the room that takes joined participants out of it, with their seats, until the host decides. */
    private var wifiPendingEdit: Pair<List<Int>, (WifiRoom) -> WifiRoom>? = null
    /** An operation of another device is being applied: a refusal goes back to it and is not shown here. */
    private var wifiRemoteInput = false
    /** The room this device joined, from the request for a seat on. Its game is shown from [wifiReplica]. */
    private var wifiClient: WifiClientLink? = null
    /** The connection whose results are being shown. A new one starts from the latest state. */
    private var wifiShownClient: WifiClient? = null
    private var wifiReplica: WifiReplica? = null
    /** A landed roll is still being shown on this participant's device. */
    private var wifiLanding = false
    /** Why the host refused this device's last operation, until something else is shown. */
    private var wifiRefusal: String? = null
    /** 「透過」 in a joined match. The setting of this device's own match stays as it is. */
    private var wifiTransparent = false
    private var wifiReturn: WifiReturnInfo? = null
    /** Counts local changes of [wifiReturn], which a later load must not undo. */
    private var wifiReturnRevision = 0L
    private var wifiJoin: WifiJoin? = null
    private var wifiNotice: AndroidWifiNotice? = null
    private var wifiWatch: AutoCloseable? = null
    private var wifiActivity = 0L
    /** 「遊び方」, the volume, the history or the menu covers the play screen of a Wi-Fi match. */
    private var wifiScreenCovered = false
    /** Set while a roll made on another device is shown spinning before it lands (17.5). */
    private var wifiSpin: CpuStepCancellation? = null
    private var wifiSpinToken = 0L

    private val _uiState = MutableStateFlow(
        snapshot(
            isGameStarted = false,
            lastMessage = null,
        ),
    )
    val uiState: StateFlow<AndroidGameUiState> = _uiState.asStateFlow()

    init { reloadSavedGame() }

    fun reloadSavedGame() {
        if (setupBlocked()) return
        persistenceBusy = true
        publishPersistence()
        val generation = playbackGeneration
        // Learning progress is read in the same task, so the match save still loads in one step.
        // Its result never decides the match save's state.
        saveIo.execute({
            val progress = runCatching { tutorialProgressRepository.load() }
            val game = runCatching {
                saveRepository.load()?.also {
                    it.game.validate()
                    it.requireOperators()
                }
            }
            // What a participant's device returns to its room with is a file of its own (17.7).
            val wifi = runCatching { wifiReturnRepository.load() }
            Triple(game, progress, wifi)
        }) { loaded ->
            if (!alive || generation != playbackGeneration) return@execute
            persistenceBusy = false
            val parts = loaded.getOrNull()
            parts?.second?.let(::applyLoadedTutorialProgress)
            // Anything stored since start-up is newer than the file.
            if (wifiReturnRevision == 0L) parts?.third?.getOrNull()?.let { wifiReturn = it }
            val result: Result<SavedGame?> = parts?.first
                ?: Result.failure(loaded.exceptionOrNull() ?: IllegalStateException("Load did not finish"))
            result.fold(
                onSuccess = { savedGame = it; loadIssue = null; showResumeEntry = it != null },
                onFailure = {
                    loadIssue = when (it) {
                        is InvalidGameSaveException -> it.issue
                        is IllegalArgumentException -> GameSaveLoadIssue.CORRUPT
                        else -> GameSaveLoadIssue.IO
                    }
                    showResumeEntry = true
                },
            )
            publishPersistence()
        }
    }

    fun chooseNewGame() {
        if (setupBlocked()) return
        showResumeEntry = false
        confirmOverwrite = false
        _uiState.value = snapshot(false, null)
    }

    fun cancelOverwrite() {
        confirmOverwrite = false
        publishPersistence()
    }

    fun confirmNewGame() {
        if (operationBlocked() || tutorial != null || wifiClient != null || !confirmOverwrite) return
        confirmOverwrite = false
        if (wifiHost != null) beginWifiGame() else beginSelectedGame()
    }

    fun resumeSavedGame() {
        if (setupBlocked() || loadIssue != null) return
        val saved = savedGame ?: return
        // A Wi-Fi match goes on only with its room open again; a finished one is shown without a room (17.7).
        val room = saved.wifiRoom()?.takeIf { saved.game.engine.gameState != GameState.FINISHED }
        if (room != null && wifiNetwork?.address == null) return showWifiNotice(AndroidWifiNotice.OFFLINE)
        val restored = runCatching { gameController.restored(saved.game).apply { settleAfterRestore() } }
        if (restored.isFailure) {
            loadIssue = GameSaveLoadIssue.CORRUPT
            showResumeEntry = true
            publishPersistence()
            return
        }
        gameController = restored.getOrThrow()
        playbackGeneration++
        clearPresentation()
        selectedPlayerCount = saved.game.engine.players.size
        setupPlayerIds = saved.game.engine.players.map { it.id }
        setupNestPositions = saved.game.engine.players.map { it.nestPosition }
        setupCpuSeats = saved.game.engine.players.map { it.id in saved.cpuPlayerIds }
        cpuPlayerIds = saved.cpuPlayerIds
        cpuDifficulties = saved.cpuDifficulties
        setupCpuDifficulties = setupPlayerIds.map { cpuDifficulties[it] ?: CpuDifficulty.NORMAL }
        // The save has no start player; its current turn is not one.
        selectedStartPlayerIndex = selectedStartPlayerIndex.takeIf { it < selectedPlayerCount } ?: 0
        selectedMovePosition = saved.selectedMovePosition
        boardPiecesTransparent = saved.boardPiecesTransparent
        showResumeEntry = false
        wifiMatch = saved.wifi
        // Every participant still in the match has to come back before it goes on (17.6 a).
        if (room != null) openWifiHost(room)
        val changed = controller.exportSnapshot() != saved.game
        commitState(snapshot(true, if (changed) null else saved.lastMessage))
    }

    fun retrySave() {
        if (!alive || persistenceBusy || pendingSave == null) return
        executePendingSave()
    }

    fun selectMoveTarget(position: Position) {
        if (humanInputBlocked() || position !in controller.moveTargets()) return
        if (wifiClient != null) return operateWifi(WifiOperation.SelectMove(position))
        val refused = tutorial?.perform(TutorialAction.SelectMoveTarget(position))?.accepted == false
        if (!refused) selectedMovePosition = position
        refresh(_uiState.value.lastMessage)
    }

    fun setBoardPiecesTransparent(transparent: Boolean) {
        if (operationBlocked() || animationInProgress()) return
        if (wifiClient != null) wifiTransparent = transparent else boardPiecesTransparent = transparent
        refresh(_uiState.value.lastMessage)
    }

    private fun operationBlocked() = !alive || persistenceBusy || pendingSave != null

    /**
     * Setup and the match save stay as they are while practice or a Wi-Fi room is on screen. Nothing is set up
     * or started from under the list of rooms either: the room found there would take its place.
     */
    private fun setupBlocked() = wifiSeatBlocked() || wifiJoin != null

    private fun wifiSeatBlocked() = operationBlocked() || tutorial != null || wifiHost != null || wifiClient != null

    private fun persistenceState(): GamePersistenceUiState {
        val engine = savedGame?.game?.engine
        return GamePersistenceUiState(
            busy = persistenceBusy, saveFailed = saveFailed, loadIssue = loadIssue,
            hasSavedGame = savedGame != null, showEntry = showResumeEntry, confirmOverwrite = confirmOverwrite,
            finished = engine?.gameState == GameState.FINISHED,
            playerCount = engine?.players?.size ?: 0,
            currentPlayerName = engine?.players?.getOrNull(engine.currentPlayerIndex)?.name.orEmpty(),
            wifi = savedGame?.wifi != null,
        )
    }

    private fun publishPersistence() {
        _uiState.value = _uiState.value.copy(
            persistence = persistenceState(),
            tutorialMenu = tutorialMenuUiState(),
            tutorialResume = tutorialResumeUiState(),
            wifi = wifiUiState(_uiState.value.isGameStarted),
        )
    }

    private fun commitState(next: AndroidGameUiState) {
        if (!next.isGameStarted || wifiClient != null) {
            // Nothing is saved before a game starts, and a participant's device saves nothing of the host's game (17.7).
            _uiState.value = next.copy(persistence = persistenceState())
            return
        }
        if (tutorial != null) {
            // Practice is published without saving: the match save stays exactly as it was.
            syncTutorialProgress()
            publishCommitted(next.copy(tutorialCompletion = tutorialCompletionUiState()))
            return
        }
        check(pendingSave == null)
        val game = controller.exportSnapshot()
        // A frozen display still marks the finished turn's destination; the saved turn has none.
        val selection = next.selectedMovePosition.takeIf { turnConsumptionAnimation == null }
        val previous = savedGame
        if (previous != null && game == previous.game &&
            selection == previous.selectedMovePosition &&
            boardPiecesTransparent == previous.boardPiecesTransparent &&
            cpuPlayerIds == previous.cpuPlayerIds && cpuDifficulties == previous.cpuDifficulties &&
            wifiMatch == previous.wifi
        ) {
            publishCommitted(next)
            return
        }
        val saved = SavedGame(
            game = game, revision = (savedGame?.revision ?: 0) + 1,
            savedAtMillis = System.currentTimeMillis(),
            selectedMovePosition = selection,
            boardPiecesTransparent = boardPiecesTransparent,
            lastMessage = when {
                turnConsumptionAnimation != null -> turnConsumptionPostMessage
                // On Wi-Fi the saved message goes to every device, and a refusal is for this one only (17.4).
                wifiMatch != null && game == previous?.game -> previous.lastMessage
                else -> next.lastMessage
            },
            cpuPlayerIds = cpuPlayerIds,
            cpuDifficulties = cpuDifficulties,
            wifi = wifiMatch,
        )
        pendingSave = saved to next
        executePendingSave()
    }

    /**
     * The single point where a started game becomes visible: after its save, or when nothing
     * needed saving. Play continues from here: with a held completion, the next CPU step, or an
     * operation another device sent meanwhile.
     */
    private fun publishCommitted(next: AndroidGameUiState) {
        _uiState.value = next.copy(persistence = persistenceState())
        publishWifiResult()
        if (!deliverDeferredCompletion()) {
            armCpuStep()
            takeWifiOperation()
        }
    }

    private fun executePendingSave() {
        val pending = pendingSave ?: return
        cancelCpuStep()
        persistenceBusy = true
        saveFailed = false
        publishPersistence()
        val generation = playbackGeneration
        saveIo.execute({ saveRepository.save(pending.first) }) { result ->
            if (!alive || generation != playbackGeneration) return@execute
            persistenceBusy = false
            if (result.isSuccess) {
                savedGame = pending.first
                loadIssue = null
                pendingSave = null
                publishCommitted(pending.second)
            } else {
                saveFailed = true
                // Participants are told that the host has a save to retry (17.6 d).
                syncWifi()
                publishPersistence()
            }
        }
    }

    private fun clearPresentation() {
        captureAnimation = null
        eatAnimation = null
        clearTurnConsumptionAnimation()
        gameResultOverlayDismissed = false
        // Whatever covered the last play screen went away with it.
        wifiScreenCovered = false
        resetCpuAutomation()
    }

    /** Leaving or replacing a game drops its reserved step, held completion, preview and fault. */
    private fun resetCpuAutomation() {
        cancelCpuStep()
        deferredCompletion = null
        cpuFault = null
        cpuMovePreview = null
        cpuRouletteSpinning = false
        cancelWifiSpin()
        wifiLanding = false
    }

    override fun onCleared() {
        alive = false
        playbackGeneration++
        resetCpuAutomation()
        // Nothing listens, searches or stays connected once the screen is gone (17.8).
        wifiHost?.close()
        wifiClient?.close()
        wifiJoin?.search?.close()
        wifiWatch?.close()
        saveIo.close()
        super.onCleared()
    }

    fun openTutorialMenu() {
        if (setupBlocked()) return
        showTutorialMenu = true
        publishPersistence()
    }

    fun closeTutorialMenu() {
        if (!showTutorialMenu) return
        showTutorialMenu = false
        publishPersistence()
    }

    /**
     * Opens a practice lesson at its recorded chapter, or from the beginning. The match controller,
     * its save and the setup stay as they are, so starting never asks to overwrite anything.
     */
    fun startTutorial(lesson: TutorialLessonId, fromBeginning: Boolean = false) {
        if (operationBlocked() || wifiHost != null || wifiClient != null || wifiJoin != null) return
        val scenario = TutorialScenarios.of(lesson)
        val chapter = if (fromBeginning) 0 else tutorialProgress.resumeChapter(scenario) ?: 0
        val session = runCatching { TutorialSession(scenario, chapter) }.getOrNull() ?: TutorialSession(scenario, 0)
        if (tutorial == null) {
            tutorialReturn = TutorialReturn(showResumeEntry, boardPiecesTransparent, selectedMovePosition)
        }
        tutorial = session
        tutorialCompleted = null
        tutorialRecordedChapter = null
        showTutorialMenu = false
        playbackGeneration++
        clearPresentation()
        selectedMovePosition = null
        boardPiecesTransparent = false
        showResumeEntry = false
        commitState(snapshot(isGameStarted = true, lastMessage = null))
    }

    /** Continues the lesson that was open when the app last stopped, from its chapter start. */
    fun resumeInterruptedTutorial() {
        val lesson = tutorialProgress.interrupted()?.lesson ?: return
        startTutorial(lesson)
    }

    /**
     * 「次へ」 for the page the screen showed with [generation] and [explanationSerial]. Both are
     * required: a new lesson or attempt numbers its pages again, so a tap left over from an earlier
     * page, chapter attempt or lesson does nothing.
     */
    fun acknowledgeTutorial(generation: Long, explanationSerial: Long) {
        val session = tutorial ?: return
        if (operationBlocked() || animationInProgress()) return
        if (generation != playbackGeneration || explanationSerial != session.explanationSerial) return
        if (!session.acknowledge()) return
        resolveAfterSuccessfulAction(_uiState.value.lastMessage)
    }

    /** Back to the start of the current chapter. Reserved opponent steps and playback callbacks become stale. */
    fun restartTutorialChapter() {
        val session = tutorial ?: return
        if (operationBlocked()) return
        session.restartChapter()
        tutorialCompleted = null
        tutorialRecordedChapter = null
        playbackGeneration++
        clearPresentation()
        selectedMovePosition = null
        commitState(snapshot(isGameStarted = true, lastMessage = null))
    }

    /** Leaves practice. The match, its controller and the setup come back exactly as before. */
    fun exitTutorial(destination: TutorialExit = TutorialExit.BACK) {
        val session = tutorial ?: return
        if (!alive) return
        if (session.status != TutorialStatus.COMPLETED) updateTutorialProgress(tutorialProgress.left())
        tutorial = null
        tutorialCompleted = null
        tutorialRecordedChapter = null
        playbackGeneration++
        clearPresentation()
        val back = tutorialReturn
        tutorialReturn = null
        boardPiecesTransparent = back?.boardPiecesTransparent ?: false
        selectedMovePosition = back?.selectedMovePosition
        val entry = back?.showResumeEntry ?: (savedGame != null || loadIssue != null)
        showResumeEntry = destination != TutorialExit.SETUP && entry
        showTutorialMenu = destination == TutorialExit.LESSONS
        _uiState.value = snapshot(isGameStarted = false, lastMessage = null)
    }

    /** Saving progress failed. Practice goes on; only the record is written again. */
    fun retryTutorialProgressSave() {
        if (!alive || !tutorialProgressSaveFailed) return
        saveTutorialProgress()
    }

    /** Human input in practice: the lesson accepts or refuses it before the game sees it. */
    private fun runPracticeAction(action: TutorialAction) {
        val session = tutorial ?: return
        val displayBeforeAction = displayedTurnConsumptionSnapshot()
        val result = session.perform(action)
        val game = result.game
        if (result.accepted && game != null) {
            presentSuccessfulAction(game, displayBeforeAction, game.message)
        } else {
            // A refusal only changes the lesson's notice, which the guidance shows.
            refresh(_uiState.value.lastMessage)
        }
    }

    /** Records a new chapter or the completion once, whenever practice is published. */
    private fun syncTutorialProgress() {
        val session = tutorial ?: return
        val scenario = session.scenario
        if (session.status == TutorialStatus.COMPLETED) {
            if (tutorialCompleted != scenario.lesson) {
                tutorialCompleted = scenario.lesson
                updateTutorialProgress(tutorialProgress.completed(scenario))
            }
        } else if (session.chapterIndex != tutorialRecordedChapter) {
            tutorialRecordedChapter = session.chapterIndex
            updateTutorialProgress(tutorialProgress.started(scenario, session.chapterIndex))
        }
    }

    private fun applyLoadedTutorialProgress(result: Result<TutorialProgress>) {
        // Anything recorded since start-up is newer than the file.
        if (tutorialProgressRevision != 0L) return
        result.fold(
            onSuccess = {
                tutorialProgress = it
                tutorialProgressLoadFailed = false
            },
            onFailure = { tutorialProgressLoadFailed = true },
        )
    }

    private fun updateTutorialProgress(next: TutorialProgress) {
        if (next == tutorialProgress) return
        tutorialProgress = next
        tutorialProgressRevision++
        saveTutorialProgress()
    }

    /** Writes the latest progress. Only the newest request decides whether a failure is shown. */
    private fun saveTutorialProgress() {
        val revision = tutorialProgressRevision
        val progress = tutorialProgress
        saveIo.execute({ tutorialProgressRepository.save(progress) }) { result ->
            if (!alive || revision != tutorialProgressRevision) return@execute
            tutorialProgressSaveFailed = result.isFailure
            if (result.isSuccess) tutorialProgressLoadFailed = false
            _uiState.value = _uiState.value.copy(
                tutorialMenu = tutorialMenuUiState(),
                tutorialCompletion = tutorialCompletionUiState(),
                tutorialResume = tutorialResumeUiState(),
            )
        }
    }

    private fun tutorialUiState(): AndroidTutorialUiState? {
        val session = tutorial ?: return null
        val scenario = session.scenario
        val guidance = session.guidance
        val status = session.status
        return AndroidTutorialUiState(
            lesson = scenario.lesson,
            title = scenario.title,
            chapter = session.chapterIndex + 1,
            chapterCount = scenario.chapterCount,
            stage = guidance.stage,
            stageCount = scenario.stageCount,
            text = guidance.text,
            notice = guidance.notice,
            targetCells = guidance.targetCells,
            controls = guidance.controls,
            page = guidance.page,
            pageCount = guidance.pageCount,
            explanationSerial = session.explanationSerial,
            opponentTurn = status == TutorialStatus.OPPONENT_TURN,
            completed = status == TutorialStatus.COMPLETED,
        )
    }

    private fun tutorialLessonUiState(lesson: TutorialLessonId): AndroidTutorialLessonUiState {
        val scenario = TutorialScenarios.of(lesson)
        return AndroidTutorialLessonUiState(
            lesson = lesson,
            title = scenario.title,
            summary = scenario.summary,
            chapterCount = scenario.chapterCount,
            completed = tutorialProgress.isCompleted(lesson),
            resumeChapter = tutorialProgress.resumeChapter(scenario),
        )
    }

    private fun tutorialMenuUiState(): AndroidTutorialMenuUiState? =
        if (!showTutorialMenu || tutorial != null) {
            null
        } else {
            AndroidTutorialMenuUiState(
                lessons = TutorialLessonId.entries.map(::tutorialLessonUiState),
                progressLoadFailed = tutorialProgressLoadFailed,
                progressSaveFailed = tutorialProgressSaveFailed,
            )
        }

    /** Shown only once the last playback is over, so it never covers a running meal or capture. */
    private fun tutorialCompletionUiState(): AndroidTutorialCompletionUiState? {
        val session = tutorial ?: return null
        if (session.status != TutorialStatus.COMPLETED || animationInProgress()) return null
        val scenario = session.scenario
        return AndroidTutorialCompletionUiState(
            lesson = scenario.lesson,
            title = scenario.title,
            text = scenario.completionText,
            isBasic = scenario.lesson == TutorialLessonId.BASIC,
            progressSaveFailed = tutorialProgressSaveFailed,
        )
    }

    private fun tutorialResumeUiState(): AndroidTutorialLessonUiState? =
        if (tutorial != null) null else tutorialProgress.interrupted()?.lesson?.let(::tutorialLessonUiState)

    /** The destination the lesson guides to, used as the first tentative move target. */
    private fun guidedMoveTarget(targets: Set<Position>): Position? {
        val session = tutorial ?: return null
        if (session.status != TutorialStatus.LEARNER_ACTION) return null
        val guidance = session.guidance
        if (TutorialControl.MOVE !in guidance.controls) return null
        return guidance.targetCells.firstOrNull { it in targets }
    }

    fun selectPlayerCount(playerCount: Int) {
        if (setupBlocked()) return
        require(playerCount in 2..4) { "プレイヤー人数は2〜4人にしてください。" }
        resetSetupDefaults(playerCount)
        _uiState.value = snapshot(
            isGameStarted = _uiState.value.isGameStarted,
            lastMessage = null,
        )
    }

    fun selectPlayerMole(seatIndex: Int, playerId: Int) {
        if (setupBlocked()) return
        if (seatIndex !in 0 until selectedPlayerCount) return
        if (MoguraGameController.moleOptions.none { it.playerId == playerId }) return

        setupPlayerIds = setupPlayerIds.swappingSelection(seatIndex, playerId)
        refresh(null)
    }

    fun selectPlayerNest(seatIndex: Int, nestPosition: Position) {
        if (setupBlocked()) return
        if (seatIndex !in 0 until selectedPlayerCount) return
        if (nestPosition !in MoguraGameController.nestPositions) return

        setupNestPositions = setupNestPositions.swappingSelection(seatIndex, nestPosition)
        refresh(null)
    }

    fun selectPlayerKind(seatIndex: Int, isCpu: Boolean) {
        if (setupBlocked()) return
        if (seatIndex !in 0 until selectedPlayerCount) return

        setupCpuSeats = setupCpuSeats.toMutableList().also { it[seatIndex] = isCpu }
        refresh(null)
    }

    fun selectCpuDifficulty(seatIndex: Int, difficulty: CpuDifficulty) {
        if (setupBlocked() || _uiState.value.isGameStarted) return
        if (seatIndex !in 0 until selectedPlayerCount || !setupCpuSeats[seatIndex]) return
        setupCpuDifficulties = setupCpuDifficulties.toMutableList().also { it[seatIndex] = difficulty }
        refresh(null)
    }

    fun selectStartPlayer(seatIndex: Int) {
        if (setupBlocked()) return
        if (seatIndex !in 0 until selectedPlayerCount) return

        selectedStartPlayerIndex = seatIndex
        refresh(null)
    }

    fun startSelectedGame() {
        if (setupBlocked()) return
        if (savedGame != null || loadIssue != null) {
            confirmOverwrite = true
            publishPersistence()
            return
        }
        beginSelectedGame()
    }

    private fun beginSelectedGame() {
        if (tutorial != null) return
        playbackGeneration++
        selectedMovePosition = null
        boardPiecesTransparent = false
        showResumeEntry = false
        showTutorialMenu = false
        clearPresentation()
        cpuPlayerIds = configuredCpuPlayerIds()
        cpuDifficulties = configuredCpuDifficulties()
        wifiMatch = null
        val result = gameController.startNewGame(setupConfigs(), selectedStartPlayerIndex)
        commitState(snapshot(
            isGameStarted = true,
            lastMessage = messageForCurrentTurn(result.message),
        ))
    }

    fun startNewGame(playerCount: Int) {
        if (setupBlocked()) return
        playbackGeneration++
        selectedMovePosition = null
        boardPiecesTransparent = false
        showResumeEntry = false
        showTutorialMenu = false
        clearPresentation()
        resetSetupDefaults(playerCount)
        cpuPlayerIds = configuredCpuPlayerIds()
        cpuDifficulties = configuredCpuDifficulties()
        wifiMatch = null
        val result = gameController.startNewGame(setupConfigs(), selectedStartPlayerIndex)
        commitState(snapshot(
            isGameStarted = true,
            lastMessage = messageForCurrentTurn(result.message),
        ))
    }

    /**
     * Back to the setup or resume screen. With a Wi-Fi room open this is 「部屋を閉じる」 for the host and
     * 「部屋を出る」 or 「対戦を抜ける」 for a participant (17.3, 17.5, 17.6).
     */
    fun returnToSetup() {
        if (operationBlocked()) return
        if (tutorial != null) return exitTutorial()
        leaveWifiRoom()
        playbackGeneration++
        showResumeEntry = savedGame != null || loadIssue != null
        clearPresentation()
        _uiState.value = snapshot(
            isGameStarted = false,
            lastMessage = null,
        )
    }

    fun dismissGameResultOverlay() {
        if (operationBlocked()) return
        if (_uiState.value.gameResult == null) return
        gameResultOverlayDismissed = true
        refresh(_uiState.value.lastMessage)
    }

    fun onCellClicked(position: Position) {
        if (humanInputBlocked()) return
        if (wifiClient != null) return operateWifi(WifiOperation.TapCell(position))
        clickCell(position)
    }

    /** A tap on the board by the player whose turn it is, here or on that player's device. */
    private fun clickCell(position: Position) {
        val engine = controller.engine ?: return refresh(null)
        if (tutorial != null) {
            val practice = when (engine.currentPhase) {
                TurnPhase.DIG -> TutorialAction.SelectDigCell(position)
                TurnPhase.MOVE -> TutorialAction.Move(position)
                TurnPhase.CAPTURE -> TutorialAction.Capture.takeIf { controller.currentPlayer?.position == position }
                TurnPhase.DECIDE, TurnPhase.END -> null
            }
            if (practice != null) return runPracticeAction(practice)
        }
        val result = when (engine.currentPhase) {
            TurnPhase.DIG -> controller.digAt(position, _uiState.value.playState.selectedRotation)
            TurnPhase.MOVE -> controller.moveTo(position)
            TurnPhase.CAPTURE -> if (controller.currentPlayer?.position == position) {
                controller.captureCurrentPosition()
            } else {
                GameActionResult(false, "捕獲するには現在のプレイヤーがいるマスを選んでください。")
            }
            TurnPhase.DECIDE,
            TurnPhase.END,
            -> GameActionResult(false, "右側の操作ボタンを使ってください。")
        }
        if (result.success) {
            resolveAfterSuccessfulAction(null)
        } else {
            refuse(result.message)
        }
    }

    fun selectDigChoice(choice: DigTileChoice) {
        runAction(TutorialAction.SelectDigTile(choice), WifiOperation.SelectDigTile(choice))
    }

    fun selectRotation(rotation: Rotation) {
        runAction(TutorialAction.RotateDigTile(rotation), WifiOperation.SelectRotation(rotation))
    }

    fun confirmDigPlacement() {
        runAction(TutorialAction.ConfirmDig, WifiOperation.ConfirmDig)
    }

    fun selectCaptureTarget(index: Int) {
        runAction(TutorialAction.SelectCaptureTarget(index), WifiOperation.SelectCaptureTarget(index))
    }

    fun selectRobberyTarget(index: Int) {
        runAction(TutorialAction.SelectRobberyTarget(index), WifiOperation.SelectRobberyTarget(index))
    }

    fun capture() {
        runAction(TutorialAction.Capture, WifiOperation.Capture)
    }

    fun rob() {
        runAction(TutorialAction.Rob, WifiOperation.Rob)
    }

    /**
     * ルーレットを止めて出目を確定する（着地演出は UI 側で継続）。
     * 連打などで既に確定済みの場合は黙って無視する。
     */
    fun stopDiceRoulette() {
        if (humanInputBlocked()) return
        if (wifiClient != null) return operateWifi(WifiOperation.StopDice)
        rollDiceRoulette()
    }

    /** [stoppedElsewhere]: another device stopped the roulette, so this one shows the spin before the landing (17.5). */
    private fun rollDiceRoulette(stoppedElsewhere: Boolean = false): Boolean {
        val session = tutorial
        val result = if (session != null) {
            // Only the learner captures with dice in practice, so the lesson decides first.
            session.perform(TutorialAction.RollDice).let { it.game ?: GameActionResult(false, it.message) }
        } else {
            controller.rollCaptureDice()
        }
        if (result.success) {
            if (stoppedElsewhere) startWifiSpin()
            refresh(null)
        } else if (session != null) {
            refresh(_uiState.value.lastMessage)
        }
        return result.success
    }

    /**
     * 着地演出の終了後に捕獲を解決し、オーバーレイを閉じる。
     * 再コンポーズによる重複呼び出しは黙って無視する。
     */
    fun finishDiceRoulette(
        generation: Long = playbackGeneration,
        eventId: Long? = _uiState.value.diceRouletteEventId,
    ) {
        if (!alive || generation != playbackGeneration || !_uiState.value.isGameStarted) return
        if (eventId == null || eventId != _uiState.value.diceRouletteEventId) return
        val pending = controller.pendingCaptureRoll ?: return
        if (pending.roll != null) {
            onPresentationFinished(PresentationCompletion.DiceLanding(eventId, pending), generation)
        } else if (!humanInputBlocked()) {
            // Nothing has landed: this is the human confirming a capture that needs no dice.
            if (wifiClient != null) operateWifi(WifiOperation.ConfirmCapture) else resolveDiceRoulette()
        }
    }

    private fun resolveDiceRoulette(): Boolean {
        val boardBefore = AndroidBoardUiState(buildBoardCells())
        val session = tutorial
        val result = if (session != null) {
            session.perform(TutorialAction.ResolveCapture).let { it.game ?: GameActionResult(false, it.message) }
        } else {
            controller.resolveCaptureRoll()
        }
        if (!result.success) {
            if (session != null) refresh(_uiState.value.lastMessage)
            return false
        }
        cpuRouletteSpinning = false
        val event = controller.playScreenUiState().captureOutcome?.animation
        if (event != null) {
            captureAnimation = AndroidCaptureAnimationUiState(
                event = event,
                boardBefore = boardBefore,
                boardAfter = AndroidBoardUiState(buildBoardCells()),
            )
            refresh(result.message)
        } else {
            resolveAfterSuccessfulAction(result.message)
        }
        return true
    }

    /**
     * The ViewModel retains this consumption state when the Activity is recreated. [generation] is
     * the one the screen showed [event] in: a restarted chapter, another lesson or a new match
     * reuses event IDs and plays them again, while an event of an earlier generation stays silent.
     */
    internal fun captureFailureSoundEffectFor(
        event: CaptureAnimationEvent?,
        generation: Long = playbackGeneration,
    ): AndroidSoundEffect? =
        if (generation != playbackGeneration) null
        else captureFailureSoundEffectTrigger.soundEffectFor(event, generation)

    /** Keep played meal IDs across Activity recreation, per generation just like capture sounds. */
    internal fun eatRecoverySoundEffectFor(
        event: EatAnimationEvent?,
        generation: Long = playbackGeneration,
    ): AndroidSoundEffect? =
        if (generation != playbackGeneration) null
        else eatRecoverySoundEffectTrigger.soundEffectFor(event, generation)

    /** An old completion callback must never finish a newer capture or advance twice. */
    fun finishCaptureAnimation(eventId: Long, generation: Long = playbackGeneration) {
        onPresentationFinished(PresentationCompletion.Capture(eventId), generation)
    }

    fun eat() {
        runAction(TutorialAction.Eat, WifiOperation.Eat)
    }

    /** An old completion callback must never finish a newer meal or advance twice. */
    fun finishEatAnimation(eventId: Long, generation: Long = playbackGeneration) {
        onPresentationFinished(PresentationCompletion.Eat(eventId), generation)
    }

    /** Stale or duplicate callbacks must never advance the next turn twice. */
    fun finishTurnConsumptionAnimation(eventId: Long, generation: Long = playbackGeneration) {
        onPresentationFinished(PresentationCompletion.TurnConsumption(eventId), generation)
    }

    /**
     * Completion callbacks are not human input, so they stay open on CPU turns. A valid one that
     * arrives mid-save or while a CPU game or practice is paused is held and applied once play may continue.
     */
    private fun onPresentationFinished(completion: PresentationCompletion, generation: Long) {
        if (!alive || generation != playbackGeneration || !isShownPresentation(completion)) return
        // A participant's device only shows: what it has finished showing lets the next result in.
        if (wifiClient != null) return completeWifiPresentation(completion)
        if (completionMustWait()) {
            deferredCompletion = completion
            return
        }
        completePresentation(completion)
    }

    /** Only a playback the UI has actually been shown can finish; anything else is stale. */
    private fun isShownPresentation(completion: PresentationCompletion): Boolean {
        val shown = _uiState.value
        return when (completion) {
            is PresentationCompletion.RemoteSpin -> wifiSpin != null && completion.token == wifiSpinToken
            is PresentationCompletion.DiceLanding -> shown.isGameStarted && !animationInProgress() &&
                shown.diceRouletteEventId == completion.eventId &&
                controller.pendingCaptureRoll == completion.roll &&
                shown.playState.diceRouletteResult == completion.roll.roll
            is PresentationCompletion.Capture -> captureAnimation?.event?.id == completion.eventId &&
                shown.captureAnimation?.event?.id == completion.eventId
            is PresentationCompletion.Eat -> eatAnimation?.id == completion.eventId &&
                shown.eatAnimation?.id == completion.eventId
            is PresentationCompletion.TurnConsumption -> turnConsumptionAnimation?.id == completion.eventId &&
                shown.turnConsumptionAnimation?.id == completion.eventId
        }
    }

    private fun completionMustWait(): Boolean =
        persistenceBusy || pendingSave != null || wifiHostPaused() ||
            ((tutorial != null || automatedPlayerIds.isNotEmpty() || wifiHost != null) && !cpuHostActive())

    private fun deliverDeferredCompletion(): Boolean {
        val completion = deferredCompletion ?: return false
        if (completionMustWait()) return false
        deferredCompletion = null
        if (!isShownPresentation(completion)) return false
        completePresentation(completion)
        return true
    }

    private fun completePresentation(completion: PresentationCompletion) {
        when (completion) {
            is PresentationCompletion.RemoteSpin -> {
                wifiSpin = null
                refresh(_uiState.value.lastMessage)
            }
            is PresentationCompletion.DiceLanding -> resolveDiceRoulette()
            is PresentationCompletion.Capture -> {
                captureAnimation = null
                resolveAfterSuccessfulAction(_uiState.value.lastMessage)
            }
            is PresentationCompletion.Eat -> {
                eatAnimation = null
                resolveAfterSuccessfulAction(_uiState.value.lastMessage)
            }
            is PresentationCompletion.TurnConsumption -> {
                val postMessage = turnConsumptionPostMessage
                clearTurnConsumptionAnimation()
                if (controller.engine?.gameState == GameState.PLAYING) {
                    // Continue automatic phase skipping only after this playback has fully finished.
                    // A following turn consumption is captured by resolveAfterSuccessfulAction and
                    // becomes the next serialized animation instead of overlapping this one.
                    resolveAfterSuccessfulAction(postMessage)
                } else {
                    refresh(postMessage)
                }
            }
        }
    }

    fun carry() {
        runAction(TutorialAction.Carry, WifiOperation.Carry)
    }

    fun skip() {
        runAction(TutorialAction.Skip, WifiOperation.Skip)
    }

    fun finishTurn() {
        runAction(TutorialAction.FinishTurn, WifiOperation.FinishTurn)
    }

    private fun humanInputBlocked(): Boolean =
        operationBlocked() || animationInProgress() || cpuControlsCurrentTurn() || wifiInputBlocked()

    /**
     * Human action-bar input. In practice the lesson decides on [practice] before the game sees it,
     * and a participant's device sends [operation] to the host instead of playing it (17.4).
     * CPU operations enter through [runCpuStep] instead.
     */
    private fun runAction(practice: TutorialAction, operation: WifiOperation) {
        if (humanInputBlocked()) return
        if (wifiClient != null) return operateWifi(operation)
        if (tutorial != null) return runPracticeAction(practice)
        applyOperation(operation)
    }

    /**
     * One operation of the player whose turn it is, entered here or sent by that player's device.
     * It ends in exactly one publication of the game or one refusal.
     */
    private fun applyOperation(operation: WifiOperation) {
        when (operation) {
            is WifiOperation.TapCell -> clickCell(operation.position)
            is WifiOperation.SelectMove -> if (operation.position in controller.moveTargets()) {
                selectedMovePosition = operation.position
                refresh(_uiState.value.lastMessage)
            } else {
                refuseSilently()
            }
            is WifiOperation.SelectDigTile -> act { controller.selectPendingDigTile(operation.choice) }
            is WifiOperation.SelectRotation -> act { controller.setPendingDigRotation(operation.rotation) }
            WifiOperation.ConfirmDig -> act { controller.confirmPendingDig() }
            is WifiOperation.SelectCaptureTarget -> act { controller.selectCaptureTarget(operation.index) }
            is WifiOperation.SelectRobberyTarget -> act { controller.selectRobberyTarget(operation.index) }
            WifiOperation.Capture -> act { controller.captureCurrentPosition() }
            WifiOperation.Rob -> act { controller.robSelectedFood() }
            WifiOperation.StopDice -> if (!rollDiceRoulette(stoppedElsewhere = true)) refuseSilently()
            // A landed roll is resolved by this device's own landing display, never by a message.
            WifiOperation.ConfirmCapture ->
                if (controller.pendingCaptureRoll?.roll != null || !resolveDiceRoulette()) refuseSilently()
            WifiOperation.Eat -> act { controller.eatPendingFood() }
            WifiOperation.Carry -> act { controller.carryPendingFood() }
            WifiOperation.Skip -> act { controller.skipPhase() }
            WifiOperation.FinishTurn -> act { controller.finishTurn() }
        }
    }

    private fun act(action: () -> GameActionResult) {
        val displayBeforeAction = displayedTurnConsumptionSnapshot()
        val result = action()
        if (result.success) {
            presentSuccessfulAction(result, displayBeforeAction, result.message)
        } else {
            refuse(result.message)
        }
    }

    /** The rules refused an operation. The reason is shown here, or only on the device that sent it (17.4). */
    private fun refuse(message: String?) {
        if (wifiRemoteInput) wifiHost?.host?.reject(message) else refresh(message)
    }

    /** As [refuse], for what this device ignores without a message when it is entered here. */
    private fun refuseSilently() {
        if (wifiRemoteInput) wifiHost?.host?.reject(null)
    }

    /** Shared by human and CPU operations so both get the same meal and consumption playback. */
    private fun presentSuccessfulAction(
        result: GameActionResult,
        displayBeforeAction: AndroidTurnConsumptionDisplaySnapshot,
        message: String?,
    ) {
        val event = result.eatAnimation
        if (event != null) {
            eatAnimation = event
            // Keep the just-finished DECIDE state visible until the one-shot playback ends.
            refresh(message)
            return
        }
        resolveAfterSuccessfulAction(
            message = message,
            directTurnConsumption = result.turnConsumptionAnimation,
            directDisplaySnapshot = displayBeforeAction,
        )
    }

    /** Activity half of the CPU host gate, told directly because composition pauses in the background. */
    fun setCpuHostResumed(resumed: Boolean) {
        if (!alive || cpuHostResumed == resumed) return
        cpuHostResumed = resumed
        onCpuHostChanged()
    }

    /** UI half: the play screen is showing with rules, audio, history and menus closed. */
    fun setCpuPlayScreenClear(clear: Boolean) {
        if (!alive || cpuPlayScreenClear == clear) return
        cpuPlayScreenClear = clear
        // Only a cover over the play screen counts. Before that screen is up, nothing covers it.
        wifiScreenCovered = !clear && _uiState.value.isGameStarted
        onCpuHostChanged()
    }

    /** One more CPU attempt after a fault. Only the player can ask for it. */
    fun retryCpuStep() {
        if (operationBlocked() || cpuFault == null) return
        cpuFault = null
        refresh(_uiState.value.lastMessage)
    }

    private fun cpuHostActive(): Boolean = cpuHostResumed && cpuPlayScreenClear

    private fun onCpuHostChanged() {
        if (wifiHost != null || wifiClient != null || wifiJoin != null) {
            // The same judgement decides when a device of a Wi-Fi match communicates and when play waits (17.6).
            syncWifi()
            publishPersistence()
        }
        if (wifiClient != null) return advanceWifiClient()
        if (!cpuHostActive()) {
            cancelCpuStep()
        } else if (!deliverDeferredCompletion()) {
            armCpuStep()
            takeWifiOperation()
        }
    }

    /** Read from the live controller: a frozen consumption display still shows the previous player. */
    private fun cpuControlsCurrentTurn(): Boolean =
        controller.engine?.gameState == GameState.PLAYING &&
            controller.currentPlayer?.let { it.id in automatedPlayerIds } == true

    private fun cpuStepReady(): Boolean =
        _uiState.value.isGameStarted && !operationBlocked() && !animationInProgress() &&
            cpuHostActive() && cpuFault == null && cpuControlsCurrentTurn() &&
            // In a joined room the host moves the CPU seats, and no CPU moves while a Wi-Fi match is paused.
            wifiClient == null && !wifiHostPaused() &&
            // The practice opponent also waits for every open explanation and stops at completion.
            (tutorial?.let { it.status == TutorialStatus.OPPONENT_TURN } ?: true) &&
            // A confirmed roll belongs to the overlay until its landing callback resolves it.
            controller.pendingCaptureRoll?.roll == null

    /** Reserves the next CPU step from a publish point. Nothing acts inline, e.g. inside a save callback. */
    private fun armCpuStep() {
        cancelCpuStep()
        if (!cpuStepReady()) return
        val generation = playbackGeneration
        val token = cpuStepToken
        val delayMillis = if (controller.pendingCaptureRoll != null) {
            CPU_CAPTURE_STAGE_MILLIS
        } else {
            CPU_STEP_DELAY_MILLIS
        }
        cpuStep = cpuScheduler.schedule(delayMillis) {
            // A cancelled or superseded reservation stays inert even if its timer still fires.
            if (alive && generation == playbackGeneration && token == cpuStepToken) {
                cancelCpuStep()
                runCpuStep()
            }
        }
    }

    private fun cancelCpuStep() {
        cpuStepToken++
        cpuStep?.cancel()
        cpuStep = null
    }

    /** One CPU operation, chosen from the game as it is now rather than when the step was reserved. */
    private fun runCpuStep() {
        if (!cpuStepReady()) return
        controller.pendingCaptureRoll?.let { return advanceCpuCapture(it) }
        // A previewed move is confirmed as shown instead of being decided and saved again.
        val previewed = cpuMovePreview?.takeIf { it in controller.moveTargets() }
        cpuMovePreview = previewed
        val session = tutorial
        val action = if (previewed != null) {
            CpuAction.Move(previewed)
        } else if (session != null) {
            // The practice opponent plays its scripted legal step instead of deciding.
            session.nextOpponentAction() ?: return stopCpu(AndroidCpuFault.NO_DECISION)
        } else {
            runCatching {
                val difficulty = cpuDifficulties[controller.currentPlayer?.id] ?: CpuDifficulty.NORMAL
                (cpuStrategy ?: difficultyStrategies.getValue(difficulty)).choose(controller.cpuObservation())
            }.getOrNull()
                ?: return stopCpu(AndroidCpuFault.NO_DECISION)
        }
        if (action is CpuAction.Move && previewed == null) return previewCpuMove(action.position)

        val displayBeforeAction = displayedTurnConsumptionSnapshot()
        val before = controller.exportSnapshot()
        val result = runCatching {
            if (session != null) {
                session.performOpponent(action).let { it.game ?: GameActionResult(false, it.message) }
            } else {
                controller.applyCpuAction(action)
            }
        }.getOrNull()
        when {
            result == null || !result.success -> stopCpu(AndroidCpuFault.ILLEGAL_ACTION)
            // Re-selecting the rotation already shown, for example, would otherwise repeat forever.
            controller.exportSnapshot() == before -> stopCpu(AndroidCpuFault.NO_PROGRESS)
            // The log already names the mole and what it did.
            else -> presentSuccessfulAction(result, displayBeforeAction, message = null)
        }
    }

    /** Shows the destination for one full step; the default selection waits just as long. */
    private fun previewCpuMove(position: Position) {
        if (position !in controller.moveTargets()) return stopCpu(AndroidCpuFault.ILLEGAL_ACTION)
        cpuMovePreview = position
        selectedMovePosition = position
        refresh(_uiState.value.lastMessage)
    }

    /** Reveal, spin, then roll. Landing and resolution stay with the overlay's callback. */
    private fun advanceCpuCapture(pending: PendingCaptureRoll) {
        val advanced = when {
            pending.food.escapeMap.isEmpty() -> resolveDiceRoulette()
            cpuRouletteSpinning -> rollDiceRoulette()
            else -> {
                cpuRouletteSpinning = true
                refresh(_uiState.value.lastMessage)
                true
            }
        }
        if (!advanced) stopCpu(AndroidCpuFault.ILLEGAL_ACTION)
    }

    /** No automatic retry and no handing the turn to a human: play waits for [retryCpuStep]. */
    private fun stopCpu(fault: AndroidCpuFault) {
        cpuFault = fault
        cpuMovePreview = null
        refresh(_uiState.value.lastMessage)
    }

    /**
     * ユーザー操作の解決後に、選択肢の無いフェーズを自動で進める。
     * 自動進行が発火したらメッセージはログ（「○○ の番です」等）に委ねる。
     */
    private fun resolveAfterSuccessfulAction(
        message: String?,
        directTurnConsumption: TurnConsumptionAnimationEvent? = null,
        directDisplaySnapshot: AndroidTurnConsumptionDisplaySnapshot? = null,
    ) {
        // Rules actions advance play; a move preview belongs only to its current choice.
        // UI-only selection and transparency changes use refresh without clearing it.
        selectedMovePosition = null
        cpuMovePreview = null
        if (directTurnConsumption != null) {
            val postMessage = messageForCurrentTurn(message)
            holdTurnConsumptionAnimation(
                event = directTurnConsumption,
                displaySnapshot = directDisplaySnapshot ?: displayedTurnConsumptionSnapshot(),
                postMessage = postMessage,
            )
            refresh(postMessage)
            return
        }

        // This must come from the controller's live pre-auto state, never the possibly
        // frozen _uiState. It keeps chained consumption animations exactly one turn apart.
        val displayBeforeAutoAdvance = liveTurnConsumptionSnapshot(messageForCurrentTurn(message))
        // In practice an open explanation or the finished lesson holds automatic progression.
        val session = tutorial
        val autoResult = if (session != null) session.advanceAutomatic() else controller.autoAdvanceWhileNoChoice()
        val resolvedMessage = if (autoResult != null) null else message
        val postMessage = messageForCurrentTurn(resolvedMessage)
        autoResult?.turnConsumptionAnimation?.let { event ->
            holdTurnConsumptionAnimation(
                event = event,
                displaySnapshot = displayBeforeAutoAdvance,
                postMessage = postMessage,
            )
        }
        refresh(postMessage)
    }

    private fun messageForCurrentTurn(message: String?): String? {
        val engine = controller.engine
        return if (engine?.currentPhase == TurnPhase.DIG && controller.pendingDigDrawnTile != null) {
            null
        } else {
            message
        }
    }

    // ---- Wi-Fi play (requirements 17) ----

    /** 「部屋を作る」: opens a room on the Wi-Fi network, with the seats as the setup screen first has them. */
    fun createWifiRoom() {
        if (setupBlocked() || _uiState.value.isGameStarted) return
        if (wifiNetwork?.address == null) return showWifiNotice(AndroidWifiNotice.OFFLINE)
        openWifiHost(WifiRoom.create(newWifiToken()))
        publishPersistence()
    }

    private fun openWifiHost(room: WifiRoom) {
        val network = wifiNetwork ?: return
        // The number only tells the rooms of one network apart, and is decided each time a room opens (17.2).
        wifiHost = WifiHostLink(room, Random.nextInt(10_000), network, ::onWifiHostChanged)
        wifiActivity++
        syncWifi()
    }

    fun selectWifiPlayerCount(playerCount: Int) = editWifiRoom(confirmLoss = true) { it.withPlayerCount(playerCount) }

    /** [kind] is a participant's seat or a CPU seat. The first seat stays the host's. */
    fun selectWifiSeatKind(seat: Int, kind: WifiSeatKind) = editWifiRoom(confirmLoss = true) { it.withSeatKind(seat, kind) }

    fun selectWifiMole(seat: Int, playerId: Int) = editWifiRoom { it.withMole(seat, playerId) }

    fun selectWifiNest(seat: Int, nestPosition: Position) = editWifiRoom { it.withNest(seat, nestPosition) }

    fun selectWifiCpuDifficulty(seat: Int, difficulty: CpuDifficulty) = editWifiRoom { it.withCpuDifficulty(seat, difficulty) }

    fun selectWifiStartSeat(seat: Int) = editWifiRoom { it.withStartSeat(seat) }

    /** Changes the turn order of two seats after the host's. */
    fun swapWifiSeats(first: Int, second: Int) = editWifiRoom { it.withSeatsSwapped(first, second) }

    /** The host takes a participant out of the room, connected or not. */
    fun removeWifiParticipant(seat: Int) = editWifiRoom { it.withSeatVacated(seat) }

    fun confirmWifiRoomChange() {
        val (confirmed, change) = wifiPendingEdit ?: return
        editWifiRoom(confirmLoss = true, confirmed = confirmed, change = change)
    }

    fun cancelWifiRoomChange() {
        wifiPendingEdit = null
        publishPersistence()
    }

    /**
     * A change of the room by its host. With [confirmLoss], one that takes joined participants out
     * waits until the host has [confirmed] every seat it empties (17.3).
     */
    private fun editWifiRoom(
        confirmLoss: Boolean = false,
        confirmed: List<Int> = emptyList(),
        change: (WifiRoom) -> WifiRoom,
    ) {
        val link = wifiHost ?: return
        if (operationBlocked() || link.host.room.started) return
        // What the screen offered may no longer fit the room. Such a change is dropped.
        val next = runCatching { change(link.host.room) }.getOrNull() ?: run {
            wifiPendingEdit = null
            return publishPersistence()
        }
        val lost = link.host.room.seatsLostBy(next)
        // Someone who joined while the question was open is asked about as well.
        if (confirmLoss && !confirmed.containsAll(lost)) {
            wifiPendingEdit = lost to change
        } else {
            wifiPendingEdit = null
            link.edit { next }
            wifiActivity++
        }
        publishPersistence()
    }

    /** Starts the match of the room. Like any new game, it first asks before it replaces a save (17.7). */
    fun startWifiGame() {
        val room = wifiHost?.host?.room ?: return
        if (operationBlocked() || room.started || room.startBlocker != null) return
        if (savedGame != null || loadIssue != null) {
            confirmOverwrite = true
            publishPersistence()
            return
        }
        beginWifiGame()
    }

    private fun beginWifiGame() {
        val link = wifiHost ?: return
        // Someone may have left while the confirmation was open. The room screen then says why it cannot start.
        if (link.host.room.started || link.host.room.startBlocker != null) return publishPersistence()
        wifiPendingEdit = null
        link.edit { it.started() }
        val room = link.host.room
        playbackGeneration++
        selectedMovePosition = null
        boardPiecesTransparent = false
        showResumeEntry = false
        showTutorialMenu = false
        clearPresentation()
        cpuDifficulties = room.cpuDifficulties
        cpuPlayerIds = cpuDifficulties.keys.toSet()
        wifiMatch = SavedWifiMatch(room.matchId, room.remoteSecrets)
        val result = gameController.startNewGame(room.playerConfigs(), room.startSeat)
        commitState(snapshot(
            isGameStarted = true,
            lastMessage = messageForCurrentTurn(result.message),
        ))
    }

    /** 「部屋に参加する」, or 「Wi-Fi対戦に戻る」 when [returning]: lists the rooms on this device's Wi-Fi network. */
    fun openWifiJoin(returning: Boolean = false) {
        // A new game that still waits for the answer about the old save would start from under the list.
        if (setupBlocked() || confirmOverwrite || _uiState.value.isGameStarted) return
        if (wifiNetwork?.address == null) return showWifiNotice(AndroidWifiNotice.OFFLINE)
        if (returning && wifiReturn == null) return
        wifiJoin = WifiJoin(returning)
        syncWifi()
        publishPersistence()
    }

    fun closeWifiJoin() {
        val join = wifiJoin ?: return
        // A request for a seat that has not been answered is given up with the screen.
        wifiClient?.takeIf { it.room == null }?.let {
            it.close()
            wifiClient = null
        }
        join.search?.close()
        wifiJoin = null
        syncWifi()
        publishPersistence()
    }

    /** [key] names a room of the list, as its UI state carries it. */
    fun joinWifiRoom(key: String) {
        val room = wifiJoin?.rooms?.firstOrNull { it.endpoint.label() == key } ?: return
        connectWifi(room.endpoint, room)
    }

    /** Joins the room at the address its host shows, for when the list does not find it (17.2). */
    fun joinWifiAddress(text: String) {
        val join = wifiJoin ?: return
        val endpoint = parseWifiEndpoint(text)
        join.failure = when {
            endpoint == null -> AndroidWifiJoinFailure.BAD_ADDRESS
            // Only an address on this device's own Wi-Fi network is tried.
            wifiNetwork?.address?.reaches(endpoint.address) != true -> AndroidWifiJoinFailure.OTHER_NETWORK
            else -> return connectWifi(endpoint)
        }
        publishPersistence()
    }

    /** The user gives up the match this device could return to and joins the chosen room instead (17.7). */
    fun confirmWifiOtherMatch() {
        val join = wifiJoin ?: return
        val endpoint = join.askOther ?: return
        join.automatic = false
        connectWifi(endpoint, joinOther = true)
    }

    fun cancelWifiOtherMatch() {
        val join = wifiJoin ?: return
        join.askOther = null
        // This device's own room may have been found behind the question.
        onWifiRoomsFound(join, join.rooms)
    }

    /** The user deletes what this device would return to its room or match with (17.6). */
    fun forgetWifiReturn() {
        if (wifiHost != null || wifiClient != null) return
        storeWifiReturn(null)
        wifiJoin?.failure = null
        if (wifiJoin?.returning == true) closeWifiJoin() else publishPersistence()
    }

    fun dismissWifiNotice() {
        wifiNotice = null
        publishPersistence()
    }

    private fun showWifiNotice(notice: AndroidWifiNotice) {
        wifiNotice = notice
        publishPersistence()
    }

    private fun connectWifi(endpoint: WifiEndpoint, room: WifiFoundRoom? = null, joinOther: Boolean = false) {
        val network = wifiNetwork ?: return
        val join = wifiJoin ?: return
        if (wifiSeatBlocked()) return
        join.failure = null
        join.askOther = null
        join.chosen = room
        room?.let { join.tried += it.name }
        wifiClient = WifiClientLink(endpoint, network, cpuScheduler, wifiReturn, joinOther, ::onWifiClientChanged)
        wifiActivity++
        syncWifi()
        publishPersistence()
    }

    private fun onWifiRoomsFound(join: WifiJoin, found: List<WifiFoundRoom>) {
        if (!alive || wifiJoin !== join) return
        join.rooms = found
        val mine = found.firstOrNull { it.notice.matchId == wifiReturn?.matchId }
            ?.takeIf { join.automatic && it.name !in join.tried && join.askOther == null && wifiClient == null }
        if (mine != null) connectWifi(mine.endpoint, mine) else publishPersistence()
    }

    /** Brings the connections, the search and what other devices are told in line with this device's state. */
    private fun syncWifi() {
        val network = wifiNetwork ?: return
        val inUse = wifiHost != null || wifiClient != null || wifiJoin != null
        if (inUse && wifiWatch == null) wifiWatch = network.watch(::onWifiNetworkChanged)
        if (!inUse) {
            wifiWatch?.close()
            wifiWatch = null
        }
        // Nothing is sent or received while the app is not shown (17.6).
        val shown = cpuHostResumed
        wifiHost?.let { link ->
            link.sync(shown)
            link.host.setWaiting(buildSet {
                if (wifiScreenCovered) add(WifiWaitReason.HOST_SCREEN)
                if (saveFailed) add(WifiWaitReason.HOST_SAVE)
                if (cpuFault != null) add(WifiWaitReason.HOST_CPU)
            })
        }
        wifiClient?.setShown(shown)
        wifiJoin?.let { join ->
            val address = network.address
            // What could not be reached may have been out of reach from where this device was only.
            if (address != join.triedFrom) join.tried.clear()
            join.triedFrom = address
            val from = address.takeIf { shown && wifiClient == null }
            if (from != join.searchedFrom) {
                join.search?.close()
                join.search = null
                join.rooms = emptyList()
                join.searchedFrom = from
                if (from != null) join.search = network.search { onWifiRoomsFound(join, it) }
            }
        }
    }

    /** The device joined, left or changed its Wi-Fi network. */
    private fun onWifiNetworkChanged() {
        if (!alive) return
        syncWifi()
        publishPersistence()
        resumeWifiPlay()
    }

    /** Another device joined, left, or sent something to the room this device hosts. */
    private fun onWifiHostChanged() {
        if (!alive) return
        wifiActivity++
        syncWifi()
        publishPersistence()
        resumeWifiPlay()
    }

    /** Play goes on from wherever it waited: for a participant, for a covered screen, for the network. */
    private fun resumeWifiPlay() {
        if (wifiClient != null) return advanceWifiClient()
        if (wifiHost == null || !_uiState.value.isGameStarted || deliverDeferredCompletion()) return
        // A step already reserved keeps its time.
        if (cpuStep == null) armCpuStep()
        takeWifiOperation()
    }

    /** 17.6 a to d on the host: no operation, CPU step or finished playback goes on. Never once the match is over. */
    private fun wifiHostPaused(): Boolean {
        val link = wifiHost ?: return false
        if (!link.host.room.started || gameController.engine?.gameState != GameState.PLAYING) return false
        return link.host.paused || wifiNetwork?.address == null
    }

    /** Wi-Fi play takes game input only on this device's own turn, and none while play is held up (17.4, 17.6). */
    private fun wifiInputBlocked(): Boolean {
        wifiClient?.let { return !it.linked || !it.client.canOperate }
        return wifiHostPaused() || controller.currentPlayer?.let { it.id in remotePlayerIds } == true
    }

    /** What was saved becomes the next result on every device, with the playback it came with (17.4). */
    private fun publishWifiResult() {
        val link = wifiHost ?: return
        val saved = savedGame ?: return
        if (!link.host.room.started || !_uiState.value.isGameStarted) return
        // The screen stays on for every result shown, the host's own and a CPU's as well (17.5).
        wifiActivity++
        val before = turnConsumptionDisplaySnapshot?.wifi
        link.host.publish(
            saved.game, saved.selectedMovePosition, saved.lastMessage, gameController.awaitsChoice,
            eatAnimation, captureAnimation?.event, turnConsumptionAnimation.takeIf { before != null }, before,
        )
        // A player may be out now, or the match over: who is waited for is told and shown anew.
        syncWifi()
        publishPersistence()
    }

    /**
     * Applies the next operation another device sent, once this device's own playback, saving and
     * automatic progress are over (17.4). The room checks the sender's seat, the result the operation
     * was based on and the turn; the rules come last, with the game.
     */
    private fun takeWifiOperation() {
        val host = wifiHost?.host ?: return
        if (!_uiState.value.isGameStarted || operationBlocked() || animationInProgress() ||
            deferredCompletion != null || wifiSpin != null || controller.pendingCaptureRoll?.roll != null ||
            !cpuHostActive() || wifiHostPaused()
        ) {
            return
        }
        val operation = host.takeOperation() ?: return
        wifiActivity++
        wifiRemoteInput = true
        try {
            applyOperation(operation)
        } finally {
            wifiRemoteInput = false
        }
    }

    /** A roll made on another device spins here for as long as a CPU's does, then lands (17.5). */
    private fun startWifiSpin() {
        cancelWifiSpin()
        val generation = playbackGeneration
        val token = wifiSpinToken
        wifiSpin = cpuScheduler.schedule(CPU_CAPTURE_STAGE_MILLIS) {
            onPresentationFinished(PresentationCompletion.RemoteSpin(token), generation)
        }
    }

    private fun cancelWifiSpin() {
        wifiSpinToken++
        wifiSpin?.cancel()
        wifiSpin = null
    }

    /** Something arrived from the host of the joined room, or the connection to it changed. */
    private fun onWifiClientChanged() {
        val link = wifiClient ?: return
        if (!alive) return
        // The seat the host gave this device replaces whatever it could return to before (17.7).
        link.returnInfo?.let(::storeWifiReturn)
        val ended = link.ended
        if (link.room == null) {
            // Still asking for a seat: what ends that is shown where the room was chosen (17.2).
            // The list had this device's own room there.
            val mine = wifiJoin?.chosen?.let { it.notice.matchId == wifiReturn?.matchId } == true
            val failure = when {
                link.unreachable -> AndroidWifiJoinFailure.UNREACHABLE
                ended == null -> return
                // Another room answers: this device's own is not there any more.
                ended == WifiEndReason.OTHER_MATCH && mine -> AndroidWifiJoinFailure.UNREACHABLE
                ended == WifiEndReason.OTHER_MATCH -> null
                ended == WifiEndReason.FULL -> AndroidWifiJoinFailure.FULL
                ended == WifiEndReason.IN_GAME -> AndroidWifiJoinFailure.IN_GAME
                ended == WifiEndReason.VERSION -> AndroidWifiJoinFailure.VERSION
                ended == WifiEndReason.NO_SEAT -> AndroidWifiJoinFailure.NO_SEAT
                else -> AndroidWifiJoinFailure.INVALID
            }
            link.close()
            wifiClient = null
            wifiJoin?.let {
                if (failure == null) it.askOther = link.endpoint else it.failure = failure
                // Not again without the user, whichever room it was: that is a must after unreadable content (17.8).
                if (failure != null && failure != AndroidWifiJoinFailure.UNREACHABLE) it.automatic = false
            }
            syncWifi()
            return publishPersistence()
        }
        // This device has a seat: its room is on screen, and the list it was chosen from is closed.
        wifiJoin?.search?.close()
        wifiJoin = null
        // The screen stays on for what the host sent, not for an attempt to reach it (17.5).
        if (link.linked) wifiActivity++
        if (ended != null) return endWifiClient(link, ended)
        advanceWifiClient()
    }

    /** Shows what the host confirmed, one result after the other and each completely before the next (17.4). */
    private fun advanceWifiClient() {
        val link = wifiClient ?: return
        val client = link.client
        if (client !== wifiShownClient) {
            // What the connection before had brought is not lost with it: the latest of it is shown,
            // without playback. It may be the end of the match, which no later connection brings (17.5, 17.7).
            wifiShownClient?.let { old ->
                old.watching = false
                old.watching = true
                old.take()?.let { presentWifiStep(link, it) }
            }
            // A new connection begins with the latest state: what was being played back is over (17.6).
            wifiShownClient = client
            clearWifiPlayback()
        }
        if (client.watching == wifiScreenCovered) {
            // What arrives behind 「遊び方」, the volume or the history is shown afterwards, without playback (17.5).
            client.watching = !wifiScreenCovered
            if (wifiScreenCovered) clearWifiPlayback()
        }
        while (!animationInProgress() && wifiSpin == null && !wifiLanding) {
            presentWifiStep(link, client.take() ?: break)
        }
        client.takeRefusal()?.let { wifiRefusal = it }
        showWifiClient()
    }

    private fun presentWifiStep(link: WifiClientLink, step: WifiStep) {
        if (wifiReplica == null) {
            // The match comes on screen. Nothing shown before belongs to it.
            playbackGeneration++
            clearPresentation()
        }
        if (step.resync) clearWifiPlayback()
        // The stack as it was, kept on screen until the captured card has moved, as on the host.
        val boardBefore = AndroidBoardUiState(
            if (step.capture != null && wifiReplica != null) buildBoardCells() else emptyList(),
        )
        wifiRefusal = null
        wifiActivity++
        val consumption = step.consumption
        val before = step.before
        if (consumption != null && before != null) {
            // The finished turn stays on screen while its health loss is shown.
            wifiReplica = before
            holdTurnConsumptionAnimation(
                event = consumption,
                displaySnapshot = liveTurnConsumptionSnapshot(before.lastMessage, isGameStarted = true)
                    .copy(selectedMovePosition = before.selectedMovePosition),
                postMessage = step.game.lastMessage,
            )
        }
        wifiReplica = step.game
        eatAnimation = step.eat
        captureAnimation = step.capture?.let {
            AndroidCaptureAnimationUiState(
                event = it,
                boardBefore = boardBefore,
                boardAfter = AndroidBoardUiState(buildBoardCells()),
            )
        }
        val game = step.game.controller
        // What a device comes back to is shown as it is (17.6). Its dice report a landing once, and may
        // have done so for this roll before: nothing waits for it again, and nothing spins again.
        if (game.pendingCaptureRoll?.roll != null && !step.resync) {
            wifiLanding = true
            // A roll this device did not stop spins first.
            if (game.currentPlayer?.id != link.client.playerId) startWifiSpin()
        }
        if (game.engine?.gameState == GameState.FINISHED) {
            // The match is over: there is nothing to come back to and nothing more to wait for (17.7).
            storeWifiReturn(null)
            link.close()
        }
    }

    private fun completeWifiPresentation(completion: PresentationCompletion) {
        when (completion) {
            is PresentationCompletion.RemoteSpin -> wifiSpin = null
            is PresentationCompletion.DiceLanding -> wifiLanding = false
            is PresentationCompletion.Capture -> captureAnimation = null
            is PresentationCompletion.Eat -> eatAnimation = null
            is PresentationCompletion.TurnConsumption -> clearTurnConsumptionAnimation()
        }
        advanceWifiClient()
    }

    private fun clearWifiPlayback() {
        captureAnimation = null
        eatAnimation = null
        clearTurnConsumptionAnimation()
        cancelWifiSpin()
        wifiLanding = false
    }

    /** Publishes the joined room, or its match as the host last confirmed it. */
    private fun showWifiClient() {
        val replica = wifiReplica ?: return publishPersistence()
        commitState(snapshot(isGameStarted = true, lastMessage = wifiRefusal ?: replica.lastMessage))
    }

    /** Sends this device's operation to the host. Nothing changes here until the host has confirmed it (17.4). */
    private fun operateWifi(operation: WifiOperation) {
        val link = wifiClient ?: return
        if (!link.client.operate(operation)) return
        wifiRefusal = null
        wifiActivity++
        showWifiClient()
    }

    /** This device's place in the room is lost. It goes back to setup with the reason (17.3, 17.6). */
    private fun endWifiClient(link: WifiClientLink, reason: WifiEndReason) {
        val started = link.room?.started == true
        if (reason == WifiEndReason.CLOSED && started) {
            // What the host confirmed before it closed the room is shown without playback. The result of
            // a finished match then stays until the user closes it (17.5).
            clearWifiPlayback()
            link.client.watching = false
            link.client.watching = true
            link.client.take()?.let { presentWifiStep(link, it) }
            if (wifiReplica?.controller?.engine?.gameState == GameState.FINISHED) return showWifiClient()
        }
        // The seat is gone for good when it was taken away, or when the room closed before its match began (17.7).
        if (reason == WifiEndReason.REMOVED ||
            !started && (reason == WifiEndReason.CLOSED || reason == WifiEndReason.NO_SEAT)
        ) {
            storeWifiReturn(null)
        }
        link.close()
        resetWifiClient()
        playbackGeneration++
        clearPresentation()
        showResumeEntry = savedGame != null || loadIssue != null
        wifiNotice = when (reason) {
            WifiEndReason.REMOVED -> AndroidWifiNotice.REMOVED
            WifiEndReason.CLOSED -> AndroidWifiNotice.CLOSED
            WifiEndReason.NO_SEAT -> AndroidWifiNotice.NO_SEAT
            WifiEndReason.VERSION -> AndroidWifiNotice.VERSION
            else -> AndroidWifiNotice.INVALID
        }
        syncWifi()
        _uiState.value = snapshot(isGameStarted = false, lastMessage = null)
    }

    /** The user closes the room this device hosts, or leaves the one it joined. */
    private fun leaveWifiRoom() {
        // The question whether the room's match may replace the save goes with the room (17.7).
        if (wifiHost != null) confirmOverwrite = false
        wifiHost?.close()
        wifiHost = null
        wifiPendingEdit = null
        wifiClient?.let { link ->
            // Leaving before the start gives the seat up. A match keeps it for this device to come back to (17.6, 17.7).
            if (link.room?.started == false) storeWifiReturn(null)
            link.leave()
        }
        resetWifiClient()
        wifiJoin?.search?.close()
        wifiJoin = null
        syncWifi()
    }

    private fun resetWifiClient() {
        wifiClient = null
        wifiShownClient = null
        wifiReplica = null
        wifiRefusal = null
        wifiTransparent = false
    }

    /** Keeps what this device returns to its room with, in a file of its own and never in the match save (17.7). */
    private fun storeWifiReturn(info: WifiReturnInfo?) {
        if (info == wifiReturn) return
        wifiReturn = info
        wifiReturnRevision++
        // shortcut: a failed write is not reported, so the device cannot return after the app restarts; report it if that turns out to matter.
        saveIo.execute({ wifiReturnRepository.save(info) }) {}
    }

    private fun wifiUiState(isGameStarted: Boolean): AndroidWifiUiState {
        val hostLink = wifiHost
        val clientLink = wifiClient
        // The system is not asked where the device is unless Wi-Fi play is on screen (17.1).
        val offline = (hostLink != null || clientLink != null || wifiJoin != null) && wifiNetwork?.address == null
        val engine = controller.engine
        val playing = isGameStarted && tutorial == null && engine?.gameState == GameState.PLAYING
        val room = when {
            isGameStarted -> null
            hostLink != null -> hostLink.host.room.view().let { view ->
                wifiRoomUiState(view, view.seats.indexOfFirst { it.kind == WifiSeatKind.HOST }, hostLink, offline)
            }
            // A started room is still on screen while its game is on the way from the host.
            else -> clientLink?.room?.let {
                wifiRoomUiState(it, clientLink.seat ?: 0, null, offline, !clientLink.linked || it.started)
            }
        }
        val playerId = when {
            !isGameStarted || tutorial != null -> null
            clientLink != null -> clientLink.room?.seats?.getOrNull(clientLink.seat ?: -1)?.playerId
            // The one player who is neither a CPU nor at another device is at this device.
            else -> wifiMatch?.let { match ->
                engine?.players?.firstOrNull { it.id !in cpuPlayerIds && it.id !in match.remoteSecrets }?.id
            }
        }
        val out = engine?.players.orEmpty().filter { it.isEliminated }.map { it.id }
        val play = playerId?.let {
            AndroidWifiPlayUiState(
                host = clientLink == null,
                address = hostLink?.endpoint?.label(),
                playerId = it,
                pauses = when {
                    !playing -> emptyList()
                    clientLink != null -> when {
                        offline -> listOf(AndroidWifiPause.OFFLINE)
                        !clientLink.linked -> listOf(AndroidWifiPause.HOST_AWAY)
                        else -> clientLink.client.waiting.sorted().map { reason ->
                            when (reason) {
                                WifiWaitReason.PARTICIPANT_AWAY -> AndroidWifiPause.PARTICIPANT_AWAY
                                WifiWaitReason.HOST_SCREEN -> AndroidWifiPause.HOST_SCREEN
                                WifiWaitReason.HOST_SAVE -> AndroidWifiPause.HOST_SAVE
                                WifiWaitReason.HOST_CPU -> AndroidWifiPause.HOST_CPU
                            }
                        }
                    }
                    // The host shows why it is not reachable, or whom it waits for. Its own open screens speak for themselves.
                    hostLink == null -> emptyList()
                    offline -> listOf(AndroidWifiPause.OFFLINE)
                    hostLink.host.awayPlayerIds.isNotEmpty() -> listOf(AndroidWifiPause.PARTICIPANT_AWAY)
                    else -> emptyList()
                },
                awayPlayerIds = when {
                    !playing -> emptyList()
                    clientLink != null -> clientLink.room?.seats.orEmpty()
                        .filter { seat -> seat.kind == WifiSeatKind.PARTICIPANT && !seat.connected && seat.playerId !in out }
                        .map { seat -> seat.playerId }
                    else -> hostLink?.host?.awayPlayerIds.orEmpty().toList()
                },
            )
        }
        val mine = wifiReturn?.matchId
        return AndroidWifiUiState(
            canReturn = wifiReturn != null && hostLink == null && clientLink == null,
            join = wifiJoin?.takeIf { clientLink?.room == null }?.let { join ->
                AndroidWifiJoinUiState(
                    // Rooms that take new participants, and the one this device can return to (17.2).
                    rooms = join.rooms
                        .filter { it.notice.matchId == mine || !it.notice.started && it.notice.openSeats > 0 }
                        .map {
                            AndroidWifiFoundRoomUiState(
                                key = it.endpoint.label(),
                                roomNumber = wifiRoomNumberLabel(it.notice.roomNumber),
                                openSeats = it.notice.openSeats,
                                mine = it.notice.matchId == mine,
                            )
                        }
                        .sortedWith(compareByDescending<AndroidWifiFoundRoomUiState> { it.mine }.thenBy { it.roomNumber }.thenBy { it.key }),
                    offline = offline,
                    connecting = clientLink != null,
                    returning = join.returning,
                    automatic = join.automatic,
                    failure = join.failure,
                    confirmOtherMatch = join.askOther != null,
                    canForget = wifiReturn != null,
                )
            },
            room = room,
            play = play,
            notice = wifiNotice,
            // The screen stays on for ten minutes after each of these, in a room and during a match (17.5).
            activity = wifiActivity.takeIf { room != null || play != null && playing },
        )
    }

    private fun wifiRoomUiState(
        view: WifiRoomView,
        mySeat: Int,
        hostLink: WifiHostLink?,
        offline: Boolean,
        waitingForHost: Boolean = false,
    ) = AndroidWifiRoomUiState(
        host = hostLink != null,
        roomNumber = hostLink?.let { wifiRoomNumberLabel(it.roomNumber) },
        address = hostLink?.endpoint?.label(),
        seats = view.seats.mapIndexed { index, seat ->
            AndroidWifiSeatUiState(
                seatIndex = index,
                kind = seat.kind,
                playerId = seat.playerId,
                name = MoguraGameController.playerNameForId(seat.playerId),
                nestPosition = seat.nestPosition,
                cpuDifficulty = seat.cpuDifficulty,
                occupied = seat.occupied,
                connected = seat.connected,
                isStartPlayer = index == view.startSeat,
            )
        },
        mySeat = mySeat,
        startBlocker = hostLink?.host?.room?.startBlocker,
        offline = offline,
        waitingForHost = waitingForHost,
        confirmRemoval = wifiPendingEdit?.first.orEmpty().takeIf { hostLink != null }.orEmpty(),
    )

    private fun refresh(lastMessage: String?) {
        commitState(snapshot(
            isGameStarted = _uiState.value.isGameStarted,
            lastMessage = lastMessage,
        ))
    }

    private fun snapshot(
        isGameStarted: Boolean,
        lastMessage: String?,
    ): AndroidGameUiState {
        val frozenDisplay = turnConsumptionDisplaySnapshot
        val remoteSpin = wifiSpin != null
        val playState = (frozenDisplay?.playState ?: controller.playScreenUiState())
            // The face of a roll made on another device stays hidden until its spin has been shown.
            .let { if (remoteSpin) it.copy(diceRouletteResult = null) else it }
        // Winner/elimination copy must not leak through the event strip or action bar
        // before the final health marker movement has completed.
        val gameResult = if (turnConsumptionAnimation != null) null else buildGameResult(isGameStarted)
        // Follows the displayed player, so the label stays with a frozen consumption display.
        val cpuTurn = isGameStarted && gameResult == null &&
            playState.currentPlayer.playerId?.let { it in automatedPlayerIds } == true
        val otherPersonTurn = isGameStarted && gameResult == null &&
            playState.currentPlayer.playerId?.let { it in remotePlayerIds } == true
        return AndroidGameUiState(
            isGameStarted = isGameStarted,
            selectedPlayerCount = selectedPlayerCount,
            setupPlayers = buildSetupPlayers(),
            selectedStartPlayerIndex = selectedStartPlayerIndex,
            canStartGame = canStartConfiguredGame(),
            playState = playState,
            boardState = frozenDisplay?.boardState
                ?: captureAnimation?.boardBefore
                ?: AndroidBoardUiState(
                    cells = if (isGameStarted) buildBoardCells() else emptyList(),
                ),
            hungerMarkers = frozenDisplay?.hungerMarkers
                ?: if (isGameStarted) buildHungerMarkers() else emptyList(),
            visibleActions = if (isGameStarted && !animationInProgress() && !cpuTurn && !otherPersonTurn) {
                visibleActions(playState)
            } else {
                emptyList()
            },
            showDigControls = isGameStarted && !animationInProgress() && !cpuTurn && !otherPersonTurn &&
                playState.digCandidates.any { it.enabled },
            logs = frozenDisplay?.logs
                ?: if (isGameStarted) controller.logs else emptyList(),
            lastMessage = if (frozenDisplay != null) frozenDisplay.lastMessage else lastMessage,
            gameResult = gameResult,
            showGameResultOverlay = gameResult != null &&
                turnConsumptionAnimation == null &&
                !gameResultOverlayDismissed,
            captureAnimation = captureAnimation,
            eatAnimation = eatAnimation,
            turnConsumptionAnimation = turnConsumptionAnimation,
            persistence = persistenceState(),
            selectedMovePosition = if (frozenDisplay != null) {
                frozenDisplay.selectedMovePosition
            } else if (controller.engine?.currentPhase == TurnPhase.MOVE) {
                val targets = controller.moveTargets()
                // A joined match shows the destination the host confirmed.
                (if (wifiClient != null) wifiReplica?.selectedMovePosition else selectedMovePosition)
                    ?.takeIf { it in targets }
                    // Practice starts on the guided destination instead of the first one.
                    ?: guidedMoveTarget(targets)
                    ?: targets.sortedWith(compareBy<Position> { it.row }.thenBy { it.col }).firstOrNull()
            } else null,
            boardPiecesTransparent = if (wifiClient != null) wifiTransparent else boardPiecesTransparent,
            playbackGeneration = playbackGeneration,
            digPreviewPosition = if (isGameStarted) controller.pendingDigPlacement?.position else null,
            cpuTurn = cpuTurn,
            cpuRouletteSpinning = remoteSpin || cpuTurn && cpuRouletteSpinning && playState.diceRouletteActive,
            cpuFault = cpuFault.takeIf { cpuTurn },
            // Every capture resolution increments this counter, even if food, position and roll repeat.
            diceRouletteEventId = if (isGameStarted && controller.pendingCaptureRoll != null) {
                controller.exportSnapshot().captureAnimationId + 1
            } else null,
            tutorial = if (isGameStarted) tutorialUiState() else null,
            tutorialMenu = tutorialMenuUiState(),
            tutorialCompletion = tutorialCompletionUiState(),
            tutorialResume = tutorialResumeUiState(),
            otherPersonTurn = otherPersonTurn,
            wifi = wifiUiState(isGameStarted),
        )
    }

    private fun holdTurnConsumptionAnimation(
        event: TurnConsumptionAnimationEvent,
        displaySnapshot: AndroidTurnConsumptionDisplaySnapshot,
        postMessage: String?,
    ) {
        turnConsumptionDisplaySnapshot = displaySnapshot
        turnConsumptionPostMessage = postMessage
        turnConsumptionAnimation = event
    }

    private fun clearTurnConsumptionAnimation() {
        turnConsumptionAnimation = null
        turnConsumptionDisplaySnapshot = null
        turnConsumptionPostMessage = null
    }

    private fun displayedTurnConsumptionSnapshot(): AndroidTurnConsumptionDisplaySnapshot {
        val displayed = _uiState.value
        return AndroidTurnConsumptionDisplaySnapshot(
            playState = displayed.playState,
            boardState = displayed.boardState,
            hungerMarkers = displayed.hungerMarkers,
            logs = displayed.logs,
            lastMessage = displayed.lastMessage,
            selectedMovePosition = displayed.selectedMovePosition,
            // Other devices keep what they show now: the game as it was last saved.
            wifi = wifiHost?.let { savedGame }?.let {
                WifiGame.of(it.game, it.selectedMovePosition, it.lastMessage, awaitsChoice = false)
            },
        )
    }

    private fun liveTurnConsumptionSnapshot(
        lastMessage: String?,
        isGameStarted: Boolean = _uiState.value.isGameStarted,
    ): AndroidTurnConsumptionDisplaySnapshot {
        return AndroidTurnConsumptionDisplaySnapshot(
            playState = controller.playScreenUiState(),
            boardState = AndroidBoardUiState(
                cells = if (isGameStarted) buildBoardCells() else emptyList(),
            ),
            hungerMarkers = if (isGameStarted) buildHungerMarkers() else emptyList(),
            logs = if (isGameStarted) controller.logs else emptyList(),
            lastMessage = lastMessage,
            selectedMovePosition = null,
            wifi = wifiHost?.let { WifiGame.of(controller.exportSnapshot(), null, lastMessage, awaitsChoice = false) },
        )
    }

    private fun animationInProgress(): Boolean =
        captureAnimation != null || eatAnimation != null || turnConsumptionAnimation != null

    private fun buildGameResult(isGameStarted: Boolean): AndroidGameResultUiState? {
        val engine = controller.engine ?: return null
        if (!isGameStarted || engine.gameState != GameState.FINISHED) return null

        val winner = engine.checkWinCondition()
        return AndroidGameResultUiState(
            winnerPlayerId = winner?.id,
            winnerName = winner?.name,
            players = engine.players.map { player ->
                player.toAndroidGameResultPlayerUiState(winnerPlayerId = winner?.id)
            },
        )
    }

    private fun resetSetupDefaults(playerCount: Int) {
        selectedPlayerCount = playerCount
        setupPlayerIds = defaultSetupPlayerIds(playerCount)
        setupNestPositions = defaultSetupNestPositions(playerCount)
        setupCpuSeats = List(playerCount) { false }
        setupCpuDifficulties = List(playerCount) { CpuDifficulty.NORMAL }
        selectedStartPlayerIndex = 0
    }

    private fun configuredCpuPlayerIds(): Set<Int> =
        setupPlayerIds.filterIndexed { seatIndex, _ -> setupCpuSeats[seatIndex] }.toSet()

    private fun configuredCpuDifficulties(): Map<Int, CpuDifficulty> =
        setupPlayerIds.mapIndexedNotNull { index, id ->
            if (setupCpuSeats[index]) id to setupCpuDifficulties[index] else null
        }.toMap()

    private fun setupConfigs(): List<PlayerConfig> =
        setupPlayerIds.zip(setupNestPositions).map { (playerId, nestPosition) ->
            PlayerConfig(
                name = MoguraGameController.playerNameForId(playerId),
                nestPosition = nestPosition,
                playerId = playerId,
            )
        }

    private fun buildSetupPlayers(): List<AndroidSetupPlayerUiState> =
        setupPlayerIds.zip(setupNestPositions).mapIndexed { index, (playerId, nestPosition) ->
            AndroidSetupPlayerUiState(
                seatIndex = index,
                playerId = playerId,
                name = MoguraGameController.playerNameForId(playerId),
                nestPosition = nestPosition,
                isStartPlayer = index == selectedStartPlayerIndex,
                isCpu = setupCpuSeats[index],
                cpuDifficulty = setupCpuDifficulties[index],
            )
        }

    private fun canStartConfiguredGame(): Boolean =
        setupPlayerIds.size == selectedPlayerCount &&
            setupNestPositions.size == selectedPlayerCount &&
            setupPlayerIds.toSet().size == selectedPlayerCount &&
            setupNestPositions.toSet().size == selectedPlayerCount &&
            selectedStartPlayerIndex in 0 until selectedPlayerCount

    private fun visibleActions(playState: PlayScreenUiState): List<AndroidVisibleAction> {
        val actions = playState.actionAvailability
        return buildList {
            if (actions.canCapture) add(AndroidVisibleAction.CAPTURE)
            if (actions.canRob) add(AndroidVisibleAction.ROB)
            if (actions.canEat) add(AndroidVisibleAction.EAT)
            if (actions.canCarry) add(AndroidVisibleAction.CARRY)
            // At these stages skipping offers the same choice as ending the turn.
            val skipDuplicatesEnd = actions.canEndTurn &&
                actions.activePhase in listOf(TurnPhase.DECIDE, TurnPhase.END)
            if (actions.canSkip && !skipDuplicatesEnd) add(AndroidVisibleAction.SKIP)
            if (actions.canEndTurn) add(AndroidVisibleAction.END_TURN)
        }
    }

    private fun buildHungerMarkers(): List<AndroidHungerMarkerUiState> {
        val engine = controller.engine ?: return emptyList()
        val currentPlayer = controller.currentPlayer
        val activePlayers = engine.players.mapIndexedNotNull { layoutIndex, player ->
            if (player.isEliminated) null else player to layoutIndex
        }

        // Draw the current marker last for z-order without changing its meter lane.
        return (
            activePlayers.filter { (player) -> player != currentPlayer } +
                activePlayers.filter { (player) -> player == currentPlayer }
            ).map { (player, layoutIndex) ->
                AndroidHungerMarkerUiState(
                    playerId = player.id,
                    health = player.health,
                    isCurrent = player == controller.currentPlayer,
                    layoutIndex = layoutIndex,
                )
            }
    }

    private fun buildBoardCells(): List<AndroidBoardCellUiState> {
        val engine = controller.engine ?: return emptyList()
        val highlights = buildHighlights()
        val playersByPosition = engine.players
            .filter { !it.isEliminated }
            .groupBy { it.position }
        val currentPlayer = controller.currentPlayer
        val tilesByPosition = buildMap {
            for (row in 0 until Board.ROWS) {
                for (col in 0 until Board.COLS) {
                    val position = Position(col, row)
                    engine.boardState.getTile(position)?.toAndroidTileUiState()?.let { tile ->
                        put(position, tile)
                    }
                }
            }
        }

        return buildList {
            for (row in 0 until Board.ROWS) {
                for (col in 0 until Board.COLS) {
                    val position = Position(col, row)
                    val cell = engine.board.getCell(position) ?: continue
                    if (cell.type == CellType.INVALID) continue
                    val tile = tilesByPosition[position]
                    val isCurrentPlayerCell = currentPlayer?.position == position

                    add(
                        AndroidBoardCellUiState(
                            position = position,
                            cellType = cell.type,
                            tile = tile,
                            foods = engine.foodsAt(position).map {
                                AndroidFoodUiState(it.type, it.isFaceDown)
                            },
                            players = playersByPosition[position].orEmpty().map { player ->
                                AndroidPlayerTokenUiState(
                                    playerId = player.id,
                                    accessibilityLabel = boardPlayerContentDescription(
                                        name = player.name,
                                        isCurrent = player == currentPlayer,
                                    ),
                                    isCurrent = player == controller.currentPlayer,
                                    carriedFoodType = player.carriedFood?.type,
                                )
                            },
                            highlight = highlights[position],
                            isCurrentPlayerCell = isCurrentPlayerCell,
                            connectionEdges = connectionEdgesForCell(
                                tile = tile,
                                cellType = cell.type,
                                isCurrentCell = isCurrentPlayerCell,
                                neighborCellType = { direction ->
                                    neighborPosition(position, direction)?.let { neighbor ->
                                        engine.board.getCell(neighbor)?.type
                                    }
                                },
                                neighborOpenSides = { direction ->
                                    neighborPosition(position, direction)?.let { neighbor ->
                                        tilesByPosition[neighbor]?.openSides
                                    }
                                },
                            ),
                        ),
                    )
                }
            }
        }
    }

    private fun buildHighlights(): Map<Position, AndroidHighlightTone> {
        val engine = controller.engine ?: return emptyMap()
        return when (engine.currentPhase) {
            TurnPhase.DIG -> {
                val targets = controller.pendingDigPlacement?.let { setOf(it.position) }
                    ?: controller.digTargets().toSet()
                targets.associateWith { AndroidHighlightTone.DIG }
            }
            TurnPhase.MOVE -> controller.moveTargets().associateWith { AndroidHighlightTone.MOVE }
            TurnPhase.CAPTURE -> if (controller.canCapture()) {
                setOfNotNull(controller.currentPlayer?.position).associateWith { AndroidHighlightTone.CAPTURE }
            } else {
                emptyMap()
            }
            TurnPhase.DECIDE,
            TurnPhase.END,
            -> emptyMap()
        }
    }

    private fun HoleTile.toAndroidTileUiState(): AndroidTileUiState =
        AndroidTileUiState(
            shape = shape,
            rotation = rotationFor(this),
            isFaceDown = isFaceDown,
            openSides = androidTileOpenSides(shape, rotationFor(this), isFaceDown),
        )

    private fun Player.toAndroidGameResultPlayerUiState(winnerPlayerId: Int?): AndroidGameResultPlayerUiState =
        AndroidGameResultPlayerUiState(
            playerId = id,
            name = name,
            score = score,
            health = health,
            isEliminated = isEliminated,
            isWinner = id == winnerPlayerId,
        )

    private fun rotationFor(tile: HoleTile): Rotation =
        Rotation.entries.firstOrNull { rotation ->
            HoleTile(tile.shape).rotate(rotation).openSides == tile.openSides
        } ?: Rotation.DEG_0
}

internal fun androidTileOpenSides(
    shape: TileShape,
    rotation: Rotation,
    isFaceDown: Boolean,
): Set<Direction> =
    if (isFaceDown) {
        emptySet()
    } else {
        HoleTile(shape).rotate(rotation).openSides
    }

internal fun connectionToneFor(
    currentOpenSides: Set<Direction>,
    currentCellType: CellType,
    neighborOpenSides: Set<Direction>?,
    neighborCellType: CellType?,
    direction: Direction,
    isCurrentCell: Boolean,
): AndroidConnectionTone? {
    if (neighborCellType == null || neighborCellType == CellType.INVALID) return null
    val currentHasPath = when (currentCellType) {
        CellType.NEST -> true
        CellType.GROUND -> isCurrentCell
        else -> direction in currentOpenSides
    }
    if (!currentHasPath) return null
    if (!isCurrentCell) return AndroidConnectionTone.OPEN
    if (
        (currentCellType == CellType.NEST && neighborCellType == CellType.GROUND) ||
        (currentCellType == CellType.GROUND && neighborCellType == CellType.NEST)
    ) {
        return AndroidConnectionTone.BLOCKED
    }
    val neighborHasPath = when (neighborCellType) {
        CellType.NEST,
        CellType.GROUND,
        -> true
        else -> neighborOpenSides?.contains(direction.opposite()) == true
    }
    return if (neighborHasPath) {
        AndroidConnectionTone.CONNECTED
    } else {
        AndroidConnectionTone.BLOCKED
    }
}

internal fun connectionEdgesForCell(
    tile: AndroidTileUiState?,
    cellType: CellType,
    isCurrentCell: Boolean,
    neighborCellType: (Direction) -> CellType?,
    neighborOpenSides: (Direction) -> Set<Direction>?,
): List<AndroidConnectionEdgeUiState> {
    return Direction.entries.mapNotNull { direction ->
        val tone = connectionToneFor(
            currentOpenSides = tile?.takeUnless { it.isFaceDown }?.openSides.orEmpty(),
            currentCellType = cellType,
            neighborOpenSides = neighborOpenSides(direction),
            neighborCellType = neighborCellType(direction),
            direction = direction,
            isCurrentCell = isCurrentCell,
        ) ?: return@mapNotNull null
        AndroidConnectionEdgeUiState(direction, tone)
    }
}

private fun neighborPosition(position: Position, direction: Direction): Position? =
    when (direction) {
        Direction.TOP -> Position(position.col, position.row - 1)
        Direction.RIGHT -> Position(position.col + 1, position.row)
        Direction.BOTTOM -> Position(position.col, position.row + 1)
        Direction.LEFT -> Position(position.col - 1, position.row)
    }.takeIf { it.col in 0 until Board.COLS && it.row in 0 until Board.ROWS }

private fun defaultSetupPlayerIds(playerCount: Int): List<Int> =
    MoguraGameController.defaultConfigs(playerCount).mapIndexed { index, config ->
        config.playerId ?: index
    }

private fun defaultSetupNestPositions(playerCount: Int): List<Position> =
    MoguraGameController.defaultConfigs(playerCount).map { it.nestPosition }

private fun <T> List<T>.swappingSelection(seatIndex: Int, selectedValue: T): List<T> {
    val currentValue = getOrNull(seatIndex) ?: return this
    val otherSeatIndex = indexOfFirst { it == selectedValue }.takeIf { it >= 0 && it != seatIndex }
    return toMutableList().also { values ->
        values[seatIndex] = selectedValue
        if (otherSeatIndex != null) {
            values[otherSeatIndex] = currentValue
        }
    }
}
