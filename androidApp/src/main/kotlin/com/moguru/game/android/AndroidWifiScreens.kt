package com.moguru.game.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.moguru.game.presenter.MoguraGameController
import com.moguru.game.wifi.WifiSeatKind
import com.moguru.game.wifi.WifiStartBlocker
import kotlinx.coroutines.delay

internal const val WIFI_CREATE_TEST_TAG = "wifi-create-room"
internal const val WIFI_JOIN_TEST_TAG = "wifi-join-room"
internal const val WIFI_RETURN_TEST_TAG = "wifi-return"
internal const val WIFI_ROOM_TEST_TAG = "wifi-room"
internal const val WIFI_JOIN_SCREEN_TEST_TAG = "wifi-join-screen"
internal const val WIFI_ADDRESS_FIELD_TEST_TAG = "wifi-address-field"
internal const val WIFI_START_TEST_TAG = "wifi-start-game"
internal const val WIFI_LEAVE_ROOM_TEST_TAG = "wifi-leave-room"
internal const val WIFI_PAUSE_TEST_TAG = "wifi-pause"
internal const val WIFI_PAUSE_LEAVE_TEST_TAG = "wifi-pause-leave"

/** How long the screen stays on after the last operation or result in a room or a match (requirements 17.5). */
internal const val WIFI_SCREEN_ON_MILLIS = 10 * 60 * 1000L

private val WifiInk = Color(0xFF2E2115)
private val WifiSubInk = Color(0xFF4B3826)

internal fun wifiNoticeText(notice: AndroidWifiNotice): String = when (notice) {
    AndroidWifiNotice.OFFLINE -> "Wi-Fiにつながっていません。Wi-Fiにつないでから、もう一度お試しください。"
    AndroidWifiNotice.REMOVED -> "親機によって席から外されました。"
    AndroidWifiNotice.CLOSED -> "親機が部屋を閉じました。"
    AndroidWifiNotice.INVALID -> "親機から受け取った内容を確認できなかったため、接続を切りました。"
    AndroidWifiNotice.NO_SEAT -> "この部屋に、この端末の席はなくなりました。"
    AndroidWifiNotice.VERSION -> "アプリの版が合いません。アプリを更新してください。"
}

/** Why a room was not entered, with what to check (17.2). */
internal fun wifiJoinFailureText(failure: AndroidWifiJoinFailure): String = when (failure) {
    AndroidWifiJoinFailure.FULL -> "満員のため参加できません。"
    AndroidWifiJoinFailure.IN_GAME -> "対戦中のため、新しい参加を受け付けていません。"
    AndroidWifiJoinFailure.VERSION -> "アプリの版が合いません。アプリを更新してください。"
    AndroidWifiJoinFailure.UNREACHABLE ->
        "接続できません。同じWi-Fiにつないでいるか、端末同士の通信を止めているゲスト用Wi-Fiでないかを確認してください。"
    AndroidWifiJoinFailure.NO_SEAT -> "この部屋に、この端末が戻れる席はありません。"
    AndroidWifiJoinFailure.INVALID -> "部屋から受け取った内容を確認できなかったため、参加できません。"
    AndroidWifiJoinFailure.BAD_ADDRESS -> "接続先の形が正しくありません。親機に表示された接続先を入力してください。"
    AndroidWifiJoinFailure.OTHER_NETWORK -> "入力できるのは、この端末と同じWi-Fi内の接続先だけです。"
}

/** What the join screen says about its list of rooms. */
internal fun wifiJoinStatusText(join: AndroidWifiJoinUiState): String? = when {
    join.offline -> "Wi-Fiにつながっていません。Wi-Fiにつなぐと部屋を探します。"
    join.connecting -> "接続しています…"
    // It was found and did not answer: waiting alone does not bring it back.
    join.automatic && join.rooms.any { it.mine } ->
        "戻る部屋は見つかりましたが、まだつながりません。「参加中」の部屋を選ぶと、もう一度つなぎます。"
    join.automatic ->
        "戻る部屋を探しています。見つかると自動で入ります。見つからないときは、親機が部屋を開いているか、同じWi-Fiにつないでいるかを確認してください。"
    join.rooms.isEmpty() -> "同じWi-Fi内の部屋を探しています…"
    else -> null
}

internal fun wifiFoundRoomLabel(room: AndroidWifiFoundRoomUiState): String =
    "部屋 ${room.roomNumber}　" + if (room.mine) "参加中" else "空き${room.openSeats}席"

