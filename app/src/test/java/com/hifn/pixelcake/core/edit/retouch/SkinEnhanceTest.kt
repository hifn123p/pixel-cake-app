package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.FullMask
import com.hifn.pixelcake.core.edit.NormalizedStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批次 E：美白提亮 / 自动祛痘的参数计算与护栏（纯逻辑）。 */
class SkinEnhanceTest {

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xff shl 24) or (r shl 16) or (g shl 8) or b

    private fun channels(p: Int): Triple<Int, Int, Int> =
        Triple((p shr 16) and 0xff, (p shr 8) and 0xff, p and 0xff)

    // ——— 美白 ———

    @Test
    fun brightenIdentityAtZeroK() {
        val rgb = SkinBrighten.transform(200, 160, 130, 0f)
        assertEquals(Triple(200, 160, 130), channels(rgb))
    }

    @Test
    fun brightenLiftsAndProtectsHighlights() {
        val dark = channels(SkinBrighten.transform(120, 90, 70, 1f))
        val bright = channels(SkinBrighten.transform(248, 240, 232, 1f))
        assertTrue(dark.first > 120 && dark.second > 90 && dark.third > 70)
        // 高光保护：已很亮的像素提升量远小于暗像素，且不溢出
        assertTrue(bright.first - 248 < dark.first - 120)
        assertTrue(bright.first <= 255)
    }

    @Test
    fun brightenDeYellows() {
        // 明显偏黄：(220+190)/2 - 120 = 85 黄度
        val out = channels(SkinBrighten.transform(220, 190, 120, 1f))
        val yellowBefore = (220 + 190) / 2 - 120
        val yellowAfter = (out.first + out.second) / 2 - out.third
        assertTrue(yellowAfter < yellowBefore)
        assertTrue(out.third > 120)
    }

    @Test
    fun brightenApplyRespectsMaskAndNull() {
        val px = IntArray(16) { argb(150, 110, 90) }
        val orig = px.copyOf()
        SkinBrighten.apply(px, 4, 4, 1f, null)
        assertTrue(px.contentEquals(orig))
        SkinBrighten.apply(px, 4, 4, 0f, FullMask)
        assertTrue(px.contentEquals(orig))
        SkinBrighten.apply(px, 4, 4, 1f, FullMask)
        assertTrue(channels(px[0]).first > 150)
    }

    // ——— 祛痘 ———

    @Test
    fun blemishThresholdAndBlendMath() {
        assertEquals(28f, AutoBlemish.thresholdFor(0f), 1e-6f)
        assertEquals(10f, AutoBlemish.thresholdFor(1f), 1e-6f)
        // 分数未超阈值不填充；超得越多混得越多；封顶 MAX_BLEND
        assertEquals(0f, AutoBlemish.blendFor(5f, 1f, 1f), 1e-6f)
        assertTrue(AutoBlemish.blendFor(30f, 1f, 1f) > 0f)
        assertTrue(AutoBlemish.blendFor(200f, 1f, 1f) <= AutoBlemish.MAX_BLEND)
        // 半径分辨率无关口径
        assertEquals(2, AutoBlemish.radiusPxFor(100))
        assertTrue(AutoBlemish.radiusPxFor(4000) in 2..32)
    }

    @Test
    fun residualScoreDetectsDarkRedSpot() {
        // 瑕疵像素比低频更暗更红 ⇒ 正分数；高光像素 ⇒ 负分数
        val spot = AutoBlemish.residualScore(150, 80, 70, 200, 160, 130)
        val highlight = AutoBlemish.residualScore(240, 220, 200, 200, 160, 130)
        assertTrue(spot > AutoBlemish.thresholdFor(0.5f))
        assertTrue(highlight < 0f)
    }

    private fun skinWithSpot(): IntArray {
        val w = 64
        val h = 64
        val px = IntArray(w * h) { argb(200, 160, 130) }
        for (y in 30..34) for (x in 30..34) px[y * w + x] = argb(150, 80, 70)
        return px
    }

    @Test
    fun blemishFillsSpotTowardSkin() {
        val px = skinWithSpot()
        val center = 32 * 64 + 32
        val before = channels(px[center])
        AutoBlemish.apply(px, 64, 64, 1f, FullMask, radiusPx = 6)
        val after = channels(px[center])
        // 向周围肤色填充：三通道都朝 (200,160,130) 靠
        assertTrue(after.first > before.first)
        assertTrue(after.second > before.second)
        assertTrue(after.third > before.third)
        // 远离瑕疵的平坦皮肤不动
        assertEquals(Triple(200, 160, 130), channels(px[0]))
    }

    @Test
    fun blemishExclusionPreservesSpot() {
        val px = skinWithSpot()
        val center = 32 * 64 + 32
        AutoBlemish.apply(
            px, 64, 64, 1f, FullMask, radiusPx = 6,
            exclusions = listOf(NormalizedStroke(0.5f, 0.5f, 0.2f))
        )
        assertEquals(Triple(150, 80, 70), channels(px[center]))
    }

    @Test
    fun blemishApplyRespectsMaskNullAndZeroStrength() {
        val px = skinWithSpot()
        val orig = px.copyOf()
        AutoBlemish.apply(px, 64, 64, 1f, null, radiusPx = 6)
        assertTrue(px.contentEquals(orig))
        AutoBlemish.apply(px, 64, 64, 0f, FullMask, radiusPx = 6)
        assertTrue(px.contentEquals(orig))
    }
}
