package com.hifn.pixelcake.ui.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/**
 * 强度环相对角累积（[StrengthDialAccumulator]）的纯逻辑钉子。
 *
 * 旧绝对角度实现的两处手感病 —— 落点跳变、过顶 100→0 回绕 —— 都必须被
 * 数字钉死不许复发；死区与亚步长累积同理。
 */
class StrengthDialTest {

    /** 死区半径（px 口径的任意值，逻辑与 dp 换算无关）。 */
    private val deadZone = 24f

    /** 半径 100 处、方位角 [deg]（0 = 12 点钟、顺时针）的触点偏移。 */
    private fun at(deg: Double, radius: Double = 100.0): Pair<Float, Float> {
        val rad = Math.toRadians(deg)
        return (radius * sin(rad)).toFloat() to (-radius * cos(rad)).toFloat()
    }

    private fun StrengthDialAccumulator.beginAt(deg: Double) {
        val (dx, dy) = at(deg)
        begin(dx, dy, deadZone)
    }

    private fun StrengthDialAccumulator.moveTo(deg: Double): Float? {
        val (dx, dy) = at(deg)
        return update(dx, dy, deadZone)
    }

    @Test
    fun dialAngleDeg_topIsZero_clockwise() {
        assertEquals(0f, dialAngleDeg(0f, -1f), 1e-4f)
        assertEquals(90f, dialAngleDeg(1f, 0f), 1e-4f)
        assertEquals(180f, dialAngleDeg(0f, 1f), 1e-4f)
        assertEquals(270f, dialAngleDeg(-1f, 0f), 1e-4f)
    }

    @Test
    fun angleDeltaDeg_crossingTopIsShortWay() {
        // 跨 12 点钟：350° → 10° 是顺时针 +20°，不是 -340°
        assertEquals(20f, angleDeltaDeg(350f, 10f), 1e-4f)
        assertEquals(-20f, angleDeltaDeg(10f, 350f), 1e-4f)
        assertEquals(0f, angleDeltaDeg(123f, 123f), 1e-4f)
    }

    @Test
    fun quantizeStrength_snapsToFivePercentGridAndClamps() {
        assertEquals(0f, quantizeStrength(0f), 1e-6f)
        assertEquals(0.65f, quantizeStrength(0.66f), 1e-6f)
        assertEquals(0.70f, quantizeStrength(0.68f), 1e-6f)
        assertEquals(1f, quantizeStrength(1.4f), 1e-6f)
        assertEquals(0f, quantizeStrength(-0.3f), 1e-6f)
    }

    @Test
    fun relativeDrag_landingPointDoesNotJump() {
        // 当前 65%，手指落在环的 270° 处（绝对映射会跳到 75%）：只锚定、不改值
        val acc = StrengthDialAccumulator(0.65f)
        acc.beginAt(270.0)
        assertEquals(0.65f, acc.moveTo(270.0)!!, 1e-6f)
        // 顺时针转 36° = +10% ⇒ 75%
        assertEquals(0.75f, acc.moveTo(306.0)!!, 1e-6f)
    }

    @Test
    fun clampAtTop_crossingTwelveOClockDoesNotWrapToZero() {
        // 95% 起、落点在 350°，顺时针转过 12 点钟到 30°（+40° ≈ +11%）：
        // 钳在 100%，绝不回绕成 ~5%
        val acc = StrengthDialAccumulator(0.95f)
        acc.beginAt(350.0)
        assertEquals(1f, acc.moveTo(30.0)!!, 1e-6f)
        // 继续顺时针仍顶在 100%
        assertEquals(1f, acc.moveTo(90.0)!!, 1e-6f)
    }

    @Test
    fun clampAtBottom_counterClockwiseDoesNotWrapToHundred() {
        val acc = StrengthDialAccumulator(0.05f)
        acc.beginAt(10.0)
        assertEquals(0f, acc.moveTo(330.0)!!, 1e-6f)
        assertEquals(0f, acc.moveTo(270.0)!!, 1e-6f)
    }

    @Test
    fun reverseAfterClamp_respondsImmediatelyNoDeadTravel() {
        // 溢出量被钳位丢弃：顶到 100% 后反向转 18°（5%）立刻回到 95%，
        // 不需要先把多转的角度「还」回去
        val acc = StrengthDialAccumulator(0.95f)
        acc.beginAt(350.0)
        acc.moveTo(90.0) // +100°，远超到顶所需
        assertEquals(1f, acc.value, 1e-6f)
        assertEquals(0.95f, acc.moveTo(72.0)!!, 1e-6f)
    }

    @Test
    fun deadZone_samplesIgnoredAndReanchorWithoutJump() {
        val acc = StrengthDialAccumulator(0.50f)
        acc.beginAt(0.0)
        assertEquals(0.60f, acc.moveTo(36.0)!!, 1e-6f)
        // 手指滑进圆心 24px 内：整帧忽略
        assertNull(acc.update(3f, -4f, deadZone))
        assertNull(acc.update(0f, 0f, deadZone))
        // 从圆心另一侧（180°）出来：首帧只重新锚定，不吃穿心翻转的假增量
        assertEquals(0.60f, acc.moveTo(180.0)!!, 1e-6f)
        // 锚定后正常累积
        assertEquals(0.70f, acc.moveTo(216.0)!!, 1e-6f)
    }

    @Test
    fun deadZone_boundaryExactlyAtRadiusIsAccepted() {
        val acc = StrengthDialAccumulator(0.50f)
        acc.beginAt(0.0)
        // 半径恰 = 死区半径不算「内」，正常吃增量（90° = +25%）
        assertEquals(0.75f, acc.update(deadZone, 0f, deadZone)!!, 1e-6f)
    }

    @Test
    fun beginInsideDeadZone_firstOutsideSampleOnlyAnchors() {
        val acc = StrengthDialAccumulator(0.50f)
        acc.begin(1f, 1f, deadZone)
        assertEquals(0.50f, acc.moveTo(180.0)!!, 1e-6f)
        assertEquals(0.55f, acc.moveTo(198.0)!!, 1e-6f)
    }

    @Test
    fun subStepDeltas_accumulateAcrossSamples() {
        // 每帧只转 3°（< 5% 格对应的 18°）：原始累积不量化，慢拖最终跨格，
        // 不会因为逐帧量化把增量吞掉
        val acc = StrengthDialAccumulator(0.50f)
        acc.beginAt(0.0)
        var deg = 0.0
        repeat(6) {
            deg += 3.0
            acc.moveTo(deg)
        }
        // 共 +18° = +5% ⇒ 55%
        assertEquals(0.55f, acc.value, 1e-6f)
    }

    @Test
    fun fullCircleClockwise_clampsAtHundred() {
        val acc = StrengthDialAccumulator(0.50f)
        acc.beginAt(0.0)
        var deg = 0.0
        repeat(36) {
            deg += 10.0
            acc.moveTo(deg % 360.0)
        }
        assertEquals(1f, acc.value, 1e-6f)
    }

    @Test
    fun initialValue_clampedIntoRange() {
        assertEquals(1f, StrengthDialAccumulator(1.5f).value, 1e-6f)
        assertEquals(0f, StrengthDialAccumulator(-0.5f).value, 1e-6f)
    }
}
