package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.ml.FaceLandmarks
import com.hifn.pixelcake.core.ml.FaceRegions
import kotlin.math.ceil
import kotlin.math.floor

/**
 * 关键点像素算子（批次 F）：黑眼圈/眼袋提亮、眼神光、牙齿美白。
 *
 * ## 共同口径
 *
 * - **逐脸应用**：每张脸的关键点各算各的区域（多人互不串扰；区域重叠时后脸
 *   在先脸结果上叠加，强度都保守、重叠本身罕见）。
 * - **无关键点 = 不执行**：调用方传空列表即整段跳过并负责标注降级；
 *   本算子绝不退回质心猜五官位置（审计 §7 F 明文）。
 * - 强度 0 逐像素不变；区域边缘羽化（权重随椭圆距离/多边形内距衰减），
 *   不出硬边；全部变换保守封顶，手动滑杆拉满也不至于假。
 * - 纯函数、零 Android 依赖；缓冲可为整幅或分带窗口（[rowOffset] 绝对行号，
 *   关键点归一化坐标按整图尺寸 [imageW]/[imageH] 换算，与分带无关）。
 */
object FaceDetail {

    /** 眼下提亮满强度推力（向白插值比例上限，高光保护另行衰减）。 */
    const val UNDER_EYE_MAX_LIFT = 0.30f

    /** 眼下区降饱和比例（黑眼圈的青紫色先压下去再提亮，否则越提越显脏）。 */
    const val UNDER_EYE_DESAT = 0.35f

    /** 虹膜提亮满强度推力。 */
    const val IRIS_MAX_LIFT = 0.22f

    /** 虹膜对比微增（绕中灰的斜率增量上限；不生成高光点，避免假眼神光）。 */
    const val IRIS_MAX_CONTRAST = 0.18f

    /** 牙齿提亮满强度推力（保守：牙齿本就接近白，推多了成瓷片）。 */
    const val TEETH_MAX_LIFT = 0.40f

    /** 牙齿去黄回调比例。 */
    const val TEETH_DEYELLOW = 0.45f

    /**
     * 牙齿像素的饱和度门：高于它视为唇/牙龈/口腔阴影，不碰。
     * 牙齿是低饱和的黄白，唇是高饱和的红 —— 这道门是牙齿美白不漂唇的关键。
     */
    const val TEETH_MAX_SATURATION = 0.38f

    /** 牙齿像素的亮度下限（0..1）：口腔深处/阴影不提亮，防把黑洞提成灰雾。 */
    const val TEETH_MIN_LUMA = 0.18f

    // ———— 单像素变换（纯逻辑，单测钉死；k = 强度 × 区域权重 0..1）————

    /** 眼下：降饱和 + 提亮（高光保护）。返回打包 RGB。 */
    fun underEyeTransform(r: Int, g: Int, b: Int, k: Float): Int {
        val kk = k.coerceIn(0f, 1f)
        if (kk <= 0f) return (r shl 16) or (g shl 8) or b
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val desat = UNDER_EYE_DESAT * kk
        var fr = r + (luma - r) * desat
        var fg = g + (luma - g) * desat
        var fb = b + (luma - b) * desat
        val lift = UNDER_EYE_MAX_LIFT * kk * (1f - luma / 255f).coerceIn(0f, 1f)
        fr += (255f - fr) * lift
        fg += (255f - fg) * lift
        fb += (255f - fb) * lift
        return pack(fr, fg, fb)
    }

    /** 虹膜：提亮 + 绕中灰对比微增。深色虹膜主要吃对比，浅色主要吃提亮。 */
    fun irisTransform(r: Int, g: Int, b: Int, k: Float): Int {
        val kk = k.coerceIn(0f, 1f)
        if (kk <= 0f) return (r shl 16) or (g shl 8) or b
        val slope = 1f + IRIS_MAX_CONTRAST * kk
        fun ch(c: Int): Float {
            var v = (c - 128f) * slope + 128f
            v += (255f - v) * IRIS_MAX_LIFT * kk * 0.5f
            return v
        }
        return pack(ch(r), ch(g), ch(b))
    }

    /** 牙齿候选判定：低饱和 + 亮度够（纯逻辑，单测钉死门限）。 */
    fun isTeethPixel(r: Int, g: Int, b: Int): Boolean {
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        if (maxC <= 0) return false
        val saturation = (maxC - minC).toFloat() / maxC
        val luma = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
        return saturation <= TEETH_MAX_SATURATION && luma >= TEETH_MIN_LUMA
    }

    /** 牙齿：去黄 + 提亮（只对 [isTeethPixel] 命中的像素调用）。 */
    fun teethTransform(r: Int, g: Int, b: Int, k: Float): Int {
        val kk = k.coerceIn(0f, 1f)
        if (kk <= 0f) return (r shl 16) or (g shl 8) or b
        var fr = r.toFloat()
        var fg = g.toFloat()
        var fb = b.toFloat()
        val yellow = (fr + fg) * 0.5f - fb
        if (yellow > 0f) {
            fb += yellow * TEETH_DEYELLOW * kk
            fr -= yellow * 0.06f * kk
            fg -= yellow * 0.03f * kk
        }
        val luma = (0.2126f * fr + 0.7152f * fg + 0.0722f * fb) / 255f
        val lift = TEETH_MAX_LIFT * kk * (1f - luma).coerceIn(0f, 1f)
        fr += (255f - fr) * lift
        fg += (255f - fg) * lift
        fb += (255f - fb) * lift
        return pack(fr, fg, fb)
    }

