package com.hifn.pixelcake.core.camera

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.edit.ColorTransferParams
import com.hifn.pixelcake.core.edit.PersonAttribute
import com.hifn.pixelcake.core.edit.PersonProfile
import com.hifn.pixelcake.core.edit.RetouchState
import kotlin.math.abs

/**
 * 自动出片的精修决策（批次B，审计 01 P1-1 / 02 P1-1、P1-7 的最小闭环）。
 *
 * 此前自动出片传 `mask=null`，磨皮/液化被结构性跳过、只剩预设调色+追色，
 * 且界面上看不出降级。本策略把「这张到底精修了没有、为什么没有」收敛成
 * 一个纯函数决策：输入是分析层给出的事实（人脸数/置信/蒙版覆盖率/模型可用性），
 * 输出是状态 + 强度 + 原因，调用方照此渲染并把状态写进诊断行与日志，
 * **不静默降级**。
 *
 * ## 保守口径（用户未选激进，默认保守）
 *
 * - 磨皮强度：预设给了就用预设值但封顶 [MAX_SMOOTHING_SINGLE]；
 *   预设没给（0）时用默认 [DEFAULT_SMOOTHING] —— 自动出片的卖点是
 *   「拍完即精修」，预设没配磨皮不该让流水线退回只调色；
 * - 多人（审计 02 P1-7 最小防护）：语义蒙版把所有人合成一张、液化锚点只有
 *   最大脸，多人时磨皮再降一档（×[MULTI_SMOOTHING_FACTOR] 且封顶
 *   [MAX_SMOOTHING_MULTI]），不做实例分离；
 * - **液化恒关**：自动流水线无人盯着锚点，液化错位是不可逆的形变事故；
 *   磨皮错位只是轻微糊。取舍：宁可少一项卖点，不冒毁片风险。
 *   手动编辑器里的液化不受影响；
 * - 追色：只沿用预设自带的参考与强度（封顶 [MAX_COLOR_TRANSFER]），
 *   预设没配就不 invent 参考图；
 * - 美白/祛痘（批次 E）：预设给了用预设值、没给用保守默认，封顶
 *   [MAX_BRIGHTEN]/[MAX_BLEMISH]，多人再降一档；
 * - 眼部/牙齿（批次 F）：关键点逐脸锚定、小强度保守档（封顶
 *   [MAX_UNDER_EYE]/[MAX_EYE_SPARKLE]/[MAX_TEETH]）；多人不降档
 *   （逐脸区域互不串扰，与合并蒙版的磨皮不同）；关键点不可用/未检出
 *   ⇒ 三项归零 + [Plan.landmarkNote] 标注，其余精修照常；
 * - 五官修形（瘦鼻/颧骨/下颌线）自动恒关：与液化同一口径，无人盯着的
 *   形变不进自动流水线（手动编辑器不受影响）；
 * - 身体修形（瘦腰/瘦臂/拉腿）与轻妆（唇色/腮红，批次 H）自动恒关：
 *   [Plan.toRetouchState] 只组装眼部/牙齿三项，其余 BeautyParams 全零，
 *   预设里带的 waistSlender/lipColor 不进自动流水线（日志 bodyShaping/makeup=off）；
 * - 人物属性分档（批次 E）：手动覆盖（预设携带）优先，否则启发式判定，
 *   倍率缩放磨皮/美白/祛痘的自动量；液化倍率只记录，液化恒关不变；
 * - 任一前置条件不满足（无人脸/置信低/模型不可用/覆盖异常/代理方向不一致）
 *   ⇒ 只调色 + 明确原因，绝不拿全幅蒙版冒充皮肤蒙版。
 *
 * 纯 Kotlin、零 Android 依赖，JVM 单测覆盖降级矩阵与强度上限。
 */
object AutoRetouchPolicy {

    /** 单人磨皮强度上限。 */
    const val MAX_SMOOTHING_SINGLE = 0.35f

    /** 多人磨皮强度上限（再降一档）。 */
    const val MAX_SMOOTHING_MULTI = 0.20f

    /** 多人磨皮衰减系数（在封顶之前先乘）。 */
    const val MULTI_SMOOTHING_FACTOR = 0.6f

    /** 预设未配磨皮时的默认强度。 */
    const val DEFAULT_SMOOTHING = 0.25f

