package com.hifn.pixelcake.core.edit

import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow

/**
 * 自动出片的参数修正（批次B，审计 02 P1-3 的替代实现；v2 2026-12-26 修正曝光口径）。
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
 *   ±[MAX_TEMPERATURE_DELTA]，统计不可靠时修正量为 0 —— 宁可不动也不乱动。
 *
 * ## v2：曝光只救「明显错」的，且按线性光算
 *
 * v1 有两处口径错：① 拿 sRGB **编码域**的皮肤亮度直接 `log2(目标/当前)` 当 EV，
 * 而引擎的 `exposureEv` 是线性光口径（`PixelProgram` 按 `2^ev` 缩放），实际修正量
 * 不到名义值的一半；② 目标值 0.46（≈117/255）比正常曝光的肤色暗得多，
 * 曝光正常的浅肤色人像会被压暗 0.2–0.3 EV，深肤色又会被提亮。
 *
 * v2 改为：皮肤亮度先转线性光（[SkinStats.lumaLinear]）；不再追单一目标，
 * 只在跌出合理区间（[SKIN_LIN_LOW] ~ [SKIN_LIN_HIGH]）时往区间边缘拉半步 ——
 * 「正确曝光」的皮肤亮度随肤色与用光而异，区间内一律不动。
 *
 * 纯 Kotlin、零 Android 依赖，JVM 单测覆盖区间两端 / 线性光口径 / 不动区 / 幂等 / 不可靠统计。
 */
object AutoParams {

    /** 曝光修正上限（EV）。预设本身常带 0~+0.2，自动修正只补一小口。 */
    const val MAX_EXPOSURE_DELTA_EV = 0.35f

    /** 白平衡（temperature）修正上限。temperature ±0.06 ≈ R/B 增益各动 ~1.7%。 */
    const val MAX_TEMPERATURE_DELTA = 0.06f

    /**
     * 皮肤亮度合理区间的下沿（**线性光**，≈ sRGB 编码 0.235）。
     * 低于它 = 脸整体欠曝 / 掉进阴影，往这条线提亮。
     * 取得比较低是有意的：深肤色正常曝光的线性亮度只有 ~0.05–0.10，
     * 线抬高了会把深肤色当成欠曝去提白。
     */
    const val SKIN_LIN_LOW = 0.045f

    /**
     * 皮肤亮度合理区间的上沿（线性光，≈ sRGB 编码 0.81）。
     * 高于它 = 皮肤均值几乎纸白、高光即将裁切，往这条线压回。
     */
    const val SKIN_LIN_HIGH = 0.62f

    /** 曝光死区（EV）：所需修正小于它时不动，避免在区间边缘做无谓微调。 */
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
        /** Rec.601 亮度近似（编码域），只用于可靠性判断；曝光修正用 [lumaLinear]。 */
        val luma: Float get() = 0.299f * meanR + 0.587f * meanG + 0.114f * meanB

        /**
         * 线性光下的皮肤亮度（逐通道去 gamma 后取 Rec.709 权重）。
         * EV 是线性光口径，必须用这个算；直接拿编码域比值当 EV 会低估约一个 gamma 次方。
         * 输入已在 [reliable] 里限定在 0..1。
         */
        val lumaLinear: Float
            get() = 0.2126f * srgbToLinear(meanR) +
                0.7152f * srgbToLinear(meanG) +
                0.0722f * srgbToLinear(meanB)

        /** 统计是否可信：覆盖率够、数值在合法域内。 */
        val reliable: Boolean
            get() = coverage >= MIN_SKIN_COVERAGE &&
                meanR in 0f..1f && meanG in 0f..1f && meanB in 0f..1f &&
                luma > 0.02f
    }

    /**
     * 自动白平衡双模式（批次 G，审计 §5.5）。
     * [Standard] 中性修正；[Ambience] 氛围：保留暖光 —— 只把「去掉暖意」
     * 的修正（temperature 负方向）大幅打折，偏冷修正只小幅打折。
     * 室内暖光场景用氛围档不会把烛光/钨丝灯的氛围修没。
     */
    enum class WhiteBalanceMode(val label: String) {
        Standard("标准"),
        Ambience("氛围")
    }

    /** 氛围档对「去暖」修正的保留比例（其余 65% 是有意留下的暖意）。 */
    const val AMBIENCE_WARM_KEEP = 0.35f

    /** 氛围档对「补暖」（偏冷修正）的保留比例。 */
    const val AMBIENCE_COOL_KEEP = 0.7f

    /** 按白平衡模式缩放温度修正量（纯函数，单测钉死）。 */
    fun scaleTemperatureDelta(delta: Float, mode: WhiteBalanceMode): Float = when (mode) {
        WhiteBalanceMode.Standard -> delta
        WhiteBalanceMode.Ambience ->
            if (delta < 0f) delta * AMBIENCE_WARM_KEEP else delta * AMBIENCE_COOL_KEEP
    }

    /** 一次修正的结果：修正后的参数 + 两个修正量（进日志/状态行）。 */
    data class Result(
        val params: EditParams,
        val exposureDeltaEv: Float,
        val temperatureDelta: Float
    )

    /** sRGB 编码 → 线性光（IEC 61966-2-1 分段函数）。 */
    internal fun srgbToLinear(c: Float): Float =
        if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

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
    fun correct(
        base: EditParams,
        stats: SkinStats?,
        wbMode: WhiteBalanceMode = WhiteBalanceMode.Standard
    ): Result {
        if (stats == null || !stats.reliable) return Result(base, 0f, 0f)

        // —— 曝光（线性光）：皮肤亮度跌出合理区间时，往区间边缘拉一半（半步修正，
        //    保留现场光感）；区间内不动。 ——
        val skinLin = stats.lumaLinear
        val edge = when {
            skinLin < SKIN_LIN_LOW -> SKIN_LIN_LOW
            skinLin > SKIN_LIN_HIGH -> SKIN_LIN_HIGH
            else -> null
        }
        var exposureDelta = if (edge != null) 0.5f * log2(edge / skinLin) else 0f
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
            // 批次 G：氛围档保留暖光（缩放后再钳位，口径与标准档一致）
            temperatureDelta = scaleTemperatureDelta(temperatureDelta, wbMode)
                .coerceIn(-MAX_TEMPERATURE_DELTA, MAX_TEMPERATURE_DELTA)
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
