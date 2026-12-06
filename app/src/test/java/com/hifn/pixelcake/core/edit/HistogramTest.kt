package com.hifn.pixelcake.core.edit

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [Histogram] 纯函数的回归钉子。
 *
 * 只覆盖**仍在生产链路上**的入口：[Histogram.normalize] 的峰值归一
 *（UI 直接拿它当高度画曲线底图）。
 *
 * 历史注记：`clippedMedian` / `meanShift` 曾在这里各有一组断言，但前者 KDoc 描述的
 * 「测光表（点按测光 / 自动曝光）」与后者 KDoc 声明的面板控件在**全仓都不存在** ——
 * 纯死代码，已连同断言一并删除（v0.9.x）。
 */
class HistogramTest {

    @Test
    fun normalize_peakBinMapsToOne() {
        val out = Histogram.normalize(intArrayOf(0, 10, 5, 0))
        assertEquals(0f, out[0], 1e-6f)
        assertEquals(1f, out[1], 1e-6f)
        assertEquals(0.5f, out[2], 1e-6f)
    }

    @Test
    fun normalize_allZeroStaysZero() {
        val out = Histogram.normalize(IntArray(4))
        assertEquals(0f, out.max(), 1e-6f)
    }
}
