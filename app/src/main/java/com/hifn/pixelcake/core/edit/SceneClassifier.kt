package com.hifn.pixelcake.core.edit

import kotlin.math.abs

/**
 * 场景启发式分类 + 预设强度自适应（批次 G，审计 §5.1/§5.2）。
 *
 * ## 为什么是启发式而不是新模型
 *
 * 场景只用来**排序推荐**与自动流水线的预设族选择，不直接改像素：
 * 判错的代价是「推荐位不准」，不是毁片。现有统计量（亮度分布 / 色温估计 /
 * 人像占比 / 肤色状态）足够分出五类粗场景，不值得为它再背一个模型。
 * 置信度低时调用方应退回原排序 / 原预设（保守口径，见 [Result.confidence]）。
 *
 * 纯 Kotlin、零 Android 依赖，JVM 单测钉死五类判据与自适应缩放。
 */
object SceneClassifier {

    enum class Scene(val label: String) {
        BacklitPortrait("逆光人像"),
        Night("夜景"),
        Indoor("室内"),
        OutdoorDaylight("户外日光"),
        Landscape("风光")
    }

    /**
     * 场景统计输入（全部 0..1 量级，调用方从代理图 / 直方图采样得到）。
     *
     * @param meanLuma 整图平均亮度（编码域）
     * @param darkFrac 暗部像素占比（luma < 0.18）
     * @param brightFrac 亮部像素占比（luma > 0.82）
     * @param warmth 色温估计：(meanR-meanB)/(meanR+meanB)，正 = 偏暖
     * @param meanSaturation 平均饱和度（HSV S 近似）
     * @param contrastStd 亮度标准差（对比余量判据）
     * @param personCoverage 人物蒙版覆盖率；无蒙版时传 -1（未知，不当 0）
     * @param skinCoverage 皮肤蒙版覆盖率；未知传 -1
     * @param skinLuma 肤色平均亮度；无肤色统计传 -1
     * @param faceCount 人脸数；检测不可用传 -1
     */
    data class SceneStats(
        val meanLuma: Float,
        val darkFrac: Float,
        val brightFrac: Float,
        val warmth: Float,
        val meanSaturation: Float,
        val contrastStd: Float,
        val personCoverage: Float = -1f,
        val skinCoverage: Float = -1f,
        val skinLuma: Float = -1f,
        val faceCount: Int = -1
    ) {
        /** 是否有人像证据（人脸 / 人物覆盖 / 皮肤覆盖任一成立）。 */
        val hasPortrait: Boolean
            get() = faceCount > 0 || personCoverage >= 0.04f || skinCoverage >= 0.01f

        /** 双峰程度：暗、亮两头都堆像素而中间空 —— 逆光的典型直方图形状。 */
        val bimodal: Float get() = minOf(darkFrac, brightFrac)
    }

    data class Result(val scene: Scene, val confidence: Float)

    /** 置信门槛：低于它推荐/选族都应退回保守默认，不拿猜测驱动流水线。 */
    const val MIN_CONFIDENCE = 0.45f

    fun classify(s: SceneStats): Result {
        // 夜景：整体低亮 + 大面积暗部。有人像也先按夜景（夜景人像的调色
        // 主矛盾是压高光/提暗部，与逆光的「脸暗背景亮」不同）。
        if (s.meanLuma < 0.24f && s.darkFrac > 0.45f) {
            val conf = (0.55f + (0.24f - s.meanLuma) * 1.2f +
                (s.darkFrac - 0.45f) * 0.6f).coerceIn(0f, 0.95f)
            return Result(Scene.Night, conf)
        }
        // 逆光人像：双峰（背景亮 + 主体暗）且有人像证据；肤色明显暗于
        // 整图均值是强信号（脸在阴影里、背景过曝）。
        if (s.hasPortrait && s.bimodal > 0.10f && s.brightFrac > 0.18f) {
            var conf = 0.55f + (s.bimodal - 0.10f) * 1.5f
            if (s.skinLuma >= 0f && s.skinLuma < s.meanLuma - 0.12f) conf += 0.15f
            return Result(Scene.BacklitPortrait, conf.coerceIn(0f, 0.95f))
        }
        // 风光：无人像证据。覆盖率未知（-1）且无脸时置信打折 ——
        // 可能是蒙版不可用的人像图，不能把「不知道」说成「确定没人」。
        if (!s.hasPortrait) {
            val known = s.personCoverage >= 0f || s.faceCount == 0
            return Result(Scene.Landscape, if (known) 0.75f else 0.5f)
        }
        // 室内：色温明显偏暖（钨丝灯/暖光源）且亮度不高（室内照度低于日光）。
        if (s.warmth > 0.10f && s.meanLuma < 0.55f) {
            val conf = (0.55f + (s.warmth - 0.10f) * 1.5f).coerceIn(0f, 0.9f)
            return Result(Scene.Indoor, conf)
        }
        // 其余有人像 = 户外日光（默认类，置信中等）。
        return Result(Scene.OutdoorDaylight, 0.6f)
    }

