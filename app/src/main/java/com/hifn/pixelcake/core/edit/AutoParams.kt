package com.hifn.pixelcake.core.edit

import kotlin.math.abs
import kotlin.math.log2

/**
 * 自动出片的参数修正 v1（批次B，审计 02 P1-3 的替代实现）。
 *
 * ## 为什么不直接接 [AutoEnhance]
 *
 * 审计 02 P1-3：`AutoEnhance.suggest` 看的是**已编辑预览**的整图直方图、
 * 绝对覆盖式写回，连点两次会自我撤销 —— 它是编辑器里的手动一键，
 * 不是流水线决策引擎。自动出片需要的是另一套口径：
 *
 * - **看原图**：统计来自未编辑的代理图皮肤区，同一张照片重复处理结果一致（幂等）；
 * - **预设为基底**：只在预设参数上叠加小幅修正，预设的影调/色彩意图不被覆盖；
 * - **皮肤加权**：曝光与白平衡只看皮肤区（人像出片的主体），背景再亮/再偏色
 *   也不把脸带跑；
 * - **保守有界**：曝光修正封顶 ±[MAX_EXPOSURE_DELTA_EV] EV、白平衡修正封顶
 *   ±[MAX_TEMPERATURE_DELTA]，且带死区 —— 统计不可靠或已在合理区间时
 *   修正量为 0，宁可不动也不乱动（用户未选激进，默认保守）。
 *
 * 纯 Kotlin、零 Android 依赖，JVM 单测覆盖上下限/死区/幂等/不可靠统计。
 */
object AutoParams {

    /** 曝光修正上限（EV）。预设本身常带 0~+0.2，自动修正只补一小口。 */
    const val MAX_EXPOSURE_DELTA_EV = 0.35f

    /** 白平衡（temperature）修正上限。temperature ±0.06 ≈ R/B 增益各动 ~1.7%。 */
    const val MAX_TEMPERATURE_DELTA = 0.06f

    /** 皮肤亮度目标（sRGB 域 0..1 的加权均值）。人像皮肤落在中间调偏上。 */
    const val SKIN_LUMA_TARGET = 0.46f

    /** 曝光死区（EV）：所需修正小于它时不动，避免对正常曝光照片做无谓微调。 */
    const val EXPOSURE_DEADBAND_EV = 0.08f

    /** 皮肤覆盖率下限：低于它统计样本太少，不做任何修正。 */
    const val MIN_SKIN_COVERAGE = 0.005f

    /** 皮肤 R/B 比的合理区间：区间内不修正白平衡（不把所有肤色拉成同一个比值）。 */
    const val SKIN_RB_MIN = 1.15f
    const val SKIN_RB_MAX = 1.85f

    /**
     * 皮肤区加权统计（由分析层从原图代理 + 皮肤蒙版采样得到）。
     *
     * @param meanR 皮肤加权平均红（0..1，sRGB 域）
     * @param meanG 皮肤加权平均绿（0..1）
     * @param meanB 皮肤加权平均蓝（0..1）
     * @param coverage 皮肤蒙版覆盖率（0..1，全图占比的近似）
     */
    data class SkinStats(
        val meanR: Float,
        val meanG: Float,
        val meanB: Float,
        val coverage: Float
    ) {
        /** Rec.601 亮度近似，与直方图/预览口径一致即可，不追求色度学精确。 */
        val luma: Float get() = 0.299f * meanR + 0.587f * meanG + 0.114f * meanB

        /** 统计是否可信：覆盖率够、数值在合法域内。 */
        val reliable: Boolean
            get() = coverage >= MIN_SKIN_COVERAGE &&
                meanR in 0f..1f && meanG in 0f..1f && meanB in 0f..1f &&
                luma > 0.02f
    }

    /** 一次修正的结果：修正后的参数 + 两个修正量（进日志/状态行）。 */
    data class Result(
        val params: EditParams,
        val exposureDeltaEv: Float,
        val temperatureDelta: Float
    )

    /**
     * 在预设基底 [base] 上按皮肤统计 [stats] 叠加小幅修正。
     *
     * 幂等性口径：本函数是 `(base, 原图统计) → params` 的纯函数；
     * 流水线每次都从**预设基底 + 原图统计**出发，绝不把修正结果再喂回来，
     * 因此同一照片重复出片参数逐位一致。
     *
     * 统计不可靠（[stats] 为 null 或 [SkinStats.reliable] 为假）时原样返回
     * 基底、修正量 0 —— 调用方据此在状态行标注「仅调色」的原因。
     */
    fun correct(base: EditParams, stats: SkinStats?): Result {
        if (stats == null || !stats.reliable) return Result(base, 0f, 0f)

        // —— 曝光：把皮肤亮度往目标拉一半（半步修正，保留现场光感）——
        val fullEv = log2(SKIN_LUMA_TARGET / stats.luma)
        var exposureDelta = fullEv * 0.5f
        if (abs(exposureDelta) < EXPOSURE_DEADBAND_EV) exposureDelta = 0f
        exposureDelta = exposureDelta.coerceIn(-MAX_EXPOSURE_DELTA_EV, MAX_EXPOSURE_DELTA_EV)

        // —— 白平衡：只修明显偏色。皮肤 R/B 低于区间 = 偏冷（蓝多），
        //    temperature 正方向抬 R 压 B（见 PixelProgram 的 wr/wb），故修正为正；
        //    高于区间 = 偏暖，修正为负。区间内不动。 ——
        var temperatureDelta = 0f
        if (stats.meanB > 0.02f) {
            val rb = stats.meanR / stats.meanB
            temperatureDelta = when {
                rb < SKIN_RB_MIN -> (SKIN_RB_MIN - rb) * 0.25f
                rb > SKIN_RB_MAX -> (SKIN_RB_MAX - rb) * 0.25f
                else -> 0f
            }.coerceIn(-MAX_TEMPERATURE_DELTA, MAX_TEMPERATURE_DELTA)
        }

        if (exposureDelta == 0f && temperatureDelta == 0f) return Result(base, 0f, 0f)
        return Result(
            params = base.copy(
                exposureEv = base.exposureEv + exposureDelta,
                temperature = base.temperature + temperatureDelta
            ),
            exposureDeltaEv = exposureDelta,
            temperatureDelta = temperatureDelta
        )
    }
}