/** Why the match cannot start yet (17.3); null when it can. */
internal fun wifiStartBlockerText(blocker: WifiStartBlocker?, offline: Boolean): String? = when {
    offline -> "Wi-Fiにつながっていないため、開始できません。"
    blocker == WifiStartBlocker.NO_PARTICIPANT_SEAT -> "参加者の席が1つ以上必要です。"
    blocker == WifiStartBlocker.OPEN_SEAT -> "参加者の席がすべて埋まると開始できます。"
    blocker == WifiStartBlocker.PARTICIPANT_DISCONNECTED -> "切断中の参加者がいるため、開始できません。"
    else -> null
}

/** The two kinds a seat after the host's can be (17.3). */
internal fun wifiSeatKindLabel(isCpu: Boolean): String = if (isCpu) "CPU" else "参加者の席"

/** A seat's name, with which one belongs to the person at this device (17.3). */
internal fun wifiSeatTitle(seat: AndroidWifiSeatUiState, mine: Boolean): String =
    "P${seat.seatIndex + 1}: ${seat.name}" + if (mine) "（自分）" else ""

internal fun wifiSeatStatusText(seat: AndroidWifiSeatUiState): String = when (seat.kind) {
    WifiSeatKind.HOST -> "親機"
    WifiSeatKind.CPU -> "CPU（${cpuDifficultyLabel(seat.cpuDifficulty)}）"
    WifiSeatKind.PARTICIPANT -> when {
        !seat.occupied -> "参加者の席：参加待ち"
        seat.connected -> "参加者：接続中"
        else -> "参加者：切断中"
    }
}

/** Everything a participant's device shows of a seat it cannot change (17.3). */
internal fun wifiSeatSummaryText(seat: AndroidWifiSeatUiState): String = listOfNotNull(
    wifiSeatStatusText(seat),
    nestDisplayLabel(seat.nestPosition).let { "${it.name}（${it.location}）" },
    "先手".takeIf { seat.isStartPlayer },
).joinToString("・")

internal fun wifiRoomWaitingText(room: AndroidWifiRoomUiState): String = when {
    room.offline -> "Wi-Fiにつながっていません。"
    room.waitingForHost -> "親機を待っています…"
    else -> "親機が対戦を始めるのを待っています。"
}

internal fun wifiRoomAddressText(room: AndroidWifiRoomUiState): String = when {
    room.offline -> "Wi-Fiにつながっていません。つながるまで、ほかの端末は参加できません。"
    room.address == null -> "接続先を準備しています…"
    else -> "接続先 ${room.address}"
}

/** Why play waits, as the device shows it in front of the board (17.6). */
internal fun wifiPauseText(pause: AndroidWifiPause): String = when (pause) {
    AndroidWifiPause.OFFLINE -> "この端末がWi-Fiにつながっていません。"
    AndroidWifiPause.HOST_AWAY -> "親機を待っています。"
    AndroidWifiPause.PARTICIPANT_AWAY -> "切断中の参加者を待っています。"
    AndroidWifiPause.HOST_SCREEN -> "親機の操作を待っています。"
    AndroidWifiPause.HOST_SAVE -> "親機の保存を待っています。"
    AndroidWifiPause.HOST_CPU -> "親機の対応を待っています。"
}

/** What going back to setup is called in a Wi-Fi match (17.5). */
internal fun wifiLeaveLabel(host: Boolean): String = if (host) "部屋を閉じる" else "対戦を抜ける"

internal fun wifiLeaveQuestion(host: Boolean): String = if (host) "部屋を閉じますか？" else "対戦を抜けますか？"

internal fun wifiLeaveConsequence(host: Boolean, finished: Boolean): String = when {
    finished -> "設定画面へ戻ります。"
    host -> "参加者は対戦を続けられなくなります。保存は残り、「続きから」で再開できます。"
    else -> "席は残り、同じ端末から後で戻れます。"
}

internal fun wifiRoomLeaveLabel(host: Boolean): String = if (host) "部屋を閉じる" else "部屋を出る"

/** In place of the dice button while a person at another device makes the roll (17.5). */
internal fun wifiRouletteStatusLabel(): String = "他の人の捕獲判定です"

/** The instruction once a Wi-Fi match is over. Nothing in it reads as a rematch (17.5). */
internal fun wifiResultInstruction(host: Boolean): String =
    "ゲーム終了。メニューの「${wifiLeaveLabel(host)}」で設定へ"

/**
 * The instruction of a Wi-Fi match: whose turn the device shows, and the mole of the person at it.
 * It is text, so a screen reader says it too (17.5). [instruction] is what a match on one device says.
 */
