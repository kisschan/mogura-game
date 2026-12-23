package com.moguru.game.android

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moguru.game.model.FoodType
import com.moguru.game.presenter.displayName
import kotlinx.coroutines.delay
import kotlin.coroutines.coroutineContext

/** 回転中の目の切り替え間隔。 */
private const val SPIN_FRAME_MILLIS = 70L

/** タップ後に減速しながら目を送る各フレームの待機時間。 */
private val LANDING_FRAME_MILLIS = listOf(90L, 130L, 190L, 270L, 380L)

/** 着地した出目を見せておく時間。 */
private const val RESULT_PAUSE_MILLIS = 700L

internal const val DICE_ROULETTE_OVERLAY_CONSUMES_BACK_LAYER_INPUT = true

/**
 * 捕獲ダイスのルーレット演出オーバーレイ。
 *
 * 2段階演出: まず見つけたエサカードを公開し（[foodType]・[escapeRolls]）、
 * ボタンでルーレットが回り始める。回転中（[targetFace] が null）にもう一度
 * ボタンを押すと [onTap] で出目を確定させ、減速して [targetFace] に着地し、
 * 出目を見せたあと [onFinished] で捕獲の解決を依頼する。
 *
 * [cpuControlled] の間は操作ボタンを出さない。回転開始（[cpuSpinning]）・出目確定・
 * ダイス不要の解決は呼び出し側が進め、ここは表示と着地後の [onFinished] だけを担当する。
 *
 * [modifier] は覆う範囲を決める。練習とWi-Fi対戦ではHUDのメニューに届くよう、HUDの下だけを覆う。
 * [cpuStatusLabel] は [cpuControlled] の間にボタンの代わりに出す文言。
 */
@Composable
fun DiceRouletteOverlay(
    foodType: FoodType,
    escapeRolls: List<Int>,
    targetFace: Int?,
    onTap: () -> Unit,
    onFinished: () -> Unit,
    cpuControlled: Boolean = false,
    cpuSpinning: Boolean = false,
    modifier: Modifier = Modifier,
    cpuStatusLabel: String = rouletteCpuStatusLabel(),
) {
    var face by remember { mutableIntStateOf(1) }
    var landed by remember { mutableStateOf(false) }
    // カード公開→回転開始は純演出のためローカル state で持つ。
    var humanSpinning by remember { mutableStateOf(false) }
    val spinning = if (cpuControlled) cpuSpinning else humanSpinning
    var finished by remember(targetFace) { mutableStateOf(false) }
    val finish by rememberUpdatedState(onFinished)
    val motionEnabled = gameMotionEnabled()

    // ルーレット中に戻る操作でゲーム状態と表示がずれないよう消費する。
    BackHandler {}

    fun handlePrimaryAction() {
        when {
            cpuControlled || targetFace != null -> Unit
            // 逃走ダイスの無いエサはカード公開からそのまま確定捕獲する。
            !spinning && escapeRolls.isEmpty() -> onFinished()
            !spinning -> humanSpinning = true
            else -> onTap()
        }
    }

    LaunchedEffect(targetFace, spinning, motionEnabled) {
        if (finished) return@LaunchedEffect
        if (targetFace == null) landed = false
        playDiceRoulettePresentation(targetFace, spinning,
            nextFrame = { face = face % 6 + 1 },
            showResult = { face = it; landed = true },
            onFinished = {
                if (!finished) {
                    finished = true
                    finish()
                }
            },
        )
    }

    val autoStatus = cpuStatusLabel.takeIf { cpuControlled }
    DiceRouletteModalLayer(modifier) {
        if (!spinning && targetFace == null) {
            FoodRevealContent(foodType, escapeRolls, autoStatus, onPrimaryAction = ::handlePrimaryAction)
        } else {
            DiceSpinContent(foodType, escapeRolls, face, landed, targetFace, motionEnabled, autoStatus,
                onPrimaryAction = ::handlePrimaryAction)
        }
    }
}

internal suspend fun playDiceRoulettePresentation(
    targetFace: Int?,
    spinning: Boolean,
    nextFrame: () -> Unit,
    showResult: (Int) -> Unit,
    onFinished: () -> Unit,
) {
    val motionEnabled = gameMotionEnabled(coroutineContext)
    if (targetFace == null) {
        if (!motionEnabled) return
        while (spinning) {
            delay(SPIN_FRAME_MILLIS)
            nextFrame()
        }
    } else {
        if (motionEnabled) {
            LANDING_FRAME_MILLIS.forEach { millis ->
                delay(millis)
                nextFrame()
            }
        }
        showResult(targetFace)
        delay(RESULT_PAUSE_MILLIS)
        onFinished()
    }
}

/**
 * 背面入力を遮断しつつ、前面の操作部品には通常のタッチイベントを届ける。
 *
 * 入力を消費する要素を前面コンテンツの親にすると、指の微小な移動イベントまで
 * 子の [Button] から奪ってクリックを取り消してしまうため、背面の兄弟要素に分ける。
 */