    /** 追色强度上限（预设常见 0.3~0.7，自动流水线封到 0.6）。 */
    const val MAX_COLOR_TRANSFER = 0.6f

    /** 美白强度上限（批次 E 保守档：自动流水线无人盯着，宁可不白不可假白）。 */
    const val MAX_BRIGHTEN = 0.25f

    /** 预设未配美白时的默认强度。 */
    const val DEFAULT_BRIGHTEN = 0.15f

    /** 自动祛痘强度上限（误检代价是抹掉痣/雀斑，封顶比手动滑杆保守）。 */
    const val MAX_BLEMISH = 0.4f

    /** 预设未配祛痘时的默认强度。 */
    const val DEFAULT_BLEMISH = 0.25f

    /** 黑眼圈/眼袋提亮上限（批次 F：眼下区提亮过头会显浮肿，保守封顶）。 */
    const val MAX_UNDER_EYE = 0.35f

    /** 预设未配黑眼圈时的默认强度。 */
    const val DEFAULT_UNDER_EYE = 0.20f

    /** 眼神光上限（虹膜提亮+对比，自动档只给一点）。 */
    const val MAX_EYE_SPARKLE = 0.30f

    /** 预设未配眼神光时的默认强度。 */
    const val DEFAULT_EYE_SPARKLE = 0.15f

    /** 牙齿美白上限（保守：防瓷片感）。 */
    const val MAX_TEETH = 0.30f

    /** 预设未配牙齿美白时的默认强度。 */
    const val DEFAULT_TEETH = 0.15f

    /** 人脸置信门槛：检测器内部已滤到 0.6，自动精修再抬一档。 */
    const val MIN_FACE_SCORE = 0.70f

    /** 皮肤覆盖率下限：低于它蒙版不可信。 */
    const val MIN_COVERAGE = 0.005f

    /** 皮肤覆盖率上限：高于它多半是蒙版误判（贴脸特写除外也宁可只调色）。 */
    const val MAX_COVERAGE = 0.75f

    /** 预设未配磨皮半径时的默认半径（归一化，相对短边）。 */
    const val DEFAULT_RADIUS_NORM = 0.012f

    /** 磨皮半径上限（归一化），防预设的大半径在自动流水线里糊成一片。 */
    const val MAX_RADIUS_NORM = 0.02f

    /** 每张产出的精修状态（界面/诊断行可见）。 */
    enum class Status(val label: String) {
        /** 已精修：皮肤蒙版磨皮（+预设追色）实际执行。 */
        REFINED("已精修"),

        /** 仅调色：只执行预设调色（+预设追色），原因见 [Plan.reason]。 */
        TONING_ONLY("仅调色")
    }

    /**
     * 分析层给出的事实。
     *
     * @param autoEnabled 自动精修总开关（设置项，默认开）
     * @param faceCount 检测到的人脸数；**null = 检测器不可用**（与 0=没检测到脸严格区分，
     *   沿用 `MlFaceProvider` 的 null/空列表口径）
     * @param topScore 最大脸置信（无脸时 0）
     * @param maskAvailable 皮肤蒙版是否可用（分割模型/推理是否成功）
     * @param coverage 皮肤蒙版覆盖率 0..1
     * @param proxyAspectOk 代理图与渲染目标宽高比是否一致（不一致多半是方向问题，
     *   蒙版坐标不可信，宁可只调色）
     * @param presetRetouch 预设自带的精修参数（强度基底）
     */
    data class Inputs(
        val autoEnabled: Boolean,
        val faceCount: Int?,
        val topScore: Float,
        val maskAvailable: Boolean,
        val coverage: Float,
        val proxyAspectOk: Boolean,
        val presetRetouch: RetouchState,
        // —— 批次 E：人物属性判定信号（带默认值，旧调用点不改）——
        /** 手动覆盖（预设携带）；Auto = 走启发式。 */
        val personAttribute: PersonAttribute = PersonAttribute.Auto,
        /** 最大人脸框面积 / 画面面积。 */
        val faceAreaRatio: Float = 0f,
        /** 皮肤区平均色 sRGB 0..1（无统计时 0，启发式回中性）。 */
        val skinMeanR: Float = 0f,
        val skinMeanG: Float = 0f,
        val skinMeanB: Float = 0f,
        // —— 批次 F：关键点事实（带默认值，旧调用点不改）——
        /** 关键点模型是否可用；false = 模型缺失/推理失败（与「跑通但无脸」区分）。 */
        val landmarkAvailable: Boolean = false,
        /** 通过 presence 门槛的逐脸关键点数。 */
        val landmarkCount: Int = 0
    )

