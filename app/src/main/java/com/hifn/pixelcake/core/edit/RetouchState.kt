package com.hifn.pixelcake.core.edit

import kotlinx.serialization.Serializable

/**
 * P1b-4 人像算子参数（独立于 tonal 的 [EditParams]，作为 retouch 附加层）。
 * 见 `docs/PHASE_DESIGN_HISTORY.md`（P1b 部分） §3：扁平 [EditParams] 保持不动，retouch 走这里，
 * 撤销/重做与 tonal 同生命周期管理。
 */
@Serializable
data class NeutralGrayParams(
    val strength: Float = 0f,
    val radiusPx: Int = 4,
    val threshold: Int = 24,
    /** 模糊半径（占图像短边比例，分辨率无关，保证预览/导出所见即所得）。渲染时换算为 radiusPx。 */
    val radiusNorm: Float = 0.01f
)

/**
 * 面部/五官修形与美颜参数。
 *
 * ## 死字段已清理（批次 I，2026-12-29）
 *
 * 本类原先还带三类**从未被任何算子读取**的字段：
 * - `bodyParts: BodyPartBeautyParams`（13 字段，仅 `eyeEnlarge` 经 `wiredEyeEnlarge` 生效）；
 * - `switches: RetouchSwitches`（7 个开关，**零读取**）；
 * - 顶层占位 `skinSmoothingStrength` / `skinDetail` / `hairRefine` / `browEnhance` /
 *   `eyelashEnhance` / `neckRefine` / `shoulderRefine`。
 *
 * 它们被 54 套内置预设写入（`Presets.kt`），却一个像素都不会变 —— 用户选「婚纱」以为带了
 * 瘦腿（`legLength`）与手部提亮（`handBrighten`），实际毫无效果。已连同两个死类一并删除。
 *
 * **兼容性**：`EditSnapshotJson` / `CustomPresets` 均用 `ignoreUnknownKeys = true`，
 * 旧存档 / 旧预设 / 导入的外部 JSON 读入时这些键被丢弃，**不会崩**。
 * 唯一的行为变化：外部 JSON 里 `bodyParts.eyeEnlarge > eyeEnlarge` 的那条大眼量会丢失
 * —— 内置预设全部 `outer ≥ bodyParts`（实测），用户自存预设的 `bodyParts.eyeEnlarge` 恒为 0
 * （编辑器 UI 只写外层），故实际只影响手工构造的 JSON。
 */
@Serializable
data class BeautyParams(
    val slimFace: Float = 0f,
    val slimJaw: Float = 0f,
    /** 大眼 0..1（蒙版液化；有关键点时逐脸锚定）。 */
    val eyeEnlarge: Float = 0f,
    /** 牙齿美白 0..1（批次 F 接线：内唇区低饱和像素提亮去黄，需关键点）。 */
    val teethWhiten: Float = 0f,
    /** 瘦鼻 0..1（批次 F 接线：鼻翼关键点内收液化，需关键点）。 */
    val noseSlim: Float = 0f,
    /** 瘦颧骨 0..1（批次 F 接线：颧骨轮廓点法向内收液化，需关键点；字段名沿用旧占位）。 */
    val cheekboneEnhance: Float = 0f,
    /** 唇色 0..1（批次 H 接线：外唇多边形内红主导像素向目标唇色推，需关键点）。 */
    val lipColor: Float = 0f,
    /** 黑眼圈/眼袋提亮 0..1（批次 F 接线：眼下区局部提亮降饱和，需关键点）。 */
    val underEyeBrighten: Float = 0f,
    /** 瘦腰 0..1（批次 H 接线：人物蒙版轮廓内收，需人物蒙版）。 */
    val waistSlender: Float = 0f,
    // —— 批次 F 新增（带默认值：旧 JSON/预设/会话读不到新键自然回落 0）——
    /** 眼神光 0..1（虹膜区提亮+对比微增，不生成高光点；需关键点虹膜点）。 */
    val eyeSparkle: Float = 0f,
    /** 下颌线收紧 0..1（下颌轮廓点法向内收液化；需关键点）。 */
    val jawlineSlim: Float = 0f,
    // —— 批次 H 新增（带默认值：旧 JSON/预设/会话读不到新键自然回落 0）——
    /** 瘦臂 0..1（上身轮廓内收近似；需人物蒙版，无姿态模型时不分臂/躯干）。 */
    val armSlim: Float = 0f,
    /** 拉腿 0..1（下半身纵向拉伸；背景复杂时降级不生效并标注）。 */
    val legStretch: Float = 0f,
    /** 腮红 0..1（颧区色彩叠加轻妆；需关键点，保守默认）。 */
    val cheekBlush: Float = 0f,
) {
    /**
     * 蒙版液化是否真的会改变像素（供 RetouchLayer 判断要不要进蒙版液化阶段）。
     *
     * 只认蒙版路径的三项：瘦脸 / 下颌 / 大眼。批次 F 的关键点项走独立判据
     * （[hasLandmarkDetail] / [hasLandmarkShaping]），不进这里 —— 它们不依赖
     * 皮肤蒙版，把它们算进来会让「没开自动蒙版」时白扫包围盒+质心。
     */
    val hasWiredLiquify: Boolean
        get() = slimFace > 0f || slimJaw > 0f || eyeEnlarge > 0f

    /** 关键点像素算子（眼部/牙齿）是否启用：无关键点时整段不执行并标注，不猜位置。 */
    val hasLandmarkDetail: Boolean
        get() = underEyeBrighten > 0f || eyeSparkle > 0f || teethWhiten > 0f

    /** 关键点修形液化（瘦鼻/颧骨/下颌线）是否启用：无关键点时不生效并标注。 */
    val hasLandmarkShaping: Boolean
        get() = noseSlim > 0f || cheekboneEnhance > 0f || jawlineSlim > 0f

    /** 身体修形（瘦腰/瘦臂/拉腿，批次 H）：需人物蒙版，缺失降级标注。 */
    val hasBodyShaping: Boolean
        get() = waistSlender > 0f || armSlim > 0f || legStretch > 0f

    /** 轻妆（唇色/腮红，批次 H）：需关键点定位唇区/颧区。 */
    val hasLightMakeup: Boolean
        get() = lipColor > 0f || cheekBlush > 0f
}


