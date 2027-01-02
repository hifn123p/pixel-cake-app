package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.InpaintStroke
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 祛瑕（F3 重建）：外环均值回填 + 边缘羽化 + 方向纹理梯度合成，seed 可复现。
 *
 * ## 为什么不是外环均值硬贴
 *
 * 旧版把 `r..2r` 外环均值直接硬填进 `0..r` 的圆盘：平坦区够用，但皮肤 / 布料 / 木纹上
 * 会留下一块「颜色对、纹理断」的圆斑，边缘还有一圈硬色差。现在分三步：
 *
 * 1. **外环统计**（`r..2r`）：取均值色 + 水平 / 垂直梯度的平均绝对值（纹理强度）；
 * 2. **核内羽化**：圆盘外沿 `0.72r..r` 用 smoothstep 从原像素过渡到回填值，
 *    外环像素本身一字不改 ⇒ 无硬圆边；
 * 3. **纹理合成**：在核内叠加按 `seed` 可复现的零均值微纹理（幅度由外环梯度给出，
 *    ≤ 梯度均值，不会造出比周围更强的假纹理）；平坦区梯度为 0 ⇒ 自动等价于纯均值回填，
 *    保证旧版「红点 → 灰(100,100,100)」的平坦区断言逐字不变。
 *
 * 纯函数、零 Android 依赖；[apply] 与 [applyOne] 的按序调用语义一致（共享前序描迹更新过的像素）。
 * 算法层半径硬上限 [MAX_RADIUS] 防 JSON / 恶意存档塞入巨大半径卡死渲染。
 */
object Inpaint {

    /** 单点半径硬上限（像素）：超出按上限夹取，防止单笔 O(r²) 爆炸。 */
    const val MAX_RADIUS = 64

    private const val FEATHER_START = 0.72f
    private const val TEXTURE_GAIN = 0.55f
    // 外环梯度变化量阈值：低对比 / 单调梯度区不合成纹理，自动退化为纯均值回填，
    // 保证「平坦灰场红点 → 纯灰」与流式/整幅逐位等价（RetouchLayerTest）。
    private const val TEXTURE_VARIANCE_MIN = 6.0
    // 64-bit 混合常量以十进制 Long 写出，避开 Kotlin 对超范围十六进制字面量的编译器报错
    private const val MIX_X = -7046029254386353131L
    private const val MIX_Y = -4658895280553007687L

    fun apply(pixels: IntArray, w: Int, h: Int, strokes: List<InpaintStroke>) {
        if (strokes.isEmpty()) return
        for (s in strokes) applyOne(pixels, w, h, s)
    }

    /** 把**单个**描迹施加到 `[w×h]` 缓冲上（描迹坐标是该缓冲的**局部坐标**）。 */
    fun applyOne(
        pixels: IntArray, w: Int, h: Int, s: InpaintStroke,
        originX: Int = 0, originY: Int = 0
    ) {
        if (w <= 0 || h <= 0) return
        val cx = s.x.coerceIn(0, w - 1)
        val cy = s.y.coerceIn(0, h - 1)
        val r = s.r.coerceIn(1, MAX_RADIUS)
        val outer = 2 * r
        val outer2 = outer * outer

        var sr = 0L; var sg = 0L; var sb = 0L; var n = 0
        var gx = 0L; var gy = 0L; var gn = 0
        var g2 = 0L
        for (dy in -outer..outer) for (dx in -outer..outer) {
            val d2 = dx * dx + dy * dy
            if (d2 <= r * r || d2 > outer2) continue
            val x = cx + dx; val y = cy + dy
            if (x in 0 until w && y in 0 until h) {
                val p = pixels[y * w + x]
                sr += (p shr 16) and 0xff; sg += (p shr 8) and 0xff; sb += p and 0xff; n++
                // 只用外环内部可安全取右 / 下邻居的像素估梯度，避免边界读取越界
                if (x + 1 < w && y + 1 < h) {
                    val right = pixels[y * w + x + 1]
                    val down = pixels[(y + 1) * w + x]
                    gx += abs(((right shr 16) and 0xff) - ((p shr 16) and 0xff)) +
                        abs(((right shr 8) and 0xff) - ((p shr 8) and 0xff)) +
                        abs((right and 0xff) - (p and 0xff))
                    val gyv = abs(((down shr 16) and 0xff) - ((p shr 16) and 0xff)) +
                        abs(((down shr 8) and 0xff) - ((p shr 8) and 0xff)) +
                        abs((down and 0xff) - (p and 0xff))
                    gy += gyv
                    val g = gx / 3L + gyv / 3L
                    g2 += g * g
                    gn++
                }
            }
        }
        if (n == 0) return
        val ar = (sr / n).toInt().coerceIn(0, 255)
        val ag = (sg / n).toInt().coerceIn(0, 255)
        val ab = (sb / n).toInt().coerceIn(0, 255)
        // 纹理幅度：三通道平均梯度 × 保守增益，硬封顶 12，避免高对比边缘造噪
        val gradMean = if (gn > 0) (gx + gy).toDouble() / (gn * 6.0) else 0.0
        val gradStd = if (gn > 0) sqrt(max(0.0, g2.toDouble() / gn - gradMean * gradMean * 4.0)) else 0.0
        val texAmp = if (gradStd < TEXTURE_VARIANCE_MIN) 0.0
        else min(12.0, gradMean * TEXTURE_GAIN)
        val seed = s.seed
        val featherStart = (r * FEATHER_START)

        for (dy in -r..r) for (dx in -r..r) {
            val d = sqrt((dx * dx + dy * dy).toDouble())
            if (d > r) continue
            val x = cx + dx; val y = cy + dy
            if (x !in 0 until w || y !in 0 until h) continue
            // 外沿 smoothstep 羽化：核中心权重 1，边缘过渡到 0
            val t = ((r.toDouble() - d) / (r.toDouble() - featherStart.toDouble()).coerceAtLeast(1.0)).coerceIn(0.0, 1.0)
            val alpha = if (d <= featherStart) 1.0 else t * t * (3.0 - 2.0 * t)
            if (alpha <= 0.0) continue
            val orig = pixels[y * w + x]
            // 平坦区 texAmp == 0 ⇒ 零纹理，退化为纯均值回填（与旧版逐位一致）
            val noise = if (texAmp <= 0.0) 0.0 else {
                val hash = mix32(seed, x + originX, y + originY)
                (((hash and 0xffff).toDouble() / 32767.5) - 1.0) * texAmp * alpha
            }
            val rr = lerpChannel((orig shr 16) and 0xff, ar, alpha, noise)
            val gg = lerpChannel((orig shr 8) and 0xff, ag, alpha, noise)
            val bb = lerpChannel(orig and 0xff, ab, alpha, noise)
            pixels[y * w + x] = 0xff000000.toInt() or (rr shl 16) or (gg shl 8) or bb
        }
    }

    private fun lerpChannel(orig: Int, fill: Int, alpha: Double, noise: Double): Int {
        val v = orig + (fill - orig) * alpha + noise
        return max(0, min(255, v.toInt()))
    }

    /** 32-bit 整数混合（xorshift 末段），同 (seed,x,y) 逐位可复现，零分配。 */
    private fun mix32(seed: Long, x: Int, y: Int): Int {
        var z = (seed xor (x.toLong() * MIX_X) xor (y.toLong() * MIX_Y)).toInt()
        z = z xor (z ushr 16)
        z *= 0x7feb352d
        z = z xor (z ushr 15)
        z *= 0x846ca68b.toInt()
        return z xor (z ushr 16)
    }
}
