package com.hifn.pixelcake.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hifn.pixelcake.ui.theme.Motion
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** 强度量化步长：5% 一格（与原滑块 step 同口径）。 */
internal const val StrengthStep = 0.05f

/** 把任意强度值量化到 5% 网格并钳进 0..1。 */
internal fun quantizeStrength(value: Float): Float =
    ((value / StrengthStep).roundToInt() * StrengthStep).coerceIn(0f, 1f)

/**
 * 触点相对圆心的方位角：0° 在 12 点钟、顺时针增大、值域 [0, 360)。
 * 与圆弧绘制的起始角（-90°）同口径。`atan2(dx, -dy)` 即「从正上方顺时针量」。
 */
internal fun dialAngleDeg(dx: Float, dy: Float): Float {
    val deg = Math.toDegrees(atan2(dx.toDouble(), -dy.toDouble())).toFloat()
    return if (deg < 0f) deg + 360f else deg
}

/**
 * 两方位角之间的最短有向增量，值域 [-180, 180)：顺时针为正。
 * 跨 12 点钟（350° → 10°）得到 +20° 而不是 -340° —— 相对累积不回绕的根基。
 */
internal fun angleDeltaDeg(fromDeg: Float, toDeg: Float): Float =
    ((toDeg - fromDeg + 540f) % 360f) - 180f

/**
 * 强度环的**相对角累积器**（纯逻辑，可单测）：一次拖动一个实例。
 *
 * ## 为什么不用绝对角度
 *
 * 旧实现把触点方位角直接映射成强度（指哪到哪）：手指从环的任意位置落下都会
 * **跳变**到该位置，且在 100% 附近顺时针多滑一点点就跨过 12 点钟从 100 跳到 0。
 * 相对累积只吃**角增量**：落点不决定值、只决定锚点；累积值钳在 0..1 不回绕，
 * 过顶继续顺时针只是顶在 100%，反向立刻回退（钳位丢弃溢出量，无死行程）。
 *
 * ## 圆心死区
 *
 * 半径 < [deadZonePx]（调用方传 24dp）的采样整段忽略且**清锚**：圆心附近方位角
 * 对像素级抖动极度敏感（穿过圆心角度翻转 ~180°），不清锚的话出死区第一帧会
 * 吃进一个假的大增量；清锚后出死区首帧只重新锚定、不改值。
 *
 * 累积量 [rawValue] 不量化（亚步长增量逐帧攒着，慢拖不丢步），对外读数
 * [value] 才量化到 5% 网格。
 */
internal class StrengthDialAccumulator(initialValue: Float) {

    /** 未量化累积值，恒在 0..1。 */
    var rawValue: Float = initialValue.coerceIn(0f, 1f)
        private set

    /** 量化读数（5% 网格）。 */
    val value: Float get() = quantizeStrength(rawValue)

    private var lastAngleDeg: Float? = null

    /** 拖动开始：以落点方位角为锚（落点在死区内则无锚，等出死区首帧再锚）。不改值。 */
    fun begin(dx: Float, dy: Float, deadZonePx: Float) {
        lastAngleDeg = angleOrNull(dx, dy, deadZonePx)
    }

    /**
     * 吃一帧触点偏移，返回更新后的量化值；采样落在死区内返回 null（整帧忽略）。
     * 无锚（刚出死区 / 落点在死区）时本帧只锚定、返回当前值，不产生跳变。
     */
    fun update(dx: Float, dy: Float, deadZonePx: Float): Float? {
        val angle = angleOrNull(dx, dy, deadZonePx)
        if (angle == null) {
            lastAngleDeg = null
            return null
        }
        val last = lastAngleDeg
        lastAngleDeg = angle
        if (last != null) {
            rawValue = (rawValue + angleDeltaDeg(last, angle) / 360f).coerceIn(0f, 1f)
        }
        return value
    }

    private fun angleOrNull(dx: Float, dy: Float, deadZonePx: Float): Float? =
        if (hypot(dx, dy) < deadZonePx) null else dialAngleDeg(dx, dy)
}