internal fun wifiTurnInstruction(
    state: AndroidGameUiState,
    play: AndroidWifiPlayUiState,
    instruction: String,
): String {
    val me = MoguraGameController.playerNameForId(play.playerId)
    val whose = when {
        state.cpuTurn -> "CPUの番"
        state.otherPersonTurn -> "他の人の番"
        else -> return "自分の番（$me）。$instruction"
    }
    val current = state.playState.currentPlayer.playerId?.let(MoguraGameController::playerNameForId).orEmpty()
    // Of what a match on one device says, only a stopped CPU's restart is for this device: nobody here is asked
    // to act. A playback is seen, and naming it would take more lines than are kept beside the board.
    val shown = when {
        state.cpuFault != null -> instruction
        state.playState.diceRouletteActive -> "捕獲判定中"
        else -> null
    }
    return "$whose（$current）。あなたは$me" + shown?.let { "。$it" }.orEmpty()
}

/** Keeps the screen on for ten minutes after each change of [activity]; null leaves it to the device (17.5). */
@Composable
internal fun WifiKeepScreenOn(activity: Long?) {
    val view = LocalView.current
    LaunchedEffect(view, activity) {
        view.keepScreenOn = activity != null
        if (activity != null) {
            delay(WIFI_SCREEN_ON_MILLIS)
            view.keepScreenOn = false
        }
    }
    DisposableEffect(view) { onDispose { view.keepScreenOn = false } }
}

/** 「Wi-Fi対戦」 on the setup and resume screens (17.2). [onJoin] is told whether to go back to a room. */
@Composable
internal fun WifiEntryButtons(
    canReturn: Boolean,
    onCreate: () -> Unit,
    onJoin: (returning: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Text(
            text = "Wi-Fi対戦",
            modifier = Modifier.semantics { heading() },
            color = WifiSubInk,
            fontSize = 16.sp,
            fontWeight = FontWeight.Bold,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            WifiEntryButton("部屋を作る", WIFI_CREATE_TEST_TAG, onCreate, Modifier.weight(1f))
            WifiEntryButton("部屋に参加する", WIFI_JOIN_TEST_TAG, { onJoin(false) }, Modifier.weight(1f))
        }
        if (canReturn) {
            WifiEntryButton("Wi-Fi対戦に戻る", WIFI_RETURN_TEST_TAG, { onJoin(true) }, Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun WifiEntryButton(text: String, tag: String, onClick: () -> Unit, modifier: Modifier) {
    OutlinedButton(
        onClick = soundEffectClick(onClick = onClick),
        modifier = modifier.heightIn(min = 48.dp).testTag(tag),
        shape = RoundedCornerShape(12.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
        border = BorderStroke(1.dp, Color.Black.copy(alpha = 0.12f)),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.White.copy(alpha = 0.72f),
            contentColor = WifiInk,
        ),
    ) {
        Text(text, fontSize = 14.sp, fontWeight = FontWeight.Black, textAlign = TextAlign.Center)
    }
}

/** Why Wi-Fi play could not begin or go on, until the user has read it. */
@Composable
internal fun WifiNoticeDialog(notice: AndroidWifiNotice, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Wi-Fi対戦", fontWeight = FontWeight.Black) },
        text = { Text(wifiNoticeText(notice)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("閉じる", fontWeight = FontWeight.Black) } },
    )
}

@Composable
internal fun WifiConfirmDialog(
    title: String,
    text: String,
    confirmLabel: String,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title, fontWeight = FontWeight.Black) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = soundEffectClick(onClick = onConfirm)) {
                Text(confirmLabel, fontWeight = FontWeight.Black)
            }
        },
        dismissButton = { TextButton(onClick = soundEffectClick(onClick = onDismiss)) { Text("戻る") } },
    )
}

