package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.ml.FaceLandmarks
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor

/**
 * 五官修形液化（批次 F）：瘦鼻 / 瘦颧骨 / 下颌线收紧，关键点驱动。
 *
 * ## 方法：控制点位移场（后向映射）
 *
 * 每项修形生成若干控制点：锚点 A（关键点原位置）→ 目标 T（沿水平向脸中线内收）。
 * 对输出像素 p，源坐标 = p + Σ wᵢ(p)·(Aᵢ − Tᵢ)，w 为高斯衰减
 * （半径按脸宽归一化，分辨率无关）。位移量全部以脸宽为单位封顶 ——
 * 滑杆拉满也只是「明显收一点」，不拧五官（审计 §7 F 验收口径）。
 *
 * - 瘦鼻：鼻翼两点（129/358）向鼻中线内收，位移上限 [MAX_NOSE]×鼻半宽；
 * - 瘦颧骨：轮廓最外两点（234/454）向脸中线内收，上限 [MAX_CHEEK]×脸宽；
 * - 下颌线：下颌轮廓点（耳下→下巴两侧）向脸中线内收，越靠近下巴量越小
 *   （下巴尖不动，防尖下巴），上限 [MAX_JAW]×脸宽。
 *
 * ## 口径
 *
 * - **逐脸**：每张脸独立控制点组、独立包围盒，多人互不影响；
 * - **无关键点 = 不执行**（调用方传空并标注；不退回质心猜五官）；
 * - 不依赖皮肤蒙版（权重来自位移场衰减本身）；强度 0 逐像素不变；
 * - 位移只有水平分量 ⇒ 分带/条带处理精确（源行 = 输出行），预览/导出一致。
 */
object LandmarkLiquify {

    /** 瘦鼻位移上限（× 鼻半宽）。 */
    const val MAX_NOSE = 0.22f

    /** 瘦颧骨位移上限（× 脸宽）。 */
    const val MAX_CHEEK = 0.055f

    /** 下颌线位移上限（× 脸宽，耳下点满量、向下巴衰减）。 */
    const val MAX_JAW = 0.045f

    /** 一个控制点（渲染像素坐标）：锚点 (ax,ay) 移到 (tx,ty)，影响半径 [radius]。 */
    data class ControlPoint(
        val ax: Float, val ay: Float,
        val tx: Float, val ty: Float,
        val radius: Float
    )

    /**
     * 由一张脸 + 修形参数生成控制点（渲染像素坐标，纯函数单测钉死位移量）。
     * 脸宽退化（侧脸极端/点位异常）返回空表 —— 宁可不修，不拿错误尺度形变。
     */
    fun controlPoints(
        face: FaceLandmarks,
        params: BeautyParams,
        imageW: Int, imageH: Int
    ): List<ControlPoint> {
        if (imageW <= 0 || imageH <= 0) return emptyList()
        fun px(index: Int): Pair<Float, Float> {
            val p = face.point(index)
            return (p.first * imageW) to (p.second * imageH)
        }
        val cheekL = px(FaceLandmarks.IDX_CHEEK_LEFT)
        val cheekR = px(FaceLandmarks.IDX_CHEEK_RIGHT)
        val faceWidth = abs(cheekR.first - cheekL.first)
        // 脸宽下限：小于整图宽 2% 的脸修形无意义且尺度不可信
        if (faceWidth < imageW * 0.02f) return emptyList()
        val centerX = (cheekL.first + cheekR.first) * 0.5f
        val out = ArrayList<ControlPoint>()

        val nose = params.noseSlim.coerceIn(0f, 1f)
        if (nose > 0f) {
            val wingL = px(FaceLandmarks.IDX_NOSE_WING_LEFT)
            val wingR = px(FaceLandmarks.IDX_NOSE_WING_RIGHT)
            val noseHalf = abs(wingR.first - wingL.first) * 0.5f
            val noseCenterX = (wingL.first + wingR.first) * 0.5f
            if (noseHalf > 0f) {
                val shift = nose * MAX_NOSE * noseHalf
                val radius = noseHalf * 2.2f
                out.add(
                    ControlPoint(
                        wingL.first, wingL.second,
                        wingL.first + shift * signToward(wingL.first, noseCenterX),
                        wingL.second, radius
                    )
                )
                out.add(
                    ControlPoint(
                        wingR.first, wingR.second,
                        wingR.first + shift * signToward(wingR.first, noseCenterX),
                        wingR.second, radius
                    )
                )
            }
        }

        val cheek = params.cheekboneEnhance.coerceIn(0f, 1f)
        if (cheek > 0f) {
            val shift = cheek * MAX_CHEEK * faceWidth
            val radius = faceWidth * 0.42f
            out.add(
                ControlPoint(
                    cheekL.first, cheekL.second,
                    cheekL.first + shift * signToward(cheekL.first, centerX),
                    cheekL.second, radius
                )
            )
            out.add(
                ControlPoint(
                    cheekR.first, cheekR.second,
                    cheekR.first + shift * signToward(cheekR.first, centerX),
                    cheekR.second, radius
                )
            )
        }

        val jaw = params.jawlineSlim.coerceIn(0f, 1f)
        if (jaw > 0f) {
            val chin = px(FaceLandmarks.IDX_CHIN)
            val radius = faceWidth * 0.34f
            for (index in FaceLandmarks.JAWLINE) {
                if (index == FaceLandmarks.IDX_CHIN) continue
                val p = px(index)
                // 越靠近下巴尖（水平距小）量越小：下巴本身不收，只收两侧下颌线
                val sideFactor = (abs(p.first - chin.first) / (faceWidth * 0.5f))
                    .coerceIn(0f, 1f)
                if (sideFactor <= 0.05f) continue
                val shift = jaw * MAX_JAW * faceWidth * sideFactor
                out.add(
                    ControlPoint(
                        p.first, p.second,
                        p.first + shift * signToward(p.first, centerX),
                        p.second, radius
                    )
                )
            }
        }
        return out
    }