    /**
     * 决策结果。
     *
     * @param smoothing 实际执行的磨皮强度（仅调色时 0）
     * @param radiusNorm 磨皮半径（归一化）
     * @param colorTransfer 实际执行的追色（预设沿用并封顶；仅调色时也执行，
     *   它是预设调色的一部分、且不依赖蒙版）
     * @param multiFace 是否多人（日志标注）
     * @param reason 状态原因原码（日志字段，措辞稳定不随界面话术变；
     *   界面展示用 [userReason]，两者不要混用）
     * @param userReason 状态原因的用户话术（状态行展示；空 = 回退 [reason]）
     */
    data class Plan(
        val status: Status,
        val smoothing: Float,
        val radiusNorm: Float,
        val colorTransfer: ColorTransferParams,
        val multiFace: Boolean,
        val reason: String,
        // —— 批次 E（带默认值，copy(reason=…) 等旧用法不变）——
        /** 实际执行的美白强度（仅调色时 0）。 */
        val brighten: Float = 0f,
        /** 实际执行的自动祛痘强度（仅调色时 0）。 */
        val blemish: Float = 0f,
        /** 解析后的人物属性（手动覆盖或启发式判定；日志标注）。 */
        val personAttribute: PersonAttribute = PersonAttribute.Auto,
        // —— 批次 F（带默认值，旧构造/copy 用法不变）——
        /** 实际执行的黑眼圈提亮强度（无关键点/仅调色时 0）。 */
        val underEye: Float = 0f,
        /** 实际执行的眼神光强度（同上）。 */
        val eyeSparkle: Float = 0f,
        /** 实际执行的牙齿美白强度（同上）。 */
        val teeth: Float = 0f,
        /** 关键点降级标注（空 = 关键点正常执行）；诊断行/日志直接展示。 */
        val landmarkNote: String = "",
        /** 状态原因的用户话术（状态行展示；空 = 回退 [reason] 原码）。 */
        val userReason: String = ""
    ) {
        /**
         * 状态行一句话，如「已精修（单人精修；关键点不可用：眼部/牙齿跳过）」
         * 「仅调色（未可靠识别到皮肤，只套预设调色）」。降级不静默：原因与
         * 关键点去留都写在这一行里，界面/诊断行直接用，不再各自拼。
         *
         * ⚠️ [landmarkNote] 追加**必须以 [Status.REFINED] 为条件**：仅调色时
         * 眼部/牙齿必然不执行、原因已由主降级说明，而 [toningOnly] 组装的
         * Plan 仍带着 landmarkNote 的默认值（关键点事实未传时是
         * 「关键点不可用：眼部/牙齿跳过」）——无条件追加会把仅调色的原因
         * 误报成关键点问题。单测钉死这一条。
         */
        val statusText: String
            get() {
                val base = userReason.ifEmpty { reason }
                val note = if (status == Status.REFINED) landmarkNote else ""
                return if (note.isEmpty()) {
                    "${status.label}（$base）"
                } else {
                    "${status.label}（$base；$note）"
                }
            }

        /**
         * 组装渲染用的 [RetouchState]：液化恒关（[BeautyParams] 全零）、
         * 不带手动修复描迹，磨皮半径/阈值沿用预设口径。
         * 调用方仍须经 `RetouchScale.toRenderState` 把归一化半径换算成像素。
         */
        fun toRetouchState(preset: RetouchState): RetouchState = RetouchState(
            neutralGray = preset.neutralGray.copy(
                strength = smoothing,
                radiusNorm = radiusNorm
            ),
            // 批次 F：只带眼部/牙齿三项；修形与蒙版液化恒关（BeautyParams 其余全零）
            beauty = BeautyParams(
                underEyeBrighten = underEye,
                eyeSparkle = eyeSparkle,
                teethWhiten = teeth
            ),
            inpaint = emptyList(),
            colorTransfer = colorTransfer,
            skinBrighten = brighten,
            autoBlemish = blemish,
            personAttribute = personAttribute,
            blemishExclusions = emptyList()
        )
    }

