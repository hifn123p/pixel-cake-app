package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.NormalizedStroke
import com.hifn.pixelcake.core.edit.RetouchMask

/**
 * 美白提亮（批次 E）：皮肤蒙版内提亮 + 去黄，RGB 近似 Lab 的 L/b 两通道。
 *
 * - 提亮：向白方向软推，推力随当前亮度衰减（高光保护）—— 已经很亮的皮肤
 *   几乎不动，防过曝丢层次；暗肤色推力大，符合「提亮」的感知预期。
 * - 去黄：黄度 = (R+G)/2 − B 为正时回调（补 B、微压 R/G），
 *   近似 Lab b 通道往中性拉；不黄的像素不被强行改色。
 * - 强度 0 或蒙版权重 0 ⇒ 逐像素不变；`mask == null` 不执行（全仓约定）。
 *
 * 纯函数、零 Android 依赖，JVM 单测覆盖参数计算。
 */
object SkinBrighten {

    /** 满强度满蒙版时的最大提亮推力（向白插值的比例上限）。 */
    const val MAX_LIFT = 0.28f

    /** 去黄回调比例（黄度的多少被补回 B 通道）。 */
    const val DEYELLOW = 0.35f

    /**
     * 单像素变换（8-bit 通道）。[k] = 强度 × 蒙版权重（0..1）。
     * 返回打包的 RGB（不含 alpha），供 [apply] 与单测共用同一口径。
     */
    fun transform(r: Int, g: Int, b: Int, k: Float): Int {
        val kk = k.coerceIn(0f, 1f)
        if (kk <= 0f) return (r shl 16) or (g shl 8) or b
        var fr = r.toFloat()
        var fg = g.toFloat()
        var fb = b.toFloat()
        // 去黄：只回调过量的黄，不制造蓝色
        val yellow = (fr + fg) * 0.5f - fb
        if (yellow > 0f) {
            fb += yellow * DEYELLOW * kk
            fr -= yellow * 0.08f * kk
            fg -= yellow * 0.04f * kk
        }
        // 提亮：推力随亮度衰减（高光保护），三通道同比例向白插值保色相
        val luma = (0.2126f * fr + 0.7152f * fg + 0.0722f * fb) / 255f
        val lift = MAX_LIFT * kk * (1f - luma).coerceIn(0f, 1f)
        fr += (255f - fr) * lift
        fg += (255f - fg) * lift
        fb += (255f - fb) * lift
        val nr = fr.toInt().coerceIn(0, 255)
        val ng = fg.toInt().coerceIn(0, 255)
        val nb = fb.toInt().coerceIn(0, 255)
        return (nr shl 16) or (ng shl 8) or nb
    }

    /**
     * 施加到 `[w×h]` 缓冲（可为分带窗口，[rowOffset] = 窗口首行的绝对行号，
     * 蒙版采样用绝对坐标 —— 与磨皮分带同一口径）。
     */
    fun apply(
        pixels: IntArray, w: Int, h: Int,
        strength: Float, mask: RetouchMask?, rowOffset: Int = 0
    ) {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0f) return
        val skin = mask ?: return
        for (y in 0 until h) {
            val base = y * w
            for (x in 0 until w) {
                val m = skin.sample(x, y + rowOffset)
                if (m <= 0f) continue
                val i = base + x
                val p = pixels[i]
                val rgb = transform(
                    (p shr 16) and 0xff, (p shr 8) and 0xff, p and 0xff, s * m
                )
                pixels[i] = (p and 0xff000000.toInt()) or rgb
            }
        }
    }
}

/**
 * 自动祛痘（批次 E）：皮肤区高频残差异常检测 + 低频修复填充。
 *
 * ## 算法
 *
 * 低频参考 = box blur（半径按短边比例，分辨率无关）；残差分数 =
 * 暗残差（低频亮度 − 原图亮度，痘/斑比周围暗）+ 0.7 × 红残差
 * （原图红度 − 低频红度，炎症痘比周围红）。分数超阈值且在皮肤蒙版内
 * ⇒ 向低频色混合填充，混合量随超阈程度与强度增长、封顶 [MAX_BLEND]
 * （保留一点原纹理，不糊成塑料）。
 *
 * ## 护栏
 *
 * - 阈值随强度下降（强度低 = 只修最明显的，强度高 = 更敏感），
 *   见 [thresholdFor]；强度 0 整段跳过。
 * - 蒙版权重 < [MIN_MASK] 不检测（皮肤边缘/五官不碰）。
 * - 排除区（用户「祛痘擦回」描迹）内不检测不填充 —— 痣/雀斑被误修时擦回。
 * - `mask == null` 不执行（全仓约定，自动流水线降级时靠它关停）。
 *
 * 分带：调用方（RetouchLayer）给自带 halo 的窗口 + [rowOffset]，
 * 本函数只写核心行之外的约定由调用方保证（窗口内全写、核心行回写）。
 */
