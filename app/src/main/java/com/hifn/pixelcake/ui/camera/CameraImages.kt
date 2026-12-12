package com.hifn.pixelcake.ui.camera

import android.graphics.Bitmap
import android.graphics.BitmapFactory

/**
 * 2 的幂降采样：解码后长边落在 `[maxEdge, 2 × maxEdge)` —— 不比目标更糊，也不白解码像素。
 */
internal fun sampleSizeFor(width: Int, height: Int, maxEdge: Int): Int {
    val longEdge = maxOf(width, height)
    var sample = 1
    while (longEdge / (sample * 2) >= maxEdge && sample < 64) sample *= 2
    return sample
}

/** JPEG 字节 → 位图（长边约 [maxEdge]）。解不出来返回 null。**在后台线程调用**。 */
internal fun decodeJpeg(jpeg: ByteArray, maxEdge: Int): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val options = BitmapFactory.Options().apply {
        inSampleSize = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxEdge)
        inPreferredConfig = Bitmap.Config.ARGB_8888
    }
    return BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
}

/**
 * 取景帧解码器：**4 个位图轮转复用**（`inBitmap`）。
 *
 * 取景是 10fps 的 JPEG 翻页，一帧 1024×680 的 ARGB 约 2.8MB —— 每帧新分配就是每秒
 * 近 30MB 的原生内存 churn，GC 会被逼得很勤。这里让解码**写回旧位图的像素缓冲**：
 *
 * - 只复用**尺寸完全一致**的位图（跨尺寸复用的规则在各 Android 版本上不一致，不赌）；
 * - 环长 4：被复用的那一格是 **3 帧之前**的，界面早就不再引用它
 *   （正在显示的位图只读 —— 本项目的位图纪律在这里同样成立）；
 * - 复用失败（机身换了取景尺寸 / 系统拒绝）就退回新分配，功能不受影响。
 *
 * 不在此处 `recycle()`：位图交给 GC，避免渲染线程还在画上一帧时被回收。
 */
internal class FrameDecoder(private val maxEdge: Int) {

    private val ring = arrayOfNulls<Bitmap>(RING_SIZE)
    private var cursor = 0

    fun decode(jpeg: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        val sample = sampleSizeFor(bounds.outWidth, bounds.outHeight, maxEdge)
        val width = bounds.outWidth / sample
        val height = bounds.outHeight / sample

        val slot = ring[cursor]
        var options = freshOptions(sample)
        if (slot != null && !slot.isRecycled && slot.width == width && slot.height == height) {
            options.inBitmap = slot
        }
        var result = decodeOrNull(jpeg, options)
        if (result == null) {
            // 复用被拒或数据有问题：不带 inBitmap 再试一次
            options = freshOptions(sample)
            result = decodeOrNull(jpeg, options)
        }
        if (result == null) return null
        ring[cursor] = result
        cursor = (cursor + 1) % RING_SIZE
        return result
    }

    private fun freshOptions(sample: Int): BitmapFactory.Options =
        BitmapFactory.Options().apply {
            inSampleSize = sample
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

    private fun decodeOrNull(jpeg: ByteArray, options: BitmapFactory.Options): Bitmap? =
        try {
            BitmapFactory.decodeByteArray(jpeg, 0, jpeg.size, options)
        } catch (_: IllegalArgumentException) {
            null
        }

    private companion object {
        const val RING_SIZE = 4
    }
}