    /**
     * 场景 → 推荐预设 id（有序，首个为自动流水线无预设时的族代表）。
     * 只引用 [com.hifn.pixelcake.core.edit.preset.Presets] 已存在的 id；
     * 单测校验全部可解析，防预设改名后推荐位静默失效。
     */
    fun recommendedPresetIds(scene: Scene): List<String> = when (scene) {
        Scene.BacklitPortrait -> listOf(
            "portrait_daily", "jp", "portrait_natural", "creamy", "portra"
        )
        Scene.Night -> listOf(
            "landscape_night", "landscape_blue", "cine_cool_city", "cool", "portrait_street"
        )
        Scene.Indoor -> listOf(
            "portrait_daily", "creamy", "portra", "warm", "portrait_natural"
        )
        Scene.OutdoorDaylight -> listOf(
            "portrait_daily", "jp", "portrait_natural", "vivid", "portra"
        )
        Scene.Landscape -> listOf(
            "landscape_mountain", "landscape_coast", "vivid", "landscape_forest", "landscape_city"
        )
    }

    /**
     * 自动流水线无预设（none）时按场景选族的保守强度（lerp 量）。
     * 逆光/夜景只给半量：这两类画面本身动态范围已极端，预设再叠满
     * 容易把高光/暗部推过头；其余 0.7。置信不足时再打折。
     */
    fun familyStrength(result: Result): Float {
        val base = when (result.scene) {
            Scene.BacklitPortrait, Scene.Night -> 0.5f
            else -> 0.7f
        }
        return if (result.confidence < MIN_CONFIDENCE) base * 0.7f else base
    }

    /**
     * 从峰值归一化 RGB 直方图估场景统计（编辑器滤镜页用；与 AutoEnhance
     * 同口径：线性归一化不改 CDF 形状，均值/分位/占比都可估）。
     * 人像/肤色覆盖由调用方从蒙版采样后填入（未知传 -1）。
     * 饱和度从三通道均值差粗估（直方图丢了逐像素色相，只能近似 ——
     * 只用于自适应缩放的弱信号，不进分类硬判据）。
     */
    fun statsFromHistogram(
        h: Triple<FloatArray, FloatArray, FloatArray>,
        personCoverage: Float = -1f,
        skinCoverage: Float = -1f,
        skinLuma: Float = -1f,
        faceCount: Int = -1
    ): SceneStats? {
        val bins = minOf(h.first.size, h.second.size, h.third.size)
        if (bins < 2) return null
        var total = 0f
        var mean = 0f
        var dark = 0f
        var bright = 0f
        var meanR = 0f
        var meanB = 0f
        var totalR = 0f
        var totalB = 0f
        for (i in 0 until bins) {
            val lum = 0.2126f * h.first[i] + 0.7152f * h.second[i] + 0.0722f * h.third[i]
            val x = i.toFloat() / (bins - 1)
            total += lum
            mean += lum * x
            if (x < 0.18f) dark += lum
            if (x > 0.82f) bright += lum
            meanR += h.first[i] * x; totalR += h.first[i]
            meanB += h.third[i] * x; totalB += h.third[i]
        }
        if (total <= 0f || totalR <= 0f || totalB <= 0f) return null
        mean /= total
        var variance = 0f
        for (i in 0 until bins) {
            val lum = 0.2126f * h.first[i] + 0.7152f * h.second[i] + 0.0722f * h.third[i]
            val d = i.toFloat() / (bins - 1) - mean
            variance += lum * d * d
        }
        val mr = meanR / totalR
        val mb = meanB / totalB
        val warmth = if (mr + mb > 0.01f) (mr - mb) / (mr + mb) else 0f
        val satApprox = abs(mr - mb).coerceIn(0f, 1f)
        return SceneStats(
            meanLuma = mean,
            darkFrac = dark / total,
            brightFrac = bright / total,
            warmth = warmth,
            meanSaturation = satApprox,
            contrastStd = kotlin.math.sqrt(variance / total),
            personCoverage = personCoverage,
            skinCoverage = skinCoverage,
            skinLuma = skinLuma,
            faceCount = faceCount
        )
    }
}

/**
 * 预设强度自适应（批次 G，审计 §5.2）：同一预设套在已经很艳/对比很强的
 * 画面上自动降强度，避免「艳上加艳」。只缩放、不放大（上限 1）——
 * 自适应是防过火的刹车，不是自动加料。
 */
object PresetAdapt {

    /** 缩放下限：再艳的画面也保留一半预设意图，不把用户选的风格抹没。 */
    const val MIN_FACTOR = 0.5f

    /**
     * @param saturationPush 预设的饱和推力（saturation+vibrance，正 = 更艳）
     * @param contrastPush 预设的对比推力（contrast+clarity，正 = 更硬）
     * @return 强度缩放 0.5..1：画面饱和/对比余量越小、预设推力越大，缩放越低。
     *   预设本身是降饱和/降对比（推力 ≤0）时不缩放 —— 那是在收，不是叠加过火。
     */
    fun factor(
        stats: SceneClassifier.SceneStats,
        saturationPush: Float,
        contrastPush: Float
    ): Float {
        var f = 1f
        if (saturationPush > 0f) {
            // 饱和余量：均值 0.25 以下不罚，0.55 以上罚满（×推力归一）
            val excess = ((stats.meanSaturation - 0.25f) / 0.30f).coerceIn(0f, 1f)
            f -= 0.35f * excess * (saturationPush / 0.4f).coerceIn(0f, 1f)
        }
        if (contrastPush > 0f) {
            // 对比余量：亮度 std 0.16 以下不罚，0.30 以上罚满
            val excess = ((stats.contrastStd - 0.16f) / 0.14f).coerceIn(0f, 1f)
            f -= 0.25f * excess * (contrastPush / 0.4f).coerceIn(0f, 1f)
        }
        return f.coerceIn(MIN_FACTOR, 1f)
    }
}
