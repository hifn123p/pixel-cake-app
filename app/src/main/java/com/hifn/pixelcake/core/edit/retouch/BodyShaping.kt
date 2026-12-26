package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.edit.RetouchMask
import kotlin.math.abs
import kotlin.math.exp

/**
 * 修形-身（批次 H）：分割蒙版轮廓瘦腰/瘦臂 + 拉腿（背景保护）。
 *
 * ## 方法（无姿态模型时的轮廓近似，评估结论见审计 §7 H）
 *
 * 人物蒙版逐行取左右轮廓（[analyze] 粗采样），腰带/上身带内把轮廓
 * 向中线内收：输出像素靠近轮廓时，后向映射采更靠外的源点（与
 * [Beauty]/[LandmarkLiquify] 同一位移场框架），位移按人体宽度封顶、
 * 随距轮廓距离高斯衰减、随纵向带权重平滑进出。瘦臂是上身带的同一
 * 机制 —— 无姿态锚点分不清手臂与躯干轮廓，这是如实标注的近似，
 * 强度上限比瘦腰更保守。
 *
 * 拉腿：髋线以下纵向拉伸（源 y 向髋线压缩采样，腿在画面里变长，
 * 脚向下延伸进原背景区）。**背景保护检查**：拉伸区内人物蒙版外的
 * 边缘复杂度（梯度均值）过高（栏杆/砖墙/直线背景）时整项降级
 * 不生效并返回原因 —— 直线被拉弯一眼假，宁可不拉。
 *
 * ## 口径
 *
 * - 强度 0 逐像素不变；无人物蒙版 = 不执行（调用方标注降级）；
 * - 自动流水线恒关（同修形口径，Policy 不组装这些字段）；
 * - 预览/导出同一算子同一参数（位移按人体尺寸归一化）。
 */
object BodyShaping {

    /** 瘦腰位移上限（× 人体半宽）。 */
    const val MAX_WAIST = 0.10f

    /** 瘦臂位移上限（× 人体半宽；近似机制，更保守）。 */
    const val MAX_ARM = 0.06f

    /** 拉腿满强度拉伸比例（下半身长度 +6% 封顶）。 */
    const val MAX_LEG_STRETCH = 0.06f

    /** 背景复杂度门槛：拉伸区背景梯度均值高于它则拉腿降级。 */
    const val BG_COMPLEXITY_LIMIT = 0.055f

    /** 髋线位置（人物 bbox 高度比例）：其下视为下半身。 */
    const val HIP_V = 0.52f

    /**
     * 人物轮廓分析（渲染像素坐标）：bbox + 逐采样行左右轮廓。
     * [rowYs]/[lefts]/[rights] 等长，行间线性插值。
     */
    data class Contour(
        val left: Float, val top: Float, val right: Float, val bottom: Float,
        val rowYs: FloatArray, val lefts: FloatArray, val rights: FloatArray
    ) {
        val width: Float get() = right - left
        val height: Float get() = bottom - top

        /** 某绝对行 y 的左右轮廓（插值）；bbox 外返回 null。 */
        fun extentAt(y: Float): Pair<Float, Float>? {
            if (y < top || y > bottom || rowYs.isEmpty()) return null
            if (rowYs.size == 1) return lefts[0] to rights[0]
            var i = 0
            while (i < rowYs.size - 2 && rowYs[i + 1] < y) i++
            val y0 = rowYs[i]
            val y1 = rowYs[i + 1]
            val t = if (y1 > y0) ((y - y0) / (y1 - y0)).coerceIn(0f, 1f) else 0f
            return (lefts[i] + (lefts[i + 1] - lefts[i]) * t) to
                (rights[i] + (rights[i + 1] - rights[i]) * t)
        }
    }

