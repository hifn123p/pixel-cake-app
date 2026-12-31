package com.hifn.pixelcake.core.edit

/**
 * 人物属性分档（批次 E）：男/女/儿童/长辈给不同的**默认**强度倍率。
 *
 * ## 口径（先说清，避免误用）
 *
 * - 倍率只缩放「自动给的量」：自动流水线（[com.hifn.pixelcake.core.camera.AutoRetouchPolicy]）
 *   与一键精修的建议值。用户手动拖的滑杆原样生效 —— 分档不是全局增益，
 *   否则用户拖到 50% 实际只有 35%，滑杆读数就成了谎话。
 * - [PersonAttribute.Auto] 的启发式判定**只用现有信号**（人脸框占比、肤色统计），
 *   且刻意保守：性别无法从这些信号可靠判定，**永不猜测**女/男；
 *   儿童/长辈也只在信号很强时才判，判不准回 [PersonAttribute.Auto]（中性倍率 1.0）。
 *   误判的代价是强度档错一档（倍率区间收窄，不极端），手动覆盖永远优先。
 * - 液化倍率只记录/供手动建议：自动流水线液化恒关（批次 B 口径不变），
 *   倍率再大也不会让自动出片去形变人脸。
 */
object PersonProfile {

    /**
     * 一档的强度倍率（磨皮 / 美白 / 祛痘 / 修形 / 眼部牙齿）。
     * [eyeTeeth] 批次 F 新增：黑眼圈/眼神光/牙齿与美白同属「提气色」，
     * 倍率口径与 brighten 一致（儿童/长辈更克制），单独成字段便于将来分开调。
     */
    data class Multipliers(
        val smoothing: Float,
        val brighten: Float,
        val blemish: Float,
        val liquify: Float,
        val eyeTeeth: Float = 1f
    )

    private val NEUTRAL = Multipliers(1f, 1f, 1f, 1f, 1f)

    fun multipliersFor(attribute: PersonAttribute): Multipliers = when (attribute) {
        // 中性：判不准就按成年中性档，不冒险
        PersonAttribute.Auto -> NEUTRAL
        // 女：美颜略强一档（上限仍由各算子的保守封顶兜住）
        PersonAttribute.Female -> Multipliers(1.1f, 1.1f, 1.1f, 1.0f, 1.1f)
        // 男：保留纹理，美白更克制（避免「把爸爸修成女儿」）
        PersonAttribute.Male -> Multipliers(0.7f, 0.6f, 0.8f, 0.7f, 0.7f)
        // 儿童：皮肤本就干净，几乎不磨，只去明显瑕疵
        PersonAttribute.Child -> Multipliers(0.35f, 0.3f, 0.4f, 0f, 0.3f)
        // 长辈：保留皱纹，只提气色（美白接近中性，磨皮/祛痘降档）
        PersonAttribute.Elder -> Multipliers(0.6f, 0.9f, 0.6f, 0.35f, 0.8f)
    }

    /**
     * 启发式判定的输入信号（全部来自现有分析：人脸检测 + 皮肤蒙版统计）。
     *
     * @param faceAreaRatio 最大人脸框面积 / 画面面积（0..1）
     * @param skinMeanR 皮肤区平均色（sRGB 0..1，下同）
     * @param skinCoverage 皮肤蒙版覆盖率（0..1）
     * @param faceCount 人脸数（多人时不做单人属性判定，回中性）
     */
    data class Signals(
        val faceAreaRatio: Float = 0f,
        val skinMeanR: Float = 0f,
        val skinMeanG: Float = 0f,
        val skinMeanB: Float = 0f,
        val skinCoverage: Float = 0f,
        val faceCount: Int = 0
    )