    private fun signToward(from: Float, to: Float): Float = if (to >= from) 1f else -1f

    /**
     * 后向映射位移：输出点 (x,y) 应采的源点偏移（纯函数）。
     * 高斯权重 exp(-(d/radius)²)，d 超过 2.5×radius 视为零（截断保局部性）。
     */
    fun displacementAt(
        x: Float, y: Float,
        points: List<ControlPoint>
    ): Pair<Float, Float> {
        var dx = 0f
        var dy = 0f
        for (cp in points) {
            val ox = x - cp.tx
            val oy = y - cp.ty
            val d2 = ox * ox + oy * oy
            val r = cp.radius
            if (r <= 0f || d2 > 6.25f * r * r) continue
            val w = exp(-d2 / (r * r))
            dx += w * (cp.ax - cp.tx)
            dy += w * (cp.ay - cp.ty)
        }
        return dx to dy
    }

    /** 控制点影响包围盒 [x0,y0,x1,y1]（渲染像素，含 2.5×半径截断圈）；空表返回 null。 */
    fun influenceBounds(points: List<ControlPoint>): FloatArray? {
        if (points.isEmpty()) return null
        var x0 = Float.MAX_VALUE
        var y0 = Float.MAX_VALUE
        var x1 = -Float.MAX_VALUE
        var y1 = -Float.MAX_VALUE
        for (cp in points) {
            val r = cp.radius * 2.5f
            x0 = minOf(x0, cp.tx - r); y0 = minOf(y0, cp.ty - r)
            x1 = maxOf(x1, cp.tx + r); y1 = maxOf(y1, cp.ty + r)
        }
        return floatArrayOf(x0, y0, x1, y1)
    }

    /**
     * 施加到 `[w×h]` 缓冲（整幅或行条带；[rowOffset] = 窗口首行绝对行号，
     * 关键点按整图 [imageW]/[imageH] 换算）。逐脸顺序施加（后脸读先脸结果，
     * 脸间包围盒不重叠时与并行等价；重叠时位移叠加仍受各自上限约束）。
     */
    fun apply(
        pixels: IntArray, w: Int, h: Int,
        params: BeautyParams,
        faces: List<FaceLandmarks>,
        imageW: Int = w, imageH: Int = h, rowOffset: Int = 0
    ) {
        if (faces.isEmpty() || w <= 0 || h <= 0) return
        if (!params.hasLandmarkShaping) return
        for (face in faces) {
            val points = controlPoints(face, params, imageW, imageH)
            val bounds = influenceBounds(points) ?: continue
            val x0 = floor(bounds[0]).toInt().coerceIn(0, w - 1)
            val x1 = ceil(bounds[2]).toInt().coerceIn(0, w - 1)
            val y0 = (floor(bounds[1]).toInt() - rowOffset).coerceIn(0, h - 1)
            val y1 = (ceil(bounds[3]).toInt() - rowOffset).coerceIn(0, h - 1)
            if (x1 < x0 || y1 < y0) continue
            val bw = x1 - x0 + 1
            val bh = y1 - y0 + 1
            val out = IntArray(bw * bh)
            for (y in y0..y1) {
                val ay = y + rowOffset
                for (x in x0..x1) {
                    val (dx, dy) = displacementAt(x.toFloat(), ay.toFloat(), points)
                    out[(y - y0) * bw + (x - x0)] = if (dx == 0f && dy == 0f) {
                        pixels[y * w + x]
                    } else {
                        Beauty.sampleBilinear(pixels, w, h, x + dx, ay + dy - rowOffset)
                    }
                }
            }
            for (y in y0..y1) {
                System.arraycopy(out, (y - y0) * bw, pixels, y * w + x0, bw)
            }
        }
    }
}