/** 「部屋に参加する」 and 「Wi-Fi対戦に戻る」: the rooms on this Wi-Fi network, and the host's address to type in (17.2). */
@Composable
internal fun WifiJoinScreen(join: AndroidWifiJoinUiState, viewModel: AndroidGameViewModel) {
    var address by rememberSaveable { mutableStateOf("") }
    // Not while a connection is being made: what it returns with is in use. A question left open closes then.
    var confirmForget by remember(join.connecting) { mutableStateOf(false) }
    BackHandler(onBack = viewModel::closeWifiJoin)
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag(WIFI_JOIN_SCREEN_TEST_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WifiScreenTitle(if (join.returning) "Wi-Fi対戦に戻る" else "部屋に参加する")
        wifiJoinStatusText(join)?.let { WifiStatusText(it) }
        join.failure?.let { WifiStatusText(wifiJoinFailureText(it), Color(0xFF9A2B1C)) }
        join.rooms.forEach { room ->
            // The list changes by itself: a finger on a room stays on that room.
            key(room.key) {
                Button(
                    onClick = soundEffectClick { viewModel.joinWifiRoom(room.key) },
                    enabled = !join.connecting,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp),
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color(0xFF35BC67),
                        contentColor = Color(0xFF102F1B),
                    ),
                ) {
                    Text(wifiFoundRoomLabel(room), fontSize = 16.sp, fontWeight = FontWeight.Black)
                }
            }
        }
        Text(
            text = "一覧に出ないときは、親機に表示された接続先を入力してください。",
            color = WifiSubInk,
            fontSize = 13.sp,
        )
        OutlinedTextField(
            value = address,
            onValueChange = { address = it },
            modifier = Modifier.fillMaxWidth().testTag(WIFI_ADDRESS_FIELD_TEST_TAG),
            label = { Text("接続先") },
            singleLine = true,
            // Every keyboard has the digits, the dot and the colon an address is made of.
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii),
        )
        OutlinedButton(
            onClick = soundEffectClick { viewModel.joinWifiAddress(address) },
            enabled = !join.connecting && !join.offline && address.isNotBlank(),
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
        ) {
            Text("この接続先に参加する", fontWeight = FontWeight.Black)
        }
        if (join.canForget) {
            TextButton(
                onClick = soundEffectClick { confirmForget = true },
                enabled = !join.connecting,
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text("戻るための情報を消す")
            }
        }
        TextButton(onClick = soundEffectClick(onClick = viewModel::closeWifiJoin), modifier = Modifier.heightIn(min = 48.dp)) {
            Text("戻る", fontWeight = FontWeight.Bold)
        }
    }
    if (join.confirmOtherMatch) {
        WifiConfirmDialog(
            title = "別の部屋に参加しますか？",
            text = "参加すると、元の対戦へは戻れなくなります。",
            confirmLabel = "参加する",
            onConfirm = viewModel::confirmWifiOtherMatch,
            onDismiss = viewModel::cancelWifiOtherMatch,
        )
    } else if (confirmForget) {
        WifiConfirmDialog(
            title = "戻るための情報を消しますか？",
            text = "消すと、参加していた部屋・対戦へは戻れなくなります。",
            confirmLabel = "消す",
            onConfirm = {
                confirmForget = false
                viewModel.forgetWifiReturn()
            },
            onDismiss = { confirmForget = false },
        )
    }
}

/** The room before its match starts: the host sets it up, a participant's device shows it (17.3). */
@Composable
internal fun WifiRoomScreen(room: AndroidWifiRoomUiState, viewModel: AndroidGameViewModel) {
    var confirmLeave by remember { mutableStateOf(false) }
    // 「戻る」 leaves or closes the room, after the same question as the button (17.3).
    BackHandler { confirmLeave = true }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .safeDrawingPadding()
            .verticalScroll(rememberScrollState())
            .padding(20.dp)
            .testTag(WIFI_ROOM_TEST_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        WifiScreenTitle("Wi-Fi対戦の部屋")
        if (room.host) {
            WifiHostRoom(room, viewModel)
        } else {
            WifiStatusText(wifiRoomWaitingText(room))
            room.seats.forEach { seat -> WifiSeatSummary(seat, mine = seat.seatIndex == room.mySeat) }
        }
        OutlinedButton(
            onClick = soundEffectClick { confirmLeave = true },
            modifier = Modifier.fillMaxWidth(0.72f).heightIn(min = 48.dp).testTag(WIFI_LEAVE_ROOM_TEST_TAG),
        ) {
            Text(wifiRoomLeaveLabel(room.host), fontWeight = FontWeight.Black)
        }
    }
    if (room.confirmRemoval.isNotEmpty()) {
        WifiConfirmDialog(
            title = "参加者が部屋から外れます",
            text = room.confirmRemoval.joinToString("・") { "P${it + 1}" } + "の参加者が部屋から外れます。変更しますか？",
            confirmLabel = "変更する",
            onConfirm = viewModel::confirmWifiRoomChange,
            onDismiss = viewModel::cancelWifiRoomChange,
        )
    } else if (confirmLeave) {
        WifiConfirmDialog(
            title = if (room.host) "部屋を閉じますか？" else "部屋を出ますか？",
            text = if (room.host) "参加者は部屋から外れます。" else "席は空きます。",
            confirmLabel = wifiRoomLeaveLabel(room.host),
            onConfirm = {
                confirmLeave = false
                viewModel.returnToSetup()
            },
            onDismiss = { confirmLeave = false },
        )
    }
}

