package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.edit.FullMask
import com.hifn.pixelcake.core.ml.FaceLandmarks
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批次 F 算子单测：眼部/牙齿单像素变换与门限、强度 0 恒等、无关键点不执行、
 * 逐脸应用、五官修形位移量与上限、Beauty 逐脸锚点归属。
 */
class FaceDetailTest {

    private fun syntheticFace(cx: Float = 0.5f, scale: Float = 1f): FaceLandmarks {
        val pts = MutableList(FaceLandmarks.POINT_COUNT) { cx to 0.5f }
        fun set(i: Int, du: Float, v: Float) { pts[i] = (cx + du * scale) to v }
        set(FaceLandmarks.IDX_CHEEK_LEFT, -0.20f, 0.45f)
        set(FaceLandmarks.IDX_CHEEK_RIGHT, 0.20f, 0.45f)
        set(FaceLandmarks.IDX_FOREHEAD, 0f, 0.20f)
        set(FaceLandmarks.IDX_CHIN, 0f, 0.80f)
        set(FaceLandmarks.IDX_NOSE_TIP, 0f, 0.55f)
        set(FaceLandmarks.IDX_NOSE_WING_LEFT, -0.06f, 0.56f)
        set(FaceLandmarks.IDX_NOSE_WING_RIGHT, 0.06f, 0.56f)
        set(FaceLandmarks.IDX_EYE_LEFT_OUTER, -0.14f, 0.40f)
        set(FaceLandmarks.IDX_EYE_LEFT_INNER, -0.04f, 0.40f)
        set(FaceLandmarks.IDX_IRIS_LEFT_CENTER, -0.09f, 0.40f)
        set(469, -0.065f, 0.40f); set(470, -0.09f, 0.375f)
        set(471, -0.115f, 0.40f); set(472, -0.09f, 0.425f)
        set(FaceLandmarks.IDX_EYE_RIGHT_INNER, 0.04f, 0.40f)
        set(FaceLandmarks.IDX_EYE_RIGHT_OUTER, 0.14f, 0.40f)
        set(FaceLandmarks.IDX_IRIS_RIGHT_CENTER, 0.09f, 0.40f)
        set(474, 0.115f, 0.40f); set(475, 0.09f, 0.375f)
        set(476, 0.065f, 0.40f); set(477, 0.09f, 0.425f)
        // 下颌线：两侧点
        val jawDu = listOf(
            -0.19f, -0.18f, -0.16f, -0.14f, -0.11f, -0.07f, -0.03f, 0f,
            0.03f, 0.07f, 0.11f, 0.14f, 0.16f, 0.18f, 0.19f
        )
        FaceLandmarks.JAWLINE.forEachIndexed { k, idx -> set(idx, jawDu[k], 0.72f) }
        FaceLandmarks.INNER_LIP.forEachIndexed { k, idx ->
            val t = k / 20f * 4f
            val du = when {
                t < 1f -> -0.08f + 0.16f * t
                t < 2f -> 0.08f
                t < 3f -> 0.08f - 0.16f * (t - 2f)
                else -> -0.08f
            }
            val v = when {
                t < 1f -> 0.66f
                t < 2f -> 0.66f + 0.06f * (t - 1f)
                t < 3f -> 0.72f
                else -> 0.72f - 0.06f * (t - 3f)
            }
            set(idx, du, v)
        }
        return FaceLandmarks(pts, 0.99f)
    }

    private fun argb(r: Int, g: Int, b: Int): Int =
        (0xff shl 24) or (r shl 16) or (g shl 8) or b

    // ———— 单像素变换 ————

    @Test
    fun transformsIdentityAtZeroStrength() {
        assertEquals((100 shl 16) or (80 shl 8) or 60, FaceDetail.underEyeTransform(100, 80, 60, 0f))
        assertEquals((100 shl 16) or (80 shl 8) or 60, FaceDetail.irisTransform(100, 80, 60, 0f))
        assertEquals((200 shl 16) or (190 shl 8) or 150, FaceDetail.teethTransform(200, 190, 150, 0f))
        assertEquals(0f, FaceDetail.feather(1f), 1e-6f)
        assertEquals(0f, FaceDetail.feather(1.5f), 1e-6f)
        assertEquals(1f, FaceDetail.feather(0f), 1e-6f)
    }

    @Test
    fun underEyeBrightensAndDesaturates() {
        // 青紫黑眼圈 (90,70,110)：提亮且饱和度下降
        val out = FaceDetail.underEyeTransform(90, 70, 110, 1f)
        val r = (out shr 16) and 0xff
        val g = (out shr 8) and 0xff
        val b = out and 0xff
        assertTrue("提亮", r > 90 && g > 70 && b > 110)
        val satBefore = (110 - 70).toFloat() / 110
        val satAfter = (maxOf(r, g, b) - minOf(r, g, b)).toFloat() / maxOf(r, g, b)
        assertTrue("降饱和 $satAfter < $satBefore", satAfter < satBefore)
    }