/**
 * 强度环（UI 3.0 §F / §03 `.dial`）：96dp 圆环 + 7dp 琥珀弧 + 中心等宽百分比读数。
 *
 * ## 为什么是环而不是滑块
 *
 * 强度是「把整套调法向中性回退多少」的**比例**语义（`EditLerp` 的 amount），不是某个
 * 有量程的物理参数：滑块的两端（0/100%）对它是天然语义（空 / 原样），而环的
 * 「扫过多少弧」与「回退多少」是同一种「占比」直觉 —— 规范把它列为琥珀的第二处合法出现。
 * lerp 引擎（v0.6.x）落地后这里仍是普通滑块，审计（A-P3-7）把它归为「规范主张未落地」；
 * 本控件补齐 UI 侧。
 *
 * ## 手势口径与 [ParamSlider] 一致
 *
 * - 拖动中回调 `onDraggingChange(true)`（上层据此隐掉非参数 UI），松手/取消复位；
 * - 松手才 `onValueChangeFinished`（撤销栈一次拖动只入一条）；
 * - 拖动读数走 [LocalHudReporter]（中央 HUD 46sp 大读数）；
 * - 组合销毁兜底复位 dragging（M3 系手势回调在节点销毁时不发 finished —— 见 ParamSlider）。
 *
 * ## 手感：相对角累积（见 [StrengthDialAccumulator]）
 *
 * 落点不跳变、过顶不回绕、圆心 24dp 内忽略；量化值跨 5% 格时给
 * [HapticFeedbackType.SegmentTick]（与 ParamSlider 零点磁吸同一触感语言），
 * 同格内不重复回调 `onValueChange`（HUD 仍逐帧上报）。
 *
 * ## 无障碍
 *
 * 按可调控件暴露语义：[progressBarRangeInfo]（0..1、5% 步进）+ `setProgress` +
 * 「增加/减少强度」自定义动作（±5%），TalkBack 可直接增减；禁用时标 `disabled`
 * 且不挂动作。语义调整是瞬时动作，立即走 `onValueChangeFinished`（同 ParamSlider 步进钮）。
 *
 * ## 数值步进与回填动画
 *
 * 值按 5% 量化（与原滑块 step 同口径）；非拖动来源的变化（套预设时从 1.0 落到 0.65）
 * 走 420ms ease-out「弧线生长」动画（规范 §05），拖动中用 snap 保证跟手。
 *
 * 禁用态与 ParamSlider 同口径：琥珀弧与中心读数一起降 alpha 到 0.38，
 * 不留「满亮琥珀 + 灰字」这种自相矛盾的组合。
 *
 * @param value 0..1（1 = 预设原样）
 */