    private fun pack(r: Float, g: Float, b: Float): Int =
        (r.toInt().coerceIn(0, 255) shl 16) or
            (g.toInt().coerceIn(0, 255) shl 8) or
            b.toInt().coerceIn(0, 255)

    /** 椭圆羽化权重：区内中心 1、边缘 0（smoothstep，单测钉死端点）。 */
    fun feather(distNorm: Float): Float {
        val t = (1f - distNorm).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * 施加到 `[w×h]` 缓冲（整幅或分带窗口）。
     *
     * @param faces 逐脸关键点（归一化，相对整图）
     * @param imageW 整图宽（归一化换算分母；整幅调用 = [w]）
     * @param imageH 整图高
     * @param rowOffset 窗口首行的绝对行号
     */
    fun apply(
        pixels: IntArray, w: Int, h: Int,
        params: BeautyParams,
        faces: List<FaceLandmarks>,
        imageW: Int = w, imageH: Int = h, rowOffset: Int = 0
    ) {
        if (faces.isEmpty() || w <= 0 || h <= 0 || imageW <= 0 || imageH <= 0) return
        val underEye = params.underEyeBrighten.coerceIn(0f, 1f)
        val sparkle = params.eyeSparkle.coerceIn(0f, 1f)
        val teeth = params.teethWhiten.coerceIn(0f, 1f)
        if (underEye <= 0f && sparkle <= 0f && teeth <= 0f) return
        val aspect = imageH.toFloat() / imageW

        for (face in faces) {
            if (underEye > 0f) {
                for (left in booleanArrayOf(true, false)) {
                    applyEllipse(
                        pixels, w, h, imageW, imageH, rowOffset,
                        FaceRegions.underEye(face, left, aspect), underEye
                    ) { r, g, b, k -> underEyeTransform(r, g, b, k) }
                }
            }
            if (sparkle > 0f) {
                for (left in booleanArrayOf(true, false)) {
                    applyEllipse(
                        pixels, w, h, imageW, imageH, rowOffset,
                        FaceRegions.iris(face, left, aspect), sparkle
                    ) { r, g, b, k -> irisTransform(r, g, b, k) }
                }
            }
            if (teeth > 0f) {
                applyTeeth(pixels, w, h, imageW, imageH, rowOffset, face, teeth)
            }
        }
    }

    private inline fun applyEllipse(
        pixels: IntArray, w: Int, h: Int,
        imageW: Int, imageH: Int, rowOffset: Int,
        ellipse: FaceRegions.Ellipse, strength: Float,
        transform: (Int, Int, Int, Float) -> Int
    ) {
        // 只扫椭圆包围盒 ∩ 当前窗口：区域外逐像素不变，也不付全图扫描
        val x0 = floor((ellipse.cx - ellipse.rx) * imageW).toInt().coerceIn(0, w - 1)
        val x1 = ceil((ellipse.cx + ellipse.rx) * imageW).toInt().coerceIn(0, w - 1)
        val y0Abs = floor((ellipse.cy - ellipse.ry) * imageH).toInt()
        val y1Abs = ceil((ellipse.cy + ellipse.ry) * imageH).toInt()
        val y0 = (y0Abs - rowOffset).coerceIn(0, h - 1)
        val y1 = (y1Abs - rowOffset).coerceIn(0, h - 1)
        if (x1 < x0 || y1 < y0) return
        for (y in y0..y1) {
            val v = (y + rowOffset + 0.5f) / imageH
            val base = y * w
            for (x in x0..x1) {
                val u = (x + 0.5f) / imageW
                val weight = feather(ellipse.distNorm(u, v))
                if (weight <= 0f) continue
                val i = base + x
                val p = pixels[i]
                val rgb = transform(
                    (p shr 16) and 0xff, (p shr 8) and 0xff, p and 0xff,
                    strength * weight
                )
                pixels[i] = (p and 0xff000000.toInt()) or rgb
            }
        }
    }

    private fun applyTeeth(
        pixels: IntArray, w: Int, h: Int,
        imageW: Int, imageH: Int, rowOffset: Int,
        face: FaceLandmarks, strength: Float
    ) {
        val polygon = FaceRegions.innerLipPolygon(face)
        val bounds = FaceRegions.polygonBounds(polygon)
        val x0 = floor(bounds[0] * imageW).toInt().coerceIn(0, w - 1)
        val x1 = ceil(bounds[2] * imageW).toInt().coerceIn(0, w - 1)
        val y0 = (floor(bounds[1] * imageH).toInt() - rowOffset).coerceIn(0, h - 1)
        val y1 = (ceil(bounds[3] * imageH).toInt() - rowOffset).coerceIn(0, h - 1)
        if (x1 < x0 || y1 < y0) return
        // 羽化带：距多边形包围盒边缘的相对距离近似内距 —— 精确点到多边形距离
        // 逐像素 O(边数) 太贵；包围盒近似在唇形（近椭圆）上足够，边缘权重自然衰减。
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
                val weight = feather(1f - (edgeDist / TEETH_FEATHER).coerceIn(0f, 1f))
                if (weight <= 0f) continue
                val i = base + x
                val p = pixels[i]
                val r = (p shr 16) and 0xff
                val g = (p shr 8) and 0xff
                val b = p and 0xff
                if (!isTeethPixel(r, g, b)) continue
                pixels[i] = (p and 0xff000000.toInt()) or
                    teethTransform(r, g, b, strength * weight)
            }
        }
    }

    /** 牙齿区边缘羽化带宽（占唇包围盒边长的比例）。 */
    const val TEETH_FEATHER = 0.18f
}
