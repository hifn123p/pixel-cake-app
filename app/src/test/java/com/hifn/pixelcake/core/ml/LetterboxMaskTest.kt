package com.hifn.pixelcake.core.ml

import com.hifn.pixelcake.core.edit.ObjectScope

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 分割 letterbox 蒙版映射单测（批次B，审计 02 P1-2）。
 *
 * 旧口径把 3:2 图拉伸成 256²，蒙版几何被压扁；新口径 letterbox 补边，
 * 概率网格的有效内容只占居中矩形，采样必须经 [LetterboxTransform] 换算
 * 回原图坐标。这里钉住三件事：
 * 1. 内容区内的皮肤块落在原图正确位置（横幅/竖幅）；
 * 2. 补边区不被采样成画面内容；
 * 3. ObjectMasks 的点选（scopeAt）与覆盖判定（coveredScopes）同口径。
 */
class LetterboxMaskTest {

    private val side = 256

    /** 在 letterbox 内容矩形的指定归一化子矩形内填 face-skin 概率 1。 */
    private fun probsWithSkin(
        lb: LetterboxTransform,
        u0: Float, v0: Float, u1: Float, v1: Float
    ): FloatArray {
        val p = FloatArray(side * side * SkinMaskPostProcess.CLASSES)
        // 补边区填背景（模型对黑边的大概率输出）
        for (i in 0 until side * side) {
            p[i * SkinMaskPostProcess.CLASSES + SkinMaskPostProcess.CLASS_BACKGROUND] = 1f
        }
        val x0 = lb.offsetX + (u0 * lb.scaledW).toInt()
        val x1 = lb.offsetX + (u1 * lb.scaledW).toInt()
        val y0 = lb.offsetY + (v0 * lb.scaledH).toInt()
        val y1 = lb.offsetY + (v1 * lb.scaledH).toInt()
        for (y in y0 until y1) {
            for (x in x0 until x1) {
                val base = (y * side + x) * SkinMaskPostProcess.CLASSES
                p[base + SkinMaskPostProcess.CLASS_BACKGROUND] = 0f
                p[base + SkinMaskPostProcess.CLASS_FACE_SKIN] = 1f
            }
        }
        return p
    }

    @Test
    fun landscapeSkinBlockMapsToOriginalCoordinates() {
        // 3:2 横幅 → 内容 256×171 居中，上下补边
        val lb = LetterboxTransform(3000, 2000, side, side)
        assertTrue(lb.isPadded)
        assertEquals(256, lb.scaledW)
        // 皮肤块在画面右上四分之一
        val mask = MlSkinMask.fromProbs(
            probsWithSkin(lb, 0.5f, 0f, 1f, 0.5f), side, 3000, 2000,
            smooth = false, letterbox = lb
        )
        assertEquals(1f, mask.sample(2250, 500), 0.01f)   // 右上：块内
        assertEquals(0f, mask.sample(750, 500), 0.01f)    // 左上：块外
        assertEquals(0f, mask.sample(2250, 1500), 0.01f)  // 右下：块外
        // 画面顶部边缘不应采到补边的背景/皮肤混杂值
        assertEquals(1f, mask.sample(2250, 0), 0.05f)
        assertEquals(0f, mask.sample(750, 0), 0.05f)
    }

    @Test
    fun portraitSkinBlockMapsToOriginalCoordinates() {
        // 2:3 竖幅 → 内容 171×256 居中，左右补边
        val lb = LetterboxTransform(2000, 3000, side, side)
        assertEquals(256, lb.scaledH)
        val mask = MlSkinMask.fromProbs(
            probsWithSkin(lb, 0f, 0.5f, 0.5f, 1f), side, 2000, 3000,
            smooth = false, letterbox = lb
        )
        assertEquals(1f, mask.sample(500, 2250), 0.01f)   // 左下：块内
        assertEquals(0f, mask.sample(1500, 2250), 0.01f)  // 右下：块外
        assertEquals(0f, mask.sample(500, 750), 0.01f)    // 左上：块外
        assertEquals(1f, mask.sample(0, 2250), 0.05f)     // 左边缘不采补边
    }

    @Test
    fun resampleKeepsLetterboxMapping() {
        val lb = LetterboxTransform(3000, 2000, side, side)
        val mask = MlSkinMask.fromProbs(
            probsWithSkin(lb, 0.5f, 0f, 1f, 0.5f), side, 1024, 683,
            smooth = false, letterbox = lb
        ).resampleTo(7008, 4672)
        assertEquals(1f, mask.sample(5256, 1168), 0.01f)
        assertEquals(0f, mask.sample(1752, 1168), 0.01f)
    }

    @Test
    fun gridMappingRoundTripsContentCorners() {
        val lb = LetterboxTransform(3000, 2000, side, side)
        // 归一化 (0,0)/(1,1) 钳到内容矩形角部像素中心，不落进补边
        assertEquals(lb.offsetX.toFloat(), lb.gridX(0f), 1e-6f)
        assertEquals(lb.offsetY.toFloat(), lb.gridY(0f), 1e-6f)
        assertEquals((lb.offsetX + lb.scaledW - 1).toFloat(), lb.gridX(1f), 1e-6f)
        assertEquals((lb.offsetY + lb.scaledH - 1).toFloat(), lb.gridY(1f), 1e-6f)
        // 内容区内部与旧口径一致：u*scaledW+offsetX-0.5
        assertEquals(lb.offsetX + 0.5f * lb.scaledW - 0.5f, lb.gridX(0.5f), 1e-6f)
        // 方形图无补边：退化为旧口径 u*side-0.5（内部点）
        val square = LetterboxTransform(1000, 1000, side, side)
        assertEquals(0.25f * side - 0.5f, square.gridX(0.25f), 1e-6f)
    }

    @Test
    fun objectScopeAtUsesLetterboxCoordinates() {
        val lb = LetterboxTransform(3000, 2000, side, side)
        val masks = ObjectMasks.fromProbs(
            probsWithSkin(lb, 0.5f, 0f, 1f, 0.5f), side, 3000, 2000, lb
        )
        assertEquals(ObjectScope.FaceSkin, masks.scopeAt(0.75f, 0.25f))
        assertEquals(ObjectScope.Background, masks.scopeAt(0.25f, 0.25f))
        assertEquals(ObjectScope.Background, masks.scopeAt(0.75f, 0.75f))
    }

    @Test
    fun coveredScopesIgnoresPadding() {
        // 内容区全是皮肤、补边全是背景：背景不应因补边被判为「有覆盖」
        val lb = LetterboxTransform(3000, 2000, side, side)
        val masks = ObjectMasks.fromProbs(
            probsWithSkin(lb, 0f, 0f, 1f, 1f), side, 3000, 2000, lb
        )
        val covered = masks.coveredScopes()
        assertTrue(ObjectScope.FaceSkin in covered)
        assertTrue(ObjectScope.Background !in covered)
    }
}