@Composable
fun StrengthDial(
    value: Float,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    var dragging by remember { mutableStateOf(false) }
    // ⚠️ 拖动开始要读「当时的」value 作累积起点：手势协程闭包捕获的形参可能是上一帧的
    // （与 ParamSlider 的 valueNow 同一理由）。
    val valueNow = rememberUpdatedState(value)
    val reportHud = LocalHudReporter.current
    val haptic = LocalHapticFeedback.current

    DisposableEffect(Unit) {
        onDispose {
            if (dragging) {
                dragging = false
                onDraggingChange(false)
            }
        }
    }

    val display by animateFloatAsState(
        targetValue = value,
        animationSpec = if (dragging) snap() else tween(420, easing = Motion.easingOut),
        label = "strengthDial"
    )

    val trackColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.30f)
    // 禁用态统一（同 ParamSlider）：弧与读数同档降 alpha，偏离量仍可读、但不再冒充可调。
    val arcColor = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.38f)
    val readoutColor = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.38f)

    // 语义增减 / setProgress 的统一落点：量化后与现值不同才回调 + 立即完成（瞬时动作）。
    fun applySemantic(target: Float): Boolean {
        if (!enabled) return false
        val nv = quantizeStrength(target)
        if (nv != valueNow.value) {
            onValueChange(nv)
            onValueChangeFinished()
        }
        return true
    }

    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Box(contentAlignment = Alignment.Center) {
            Canvas(
                modifier = Modifier
                    .size(96.dp)
                    .semantics {
                        contentDescription = "预设强度 ${"%.0f".format(value * 100)}%，拖动圆环调整"
                        progressBarRangeInfo = ProgressBarRangeInfo(
                            current = value.coerceIn(0f, 1f),
                            range = 0f..1f,
                            // 0..1 按 5% 分格的中间档数（与 Slider 语义的 steps 同口径）
                            steps = 19
                        )
                        if (enabled) {
                            setProgress { target -> applySemantic(target) }
                            customActions = listOf(
                                CustomAccessibilityAction("增加强度") {
                                    // 已到顶则报未处理，TalkBack 不会误以为调成功了
                                    valueNow.value < 1f && applySemantic(valueNow.value + StrengthStep)
                                },
                                CustomAccessibilityAction("减少强度") {
                                    valueNow.value > 0f && applySemantic(valueNow.value - StrengthStep)
                                }
                            )
                        } else {
                            disabled()
                        }
                    }
                    .pointerInput(enabled) {
                        if (!enabled) return@pointerInput
                        // 一次拖动一个累积器；lastEmitted 记上次已回调的量化值，
                        // 同格内不重复回调（触感也只在跨格时给）。
                        var accumulator: StrengthDialAccumulator? = null
                        var lastEmitted: Float? = null
                        val deadZonePx = 24.dp.toPx()
                        fun offsetFromCenter(position: Offset): Offset =
                            // ⚠️ `center` 是 DrawScope 的属性，PointerInputScope 没有 ——
                            // 必须从 `size` 现算（与绘制侧 drawArc 的圆心同一口径）。
                            Offset(position.x - size.width / 2f, position.y - size.height / 2f)
                        detectDragGestures(
                            onDragStart = { offset ->
                                dragging = true
                                onDraggingChange(true)
                                val acc = StrengthDialAccumulator(valueNow.value)
                                val d = offsetFromCenter(offset)
                                acc.begin(d.x, d.y, deadZonePx)
                                accumulator = acc
                                lastEmitted = valueNow.value
                            },
                            onDragEnd = {
                                dragging = false
                                onDraggingChange(false)
                                reportHud(null)
                                accumulator = null
                                onValueChangeFinished()
                            },
                            onDragCancel = {
                                dragging = false
                                onDraggingChange(false)
                                reportHud(null)
                                accumulator = null
                                onValueChangeFinished()
                            }
                        ) { change, _ ->
                            change.consume()
                            val acc = accumulator ?: return@detectDragGestures
                            val d = offsetFromCenter(change.position)
                            // 死区内采样整帧忽略（累积器内部清锚），HUD 也不刷新
                            val nv = acc.update(d.x, d.y, deadZonePx)
                                ?: return@detectDragGestures
                            reportHud(Pair("强度", "%.0f%%".format(nv * 100)))
                            if (nv != lastEmitted) {
                                lastEmitted = nv
                                haptic.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onValueChange(nv)
                            }
                        }
                    }
            ) {
                val stroke = 7.dp.toPx()
                val inset = stroke / 2 + 1.dp.toPx()
                val arcSize = Size(size.width - inset * 2, size.height - inset * 2)
                drawArc(
                    color = trackColor,
                    startAngle = -90f,
                    sweepAngle = 360f,
                    useCenter = false,
                    topLeft = Offset(inset, inset),
                    size = arcSize,
                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                )
                if (display > 0.001f) {
                    drawArc(
                        color = arcColor,
                        startAngle = -90f,
                        sweepAngle = 360f * display.coerceIn(0f, 1f),
                        useCenter = false,
                        topLeft = Offset(inset, inset),
                        size = arcSize,
                        style = Stroke(width = stroke, cap = StrokeCap.Round)
                    )
                }
            }
            Text(
                text = "%.0f%%".format(display * 100),
                // 规范 `.dial .v`：19% 数值、等宽（审计 A-P3-7 的规范值）
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontFamily = FontFamily.Monospace,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.Light,
                    fontFeatureSettings = "tnum"
                ),
                color = readoutColor
            )
        }
    }
}
