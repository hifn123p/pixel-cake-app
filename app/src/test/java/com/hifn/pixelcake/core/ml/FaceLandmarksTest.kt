package com.hifn.pixelcake.core.ml

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 批次 F 关键点纯几何单测：ROI 口径、原始输出解码（坐标换算/presence 门）、
 * 帧变换（旋转/裁剪）、区域推导。数值口径与模型实测契约一致
 * （256 裁剪像素坐标、presence 为 logit、1.5× ROI）。
 */
class FaceLandmarksTest {

    /** 合成一张脸：全部点先放中心，再摆关键部位（归一化坐标）。 */
    private fun syntheticFace(): FaceLandmarks {
        val pts = MutableList(FaceLandmarks.POINT_COUNT) { 0.5f to 0.5f }
        fun set(i: Int, u: Float, v: Float) { pts[i] = u to v }
        set(FaceLandmarks.IDX_CHEEK_LEFT, 0.30f, 0.45f)
        set(FaceLandmarks.IDX_CHEEK_RIGHT, 0.70f, 0.45f)
        set(FaceLandmarks.IDX_FOREHEAD, 0.50f, 0.20f)
        set(FaceLandmarks.IDX_CHIN, 0.50f, 0.80f)
        set(FaceLandmarks.IDX_NOSE_TIP, 0.50f, 0.55f)
        set(FaceLandmarks.IDX_NOSE_WING_LEFT, 0.44f, 0.56f)
        set(FaceLandmarks.IDX_NOSE_WING_RIGHT, 0.56f, 0.56f)
        // 图左眼：外角 0.36 / 内角 0.46，虹膜中心 0.41，半径 0.025
        set(FaceLandmarks.IDX_EYE_LEFT_OUTER, 0.36f, 0.40f)
        set(FaceLandmarks.IDX_EYE_LEFT_INNER, 0.46f, 0.40f)
        set(FaceLandmarks.IDX_IRIS_LEFT_CENTER, 0.41f, 0.40f)
        set(469, 0.435f, 0.40f); set(470, 0.41f, 0.375f)
        set(471, 0.385f, 0.40f); set(472, 0.41f, 0.425f)
        // 图右眼
        set(FaceLandmarks.IDX_EYE_RIGHT_INNER, 0.54f, 0.40f)
        set(FaceLandmarks.IDX_EYE_RIGHT_OUTER, 0.64f, 0.40f)
        set(FaceLandmarks.IDX_IRIS_RIGHT_CENTER, 0.59f, 0.40f)
        set(474, 0.615f, 0.40f); set(475, 0.59f, 0.375f)
        set(476, 0.565f, 0.40f); set(477, 0.59f, 0.425f)
        // 内唇：矩形多边形，20 点沿周长均匀分布
        FaceLandmarks.INNER_LIP.forEachIndexed { k, idx ->
            val t = k / 20f * 4f
            val p = when {
                t < 1f -> (0.42f + 0.16f * t) to 0.66f
                t < 2f -> 0.58f to (0.66f + 0.06f * (t - 1f))
                t < 3f -> (0.58f - 0.16f * (t - 2f)) to 0.72f
                else -> 0.42f to (0.72f - 0.06f * (t - 3f))
            }
            set(idx, p.first, p.second)
        }
        return FaceLandmarks(pts, 0.99f)
    }

    @Test
    fun roiExpandsBoxByOnePointFive() {
        val roi = LandmarkRoi.fromFaceBox(100f, 100f, 300f, 260f)
        // 边长 = max(200,160)*1.5 = 300，中心 = 框中心 (200,180)
        assertEquals(300f, roi.side, 1e-6f)
        assertEquals(200f, roi.cx, 1e-6f)
        assertEquals(180f, roi.cy, 1e-6f)
        assertEquals(50f, roi.left, 1e-6f)
        assertEquals(30f, roi.top, 1e-6f)
    }

    @Test
    fun decodeMapsCropPixelsToNormalizedSource() {
        val raw = FloatArray(FaceLandmarkDecode.RAW_SIZE)
        // 点 0 在裁剪图中心 (128,128)，点 1 在左上角 (0,0)
        raw[0] = 128f; raw[1] = 128f
        raw[3] = 0f; raw[4] = 0f
        val roi = LandmarkRoi(cx = 500f, cy = 400f, side = 512f)
        val face = FaceLandmarkDecode.decode(raw, 10f, roi, srcW = 1000, srcH = 800)!!
        // 中心点 → ROI 中心 → (500/1000, 400/800)
        assertEquals(0.5f, face.point(0).first, 1e-6f)
        assertEquals(0.5f, face.point(0).second, 1e-6f)
        // 左上角 → ROI 左上 (244,144) → (0.244, 0.18)
        assertEquals(0.244f, face.point(1).first, 1e-6f)
        assertEquals(0.18f, face.point(1).second, 1e-6f)
        assertTrue(face.presence > 0.999f)
        assertEquals(FaceLandmarks.POINT_COUNT, face.points.size)
    }

    @Test
    fun decodeRejectsLowPresenceAndBadInput() {
        val raw = FloatArray(FaceLandmarkDecode.RAW_SIZE)
        val roi = LandmarkRoi(500f, 400f, 512f)
        // 空白图实测 logit ≈ -14 ⇒ 必须丢弃
        assertNull(FaceLandmarkDecode.decode(raw, -14f, roi, 1000, 800))
        // logit 0 = 概率 0.5，恰在门槛上（>= 通过）
        assertTrue(FaceLandmarkDecode.decode(raw, 0f, roi, 1000, 800) != null)
        assertNull(FaceLandmarkDecode.decode(FloatArray(10), 10f, roi, 1000, 800))
        assertNull(FaceLandmarkDecode.decode(raw, 10f, roi, 0, 800))
        val nanRaw = raw.copyOf().also { it[0] = Float.NaN }
        assertNull(FaceLandmarkDecode.decode(nanRaw, 10f, roi, 1000, 800))
    }

