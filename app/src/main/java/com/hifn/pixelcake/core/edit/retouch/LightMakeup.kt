package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.ml.FaceLandmarks
import com.hifn.pixelcake.core.ml.FaceRegions
import kotlin.math.ceil
import kotlin.math.floor

/**
 * 轻妆（批次 H）：唇色 + 腮红，关键点定位、色彩叠加。
 *
 * ## 口径（保守是刻意的）
 *
 * - 唇色只在**外唇多边形内**、且像素本身偏红（R 为主导）时增强：
 *   向目标唇色方向推饱和、保亮度 —— 牙齿/口腔阴影（低红主导）不染色；
 * - 腮红是颧区椭圆内的粉色柔光叠加（screen 式提亮+染粉），羽化衰减；
 * - 强度上限都封顶（满杆也只是「气色好一点」，不是完整妆容）；
 * - **自动流水线默认关**（Policy 不组装唇色/腮红，日志标注 makeup=off）：
 *   妆容无人盯着容易显脏，手动滑杆可用；一键精修同样不带；
 * - 无关键点 = 不执行（调用方标注），不猜唇/颧位置。
 */
object LightMakeup {

    /** 唇色满强度推力（向目标色插值比例上限）。 */
    const val LIP_MAX_PUSH = 0.45f

    /** 腮红满强度叠加比例上限。 */
    const val BLUSH_MAX_ALPHA = 0.28f

    // 目标唇色（自然红，sRGB 0..255）与腮红色（柔粉）
    private const val LIP_R = 178f
    private const val LIP_G = 72f
    private const val LIP_B = 84f
    private const val BLUSH_R = 242f
    private const val BLUSH_G = 150f
    private const val BLUSH_B = 145f

    /**
     * 唇像素候选：红主导（R 明显高于 G/B）。牙齿（低饱和黄白）与
     * 口腔阴影（暗）不命中 —— 唇色不染牙的关键门。
     */
    fun isLipPixel(r: Int, g: Int, b: Int): Boolean =
        r > g + 12 && r > b + 8 && r > 50

    /** 唇色变换（k = 强度×区域权重）：向目标唇色推、保原亮度比例。 */
    fun lipTransform(r: Int, g: Int, b: Int, k: Float): Int {
        val kk = (k.coerceIn(0f, 1f) * LIP_MAX_PUSH)
        if (kk <= 0f) return pack(r.toFloat(), g.toFloat(), b.toFloat())
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val targetLuma = 0.2126f * LIP_R + 0.7152f * LIP_G + 0.0722f * LIP_B
        val scale = if (targetLuma > 0f) {
            (luma / targetLuma).coerceIn(0.55f, 1.6f)
        } else {
            1f
        }
        return pack(
            r + (LIP_R * scale - r) * kk,
            g + (LIP_G * scale - g) * kk,
            b + (LIP_B * scale - b) * kk
        )
    }

    /** 腮红变换：柔粉叠加 + 轻提亮（screen 近似），深肤色不发灰。 */
    fun blushTransform(r: Int, g: Int, b: Int, k: Float): Int {
        val kk = k.coerceIn(0f, 1f) * BLUSH_MAX_ALPHA
        if (kk <= 0f) return pack(r.toFloat(), g.toFloat(), b.toFloat())
        fun ch(c: Int, target: Float): Float {
            val screened = 255f - (255f - c) * (255f - target) / 255f
            return c + (screened - c) * kk
        }
        return pack(ch(r, BLUSH_R), ch(g, BLUSH_G), ch(b, BLUSH_B))
    }

    private fun pack(r: Float, g: Float, b: Float): Int =
        (r.toInt().coerceIn(0, 255) shl 16) or
            (g.toInt().coerceIn(0, 255) shl 8) or
            b.toInt().coerceIn(0, 255)