@Serializable
data class InpaintStroke(
    val x: Int,
    val y: Int,
    val r: Int,
    val seed: Long = 0L
)

@Serializable
data class ColorTransferParams(
    val refId: String = "none",
    val intensity: Float = 0.6f
)

/**
 * 人物属性分档（批次 D 先存状态、批次 E 驱动强度倍率）。
 *
 * [Auto] = 交给启发式判定（判不准回中性档）；其余为用户手动覆盖。
 * 枚举名即序列化名（E 批进 [RetouchState] 字段时旧 JSON 无此键取默认值 [Auto]）。
 */
@Serializable
enum class PersonAttribute(val label: String) {
    Auto("自动"),
    Female("女"),
    Male("男"),
    Child("儿童"),
    Elder("长辈")
}

/**
 * 归一化描迹（批次 E 祛痘排除区）：x/y 相对整图宽高（0..1），r 相对整图短边。
 * 分辨率无关 ⇒ 预览/导出同一口径；渲染时由算子按目标尺寸换算，不经 RetouchScale。
 */
@Serializable
data class NormalizedStroke(
    val x: Float,
    val y: Float,
    val r: Float
)

@Serializable
data class RetouchState(
    val neutralGray: NeutralGrayParams = NeutralGrayParams(),
    val beauty: BeautyParams = BeautyParams(),
    val inpaint: List<InpaintStroke> = emptyList(),
    val colorTransfer: ColorTransferParams = ColorTransferParams(),
    // —— 批次 E 新增（全部带默认值：旧 JSON/预设/会话读不到新键自然回落）——
    /** 美白提亮强度 0..1（皮肤蒙版内提亮+去黄，见 SkinBrighten）。0 = 整段跳过。 */
    val skinBrighten: Float = 0f,
    /** 自动祛痘强度 0..1（高频残差检测+填充，见 AutoBlemish）。0 = 整段跳过。 */
    val autoBlemish: Float = 0f,
    /** 人物属性（手动覆盖；Auto = 启发式判定，见 PersonProfile）。 */
    val personAttribute: PersonAttribute = PersonAttribute.Auto,
    /** 自动祛痘排除区（用户擦回的描迹，归一化坐标）。预设保存时剥离（同 inpaint）。 */
    val blemishExclusions: List<NormalizedStroke> = emptyList()
) {
    /**
     * 是否需要人脸关键点（批次 F）：眼部/牙齿/五官修形任一启用。
     * 渲染入口据此决定要不要跑检测+关键点推理（都没开时零额外推理）。
     */
    val needsLandmarks: Boolean
        get() = beauty.hasLandmarkDetail || beauty.hasLandmarkShaping ||
            beauty.hasLightMakeup

    /** 是否需要人物蒙版（批次 H 身体修形）：渲染入口据此决定要不要取对象蒙版。 */
    val needsPersonMask: Boolean
        get() = beauty.hasBodyShaping
}
