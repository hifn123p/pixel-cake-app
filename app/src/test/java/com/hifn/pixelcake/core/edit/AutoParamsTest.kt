package com.hifn.pixelcake.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * [AutoParams] 单测（批次B，审计 02 P1-3）：保守有界、死区、幂等、
 * 统计不可靠时不动。流水线口径是「预设基底 + 原图皮肤统计」，不看已编辑图。
 */
class AutoParamsTest {

    private val base = EditParams(exposureEv = 0.1f, temperature = 0.05f)

    private fun stats(r: Float, g: Float, b: Float, coverage: Float = 0.1f) =
        AutoParams.SkinStats(r, g, b, coverage)

    @Test
    fun darkSkinGetsBoundedExposureLift() {
        // 皮肤明显偏暗（luma≈0.2）→ 提亮，但封顶 0.35 EV
        val result = AutoParams.correct(base, stats(0.28f, 0.19f, 0.15f))
        assertTrue(result.exposureDeltaEv > 0f)
        assertTrue(result.exposureDeltaEv <= AutoParams.MAX_EXPOSURE_DELTA_EV)
        assertEquals(base.exposureEv + result.exposureDeltaEv, result.params.exposureEv, 1e-6f)
    }

    @Test
    fun brightSkinGetsBoundedExposureCut() {
        val result = AutoParams.correct(base, stats(0.95f, 0.85f, 0.75f))
        assertTrue(result.exposureDeltaEv < 0f)
        assertTrue(result.exposureDeltaEv >= -AutoParams.MAX_EXPOSURE_DELTA_EV)
    }

    @Test
    fun wellExposedSkinFallsInDeadband() {
        // luma ≈ 0.46 目标附近、R/B 在合理区间 → 完全不动
        val result = AutoParams.correct(base, stats(0.56f, 0.44f, 0.36f))
        assertEquals(0f, result.exposureDeltaEv, 0f)
        assertEquals(0f, result.temperatureDelta, 0f)
        assertSame(base, result.params)
    }

    @Test
    fun coldCastWarmsAndWarmCastCoolsWithinCap() {
        // R/B = 1.0（偏冷）→ temperature 正修正；R/B = 3.0（偏暖）→ 负修正，均封顶
        val cold = AutoParams.correct(base, stats(0.45f, 0.45f, 0.45f))
        assertTrue(cold.temperatureDelta > 0f)
        assertTrue(cold.temperatureDelta <= AutoParams.MAX_TEMPERATURE_DELTA)

        val warm = AutoParams.correct(base, stats(0.75f, 0.45f, 0.25f))
        assertTrue(warm.temperatureDelta < 0f)
        assertTrue(warm.temperatureDelta >= -AutoParams.MAX_TEMPERATURE_DELTA)
    }

    @Test
    fun unreliableStatsLeaveBaseUntouched() {
        assertSame(base, AutoParams.correct(base, null).params)
        // 覆盖率太低
        assertSame(base, AutoParams.correct(base, stats(0.2f, 0.15f, 0.1f, coverage = 0.001f)).params)
        // 数值越界
        assertSame(base, AutoParams.correct(base, stats(1.5f, 0.5f, 0.5f)).params)
    }

    @Test
    fun correctionIsIdempotentFromSameBaseAndStats() {
        // 幂等口径：同一（基底, 原图统计）重复计算结果逐位一致；
        // 流水线绝不把修正结果再当基底喂回来（那正是 AutoEnhance 的毛病）。
        val s = stats(0.3f, 0.22f, 0.2f)
        val first = AutoParams.correct(base, s)
        val second = AutoParams.correct(base, s)
        assertEquals(first, second)
        // 修正量本身有界，不会随重复处理累积
        assertTrue(abs(first.exposureDeltaEv) <= AutoParams.MAX_EXPOSURE_DELTA_EV)
        assertTrue(abs(first.temperatureDelta) <= AutoParams.MAX_TEMPERATURE_DELTA)
    }

    @Test
    fun otherParamsArePreserved() {
        val rich = base.copy(contrast = 0.2f, saturation = -0.1f, tint = 0.03f)
        val result = AutoParams.correct(rich, stats(0.28f, 0.19f, 0.15f))
        assertEquals(0.2f, result.params.contrast, 0f)
        assertEquals(-0.1f, result.params.saturation, 0f)
        assertEquals(0.03f, result.params.tint, 0f)
    }
}