@Composable
private fun WifiHostRoom(room: AndroidWifiRoomUiState, viewModel: AndroidGameViewModel) {
    Text(
        text = "部屋番号 ${room.roomNumber.orEmpty()}",
        color = WifiInk,
        fontSize = 26.sp,
        fontWeight = FontWeight.Black,
    )
    WifiStatusText(wifiRoomAddressText(room))
    // 17.8: said where the room is made, because nothing but being on the same Wi-Fi is asked of a participant.
    Text("同じWi-Fiにいる人は、誰でもこの部屋に参加できます。", color = WifiSubInk, fontSize = 13.sp, textAlign = TextAlign.Center)
    WifiSectionLabel("プレイヤー人数")
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        listOf(2, 3, 4).forEach { count ->
            PlayerCountButton(
                count = count,
                selected = room.seats.size == count,
                onClick = soundEffectClick { viewModel.selectWifiPlayerCount(count) },
            )
        }
    }
    WifiSectionLabel("席・モグラ・巣・先手")
    val players = room.seats.map { seat ->
        AndroidSetupPlayerUiState(
            seatIndex = seat.seatIndex,
            playerId = seat.playerId,
            name = seat.name,
            nestPosition = seat.nestPosition,
            isStartPlayer = seat.isStartPlayer,
            isCpu = seat.kind == WifiSeatKind.CPU,
            cpuDifficulty = seat.cpuDifficulty,
        )
    }
    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        room.seats.forEachIndexed { index, seat ->
            // The same choices as on the setup screen. Only the first seat has no kind: it is the host's.
            SetupPlayerRow(
                player = players[index],
                setupPlayers = players,
                onMoleSelected = viewModel::selectWifiMole,
                onNestSelected = viewModel::selectWifiNest,
                onStartSelected = viewModel::selectWifiStartSeat,
                onKindSelected = { chosen, isCpu ->
                    viewModel.selectWifiSeatKind(chosen, if (isCpu) WifiSeatKind.CPU else WifiSeatKind.PARTICIPANT)
                },
                onDifficultySelected = viewModel::selectWifiCpuDifficulty,
                title = wifiSeatTitle(seat, mine = seat.seatIndex == room.mySeat),
                kindLabel = if (seat.kind == WifiSeatKind.HOST) null else ::wifiSeatKindLabel,
                extra = { WifiHostSeatControls(seat, room.seats.lastIndex, viewModel) },
            )
        }
    }
    wifiStartBlockerText(room.startBlocker, room.offline)?.let { WifiStatusText(it) }
    Button(
        onClick = soundEffectClick(onClick = viewModel::startWifiGame),
        enabled = room.startBlocker == null && !room.offline,
        modifier = Modifier.fillMaxWidth(0.72f).heightIn(min = 52.dp).testTag(WIFI_START_TEST_TAG),
        shape = RoundedCornerShape(8.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFF35BC67),
            contentColor = Color(0xFF102F1B),
        ),
    ) {
        Text("対戦を始める", fontSize = 17.sp, fontWeight = FontWeight.Black)
    }
}

/** What only a Wi-Fi room has for a seat: who is in it, its place in the turn order, and taking a participant out. */
@Composable
private fun WifiHostSeatControls(seat: AndroidWifiSeatUiState, lastSeat: Int, viewModel: AndroidGameViewModel) {
    Text(wifiSeatStatusText(seat), color = WifiSubInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
    val index = seat.seatIndex
    // The host keeps the first seat, so only the seats after it change places.
    val forward = index >= 2
    val backward = index in 1 until lastSeat
    val removable = seat.kind == WifiSeatKind.PARTICIPANT && seat.occupied
    if (forward || backward || removable) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (forward) WifiSeatButton(index, "順番を前へ") { viewModel.swapWifiSeats(index - 1, index) }
            if (backward) WifiSeatButton(index, "順番を後ろへ") { viewModel.swapWifiSeats(index, index + 1) }
            if (removable) WifiSeatButton(index, "席から外す") { viewModel.removeWifiParticipant(index) }
        }
    }
}