    /**
     * 粗采样人物轮廓：采样网格约 256×256（蒙版本身是 256² 网格，
     * 采更密没有信息增益）。覆盖太小/退化返回 null（降级不执行）。
     */
    fun analyze(mask: RetouchMask, w: Int, h: Int): Contour? {
        if (w <= 0 || h <= 0) return null
        val stepX = maxOf(1, w / 256)
        val stepY = maxOf(1, h / 256)
        val ys = ArrayList<Float>()
        val ls = ArrayList<Float>()
        val rs = ArrayList<Float>()
        var minX = Float.MAX_VALUE
        var maxX = -Float.MAX_VALUE
        var y = 0
        while (y < h) {
            var left = -1f
            var right = -1f
            var x = 0
            while (x < w) {
                if (mask.sample(x, y) > 0.5f) {
                    if (left < 0f) left = x.toFloat()
                    right = x.toFloat()
                }
                x += stepX
            }
            if (left >= 0f && right > left) {
                ys.add(y.toFloat())
                ls.add(left)
                rs.add(right)
                if (left < minX) minX = left
                if (right > maxX) maxX = right
            }
            y += stepY
        }
        if (ys.size < 8) return null
        val top = ys.first()
        val bottom = ys.last()
        // 人体太小（远景小人）轮廓不可信：宽或高不足整图 4% 不修形
        if (maxX - minX < w * 0.04f || bottom - top < h * 0.04f) return null
        return Contour(
            left = minX, top = top, right = maxX, bottom = bottom,
            rowYs = ys.toFloatArray(),
            lefts = ls.toFloatArray(),
            rights = rs.toFloatArray()
        )
    }

    private fun List<Float>.toFloatArray(): FloatArray {
        val out = FloatArray(size)
        for (i in indices) out[i] = this[i]
        return out
    }

    /** 纵向带权重：中心 1、边缘平滑到 0（高斯，v 为 bbox 内比例）。 */
    fun bandWeight(v: Float, center: Float, width: Float): Float {
        val d = (v - center) / width
        return exp(-d * d)
    }

    /** 腰带权重（中心略低于 bbox 中点）。 */
    fun waistWeight(v: Float): Float = bandWeight(v, 0.54f, 0.16f)

    /** 上身带权重（瘦臂近似区）。 */
    fun armWeight(v: Float): Float = bandWeight(v, 0.32f, 0.15f)

    /**
     * 轮廓内收的后向映射水平位移（纯函数）：输出点 x 应采的源 x 偏移。
     * 靠近左轮廓时采更左（偏移负）、靠近右轮廓采更右（偏移正），
     * 中线附近为 0 —— 轮廓被拉进来、内部纹理平滑压缩。
     */
    fun slimDisplacementX(
        x: Float, y: Float, contour: Contour,
        waist: Float, arm: Float
    ): Float {
        val extent = contour.extentAt(y) ?: return 0f
        val (left, right) = extent
        val halfW = (right - left) * 0.5f
        if (halfW <= 0f) return 0f
        val v = (y - contour.top) / contour.height.coerceAtLeast(1f)
        val shift = halfW * (
            waist.coerceIn(0f, 1f) * MAX_WAIST * waistWeight(v) +
                arm.coerceIn(0f, 1f) * MAX_ARM * armWeight(v)
            )
        if (shift <= 0f) return 0f
        // 距最近轮廓的距离（像素）；影响带宽 = 半宽的 45%
        val distLeft = x - left
        val distRight = right - x
        val band = halfW * 0.9f
        return when {
            distLeft < distRight -> {
                if (distLeft < -band || distLeft > band) 0f
                else -shift * exp(-(distLeft / band) * (distLeft / band))
            }
            else -> {
                if (distRight < -band || distRight > band) 0f
                else shift * exp(-(distRight / band) * (distRight / band))
            }
        }
    }