    @Test
    fun irisContrastAndLift() {
        // 深色虹膜像素被压暗（对比）、亮部被提亮 —— 对比拉开
        val dark = FaceDetail.irisTransform(40, 30, 25, 1f)
        val bright = FaceDetail.irisTransform(200, 190, 180, 1f)
        assertTrue(((bright shr 16) and 0xff) > 200)
        // 暗部：对比斜率 1.18 把 40 推向 (40-128)*1.18+128=24.2，再提亮
        // (255-24)*0.22*0.5≈25 ⇒ ≈49，仍明显暗于中灰（不洗成灰眼）
        assertTrue(((dark shr 16) and 0xff) < 80)
    }

    @Test
    fun teethGateRejectsLipsAndShadow() {
        assertTrue(FaceDetail.isTeethPixel(220, 205, 170))   // 黄白牙齿
        assertFalse(FaceDetail.isTeethPixel(190, 60, 70))    // 红唇高饱和
        assertFalse(FaceDetail.isTeethPixel(30, 25, 20))     // 口腔阴影太暗
        assertFalse(FaceDetail.isTeethPixel(0, 0, 0))
    }

    @Test
    fun teethWhitensAndDeyellows() {
        val out = FaceDetail.teethTransform(220, 205, 170, 1f)
        val r = (out shr 16) and 0xff
        val g = (out shr 8) and 0xff
        val b = out and 0xff
        // 去黄会回调 R/G，提亮补回来：整体亮度上升、B 增幅最大（黄度下降）
        val lumaBefore = 0.2126f * 220 + 0.7152f * 205 + 0.0722f * 170
        val lumaAfter = 0.2126f * r + 0.7152f * g + 0.0722f * b
        assertTrue("提亮 $lumaAfter > $lumaBefore", lumaAfter > lumaBefore)
        assertTrue("去黄：B 增幅大于 R", (b - 170) > (r - 220))
        assertTrue("R 不被去黄拉垮", r >= 218)
    }

    // ———— 整图施加 ————

    @Test
    fun applyNoLandmarksOrZeroStrengthIsIdentity() {
        val w = 100
        val h = 100
        val pixels = IntArray(w * h) { argb(120, 90, 80) }
        val copy = pixels.copyOf()
        FaceDetail.apply(
            pixels, w, h,
            BeautyParams(underEyeBrighten = 1f, eyeSparkle = 1f, teethWhiten = 1f),
            faces = emptyList()
        )
        assertTrue(pixels.contentEquals(copy))
        FaceDetail.apply(
            pixels, w, h, BeautyParams(),
            faces = listOf(syntheticFace())
        )
        assertTrue(pixels.contentEquals(copy))
    }

    @Test
    fun applyUnderEyeOnlyInsideRegion() {
        val w = 200
        val h = 200
        val pixels = IntArray(w * h) { argb(90, 70, 110) }
        FaceDetail.apply(
            pixels, w, h,
            BeautyParams(underEyeBrighten = 1f),
            faces = listOf(syntheticFace())
        )
        // 左眼下区中心 ≈ ((0.5-0.09)*200, (0.40+0.042)*200) = (82, 88)
        val inside = pixels[88 * w + 82]
        assertTrue("眼下区被提亮", ((inside shr 16) and 0xff) > 90)
        // 远离眼部的角落不变
        assertEquals(argb(90, 70, 110), pixels[5 * w + 5])
        assertEquals(argb(90, 70, 110), pixels[190 * w + 190])
    }

    @Test
    fun applyTeethOnlyLowSaturationInsideLip() {
        val w = 200
        val h = 200
        val pixels = IntArray(w * h) { argb(190, 60, 70) } // 整图唇色
        // 内唇中心 (100,138) 摆牙齿色
        for (y in 132..144) for (x in 92..108) pixels[y * w + x] = argb(220, 205, 170)
        FaceDetail.apply(
            pixels, w, h,
            BeautyParams(teethWhiten = 1f),
            faces = listOf(syntheticFace())
        )
        assertTrue("牙齿提亮去黄", (pixels[138 * w + 100] and 0xff) > 185)
        // 唇色像素（内唇内但高饱和）不变；唇外不变
        assertEquals(argb(190, 60, 70), pixels[138 * w + 86])
        assertEquals(argb(190, 60, 70), pixels[100 * w + 100])
    }

    @Test
    fun applyPerFaceMultiPerson() {
        val w = 400
        val h = 200
        val pixels = IntArray(w * h) { argb(90, 70, 110) }
        // 两张脸：中心 0.25 / 0.75，尺度减半
        val faces = listOf(
            syntheticFace(cx = 0.25f, scale = 0.5f),
            syntheticFace(cx = 0.75f, scale = 0.5f)
        )
        FaceDetail.apply(
            pixels, w, h,
            BeautyParams(underEyeBrighten = 1f),
            faces = faces
        )
        // 左脸左眼下 ≈ ((0.25-0.045)*400, 88) = (82,88)；右脸 ≈ (282,88)
        assertTrue(((pixels[88 * w + 82] shr 16) and 0xff) > 90)
        assertTrue(((pixels[88 * w + 282] shr 16) and 0xff) > 90)
        // 两脸之间不变
        assertEquals(argb(90, 70, 110), pixels[88 * w + 200])
    }

