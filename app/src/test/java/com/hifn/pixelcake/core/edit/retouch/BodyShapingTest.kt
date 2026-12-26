package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.edit.RetouchMask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 批次 H：轮廓瘦腰/瘦臂位移、拉腿背景保护降级、轻妆纯逻辑。 */
class BodyShapingTest {

    /** 矩形人物蒙版：x∈[30,70)、y∈[10,190) 的 100×200 图。 */
    private class RectMask : RetouchMask {
        override fun sample(px: Int, py: Int): Float =
            if (px in 30 until 70 && py in 10 until 190) 1f else 0f
        override fun resampleTo(w: Int, h: Int): RetouchMask = this
    }

    private fun contour(): BodyShaping.Contour =
        BodyShaping.analyze(RectMask(), 100, 200)!!

    @Test
    fun analyzeFindsPersonBounds() {
        val c = contour()
        assertEquals(30f, c.left, 1f)
        assertEquals(10f, c.top, 1f)
        assertTrue(c.width in 38f..41f)
        assertTrue(c.height in 175f..182f)
    }

    @Test
    fun analyzeRejectsEmptyMask() {
        val empty = object : RetouchMask {
            override fun sample(px: Int, py: Int) = 0f
            override fun resampleTo(w: Int, h: Int): RetouchMask = this
        }
        assertNull(BodyShaping.analyze(empty, 100, 200))
    }

    @Test
    fun waistDisplacementPullsContourInward() {
        val c = contour()
        val waistY = c.top + c.height * 0.54f
        // 左轮廓处：后向映射采更左（偏移负）；右轮廓处采更右（偏移正）
        val leftDx = BodyShaping.slimDisplacementX(c.left + 1f, waistY, c, 1f, 0f)
        val rightDx = BodyShaping.slimDisplacementX(c.right - 1f, waistY, c, 1f, 0f)
        assertTrue(leftDx < 0f)
        assertTrue(rightDx > 0f)
        // 位移封顶：半宽约 20 × MAX_WAIST 0.10 = 2px 量级
        assertTrue(abs(leftDx) <= 20f * BodyShaping.MAX_WAIST + 0.5f)
        // 中线附近基本不动
        val centerDx = BodyShaping.slimDisplacementX(50f, waistY, c, 1f, 0f)
        assertTrue(abs(centerDx) < abs(leftDx))
        // 头部（带外）权重远小于腰带
        val headDx = BodyShaping.slimDisplacementX(
            c.left + 1f, c.top + c.height * 0.05f, c, 1f, 0f
        )
        assertTrue(abs(headDx) < abs(leftDx) * 0.2f)
    }

    @Test
    fun armDisplacementInUpperBand() {
        val c = contour()
        val armY = c.top + c.height * 0.32f
        val dx = BodyShaping.slimDisplacementX(c.left + 1f, armY, c, 0f, 1f)
        assertTrue(dx < 0f)
        assertTrue(abs(dx) <= 20f * BodyShaping.MAX_ARM + 0.5f)
    }

    @Test
    fun legStretchDegradesOnComplexBackground() {
        // 复杂度超门槛 → 0（降级）；平坦背景 → 满量×衰减
        assertEquals(
            0f,
            BodyShaping.legStretchFactor(1f, BodyShaping.BG_COMPLEXITY_LIMIT + 0.01f),
            0f
        )
        val flat = BodyShaping.legStretchFactor(1f, 0f)
        assertEquals(BodyShaping.MAX_LEG_STRETCH, flat, 1e-6f)
        val mid = BodyShaping.legStretchFactor(
            1f, BodyShaping.BG_COMPLEXITY_LIMIT * 0.5f
        )
        assertTrue(mid in 0f..flat)
        assertEquals(0f, BodyShaping.legStretchFactor(0f, 0f), 0f)
    }

    @Test
    fun backgroundComplexityDetectsStripes() {
        val w = 100
        val h = 200
        val c = contour()
        // 平坦背景
        val flat = IntArray(w * h) { 0xff808080.toInt() }
        val flatComplexity = BodyShaping.backgroundComplexity(
            flat, w, h, RectMask(), c
        )
        assertEquals(0f, flatComplexity, 1e-6f)
        // 黑白条纹背景（栏杆/砖墙类直线纹理）
        val striped = IntArray(w * h) { i ->
            if ((i % w) / 4 % 2 == 0) 0xff000000.toInt() else 0xffffffff.toInt()
        }
        val stripeComplexity = BodyShaping.backgroundComplexity(
            striped, w, h, RectMask(), c
        )
        assertTrue(stripeComplexity > BodyShaping.BG_COMPLEXITY_LIMIT)
    }

    @Test
    fun applyLegStretchDegradesWithNoteOnStripes() {
        val w = 100
        val h = 200
        val px = IntArray(w * h) { i ->
            if ((i % w) / 4 % 2 == 0) 0xff000000.toInt() else 0xffffffff.toInt()
        }
        val before = px.copyOf()
        val note = BodyShaping.apply(
            px, w, h, BeautyParams(legStretch = 1f), RectMask(), contour()
        )
        assertTrue(note.contains("拉腿未生效"))
        // 降级 = 逐像素不变
        assertTrue(before.contentEquals(px))
    }

    @Test
    fun applyWaistChangesContourPixelsOnly() {
        val w = 100
        val h = 200
        // 横向渐变：位移采样会改变轮廓附近像素，远处背景不变
        val px = IntArray(w * h) { i ->
            val x = i % w
            (0xff shl 24) or (x * 2 shl 16) or (100 shl 8) or 100
        }
        val before = px.copyOf()
        val note = BodyShaping.apply(
            px, w, h, BeautyParams(waistSlender = 1f), RectMask(), contour()
        )
        assertEquals("", note)
        val waistY = (10 + 180 * 0.54f).toInt()
        assertTrue(px[waistY * w + 31] != before[waistY * w + 31])
        // 远离人物的背景列不变
        assertEquals(before[waistY * w + 2], px[waistY * w + 2])
        assertEquals(before[waistY * w + 97], px[waistY * w + 97])
    }

    @Test
    fun applyZeroStrengthIdentity() {
        val w = 100
        val h = 200
        val px = IntArray(w * h) { 0xff336699.toInt() }
        val before = px.copyOf()
        val note = BodyShaping.apply(px, w, h, BeautyParams(), RectMask(), contour())
        assertEquals("", note)
        assertTrue(before.contentEquals(px))
        assertNotNull(contour())
    }
}