    /**
     * 启发式判定：只判儿童/长辈的强信号，其余回 [PersonAttribute.Auto]。
     *
     * - 儿童：脸占画面很大（近距离特写）+ 皮肤覆盖高 + 肤色明亮低饱和
     *   （儿童皮肤更亮、更少色素沉着）。三条全中才判 —— 成人特写误判成儿童
     *   只是磨皮变弱（可接受），反过来把儿童按成人磨才是事故。
     * - 长辈：肤色饱和度很低且偏暗（色素/血色信号弱）+ 脸有一定占比。
     *   这条最弱，所以门槛收得最紧；判错只是磨皮降档，不毁片。
     * - 多人（faceCount != 1）直接回中性：合并蒙版下单人属性无从谈起。
     */
    fun classify(signals: Signals): PersonAttribute {
        if (signals.faceCount != 1) return PersonAttribute.Auto
        val r = signals.skinMeanR
        val g = signals.skinMeanG
        val b = signals.skinMeanB
        if (r <= 0f && g <= 0f && b <= 0f) return PersonAttribute.Auto
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        val maxC = maxOf(r, g, b)
        val minC = minOf(r, g, b)
        val saturation = if (maxC > 0f) (maxC - minC) / maxC else 0f

        val childLike = signals.faceAreaRatio >= 0.30f &&
            signals.skinCoverage >= 0.25f &&
            luma >= 0.55f &&
            saturation <= 0.35f
        if (childLike) return PersonAttribute.Child

        val elderLike = signals.faceAreaRatio >= 0.08f &&
            saturation <= 0.12f &&
            luma in 0.15f..0.45f
        if (elderLike) return PersonAttribute.Elder

        return PersonAttribute.Auto
    }

    /** 手动覆盖优先；[PersonAttribute.Auto] 时走启发式（无信号回中性）。 */
    fun resolve(manual: PersonAttribute, signals: Signals? = null): PersonAttribute =
        if (manual != PersonAttribute.Auto) manual
        else signals?.let { classify(it) } ?: PersonAttribute.Auto

    /**
     * 一键精修的人像建议：在基线之上按强度 × 分档倍率给出磨皮/美白/祛痘建议值，
     * 只升不降（用户已手动调得更强时不往回拉）。修形进手动一键（用户当面盯着，
     * 保守默认 × 分档液化倍率：儿童关、长辈低、男低于女；自动流水线液化仍恒关，
     * 两者口径不同）。批次 F 眼部/牙齿与五官修形需关键点，无关键点时不执行
     * 且界面有标注；瘦脸/收下颌/大眼走蒙版+脸框锚点，无脸时降级不生效。
     */
    fun oneClickRetouch(
        base: RetouchState,
        strength: Float,
        attribute: PersonAttribute
    ): RetouchState {
        val k = strength.coerceIn(0f, 1f)
        val m = multipliersFor(attribute)
        return base.copy(
            neutralGray = base.neutralGray.copy(
                strength = maxOf(base.neutralGray.strength, minOf(0.35f * k * m.smoothing, 0.6f))
            ),
            skinBrighten = maxOf(base.skinBrighten, minOf(0.30f * k * m.brighten, 0.5f)),
            autoBlemish = maxOf(base.autoBlemish, minOf(0.35f * k * m.blemish, 0.6f)),
            beauty = base.beauty.copy(
                underEyeBrighten = maxOf(
                    base.beauty.underEyeBrighten, minOf(0.35f * k * m.eyeTeeth, 0.6f)
                ),
                eyeSparkle = maxOf(
                    base.beauty.eyeSparkle, minOf(0.25f * k * m.eyeTeeth, 0.5f)
                ),
                teethWhiten = maxOf(
                    base.beauty.teethWhiten, minOf(0.25f * k * m.eyeTeeth, 0.5f)
                ),
                // 修形（手动一键专属，自动流水线不走这里）：保守基数 × 强度 × 分档
                slimFace = maxOf(base.beauty.slimFace, minOf(0.20f * k * m.liquify, 0.30f)),
                slimJaw = maxOf(base.beauty.slimJaw, minOf(0.15f * k * m.liquify, 0.25f)),
                eyeEnlarge = maxOf(base.beauty.eyeEnlarge, minOf(0.15f * k * m.liquify, 0.25f)),
                noseSlim = maxOf(base.beauty.noseSlim, minOf(0.10f * k * m.liquify, 0.20f)),
                cheekboneEnhance = maxOf(
                    base.beauty.cheekboneEnhance, minOf(0.10f * k * m.liquify, 0.20f)
                ),
                jawlineSlim = maxOf(base.beauty.jawlineSlim, minOf(0.15f * k * m.liquify, 0.25f))
            )
        )
    }
}