    @Test
    fun sigmoidEndpoints() {
        assertEquals(0.5f, FaceLandmarkDecode.sigmoid(0f), 1e-6f)
        assertTrue(FaceLandmarkDecode.sigmoid(10.8f) > 0.9999f)
        assertTrue(FaceLandmarkDecode.sigmoid(-14f) < 0.00001f)
    }

    @Test
    fun rotatedToUnrotatedQuarterTurns() {
        val face = syntheticFace()
        // q0 恒等（同一对象）
        assertTrue(LandmarkFrame.rotatedToUnrotated(face, 0) === face)
        // q1: (ru,rv) -> (rv, 1-ru)；鼻尖 (0.5,0.55) -> (0.55,0.5)
        val q1 = LandmarkFrame.rotatedToUnrotated(face, 1)
        assertEquals(0.55f, q1.point(FaceLandmarks.IDX_NOSE_TIP).first, 1e-6f)
        assertEquals(0.5f, q1.point(FaceLandmarks.IDX_NOSE_TIP).second, 1e-6f)
        // q2: -> (1-ru,1-rv) = (0.5,0.45)
        val q2 = LandmarkFrame.rotatedToUnrotated(face, 2)
        assertEquals(0.5f, q2.point(FaceLandmarks.IDX_NOSE_TIP).first, 1e-6f)
        assertEquals(0.45f, q2.point(FaceLandmarks.IDX_NOSE_TIP).second, 1e-6f)
        // q3: -> (1-rv,ru) = (0.45,0.5)；负数与 7 都按 mod 4
        val q3 = LandmarkFrame.rotatedToUnrotated(face, 7)
        assertEquals(0.45f, q3.point(FaceLandmarks.IDX_NOSE_TIP).first, 1e-6f)
        assertEquals(0.5f, q3.point(FaceLandmarks.IDX_NOSE_TIP).second, 1e-6f)
        // 往返：q1 后再按 q3 映射回来（逆旋转）
        val back = LandmarkFrame.rotatedToUnrotated(q1, 3)
        assertEquals(0.5f, back.point(FaceLandmarks.IDX_NOSE_TIP).first, 1e-6f)
        assertEquals(0.55f, back.point(FaceLandmarks.IDX_NOSE_TIP).second, 1e-6f)
    }

    @Test
    fun croppedWindowMapping() {
        val face = syntheticFace()
        // 全幅窗口恒等
        assertTrue(
            LandmarkFrame.cropped(face, 0, 0, 1000, 800, 1000, 800) === face
        )
        // 窗口 (250,200,500,400)：鼻尖 (0.5,0.55) 全幅像素 (500,440)
        // -> ((500-250)/500, (440-200)/400) = (0.5, 0.6)
        val cropped = LandmarkFrame.cropped(face, 250, 200, 500, 400, 1000, 800)
        assertEquals(0.5f, cropped.point(FaceLandmarks.IDX_NOSE_TIP).first, 1e-6f)
        assertEquals(0.6f, cropped.point(FaceLandmarks.IDX_NOSE_TIP).second, 1e-6f)
    }

    @Test
    fun eyeGeometryAndRegions() {
        val face = syntheticFace()
        val eye = FaceRegions.eye(face, left = true)
        assertEquals(0.41f, eye.centerU, 1e-6f)
        assertEquals(0.10f, eye.widthNorm, 1e-6f)
        assertEquals(0.41f, eye.irisU, 1e-6f)
        assertEquals(0.025f, eye.irisRadiusNorm, 1e-6f)

        // 方图 aspect=1：眼下区中心 = 眼中心下移 0.42*眼宽
        val under = FaceRegions.underEye(face, left = true, aspect = 1f)
        assertEquals(0.41f, under.cx, 1e-6f)
        assertEquals(0.40f + 0.42f * 0.10f, under.cy, 1e-6f)
        assertEquals(0.055f, under.rx, 1e-6f)
        assertEquals(0.034f, under.ry, 1e-6f)
        // 竖图 aspect=2（高=2*宽）：y 向归一化量减半（同一物理距离）
        val underTall = FaceRegions.underEye(face, left = true, aspect = 2f)
        assertEquals(0.40f + 0.21f * 0.10f, underTall.cy, 1e-6f)
        assertEquals(0.017f, underTall.ry, 1e-6f)

        // 虹膜区半径放大 1.15 倍
        val iris = FaceRegions.iris(face, left = false, aspect = 1f)
        assertEquals(0.59f, iris.cx, 1e-6f)
        assertEquals(0.025f * 1.15f, iris.rx, 1e-6f)
    }

    @Test
    fun innerLipPolygonContainment() {
        val face = syntheticFace()
        val polygon = FaceRegions.innerLipPolygon(face)
        assertTrue(FaceRegions.pointInPolygon(0.50f, 0.69f, polygon))
        assertFalse(FaceRegions.pointInPolygon(0.50f, 0.60f, polygon))
        assertFalse(FaceRegions.pointInPolygon(0.30f, 0.69f, polygon))
        val bounds = FaceRegions.polygonBounds(polygon)
        assertEquals(0.42f, bounds[0], 1e-6f)
        assertEquals(0.66f, bounds[1], 1e-6f)
        assertEquals(0.58f, bounds[2], 1e-6f)
        assertEquals(0.72f, bounds[3], 1e-6f)
    }

    @Test
    fun faceWidthFromCheekPoints() {
        assertEquals(0.40f, syntheticFace().faceWidthNorm, 1e-6f)
    }
}
