package com.hifn.pixelcake.ui.camera

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 取景 / 缩略图解码的降采样决策（纯 JVM：只测 [sampleSizeFor]，位图解码本身要 Android）。
 *
 * 约定：解码后长边落在 `[maxEdge, 2 × maxEdge)`。低于 `maxEdge` 是白丢画质，
 * 高到 2 倍以上就是白解码像素 —— 10fps 的取景里两者都会被放大成肉眼可见的问题。
 */
class CameraImagesTest {

    @Test
    fun `long edge lands between maxEdge and twice maxEdge`() {
        assertEquals(1, sampleSizeFor(1024, 683, 1280))
        assertEquals(1, sampleSizeFor(683, 1024, 1280))
        assertEquals(2, sampleSizeFor(4000, 3000, 1024))
        assertEquals(4, sampleSizeFor(6000, 4000, 1024))
        assertEquals(16, sampleSizeFor(7008, 4672, 320))
        assertEquals(8, sampleSizeFor(7008, 4672, 640))
    }

    @Test
    fun `boundary keeps the decoded edge at or above maxEdge`() {
        // 长边恰好是目标的 2 倍：降一半正好贴着目标
        assertEquals(2, sampleSizeFor(2048, 1365, 1024))
        assertEquals(2, sampleSizeFor(2049, 1365, 1024))
        // 再降一次就低于目标：必须停手
        assertEquals(4, sampleSizeFor(4096, 2731, 1024))
        assertEquals(4, sampleSizeFor(4097, 2731, 1024))
    }

    @Test
    fun `small frames and oversize budgets decode at native resolution`() {
        // 长边恰好是目标的 2 倍：降一半正好贴着目标（与上面的边界约定一致）
        assertEquals(2, sampleSizeFor(640, 480, 320))
        assertEquals(1, sampleSizeFor(1, 1, 1280))
        assertEquals(1, sampleSizeFor(639, 480, 320))
    }
}
