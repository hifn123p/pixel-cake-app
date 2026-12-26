package com.hifn.pixelcake.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/** 批次 G：组级对齐死区/钳制/锚状态 + 白平衡双模式缩放。 */
class GroupConsistencyTest {

    private val base = EditParams(exposureEv = 0.1f, temperature = 0.05f)

    private fun skin(r: Float, g: Float, b: Float) =
        AutoParams.SkinStats(r, g, b, coverage = 0.1f)

    @Test
    fun smallDriftFallsInDeadband() {
        val anchor = skin(0.56f, 0.44f, 0.36f)
        // 漂移按线性光算 EV：编码域 +0.01 已是 0.066EV（超 0.06 死区），
        // 这里 +0.005 ≈ 0.033EV，才真落在死区内。
        val current = skin(0.565f, 0.445f, 0.365f)
        val al = GroupConsistency.align(base, current, anchor)
        assertEquals(0f, al.exposureDeltaEv, 0f)
        assertEquals(0f, al.temperatureDelta, 0f)
        assertSame(base, al.params)
        // 漂移本身仍如实上报（日志可核对）
        assertTrue(abs(al.driftEv) < GroupConsistency.DRIFT_DEADBAND_EV)
    }

    @Test
    fun brighterSkinAlignsDownTowardAnchor() {
        val anchor = skin(0.50f, 0.40f, 0.34f)
        val current = skin(0.68f, 0.55f, 0.46f)
        val al = GroupConsistency.align(base, current, anchor)
        assertTrue(al.driftEv > 0f)
        assertTrue(al.exposureDeltaEv < 0f)
        assertTrue(al.exposureDeltaEv >= -GroupConsistency.MAX_ALIGN_EXPOSURE_EV)
        assertEquals(
            base.exposureEv + al.exposureDeltaEv, al.params.exposureEv, 1e-6f
        )
    }

    @Test
    fun hugeDriftClampedToAlignCap() {
        val anchor = skin(0.35f, 0.27f, 0.22f)
        val current = skin(0.90f, 0.78f, 0.68f)
        val al = GroupConsistency.align(base, current, anchor)
        assertEquals(
            -GroupConsistency.MAX_ALIGN_EXPOSURE_EV, al.exposureDeltaEv, 1e-6f
        )
    }

    @Test
    fun warmerSkinCoolsTowardAnchor() {
        val anchor = skin(0.56f, 0.44f, 0.40f) // R/B=1.4
        val current = skin(0.62f, 0.44f, 0.34f) // R/B≈1.82，更暖
        val al = GroupConsistency.align(base, current, anchor)
        assertTrue(al.driftTemp > 0f)
        assertTrue(al.temperatureDelta < 0f)
        assertTrue(abs(al.temperatureDelta) <= GroupConsistency.MAX_ALIGN_TEMPERATURE)
    }

    @Test
    fun ambienceKeepsWarmthInAlignment() {
        val anchor = skin(0.56f, 0.44f, 0.40f)
        val current = skin(0.62f, 0.44f, 0.34f)
        val standard = GroupConsistency.align(base, current, anchor)
        val ambience = GroupConsistency.align(
            base, current, anchor, AutoParams.WhiteBalanceMode.Ambience
        )
        assertEquals(
            standard.temperatureDelta * AutoParams.AMBIENCE_WARM_KEEP,
            ambience.temperatureDelta, 1e-6f
        )
    }

    @Test
    fun unreliableStatsDoNothing() {
        val anchor = skin(0.56f, 0.44f, 0.36f)
        val al = GroupConsistency.align(base, null, anchor)
        assertSame(base, al.params)
        assertEquals(0f, al.driftEv, 0f)
        val al2 = GroupConsistency.align(
            base, AutoParams.SkinStats(0.5f, 0.4f, 0.3f, coverage = 0.001f), anchor
        )
        assertSame(base, al2.params)
    }

    @Test
    fun anchorHolderLifecycle() {
        val holder = GroupAnchor()
        assertNull(holder.alignmentTarget())
        val stats = skin(0.56f, 0.44f, 0.36f)
        holder.setAnchor(stats, "DSC1.ARW", "portra")
        assertEquals(stats, holder.alignmentTarget())
        // 显式基准 + 同步开 → 对齐目标切到基准肤色
        val baselineStats = skin(0.60f, 0.48f, 0.40f)
        holder.setBaseline(base, RetouchState(), baselineStats, "编辑器当前调法")
        assertEquals(stats, holder.alignmentTarget())
        holder.syncEnabled = true
        assertEquals(baselineStats, holder.alignmentTarget())
        // 换组重置只清自动锚，显式基准保留
        holder.resetAnchor()
        assertNull(holder.anchorStats)
        assertEquals(baselineStats, holder.alignmentTarget())
        holder.clearAll()
        assertNull(holder.baselineParams)
        assertTrue(!holder.syncEnabled)
    }

    @Test
    fun wbModeScaling() {
        // 标准档原样；氛围档去暖（负）只保留 35%、补暖保留 70%
        assertEquals(
            -0.06f,
            AutoParams.scaleTemperatureDelta(
                -0.06f, AutoParams.WhiteBalanceMode.Standard
            ), 1e-6f
        )
        assertEquals(
            -0.021f,
            AutoParams.scaleTemperatureDelta(
                -0.06f, AutoParams.WhiteBalanceMode.Ambience
            ), 1e-6f
        )
        assertEquals(
            0.042f,
            AutoParams.scaleTemperatureDelta(
                0.06f, AutoParams.WhiteBalanceMode.Ambience
            ), 1e-6f
        )
    }

    @Test
    fun correctRespectsWbMode() {
        // 偏暖皮肤 R/B=2.2：标准档温度修正封顶 -0.06，氛围档只修 -0.021
        val warm = skin(0.66f, 0.44f, 0.30f)
        val standard = AutoParams.correct(base, warm)
        val ambience = AutoParams.correct(
            base, warm, AutoParams.WhiteBalanceMode.Ambience
        )
        assertEquals(-AutoParams.MAX_TEMPERATURE_DELTA, standard.temperatureDelta, 1e-6f)
        assertEquals(-0.021f, ambience.temperatureDelta, 1e-4f)
    }
}