    /**
     * 置信门槛用的分数：**全部人脸里的最高分**。
     *
     * `MlFaceProvider.facesFor` 返回的列表按面积降序，`first()` 是**最大的脸**而不是
     * 最可信的脸：前景虚化 / 大侧脸的分数偏低时，画面里明明有清晰的脸，
     * 拿第一张的分数去比 [MIN_FACE_SCORE] 也会被判成「人脸置信低」而降级为仅调色。
     *
     * @param scores 该张照片上所有人脸的置信；空列表返回 0
     */
    fun topScore(scores: List<Float>): Float = scores.maxOrNull() ?: 0f

    /** 宽高比容差（相对）。内嵌预览与传感器尺寸有像素级取整差，2% 足够宽。 */
    const val ASPECT_TOLERANCE = 0.02f

    /**
     * 两幅图的画幅比例是否对得上（蒙版按归一化坐标贴图的前提）。
     *
     * [allowRotated] = true 把「一边转了 90°」也算对得上 —— 用于**渲染前**的核对：
     * 代理图按 EXIF 方向摆正，相机在 ObjectInfo 里上报的却可能是未旋转的传感器尺寸，
     * 竖拍 RAW 的代理是竖幅、上报是横幅，严格比较会把每一张竖拍都判成「方向不一致」、
     * 降级成仅调色。真正要拦的是画幅对不上（16:9 裁切的内嵌预览 vs 3:2、代理取错了图），
     * 交叉比较时它们仍然不相等。
     * [allowRotated] = false 是**渲染后**的严格核对：代理与成片都是最终朝向，必须同向。
     *
     * 任一尺寸未知（≤ 0）时不拦，靠真机日志核对。
     */
    fun aspectMatches(
        aW: Int,
        aH: Int,
        bW: Int,
        bH: Int,
        allowRotated: Boolean = true
    ): Boolean {
        if (aW <= 0 || aH <= 0 || bW <= 0 || bH <= 0) return true
        val a = aW.toFloat() / aH
        val b = bW.toFloat() / bH
        fun near(x: Float, y: Float): Boolean = abs(x - y) / y < ASPECT_TOLERANCE
        return near(a, b) || (allowRotated && near(a, 1f / b))
    }

