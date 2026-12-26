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
        // 皮肤掉进阴影（线性亮度 ≈ 0.037，低于区间下沿 0.045）→ 提亮，但封顶 0.35 EV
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
        // 皮肤亮度在合理区间内（线性亮度 ≈ 0.18）、R/B 在合理区间 → 完全不动
        val result = AutoParams.correct(base, stats(0.56f, 0.44f, 0.36f))
        assertEquals(0f, result.exposureDeltaEv, 0f)
        assertEquals(0f, result.temperatureDelta, 0f)
        assertSame(base, result.params)
    }

    // ———— v2：曝光按线性光算，且只救区间两端 ————

    @Test
    fun lightSkinAtNormalExposureIsNotDarkened() {
        // 影楼常见肤色（≈ sRGB 224/184/163，线性亮度 ≈ 0.53）：曝光正常。
        // v1 的「目标 0.46（编码域）」会把它压暗到封顶 −0.35 EV；v2 在区间内不动。
        val result = AutoParams.correct(base, stats(0.88f, 0.72f, 0.64f))
        assertEquals(0f, result.exposureDeltaEv, 0f)
        assertEquals(0f, result.temperatureDelta, 0f)
        assertSame(base, result.params)
    }

    @Test
    fun deepSkinToneIsNotBrightened() {
        // 深肤色正常曝光（线性亮度 ≈ 0.097，R/B 1.67 在合理区间）：没有统一目标值，
        // 区间内一律不动 —— v1 会把它当成欠曝提亮 +0.21 EV。
        val result = AutoParams.correct(base, stats(0.45f, 0.31f, 0.27f))
        assertEquals(0f, result.exposureDeltaEv, 0f)
        assertSame(base, result.params)
    }

    @Test
    fun exposureDeltaIsHalfStepInLinearLight() {
        // 线性亮度 0.0365 → 往下沿 0.045 拉一半：0.5·log2(0.045/0.0365) ≈ 0.151 EV。
        // v1 用编码域亮度算出的是 0.32 EV 的另一套数，与引擎的线性光 2^ev 对不上。
        val result = AutoParams.correct(base, stats(0.28f, 0.19f, 0.15f))
        assertEquals(0.151f, result.exposureDeltaEv, 0.002f)
    }

    @Test
    fun deepUnderexposureHitsTheCap() {
        // 线性亮度 ≈ 0.0155：半步也要 0.77 EV，封顶 +0.35
        val result = AutoParams.correct(base, stats(0.17f, 0.12f, 0.10f))
        assertEquals(AutoParams.MAX_EXPOSURE_DELTA_EV, result.exposureDeltaEv, 1e-6f)
    }

    @Test
    fun nearPaperWhiteSkinIsPulledBackGently() {
        // 线性亮度 ≈ 0.72：往上沿 0.62 拉一半 ≈ −0.11 EV，不到封顶
        val result = AutoParams.correct(base, stats(0.95f, 0.85f, 0.75f))
        assertEquals(-0.109f, result.exposureDeltaEv, 0.002f)
    }

    @Test
    fun srgbTransferMatchesStandardEndpoints() {
        assertEquals(0f, AutoParams.srgbToLinear(0f), 1e-7f)
        assertEquals(1f, AutoParams.srgbToLinear(1f), 1e-6f)
        // 标准分界点：0.04045 → 0.0031308，两侧连续
        assertEquals(0.0031308f, AutoParams.srgbToLinear(0.04045f), 1e-6f)
        assertEquals(0.2126f, AutoParams.SkinStats(1f, 0f, 0f, 0.1f).lumaLinear, 1e-6f)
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