@Composable
internal fun DiceRouletteModalLayer(
    modifier: Modifier = Modifier,
    scrim: Color = Color(0xB3000000),
    content: @Composable BoxScope.() -> Unit,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .consumeBackLayerInput()
                .background(scrim),
        )
        content()
    }
}

private fun Modifier.consumeBackLayerInput(): Modifier =
    if (!DICE_ROULETTE_OVERLAY_CONSUMES_BACK_LAYER_INPUT) {
        this
    } else {
        pointerInput(Unit) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                }
            }
        }
    }

/** 公開フェーズ: 見つけたエサカードを大きく見せる。 */
@Composable
private fun FoodRevealContent(
    foodType: FoodType,
    escapeRolls: List<Int>,
    autoStatus: String?,
    onPrimaryAction: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Image(
            painter = painterResource(foodRes(foodType)),
            contentDescription = foodType.displayName(),
            modifier = Modifier.size(180.dp),
        )
        Text(
            text = "${foodType.displayName()} を見つけた！",
            modifier = Modifier.padding(top = 20.dp),
            color = Color.White,
            fontSize = 24.sp,
            fontWeight = FontWeight.Black,
        )
        Text(
            text = escapeRollsLabel(escapeRolls),
            modifier = Modifier.padding(top = 8.dp),
            color = Color(0xFFFFD54F),
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = rouletteRevealStatus(escapeRolls),
            modifier = Modifier.padding(top = 20.dp),
            color = Color.White,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        if (autoStatus != null) {
            CpuRouletteStatus(autoStatus)
        } else {
            DicePrimaryButton(
                text = roulettePrimaryActionLabel(escapeRolls),
                enabled = true,
                onClick = onPrimaryAction,
            )
        }
    }
}

/** 回転・着地フェーズ: 上部にエサ情報を残し、中央でダイスを回す。 */
@Composable
private fun DiceSpinContent(
    foodType: FoodType,
    escapeRolls: List<Int>,
    face: Int,
    landed: Boolean,
    targetFace: Int?,
    motionEnabled: Boolean,
    autoStatus: String?,
    onPrimaryAction: () -> Unit,
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Image(
                painter = painterResource(foodRes(foodType)),
                contentDescription = foodType.displayName(),
                modifier = Modifier.size(64.dp),
            )
            Text(
                text = "${foodType.displayName()}（${escapeRollsLabel(escapeRolls)}）",
                modifier = Modifier.padding(start = 10.dp),
                color = Color.White,
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold,
            )
        }
        Image(
            painter = painterResource(diceRes(face)),
            contentDescription = "ダイスの目 $face",
            modifier = Modifier
                .padding(top = 24.dp)
                .size(180.dp),
        )
        Text(
            text = if (landed) "$targetFace が出た！" else if (motionEnabled) "ダイス回転中" else "出目未確定",
            modifier = Modifier.padding(top = 20.dp),
            color = Color.White,
            fontSize = 22.sp,
            fontWeight = FontWeight.Black,
        )
        if (autoStatus != null) {
            CpuRouletteStatus(autoStatus)
        } else {
            DicePrimaryButton(
                text = if (targetFace == null) rouletteStopActionLabel() else "結果確認中",
                enabled = targetFace == null,
                onClick = onPrimaryAction,
            )
        }
    }
}

internal fun rouletteStopActionLabel(): String = "ダイスを止める"

internal const val DICE_ROULETTE_CPU_STATUS_TEST_TAG = "dice-roulette-cpu-status"

internal fun rouletteCpuStatusLabel(): String = "CPUが自動で進めます"

/** Takes the place of the button, so a capture made by a CPU or at another device offers nothing to tap. */
@Composable
private fun CpuRouletteStatus(label: String) {
    Text(
        text = label,
        modifier = Modifier
            .padding(top = 20.dp)
            .testTag(DICE_ROULETTE_CPU_STATUS_TEST_TAG),
        color = Color(0xFFFFD54F),
        fontSize = 16.sp,
        fontWeight = FontWeight.Black,
    )
}

@Composable
private fun DicePrimaryButton(
    text: String,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .padding(top = 20.dp)
            .widthIn(min = 180.dp)
            .heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color(0xFFFFD54F),
            contentColor = Color(0xFF2E2115),
            disabledContainerColor = Color(0xFF6B6255),
            disabledContentColor = Color.White,
        ),
    ) {
        Text(text, fontSize = 16.sp, fontWeight = FontWeight.Black)
    }
}

private fun escapeRollsLabel(escapeRolls: List<Int>): String =
    if (escapeRolls.isEmpty()) "逃走なし" else "逃走目：${escapeRolls.joinToString("・")}"

private fun diceRes(face: Int): Int = when (face) {
    1 -> R.drawable.dice_1
    2 -> R.drawable.dice_2
    3 -> R.drawable.dice_3
    4 -> R.drawable.dice_4
    5 -> R.drawable.dice_5
    else -> R.drawable.dice_6
}