    fun plan(inputs: Inputs): Plan {
        val preset = inputs.presetRetouch
        val colorTransfer = preset.colorTransfer.copy(
            intensity = preset.colorTransfer.intensity.coerceIn(0f, MAX_COLOR_TRANSFER)
        )
        val radiusNorm = (if (preset.neutralGray.radiusNorm > 0f) {
            preset.neutralGray.radiusNorm
        } else {
            DEFAULT_RADIUS_NORM
        }).coerceIn(0.004f, MAX_RADIUS_NORM)
        val multi = (inputs.faceCount ?: 0) >= 2
        // 人物属性：手动覆盖优先，否则启发式（判不准中性）。降级时也解析，
        // 日志里能看到「这张按什么档判的」，但强度字段在仅调色时恒 0。
        val resolvedAttribute = PersonProfile.resolve(
            inputs.personAttribute,
            PersonProfile.Signals(
                faceAreaRatio = inputs.faceAreaRatio,
                skinMeanR = inputs.skinMeanR,
                skinMeanG = inputs.skinMeanG,
                skinMeanB = inputs.skinMeanB,
                skinCoverage = inputs.coverage,
                faceCount = inputs.faceCount ?: 0
            )
        )
        val multipliers = PersonProfile.multipliersFor(resolvedAttribute)

        // 关键点降级标注（批次 F）：仅调色时眼部/牙齿必然不执行，原因与主降级一致，
        // 不重复标注；已精修时单独说明关键点这一项的去留。
        val landmarkNote = when {
            !inputs.landmarkAvailable -> "关键点不可用：眼部/牙齿跳过"
            inputs.landmarkCount <= 0 -> "未检出关键点：眼部/牙齿跳过"
            else -> ""
        }

        // reason = 原码（日志），userReason = 用户话术（状态行）：降级原因
        // 对用户说人话（没把握就不修、只调色），日志里保留可检索的原码。
        fun toningOnly(reason: String, userReason: String): Plan = Plan(
            status = Status.TONING_ONLY,
            smoothing = 0f,
            radiusNorm = radiusNorm,
            colorTransfer = colorTransfer,
            multiFace = multi,
            reason = reason,
            personAttribute = resolvedAttribute,
            landmarkNote = landmarkNote,
            userReason = userReason
        )

        if (!inputs.autoEnabled) {
            return toningOnly("自动精修已关闭", "设置里关了自动精修，只套预设调色")
        }
        if (!inputs.proxyAspectOk) {
            return toningOnly("代理图方向与原图不一致", "照片方向没对上，为防修错位置只调色")
        }
        val faces = inputs.faceCount
            ?: return toningOnly("人脸检测不可用", "人脸识别暂时不可用，只套预设调色")
        if (faces == 0) return toningOnly("未检测到人脸", "没识别到人脸，只套预设调色")
        if (inputs.topScore < MIN_FACE_SCORE) {
            return toningOnly("人脸置信低", "人脸不够清晰，没把握精修，只套预设调色")
        }
        if (!inputs.maskAvailable) {
            return toningOnly("皮肤蒙版不可用", "皮肤识别暂时不可用，只套预设调色")
        }
        if (inputs.coverage < MIN_COVERAGE) {
            return toningOnly("皮肤覆盖过低", "未可靠识别到皮肤，只套预设调色")
        }
        if (inputs.coverage > MAX_COVERAGE) {
            return toningOnly("皮肤覆盖异常", "皮肤识别结果不可靠，只套预设调色")
        }

        val base = if (preset.neutralGray.strength > 0f) {
            preset.neutralGray.strength
        } else {
            DEFAULT_SMOOTHING
        }
        val scaledBase = base * multipliers.smoothing
        val smoothing = if (multi) {
            (scaledBase * MULTI_SMOOTHING_FACTOR).coerceAtMost(MAX_SMOOTHING_MULTI)
        } else {
            scaledBase.coerceAtMost(MAX_SMOOTHING_SINGLE)
        }
        val brightenBase = if (preset.skinBrighten > 0f) preset.skinBrighten else DEFAULT_BRIGHTEN
        val brighten = (brightenBase * multipliers.brighten *
            if (multi) MULTI_SMOOTHING_FACTOR else 1f).coerceAtMost(MAX_BRIGHTEN)
        val blemishBase = if (preset.autoBlemish > 0f) preset.autoBlemish else DEFAULT_BLEMISH
        val blemish = (blemishBase * multipliers.blemish *
            if (multi) MULTI_SMOOTHING_FACTOR else 1f).coerceAtMost(MAX_BLEMISH)
        // 批次 F 眼部/牙齿：关键点逐脸锚定，多人不降档；无关键点三项归零。
        val landmarkOk = inputs.landmarkAvailable && inputs.landmarkCount > 0
        fun landmarkStrength(presetValue: Float, default: Float, max: Float): Float {
            if (!landmarkOk) return 0f
            val base = if (presetValue > 0f) presetValue else default
            return (base * multipliers.eyeTeeth).coerceAtMost(max)
        }
        val underEye = landmarkStrength(
            preset.beauty.underEyeBrighten, DEFAULT_UNDER_EYE, MAX_UNDER_EYE
        )
        val eyeSparkle = landmarkStrength(
            preset.beauty.eyeSparkle, DEFAULT_EYE_SPARKLE, MAX_EYE_SPARKLE
        )
        val teeth = landmarkStrength(
            preset.beauty.teethWhiten, DEFAULT_TEETH, MAX_TEETH
        )
        val attributeNote = if (resolvedAttribute != PersonAttribute.Auto) {
            "（属性：${resolvedAttribute.label}）"
        } else {
            ""
        }
        return Plan(
            status = Status.REFINED,
            smoothing = smoothing,
            radiusNorm = radiusNorm,
            colorTransfer = colorTransfer,
            multiFace = multi,
            reason = (if (multi) "多人：磨皮降档、液化禁用" else "单人精修") + attributeNote,
            brighten = brighten,
            blemish = blemish,
            personAttribute = resolvedAttribute,
            underEye = underEye,
            eyeSparkle = eyeSparkle,
            teeth = teeth,
            landmarkNote = landmarkNote,
            userReason = (if (multi) "多人合影：磨皮轻一点" else "单人精修") + attributeNote
        )
    }
}