object AutoBlemish {

    /** 填充混合上限：保留 15% 原像素纹理。 */
    const val MAX_BLEND = 0.85f

    /** 蒙版权重下限：低于它视为非皮肤，不检测。 */
    const val MIN_MASK = 0.35f

    /** 低频半径占短边比例（分辨率无关，预览/导出同观感）。 */
    const val RADIUS_NORM = 0.006f

    /** 由整图短边算低频半径像素（钳 2..32，防极端尺寸）。 */
    fun radiusPxFor(shortEdge: Int): Int =
        (shortEdge * RADIUS_NORM).toInt().coerceIn(2, 32)

    /** 检测阈值（8-bit 残差单位）：强度 0→28（只修最明显），强度 1→10（敏感）。 */
    fun thresholdFor(strength: Float): Float =
        28f - 18f * strength.coerceIn(0f, 1f)

    /**
     * 残差分数（纯逻辑，单测钉死）：暗残差 + 0.7×红残差。
     * 正值 = 比周围更暗/更红（瑕疵候选）；负值 = 更亮（高光/油光，不修）。
     */
    fun residualScore(
        r: Int, g: Int, b: Int,
        lowR: Int, lowG: Int, lowB: Int
    ): Float {
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val lowLuma = 0.2126f * lowR + 0.7152f * lowG + 0.0722f * lowB
        val redness = r - (g + b) * 0.5f
        val lowRedness = lowR - (lowG + lowB) * 0.5f
        return (lowLuma - luma) + 0.7f * (redness - lowRedness)
    }

    /** 填充混合量：超阈越多混得越多，强度与蒙版共同缩放，封顶 [MAX_BLEND]。 */
    fun blendFor(score: Float, strength: Float, maskWeight: Float): Float {
        val over = (score - thresholdFor(strength)).coerceAtLeast(0f)
        val t = (over / 24f).coerceIn(0f, 1f)
        return (strength.coerceIn(0f, 1f) * maskWeight.coerceIn(0f, 1f) * t)
            .coerceAtMost(MAX_BLEND)
    }

    /**
     * 施加到 `[w×h]` 缓冲（可为分带窗口）。
     *
     * @param radiusPx 低频半径（整图短边口径，见 [radiusPxFor]；窗口须自带 ≥ radiusPx 的 halo）
     * @param exclusions 归一化排除区描迹（x/y 相对整图，r 相对整图短边）
     * @param imageW 整图宽（排除区换算用；整幅调用时 = [w]）
     * @param imageH 整图高
     * @param rowOffset 窗口首行的绝对行号（蒙版与排除区都用绝对坐标）
     */
    fun apply(
        pixels: IntArray, w: Int, h: Int,
        strength: Float, mask: RetouchMask?, radiusPx: Int,
        exclusions: List<NormalizedStroke> = emptyList(),
        imageW: Int = w, imageH: Int = h, rowOffset: Int = 0
    ) {
        val s = strength.coerceIn(0f, 1f)
        if (s <= 0f || w <= 0 || h <= 0) return
        val skin = mask ?: return
        val radius = radiusPx.coerceAtLeast(1)
        val low = boxBlur(pixels, w, h, radius)
        val excluded = exclusionGrid(exclusions, w, h, imageW, imageH, rowOffset)
        val threshold = thresholdFor(s)
        for (y in 0 until h) {
            val base = y * w
            for (x in 0 until w) {
                val m = skin.sample(x, y + rowOffset)
                if (m < MIN_MASK) continue
                val i = base + x
                if (excluded != null && excluded[i]) continue
                val p = pixels[i]
                val lp = low[i]
                val score = residualScore(
                    (p shr 16) and 0xff, (p shr 8) and 0xff, p and 0xff,
                    (lp shr 16) and 0xff, (lp shr 8) and 0xff, lp and 0xff
                )
                if (score <= threshold) continue
                val blend = blendFor(score, s, m)
                if (blend <= 0f) continue
                val nr = mixChannel((p shr 16) and 0xff, (lp shr 16) and 0xff, blend)
                val ng = mixChannel((p shr 8) and 0xff, (lp shr 8) and 0xff, blend)
                val nb = mixChannel(p and 0xff, lp and 0xff, blend)
                pixels[i] = (p and 0xff000000.toInt()) or (nr shl 16) or (ng shl 8) or nb
            }
        }
    }