    // ———— 五官修形 ————

    @Test
    fun controlPointsDisplacementCaps() {
        val face = syntheticFace()
        val params = BeautyParams(noseSlim = 1f, cheekboneEnhance = 1f, jawlineSlim = 1f)
        val points = LandmarkLiquify.controlPoints(face, params, 1000, 1000)
        // 鼻翼 2 + 颧骨 2 + 下颌 14（15 点去掉下巴尖）
        assertEquals(18, points.size)
        // 脸宽 = 0.4*1000 = 400；颧骨位移 = 0.055*400 = 22px 向内
        val cheekL = points.minByOrNull { kotlin.math.abs(it.ax - 300f) }!!
        assertEquals(322f, cheekL.tx, 1e-3f)
        val cheekR = points.minByOrNull { kotlin.math.abs(it.ax - 700f) }!!
        assertEquals(678f, cheekR.tx, 1e-3f)
        // 鼻半宽 = 60；瘦鼻位移 = 0.22*60 = 13.2px
        val wingL = points.minByOrNull { kotlin.math.abs(it.ax - 440f) }!!
        assertEquals(453.2f, wingL.tx, 1e-3f)
        // 全部位移水平（ty == ay）、量不超上限
        for (cp in points) {
            assertEquals(cp.ay, cp.ty, 0f)
            assertTrue(kotlin.math.abs(cp.tx - cp.ax) <= 22f + 1e-4f)
        }
        // 强度减半位移减半
        val half = LandmarkLiquify.controlPoints(
            face, BeautyParams(cheekboneEnhance = 0.5f), 1000, 1000
        )
        assertEquals(311f, half.minByOrNull { kotlin.math.abs(it.ax - 300f) }!!.tx, 1e-3f)
    }

    @Test
    fun controlPointsDegenerateFaceReturnsEmpty() {
        // 脸宽 < 图宽 2% ⇒ 不修
        val tiny = syntheticFace(cx = 0.5f, scale = 0.02f)
        val points = LandmarkLiquify.controlPoints(
            tiny, BeautyParams(noseSlim = 1f), 1000, 1000
        )
        assertTrue(points.isEmpty())
        // 强度全零 ⇒ 无控制点
        assertTrue(
            LandmarkLiquify.controlPoints(syntheticFace(), BeautyParams(), 1000, 1000)
                .isEmpty()
        )
    }

    @Test
    fun displacementFieldDirectionAndFalloff() {
        val cp = LandmarkLiquify.ControlPoint(
            ax = 300f, ay = 450f, tx = 322f, ty = 450f, radius = 100f
        )
        // 目标点处：源偏移 = A-T = (-22,0)（采更外侧 ⇒ 内容内收）
        val (dx0, dy0) = LandmarkLiquify.displacementAt(322f, 450f, listOf(cp))
        assertEquals(-22f, dx0, 1e-4f)
        assertEquals(0f, dy0, 1e-4f)
        // 远处衰减到零（>2.5 半径截断）
        val (dxFar, _) = LandmarkLiquify.displacementAt(700f, 450f, listOf(cp))
        assertEquals(0f, dxFar, 0f)
        // 中距衰减介于两者之间
        val (dxMid, _) = LandmarkLiquify.displacementAt(422f, 450f, listOf(cp))
        assertTrue(dxMid < 0f && dxMid > -22f)
    }

    @Test
    fun shapingApplyIdentityWithoutLandmarks() {
        val w = 100
        val h = 100
        val pixels = IntArray(w * h) { it }
        val copy = pixels.copyOf()
        LandmarkLiquify.apply(
            pixels, w, h,
            BeautyParams(noseSlim = 1f, cheekboneEnhance = 1f, jawlineSlim = 1f),
            faces = emptyList()
        )
        assertTrue(pixels.contentEquals(copy))
    }

    // ———— Beauty 逐脸锚点 ————

    @Test
    fun beautyPerFaceAnchorsDoNotCrossFaces() {
        val w = 400
        val h = 200
        // 左半红、右半蓝：瘦脸后各自向自己脸心收，中间分界不应被单锚点拧偏
        val pixels = IntArray(w * h) { i ->
            if ((i % w) < 200) argb(200, 50, 50) else argb(50, 50, 200)
        }
        val anchors = listOf(
            Beauty.FaceAnchorPx(100f, 100f, 80f, 80f, 120f, 80f, 120f),
            Beauty.FaceAnchorPx(300f, 100f, 280f, 80f, 320f, 80f, 120f)
        )
        Beauty.apply(
            pixels, w, h,
            BeautyParams(slimFace = 0.5f), FullMask,
            faceAnchors = anchors
        )
        // 两脸中心保持原色；远离两脸的角落（>1.3 脸宽）不变
        assertEquals(argb(200, 50, 50), pixels[100 * w + 100])
        assertEquals(argb(50, 50, 200), pixels[100 * w + 300])
        assertEquals(argb(200, 50, 50), pixels[5 * w + 5])
        assertEquals(argb(50, 50, 200), pixels[195 * w + 395])
    }
}