    /**
     * 拉腿决策（纯函数）：返回实际拉伸比例；背景太复杂返回 0（降级）。
     * [complexity] 为拉伸区背景梯度均值（0..1 量级）。
     */
    fun legStretchFactor(strength: Float, complexity: Float): Float {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0f) return 0f
        if (complexity > BG_COMPLEXITY_LIMIT) return 0f
        // 复杂度接近门槛时先衰减再截断，避免临界画面拉出可见弯曲
        val damp = (1f - (complexity / BG_COMPLEXITY_LIMIT) * 0.5f)
            .coerceIn(0.5f, 1f)
        return s * MAX_LEG_STRETCH * damp
    }

    /**
     * 拉伸区背景复杂度：人物蒙版外像素的亮度梯度均值（步长采样）。
     * 区域 = 髋线以下、人物 bbox 横向外扩 20% 的带。
     */
    fun backgroundComplexity(
        pixels: IntArray, w: Int, h: Int,
        mask: RetouchMask, contour: Contour, rowOffset: Int = 0
    ): Float {
        val hipY = contour.top + contour.height * HIP_V
        val x0 = (contour.left - contour.width * 0.2f).toInt().coerceIn(0, w - 1)
        val x1 = (contour.right + contour.width * 0.2f).toInt().coerceIn(0, w - 1)
        val y0 = (hipY.toInt() - rowOffset).coerceIn(0, h - 1)
        val step = maxOf(1, w / 256)
        var sum = 0.0
        var n = 0.0
        var y = y0
        while (y < h - step) {
            var x = x0
            while (x < x1 - step) {
                if (mask.sample(x, y + rowOffset) < 0.3f) {
                    val p = pixels[y * w + x]
                    val px = pixels[y * w + x + step]
                    val py = pixels[(y + step) * w + x]
                    sum += abs(luma(p) - luma(px)) + abs(luma(p) - luma(py))
                    n += 1.0
                }
                x += step
            }
            y += step
        }
        return if (n > 0.0) (sum / n / 2.0).toFloat() else 0f
    }

    private fun luma(p: Int): Float =
        (0.2126f * ((p shr 16) and 0xff) +
            0.7152f * ((p shr 8) and 0xff) +
            0.0722f * (p and 0xff)) / 255f

    /**
     * 施加到 `[w×h]` 缓冲（整幅或行条带；[rowOffset] 为窗口首行绝对行号，
     * [contour] 与 [mask] 均为整图坐标）。返回降级标注（空 = 正常执行；
     * 拉腿被背景保护拦下时说明原因，瘦腰/瘦臂仍执行）。
     */
    fun apply(
        pixels: IntArray, w: Int, h: Int,
        params: BeautyParams, mask: RetouchMask, contour: Contour,
        rowOffset: Int = 0
    ): String {
        if (w <= 0 || h <= 0) return "人物轮廓不可用：身体修形跳过"
        val waist = params.waistSlender.coerceIn(0f, 1f)
        val arm = params.armSlim.coerceIn(0f, 1f)
        val leg = params.legStretch.coerceIn(0f, 1f)
        if (waist <= 0f && arm <= 0f && leg <= 0f) return ""

        var note = ""
        var stretch = 0f
        if (leg > 0f) {
            val complexity = backgroundComplexity(pixels, w, h, mask, contour, rowOffset)
            stretch = legStretchFactor(leg, complexity)
            if (stretch <= 0f) {
                note = "拉腿未生效：腿部背景纹理/边缘复杂，拉伸会弯曲背景"
            }
        }
        val hipY = contour.top + contour.height * HIP_V
        // 输出行范围：bbox 内（瘦腰/瘦臂）∪ 拉腿延伸区（bbox 底以下一小段）
        val outTop = (contour.top.toInt() - rowOffset).coerceIn(0, h - 1)
        val extend = if (stretch > 0f) {
            (contour.height * (1f - HIP_V) * stretch).toInt() + 2
        } else {
            0
        }
        val outBot = (contour.bottom.toInt() + extend - rowOffset)
            .coerceIn(outTop, h - 1)
        val x0 = (contour.left - contour.width * 0.15f).toInt().coerceIn(0, w - 1)
        val x1 = (contour.right + contour.width * 0.15f).toInt().coerceIn(0, w - 1)
        if (x1 < x0) return note
        val bw = x1 - x0 + 1
        val bh = outBot - outTop + 1
        val out = IntArray(bw * bh)
        for (y in outTop..outBot) {
            val ay = y + rowOffset
            for (x in x0..x1) {
                var sx = x.toFloat()
                var sy = ay.toFloat()
                if (waist > 0f || arm > 0f) {
                    sx += slimDisplacementX(x.toFloat(), ay.toFloat(), contour, waist, arm)
                }
                if (stretch > 0f && ay > hipY) {
                    // 纵向拉伸后向映射：源 y 向髋线压缩，横向只在人物横向
                    // 范围内满量、边缘衰减（背景不跟着拉）
                    val extent = contour.extentAt(minOf(ay.toFloat(), contour.bottom))
                    val lateral = if (extent != null) {
                        val (l, r) = extent
                        val d = when {
                            x < l -> l - x
                            x > r -> x - r
                            else -> 0f
                        }
                        exp(-(d / (contour.width * 0.12f).coerceAtLeast(1f)).let { it * it })
                    } else {
                        0f
                    }
                    sy = hipY + (ay - hipY) / (1f + stretch * lateral)
                }
                out[(y - outTop) * bw + (x - x0)] =
                    if (sx == x.toFloat() && sy == ay.toFloat()) {
                        pixels[y * w + x]
                    } else {
                        Beauty.sampleBilinear(pixels, w, h, sx, sy - rowOffset)
                    }
            }
        }
        for (y in outTop..outBot) {
            System.arraycopy(out, (y - outTop) * bw, pixels, y * w + x0, bw)
        }
        return note
    }
}