    private fun mixChannel(from: Int, to: Int, blend: Float): Int =
        (from + (to - from) * blend).toInt().coerceIn(0, 255)

    /** 把归一化排除区栅格化到当前窗口（无排除区返回 null，零分配）。 */
    private fun exclusionGrid(
        exclusions: List<NormalizedStroke>,
        w: Int, h: Int, imageW: Int, imageH: Int, rowOffset: Int
    ): BooleanArray? {
        if (exclusions.isEmpty() || imageW <= 0 || imageH <= 0) return null
        val grid = BooleanArray(w * h)
        val shortEdge = minOf(imageW, imageH).toFloat()
        for (stroke in exclusions) {
            val cx = stroke.x * imageW
            val cy = stroke.y * imageH - rowOffset
            val r = (stroke.r * shortEdge).coerceAtLeast(1f)
            val x0 = (cx - r).toInt().coerceIn(0, w - 1)
            val x1 = (cx + r).toInt().coerceIn(0, w - 1)
            val y0 = (cy - r).toInt().coerceIn(0, h - 1)
            val y1 = (cy + r).toInt().coerceIn(0, h - 1)
            if (cx + r < 0f || cx - r > w - 1 || cy + r < 0f || cy - r > h - 1) continue
            for (yy in y0..y1) {
                for (xx in x0..x1) {
                    val dx = xx - cx
                    val dy = yy - cy
                    if (dx * dx + dy * dy <= r * r) grid[yy * w + xx] = true
                }
            }
        }
        return grid
    }

    /** 分离式 box blur（滑动窗口，O(n) 与半径无关）。与 NeutralGray 同口径的整数实现。 */
    private fun boxBlur(src: IntArray, w: Int, h: Int, r: Int): IntArray {
        val tmp = IntArray(src.size)
        val out = IntArray(src.size)
        boxPass(src, tmp, w, h, r, horizontal = true)
        boxPass(tmp, out, w, h, r, horizontal = false)
        return out
    }

    private fun boxPass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int, horizontal: Boolean) {
        val len = if (horizontal) w else h
        val win = r * 2 + 1
        val invWin = 1.0 / win + 1e-9
        for (major in 0 until (if (horizontal) h else w)) {
            var accR = 0L
            var accG = 0L
            var accB = 0L
            for (k in -r..r) {
                val idx = if (horizontal) major * w + k.coerceIn(0, w - 1)
                else k.coerceIn(0, h - 1) * w + major
                accR += (src[idx] shr 16) and 0xff
                accG += (src[idx] shr 8) and 0xff
                accB += src[idx] and 0xff
            }
            for (minor in 0 until len) {
                val outIdx = if (horizontal) major * w + minor else minor * w + major
                val nr = (accR * invWin).toInt().coerceIn(0, 255)
                val ng = (accG * invWin).toInt().coerceIn(0, 255)
                val nb = (accB * invWin).toInt().coerceIn(0, 255)
                dst[outIdx] = (0xff shl 24) or (nr shl 16) or (ng shl 8) or nb
                val left = minor - r
                val right = minor + r + 1
                val li = if (horizontal) major * w + left.coerceIn(0, w - 1)
                else left.coerceIn(0, h - 1) * w + major
                val ri = if (horizontal) major * w + right.coerceIn(0, w - 1)
                else right.coerceIn(0, h - 1) * w + major
                accR += ((src[ri] shr 16) and 0xff) - ((src[li] shr 16) and 0xff)
                accG += ((src[ri] shr 8) and 0xff) - ((src[li] shr 8) and 0xff)
                accB += (src[ri] and 0xff) - (src[li] and 0xff)
            }
        }
    }
}
