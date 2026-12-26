package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.ml.FaceLandmarks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批次 H 轻妆：唇像素门、变换方向、强度 0 恒等、无关键点不执行。 */
class LightMakeupTest {

    private fun channel(p: Int, shift: Int) = (p shr shift) and 0xff

    @Test
    fun lipPixelGateRejectsTeethAndShadow() {
        assertTrue(LightMakeup.isLipPixel(170, 80, 90))
        // 牙齿：低饱和黄白，红不主导
        assertFalse(LightMakeup.isLipPixel(225, 215, 195))
        // 口腔阴影：太暗
        assertFalse(LightMakeup.isLipPixel(45, 20, 25))
        // 皮肤：红主导不足（G 与 R 太接近）
        assertFalse(LightMakeup.isLipPixel(210, 200, 180))
    }

    @Test
    fun lipTransformEnhancesRedness() {
        val out = LightMakeup.lipTransform(150, 90, 95, 1f)
        // 向目标唇色推：R 上升、G 下降，红绿差拉大
        assertTrue(channel(out, 16) > 150)
        assertTrue(channel(out, 8) < 90)
        assertEquals(
            (150 shl 16) or (90 shl 8) or 95,
            LightMakeup.lipTransform(150, 90, 95, 0f)
        )
    }

    @Test
    fun blushTransformAddsPinkAndLifts() {
        val out = LightMakeup.blushTransform(200, 160, 140, 1f)
        assertTrue(channel(out, 16) >= 200)
        // 粉色叠加：B 通道被抬（去黄气色）
        assertTrue(channel(out, 0) > 140)
        assertEquals(
            (200 shl 16) or (160 shl 8) or 140,
            LightMakeup.blushTransform(200, 160, 140, 0f)
        )
        // 满强度也封顶：单通道变化不超过 alpha 上限量级
        assertTrue(channel(out, 0) - 140 <= 40)
    }

    @Test
    fun applyWithoutLandmarksIsIdentity() {
        val px = IntArray(100 * 100) { 0xffc86464.toInt() }
        val before = px.copyOf()
        LightMakeup.apply(
            px, 100, 100,
            BeautyParams(lipColor = 1f, cheekBlush = 1f),
            faces = emptyList()
        )
        assertTrue(before.contentEquals(px))
    }

    @Test
    fun applyZeroStrengthIdentity() {
        val pts = MutableList(FaceLandmarks.POINT_COUNT) { 0.5f to 0.5f }
        val face = FaceLandmarks(pts, 0.99f)
        val px = IntArray(100 * 100) { 0xffc86464.toInt() }
        val before = px.copyOf()
        LightMakeup.apply(px, 100, 100, BeautyParams(), listOf(face))
        assertTrue(before.contentEquals(px))
    }
}
