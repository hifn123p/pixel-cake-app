package com.hifn.pixelcake.core.edit.retouch

import com.hifn.pixelcake.core.edit.InpaintStroke
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 祛瑕：外环均值回填，纯函数、零 Android 依赖测试。 */
class InpaintTest {

    private fun buildGray(w: Int, h: Int, dot: Pair<Int, Int>? = null, dotR: Int = 2): IntArray {
        val px = IntArray(w * h)
        for (i in px.indices) px[i] = 0xff000000.toInt() or (100 shl 16) or (100 shl 8) or 100
        if (dot != null) {
            val (cx, cy) = dot
            for (dy in -dotR..dotR) for (dx in -dotR..dotR) {
                if (dx * dx + dy * dy > dotR * dotR) continue
                val x = cx + dx; val y = cy + dy
                if (x in 0 until w && y in 0 until h) {
                    px[y * w + x] = 0xff000000.toInt() or (255 shl 16) // 红点
                }
            }
        }
        return px
    }

    @Test
    fun fillsBlemishWithNeighborhoodMean() {
        val w = 20; val h = 20
        val px = buildGray(w, h, dot = 10 to 10)
        Inpaint.apply(px, w, h, listOf(InpaintStroke(10, 10, 2)))
        // 红点外环全是灰(100)，回填后中心点应等于灰(100,100,100)。
        assertEquals("中心点应被回填为灰", 0xff000000.toInt() or (100 shl 16) or (100 shl 8) or 100, px[10 * w + 10])
    }

    @Test
    fun noOpWhenEmpty() {
        val px = buildGray(20, 20, dot = 10 to 10)
        val copy = px.copyOf()
        Inpaint.apply(px, 20, 20, emptyList())
        assertEquals("无描迹应完全不动", copy.contentHashCode(), px.contentHashCode())
    }

    @Test
    fun removesMultipleBlemishes() {
        val w = 30; val h = 30
        val px = buildGray(w, h, dot = 8 to 8)
        // 在 (22,22) 再补一个红点
        for (dy in -2..2) for (dx in -2..2) {
            if (dx * dx + dy * dy <= 4) px[(22 + dy) * w + (22 + dx)] = 0xff000000.toInt() or (255 shl 16)
        }
        Inpaint.apply(px, w, h, listOf(InpaintStroke(8, 8, 2), InpaintStroke(22, 22, 2)))
        assertEquals(0xff000000.toInt() or (100 shl 16) or (100 shl 8) or 100, px[8 * w + 8])
        assertEquals(0xff000000.toInt() or (100 shl 16) or (100 shl 8) or 100, px[22 * w + 22])
    }

    @Test
    fun featherKeepsOuterRingUntouchedAndSeedIsReproducible() {
        val w = 40; val h = 40
        val base = textured(w, h)
        val a = base.copyOf()
        val b = base.copyOf()
        Inpaint.apply(a, w, h, listOf(InpaintStroke(20, 20, 6, seed = 4242L)))
        Inpaint.apply(b, w, h, listOf(InpaintStroke(20, 20, 6, seed = 4242L)))
        assertEquals("同 seed 逐位可复现", a.contentHashCode(), b.contentHashCode())
        // 外环 r..2r 之外的像素必须一字未改
        for (y in 0 until h) for (x in 0 until w) {
            val d2 = (x - 20) * (x - 20) + (y - 20) * (y - 20)
            if (d2 > 12 * 12) {
                assertEquals("外环之外不得改动 ($x,$y)", base[y * w + x], a[y * w + x])
            }
        }
        // 核内应接近外环均值，不再残留高亮瑕疵
        val c = a[20 * w + 20]
        assertTrue("红点被移除", ((c shr 16) and 0xff) < 160)
        // 条纹纹理应通过合成被带入核内：同一 seed 下核内出现至少两种亮度
        val lum = HashSet<Int>()
        for (y in 16..24) for (x in 16..24) lum.add((a[y * w + x] shr 16) and 0xff)
        assertTrue("条纹纹理合成应保留核内明暗层次", lum.size >= 3)
    }

    @Test
    fun differentSeedsProduceDifferentTexture() {
        val w = 40; val h = 40
        val base = textured(w, h)
        val a = base.copyOf(); val b = base.copyOf()
        Inpaint.apply(a, w, h, listOf(InpaintStroke(20, 20, 6, seed = 1L)))
        Inpaint.apply(b, w, h, listOf(InpaintStroke(20, 20, 6, seed = 2L)))
        assertTrue("不同 seed 应产生不同纹理", a.contentHashCode() != b.contentHashCode())
    }

    @Test
    fun radiusIsHardCapped() {
        val w = 30; val h = 30
        val px = buildGray(w, h, dot = 15 to 15, dotR = 2)
        // 恶意大半径不得越界或卡死，行为与 MAX_RADIUS 等价
        val a = px.copyOf(); val b = px.copyOf()
        Inpaint.applyOne(a, w, h, InpaintStroke(15, 15, 10_000))
        Inpaint.applyOne(b, w, h, InpaintStroke(15, 15, Inpaint.MAX_RADIUS))
        assertEquals(a.contentHashCode(), b.contentHashCode())
        assertEquals(0xff000000.toInt() or (100 shl 16) or (100 shl 8) or 100, a[15 * w + 15])
    }

    /** 有方向纹理的底图：水平条纹 + 轻微梯度，用于验证纹理合成不破坏条纹连续性。 */
    private fun textured(w: Int, h: Int): IntArray {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val v = 90 + (y % 4) * 10 + (x / 8)
            px[y * w + x] = 0xff000000.toInt() or (v shl 16) or (v shl 8) or v
        }
        for (dy in -2..2) for (dx in -2..2) {
            if (dx * dx + dy * dy <= 4) {
                px[(20 + dy) * w + (20 + dx)] = 0xff000000.toInt() or (240 shl 16)
            }
        }
        return px
    }
}