@Composable
private fun WifiSeatButton(seat: Int, text: String, onClick: () -> Unit) {
    OutlinedButton(
        onClick = soundEffectClick(onClick = onClick),
        // Several seats have the same buttons: a screen reader has to say whose this one is.
        modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = "P${seat + 1}: $text" },
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(2.dp, Color(0xFF9A7A52)),
        colors = ButtonDefaults.outlinedButtonColors(contentColor = WifiInk),
    ) {
        Text(text, fontSize = 13.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun WifiSeatSummary(seat: AndroidWifiSeatUiState, mine: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFFFFF8E8))
            .border(2.dp, if (mine) Color(0xFF158A45) else Color(0xFFD0AD78), RoundedCornerShape(8.dp))
            .padding(8.dp)
            .semantics(mergeDescendants = true) {},
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Image(
            painter = painterResource(playerRes(seat.playerId)),
            contentDescription = null,
            modifier = Modifier.size(40.dp),
        )
        Column {
            Text(wifiSeatTitle(seat, mine), color = WifiInk, fontSize = 15.sp, fontWeight = FontWeight.Black)
            Text(wifiSeatSummaryText(seat), color = WifiSubInk, fontSize = 13.sp, fontWeight = FontWeight.Bold)
        }
    }
}

/**
 * Why play waits (17.6), in front of the dice and the playback and without moving the board. [modifier]
 * leaves the HUD uncovered, so its menu stays in reach; nothing below it is operated meanwhile.
 */
@Composable
internal fun WifiPauseOverlay(play: AndroidWifiPlayUiState, onLeave: () -> Unit, modifier: Modifier = Modifier) {
    DiceRouletteModalLayer(
        // With the playback layers, and after them: in front.
        modifier = modifier.zIndex(1f).testTag(WIFI_PAUSE_TEST_TAG),
        scrim = Color(0x59000000),
    ) {
        Surface(
            // Said when it appears.
            modifier = Modifier.padding(24.dp).semantics { paneTitle = "一時停止中" },
            shape = RoundedCornerShape(12.dp),
            color = Color(0xFFFFFBF0),
            border = BorderStroke(2.dp, Color(0xFFE8AD20)),
        ) {
            Column(
                // Said again when what or whom it waits for changes. A screen reader hears of that from the
                // column, because each line below comes and goes as a whole.
                modifier = Modifier
                    .semantics { liveRegion = LiveRegionMode.Polite }
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("一時停止中", color = WifiInk, fontSize = 18.sp, fontWeight = FontWeight.Black)
                play.pauses.forEach { pause ->
                    key(pause) {
                        Text(wifiPauseText(pause), color = WifiSubInk, fontSize = 14.sp, textAlign = TextAlign.Center)
                    }
                }
                if (AndroidWifiPause.PARTICIPANT_AWAY in play.pauses) {
                    // 17.6 a: the moles whose devices are away, by picture and by name.
                    play.awayPlayerIds.forEach { playerId ->
                        key(playerId) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Image(
                                    painter = painterResource(playerRes(playerId)),
                                    contentDescription = null,
                                    modifier = Modifier.size(36.dp),
                                )
                                Text(
                                    MoguraGameController.playerNameForId(playerId),
                                    color = WifiInk,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                    // What a device whose list does not find the match types in to come back (17.2, 17.6).
                    play.address?.let { Text("接続先 $it", color = WifiInk, fontSize = 14.sp, fontWeight = FontWeight.Bold) }
                }
                OutlinedButton(
                    onClick = soundEffectClick(onClick = onLeave),
                    modifier = Modifier.heightIn(min = 48.dp).testTag(WIFI_PAUSE_LEAVE_TEST_TAG),
                ) {
                    Text(wifiLeaveLabel(play.host), fontWeight = FontWeight.Black)
                }
            }
        }
    }
}

@Composable
private fun WifiScreenTitle(text: String) {
    Text(
        text = text,
        modifier = Modifier.semantics { heading() },
        color = WifiInk,
        fontSize = 24.sp,
        fontWeight = FontWeight.Black,
        textAlign = TextAlign.Center,
    )
}

@Composable
private fun WifiSectionLabel(text: String) {
    Text(text, color = WifiSubInk, fontSize = 16.sp, fontWeight = FontWeight.Bold)
}

/** A line that tells how things stand; a screen reader says it again when it changes. */
@Composable
private fun WifiStatusText(text: String, color: Color = WifiSubInk) {
    Text(
        text = text,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = color,
        fontSize = 14.sp,
        fontWeight = FontWeight.Bold,
        textAlign = TextAlign.Center,
    )
}