    /**
     * 施加到 `[w×h]` 缓冲（整幅或分带窗口；口径同 [FaceDetail.apply]）。
     * 逐脸应用；无关键点整段跳过。
     */
    fun apply(
        pixels: IntArray, w: Int, h: Int,
        params: BeautyParams,
        faces: List<FaceLandmarks>,
        imageW: Int = w, imageH: Int = h, rowOffset: Int = 0
    ) {
        if (faces.isEmpty() || w <= 0 || h <= 0 || imageW <= 0 || imageH <= 0) return
        val lip = params.lipColor.coerceIn(0f, 1f)
        val blush = params.cheekBlush.coerceIn(0f, 1f)
        if (lip <= 0f && blush <= 0f) return
        val aspect = imageH.toFloat() / imageW
        for (face in faces) {
            if (blush > 0f) {
                for (left in booleanArrayOf(true, false)) {
                    applyEllipse(
                        pixels, w, h, imageW, imageH, rowOffset,
                        FaceRegions.cheek(face, left, aspect), blush
                    )
                }
            }
            if (lip > 0f) {
                applyLip(pixels, w, h, imageW, imageH, rowOffset, face, lip)
            }
        }
    }

    private fun applyEllipse(
        pixels: IntArray, w: Int, h: Int,
        imageW: Int, imageH: Int, rowOffset: Int,
        ellipse: FaceRegions.Ellipse, strength: Float
    ) {
        val x0 = floor((ellipse.cx - ellipse.rx) * imageW).toInt().coerceIn(0, w - 1)
        val x1 = ceil((ellipse.cx + ellipse.rx) * imageW).toInt().coerceIn(0, w - 1)
        val y0 = (floor((ellipse.cy - ellipse.ry) * imageH).toInt() - rowOffset)
            .coerceIn(0, h - 1)
        val y1 = (ceil((ellipse.cy + ellipse.ry) * imageH).toInt() - rowOffset)
            .coerceIn(0, h - 1)
        if (x1 < x0 || y1 < y0) return
        for (y in y0..y1) {
            val v = (y + rowOffset + 0.5f) / imageH
            val base = y * w
            for (x in x0..x1) {
                val u = (x + 0.5f) / imageW
                val weight = FaceDetail.feather(ellipse.distNorm(u, v))
                if (weight <= 0f) continue
                val i = base + x
                val p = pixels[i]
                val rgb = blushTransform(
                    (p shr 16) and 0xff, (p shr 8) and 0xff, p and 0xff,
                    strength * weight
                )
                pixels[i] = (p and 0xff000000.toInt()) or rgb
            }
        }
    }

    private fun applyLip(
        pixels: IntArray, w: Int, h: Int,
        imageW: Int, imageH: Int, rowOffset: Int,
        face: FaceLandmarks, strength: Float
    ) {
        val polygon = FaceRegions.outerLipPolygon(face)
        val bounds = FaceRegions.polygonBounds(polygon)
        val x0 = floor(bounds[0] * imageW).toInt().coerceIn(0, w - 1)
        val x1 = ceil(bounds[2] * imageW).toInt().coerceIn(0, w - 1)
        val y0 = (floor(bounds[1] * imageH).toInt() - rowOffset).coerceIn(0, h - 1)
        val y1 = (ceil(bounds[3] * imageH).toInt() - rowOffset).coerceIn(0, h - 1)
        if (x1 < x0 || y1 < y0) return
        val bw = (bounds[2] - bounds[0]).coerceAtLeast(1e-6f)
        val bh = (bounds[3] - bounds[1]).coerceAtLeast(1e-6f)
        for (y in y0..y1) {
            val v = (y + rowOffset + 0.5f) / imageH
            val base = y * w
            for (x in x0..x1) {
                val u = (x + 0.5f) / imageW
                if (!FaceRegions.pointInPolygon(u, v, polygon)) continue
                val edgeDist = minOf(
                    (u - bounds[0]) / bw, (bounds[2] - u) / bw,
                    (v - bounds[1]) / bh, (bounds[3] - v) / bh
                )
                val weight = FaceDetail.feather(
                    1f - (edgeDist / FaceDetail.TEETH_FEATHER).coerceIn(0f, 1f)
                )
                if (weight <= 0f) continue
                val i = base + x
                val p = pixels[i]
                val r = (p shr 16) and 0xff
                val g = (p shr 8) and 0xff
                val b = p and 0xff
                if (!isLipPixel(r, g, b)) continue
                pixels[i] = (p and 0xff000000.toInt()) or
                    lipTransform(r, g, b, strength * weight)
            }
        }
    }
}
