package com.hifn.pixelcake.ui.editor

import android.graphics.Bitmap
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.hifn.pixelcake.diag.DebugLog
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.foundation.background
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.hifn.pixelcake.core.edit.ColorGrading
import com.hifn.pixelcake.core.edit.ColorMath
import com.hifn.pixelcake.core.edit.EditParams
import com.hifn.pixelcake.core.edit.GradingBand
import com.hifn.pixelcake.core.edit.GroupBaseline
import com.hifn.pixelcake.core.edit.HslBands
import com.hifn.pixelcake.core.edit.ObjectLayer
import com.hifn.pixelcake.core.edit.ObjectScope
import com.hifn.pixelcake.core.edit.PersonAttribute
import com.hifn.pixelcake.core.edit.RetouchState
import com.hifn.pixelcake.core.edit.ToneCurve
import com.hifn.pixelcake.core.edit.preset.CustomPreset
import com.hifn.pixelcake.core.edit.preset.CustomPresets
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.core.edit.preset.PresetCategory
import com.hifn.pixelcake.core.edit.retouch.ColorTransfer
import com.hifn.pixelcake.ui.components.CurveEditor
import com.hifn.pixelcake.ui.components.GlassChipRow
import com.hifn.pixelcake.ui.components.ParamSwitchRow
import com.hifn.pixelcake.ui.components.ParamSlider
import com.hifn.pixelcake.ui.components.PresetThumbRow
import com.hifn.pixelcake.ui.components.StrengthDial
import com.hifn.pixelcake.ui.theme.AmberSoftAlpha
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import kotlin.math.abs

/** 皮肤画笔 / 祛瑕 的子模式 id。与上层 `retouchTool` 的字符串约定一致。 */
private const val TOOL_NONE = "none"
private const val TOOL_SKIN = "skin"
private const val TOOL_BLEMISH = "blemish"
/** 自动祛痘排除区描迹（批次 E「擦回」：点选处不检测不填充）。 */
private const val TOOL_BLEMISH_ERASE = "blemishErase"

/**
 * 追色 refId → 中文名。**只覆盖有中文名的**，缺失的 id 直接显示原 id（见下面的 `?: it`）。
 *
 * 刻意不写 `error()`/`require()`：引擎加一个新参考风格不该让 UI 崩掉或编译不过，
 * 临时英文 id 出现在 chip 行上是可以接受的降级。
 *
 * ⚠️ **必须声明在 [COLOR_TRANSFER_OPTIONS] 之前**：Kotlin 顶层属性按**声明顺序**初始化，
 * 上面的 OPTIONS 直接读这张表 —— 写反了会得到 `Variable 'COLOR_TRANSFER_LABELS'
 * must be initialized`（前向引用在顶层属性里不是「能用」，而是编译错）。
 */
private val COLOR_TRANSFER_LABELS: Map<String, String> = mapOf(
    "portra" to "波特拉",
    "fuji" to "富士",
    "retro" to "复古",
    "morandi" to "莫兰迪",
    "jp" to "日系",
    "warm" to "暖调",
    "cool" to "冷调",
    "bw" to "黑白"
)

/**
 * 追色风格可选项。
 *
 * 直接由 [com.hifn.pixelcake.core.edit.retouch.ColorTransfer.REF_IDS] 生成，保证 UI 与
 * 引擎认识的风格**永不失配** —— 手工维护这张表的话，批次 5 给 [ColorTransfer] 加了
 * `warm`/`cool`/`bw` 之后，这张表就会静默少三格（选了预设却在追色面板看不到当前风格）。
 */
private val COLOR_TRANSFER_OPTIONS: List<Pair<String, String>> =
    listOf<Pair<String, String>>("none" to "无") +
        ColorTransfer.REF_IDS.map { it to (COLOR_TRANSFER_LABELS[it] ?: it) }

/** LUT 可选项。 */
private val LUT_OPTIONS = listOf(
    "none" to "无",
    "warm" to "暖调",
    "cool" to "冷调",
    "bw" to "黑白",
    "film" to "胶片",
    // v0.9.0 3D cube LUT（DEV_PLAN §3.4 形态 B）：自研公式 PCB3 表（33³），
    // 分区色调（青橙/褪色等）是单矩阵表达不了的 —— 真正的电影感分级。
    "cube:teal_orange" to "青橙对比",
    "cube:film_fade" to "胶片褪色",
    "cube:bleach_bypass" to "漂白旁路",
    "cube:golden_hour" to "黄金时刻",
    "cube:cool_city" to "城市冷调",
    "cube:portra_warm" to "人像暖调",
    "cube:vintage_70s" to "70 年代",
    "cube:mono_silver" to "单色银盐",
    "cube:cyber_teal" to "赛博青",
    "cube:sunset_amber" to "暮光琥珀"
)

// ———————————————————————————————————————————————————————————————
// 面板内部的选择态
// ———————————————————————————————————————————————————————————————

/**
 * 「调色」高级折叠层的二级分组（批次 D）：常用 8 项平铺在页面上，
 * 其余明暗项 / HSL / 分级 / 曲线收进这里，默认折叠 —— 参数一个不少，只是不再占一级。
 */
enum class ToneAdvancedTab(val label: String) {
    Extra("明暗其余"),
    Hsl("混色"),
    Grading("分级"),
    Curve("曲线")
}

/** 「曲线」分类的二级分组：一条亮度曲线 + 三条分通道曲线。 */
enum class CurveTab(val label: String) {
    Luma("亮度"),
    Red("红"),
    Green("绿"),
    Blue("蓝")
}

/**
 * 「细节」高级折叠层的二级分组（批次 D：4 项平铺，修饰量收进高级层）。
 *
 * ## 5 组 = 「管哪一段频带 / 画面哪里」的归并
 *
 * 「锐化」加最高频边缘；「降噪」唯一往外**抹**；「质感」加中频体积感；
 * 「暗角」管画面**几何**（四角），「颗粒」加整幅确定性噪声 —— 五者同为**收尾阶段**
 * （§4.0.10 之前暗角/颗粒单列一个一级分类，属层级错位：它们与锐化一样都是
 * 「调色做完之后往画面上加东西」）。
 *
 * ## 顺序即**使用频次**（与一级分类同一条约定）
 *
 * 锐化几乎每张照片都会给一点；降噪只在脏图 / 高 ISO 才动；暗角是常见的构图收尾；
 * 质感与颗粒是风格化选择。默认落点是锐化 —— 让最高频的动作用户一点开就在手边。
 */
enum class DetailTab(val label: String) {
    Sharpen("锐化"),
    Noise("降噪"),
    Vignette("暗角"),
    Presence("质感"),
    Grain("颗粒")
}

/**
 * 「滤镜」分类的二级分组（批次 D 更名；批次 I 改名消除三重名）。
 *
 * 「风格」是按当前照片渲染真缩略图的**参数栈**预设；「滤镜」是内置 LUT。
 * 两者合进同一分类的理由：用户想「一键换个风格」时只看一个地方，不用在
 * 「预设」与旧「颜色→LUT」之间来回找 —— LUT 本质上就是一套固化调色的预设。
 *
 * ## 批次 I 改名（2026-12-29）
 *
 * 原标签是 `风格` / `滤镜` / `我的` —— 与**一级分类名「滤镜」**、以及 LUT 页里的
 * **组名「滤镜」**（`LutGroup`）撞名，同屏出现三个「滤镜」。现改为自带限定词的
 * `风格预设` / `LUT 滤镜` / `我的预设`，三个层级各说各的。
 *
 * ⚠️ 改名会打断走查脚本的文案断言（`scripts/emulator_audit_drive.py` 的
 * `FILTER TABS` / `F2_filter_tab` / `F2_my_tab`），已同步更新 —— 断言绑的是文案，
 * 界面一改就静默失效（`ENGINEERING_NOTES.md` §31.9 的教训）。
 */
enum class PresetTab(val label: String) {
    Style("风格预设"),
    Filter("LUT 滤镜"),
    My("我的预设")
}

/**
 * 「AI精修」分类的二级分组（批次 I，2026-12-29）。
 *
 * ## 为什么拆二级
 *
 * 批次 D 把一级压到 5 类之后，AI精修 变成**唯一没有二级**的那一页：
 * 9 个组标题 + 21 条滑杆全平铺，走查脚本实测要滚 **30 次**才到底
 * （`scripts/emulator_audit_drive.py` 的 `AI_LATE_KEYS` 段）。
 * 这违反了本文件写下、且被 [ParamPanel] 类 KDoc 引用的那条原则：
 * **「任意时刻屏幕上只有 2~7 个滑块，且位置固定」** —— Deck 上限 330dp 只装得下约 5 条滑杆，
 * 同屏永远只能看到 21 条里的 5 条，用户只能靠滚动找控件。
 *
 * 拆页后每页 1~9 条滑杆（只有「面部」超 7 条：眼齿 3 + 修形 6 语义上不能拆，
 * 靠 Deck 滚动兜底 —— 与 `UI_DESIGN.md` §10「Deck 内容滚动」同源）。
 *
 * ## 分组依据：**单张 vs 跨照片**
 *
 * - 肤质 / 面部 / 身材 / 妆容 = **这张照片**的参数；
 * - 追色与一致性 = **跨照片、跨组**的能力（追色与白平衡档影响联机出片、基准张影响同组对齐、
 *   人物属性决定自动流水线的强度档）。
 *
 * 把后者单列一页，是因为它与「一键变好看」不是同一件事：用户想给这张脸磨皮时，
 * 不该在一堆「组级同步」按钮里找滑杆。
 *
 * 「一键精修」**不在任何二级页里** —— 它是整套自动建议的总闸，跨页常驻在顶部。
 *
 * ## 为什么现在没有「背景」
 *
 * 背景算子（虚化 / 换纯色底 / 背景清理）属 `DEV_PLAN.md` 批次 M，**当前一个都不存在**。
 * 先放一个只有说明文字的空页，等于给用户一个点进去什么都没有的入口 ——
 * 与「宁可不给，不给假的」相悖（`docs/UI_DESIGN.md` §9.4）。批次 M 落地时再补。
 */
enum class AiTab(val label: String) {
    Skin("肤质"),
    Face("面部"),
    Body("身材"),
    Makeup("妆容"),
    Trace("追色与一致性")
}

/**
 * 参数面板**内部**的选择态：二级分组 + 组内被选中的那一格（色相通道 / 分级分区）。
 *
 * ## ⚠️ 这份状态必须由 `EditorScreen` 持有，不能由 [ParamPanel] 自己 `remember`
 *
 * 面板内容挂在 `EditorScreen` 的 `Crossfade` 里，切换一级分类时旧内容会被**销毁**，
 * `remember` 随之清零 —— 用户看到的是「切到曲线看一眼再切回来，混色又跳回红色通道」。
 * 状态挂高一层是唯一可靠的解法（`rememberSaveable` 依赖 `Crossfade` 是否提供
 * `SaveableStateProvider`，这是框架实现细节，不该把正确性押在上面）。
 *
 * 做成一个不可变 data class 而不是散在 `EditorScreen` 里的几个 `var`：回调只有一个
 * `(PanelSelection) -> Unit`，面板里任何一处改动都走 `copy`，不会出现「某一格忘了传 setter」。
 */
data class PanelSelection(
    /** AI精修 的二级分组（批次 I；默认落点 = 肤质）。 */
    val aiTab: AiTab = AiTab.Skin,
    val toneAdvancedTab: ToneAdvancedTab = ToneAdvancedTab.Extra,
    val curveTab: CurveTab = CurveTab.Luma,
    val detailTab: DetailTab = DetailTab.Sharpen,
    val presetTab: PresetTab = PresetTab.Style,
    /** HSL 混色当前编辑的色相通道下标（见 [HslBands.LABELS]）。 */
    val hslBand: Int = 0,
    /** 彩色分级当前编辑的分区下标（见 [ColorGrading.ZONE_LABELS]）。 */
    val gradeZone: Int = 0,
    /** 调色「高级」折叠层是否展开（批次 D，默认折叠）。 */
    val toneAdvanced: Boolean = false,
    /** 细节「高级」折叠层是否展开（批次 D，默认折叠）。 */
    val detailAdvanced: Boolean = false,
    /** 一键精修开关（批次 D：与顶栏 wand 合并，状态在面板、应用在 EditorScreen）。 */
    val oneClickEnabled: Boolean = false,
    /** 一键精修强度 0..1：在「基线 → 自动建议」之间插值，1 = 原 wand 全量。 */
    val oneClickStrength: Float = 0.6f
    // 人物属性不在这里：批次 E 起存 RetouchState.personAttribute（进快照/会话，
    // 撤销与恢复都跟着走），面板只读写 retouch。
)

/**
 * 面板顶部的二级分组 chip 行。
 *
 * ## 为什么它必须**钉在滚动之外**
 *
 * 面板内容放在 `EditorScreen` 的 `verticalScroll` 里（参数多，必须能滚）。若这行 chip 跟着
 * 内容一起滚，「影调」分组的 7 个滑块一滚，切换分组的入口就滚出屏幕 —— 用户想换一组只能
 * 先滚回顶部，这是 71 项参数下面板最容易变成「迷宫」的地方。所以它由 `EditorScreen` 渲染在
 * 滚动容器**之上**，高度恒定、永远在原位。
 *
 * ⚠️ 代价是这条 chip 行不在 `Crossfade` 内：切一级分类时它**立刻**换成新分类的分组，
 * 而下面的内容还在淡出。这是有意的取舍 —— chip 行是导航（应当立刻响应点击），
 * 内容才是需要过渡的东西。
 *
 * 人像 / 预设没有二级分组：**不渲染任何东西**，连内边距都不加，否则卡片顶部会多出一条
 * 24dp 的空白带（「什么都没有，但版面被占了」）。
 */
@Composable
fun ParamSubBar(
    category: EditorCategory,
    selection: PanelSelection,
    onSelectionChange: (PanelSelection) -> Unit,
    modifier: Modifier = Modifier,
    // v0.7.3：inline = chips 本体（deck-top 合并行内用，不带自身 padding）
    inline: Boolean = false
) {
    val bar = if (inline) modifier else modifier.padding(horizontal = Spacing.cardInner, vertical = Spacing.m)
    // 批次 D：只有「滤镜」保留二级 chips。批次 I（2026-12-29）给「AI精修」补上二级
    // （见 [AiTab] 的 KDoc：21 条滑杆平铺一页，违反本文件自定的 2~7 滑块原则）。
    // 调色 / 细节 / 工具仍是单页平铺 + 页内高级折叠，deck-top 只剩作用域行。
    when (category) {
        EditorCategory.AiRetouch -> GlassChipRow(
            items = AiTab.entries,
            selected = selection.aiTab,
            label = { it.label },
            onSelect = { onSelectionChange(selection.copy(aiTab = it)) },
            modifier = bar,
            inline = true,
            compact = true
        )

        EditorCategory.Filter -> GlassChipRow(
            items = PresetTab.entries,
            selected = selection.presetTab,
            label = { it.label },
            onSelect = { onSelectionChange(selection.copy(presetTab = it)) },
            modifier = bar,
            inline = true,
            compact = true
        )

        else -> Unit
    }
}

/**
 * 参数面板（`docs/UI_DESIGN.md` §4.3 三级工具条的第 3 级）。
 *
 * ## 设计决定：只显示当前分类 + 当前二级分组的参数
 *
 * 旧版把**全部**参数塞进一条长滚动条（约 30 个滑块），用户想调「色温」要先滚过 20 个
 * 磨皮/液化的滑块 —— 这是「仪表盘式」界面最典型的失败：把复杂度原样丢给用户排序。
 * 批次 1 / 2 / 3 把可调项扩到 71 项后，只靠一级分类也不够了（「调色」一类就有 12 项），
 * 所以补一层二级分组（见 [ParamSubBar]）。任意时刻屏幕上只有 2~7 个滑块，
 * 且位置固定（同一个滑块永远出现在面板的同一个高度），肌肉记忆才能建立。
 *
 * ## 曲线 / LUT 不做成 Sheet
 *
 * 它们**本身就是分类的内容**，再弹一层 Sheet 等于同一个概念套两层壳。
 * 小到面板能装下就放在面板里 —— 判据是「内容量」而不是「概念上够不够独立」。
 *
 * ## 卡片底由**调用方**提供（本控件不自带 `GlassCard`）
 *
 * 上层用 `Crossfade` 淡换分类内容，而 `Crossfade` 在过渡期会**同时组合新旧两份**。
 * 若卡片包在这里，两张不透明容器卡会互相叠加（合成覆盖率仅 0.75），面板会发闪且文字互为鬼影 ——
 * 所以「表面」必须留在 `Crossfade` **之外**，本控件只负责内容。详见 `EditorScreen` 第 4 段的说明。
 *
 * ## 每个「组」都留一个「重置」
 *
 * 参数从 10 项扩到 71 项后，用户很容易调到一半找不到回头的路。凡是成组出现的参数
 * （一条曲线、一个色相通道、一个分级分区）都在分组标题右侧挂一个「重置」；
 * 它**只在偏离默认值时才出现**，所以默认状态下不会给面板添噪音。
 *
 * @param onDraggingChange 任一滑块开始/结束拖动。上层据此隐藏非参数 UI（隐形式交互）。
 */
@Composable
fun ParamPanel(
    category: EditorCategory,
    params: EditParams,
    retouch: RetouchState,
    retouchTool: String,
    brushRadius: Float,
    inpaintRadius: Float,
    /** 「祛痘擦回」排除区半径（批次 I：此前与 [inpaintRadius] 共用一个状态）。 */
    eraseRadius: Float = 0.02f,
    inpaintCount: Int,
    autoMaskEnabled: Boolean,
    presets: List<Preset>,
    activePresetId: String,
    selection: PanelSelection,
    // 当前作用域（批次 5）：`null` = 整图。**`params` 已经由 `EditorScreen` 按作用域挑好了**
    // —— 于是本控件里没有任何一处需要判断「我在改谁」，滑块、量程、重置、Hint 全部自动跟着切。
    activeScope: ObjectScope?,
    // 当前对象层（`activeScope != null` 时非 null）。只用来读「层强度」并写回。
    activeLayer: ObjectLayer?,
    // 当前渲染图的 RGB 直方图（UI 3.0 §E：「直方图已叠在曲线底」）。
    // 与 `EditorScreen` 给直方图条的是**同一份数据**——两处各算一次会得到两个不同的分布形状，
    // 而用户会在同一屏上同时看到它们。
    histogram: Triple<FloatArray, FloatArray, FloatArray>? = null,
    // 预设 id → 缩略图（由上层按**原图**渲染一次，见 `MainActivity.buildPresetThumbs`）。缺失即占位。
    presetThumbs: Map<String, Bitmap> = emptyMap(),
    presetAmount: Float = 1f,
    onPresetAmount: (Float) -> Unit = {},
    // v0.6.6 用户预设库：保存/应用/删除（presets 列表本身已含自定义，这里只带管理面需要的数据）
    customPresets: List<CustomPreset> = emptyList(),
    canSaveCurrent: Boolean = false,
    onSaveCurrentPreset: (String) -> Unit = {},
    onDeleteCustomPreset: (String) -> Unit = {},
    onImportPresets: (android.net.Uri) -> Unit = {},
    onSelectionChange: (PanelSelection) -> Unit,
    onParamChange: (EditParams) -> Unit,
    onParamCommit: () -> Unit,
    onRetouchChange: (RetouchState) -> Unit,
    onRetouchCommit: () -> Unit,
    onToolChange: (String) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onInpaintRadiusChange: (Float) -> Unit,
    onEraseRadiusChange: (Float) -> Unit = {},
    onClearMask: () -> Unit,
    onClearInpaint: () -> Unit,
    onToolUndo: () -> Unit = {},
    onToolRedo: () -> Unit = {},
    toolCanUndo: Boolean = false,
    toolCanRedo: Boolean = false,
    oneClickTierLabel: String = "",
    onAutoMaskChange: (Boolean) -> Unit,
    onPreset: (Preset) -> Unit,
    onLayerChange: (ObjectLayer) -> Unit,
    onLayerCommit: () -> Unit,
    onRemoveLayer: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    // 批次 D 新增（带默认值，旧调用点不改签名也能编译）：
    // 一键精修是否可用（直方图未就绪时禁用，与原顶栏 wand 同口径）、
    // 一键精修变更 (enabled, strength, commit)、工具页的裁剪/旋转动作入口。
    oneClickAvailable: Boolean = true,
    onOneClickChange: (Boolean, Float, Boolean) -> Unit = { _, _, _ -> },
    onOpenCrop: () -> Unit = {},
    onRotate: () -> Unit = {},
    // 批次 E：祛痘排除区计数与清除（描迹本身在 RetouchState，落点手势在 EditorScreen）
    blemishExclusionCount: Int = 0,
    onClearBlemishExclusions: () -> Unit = {},
    // 批次 G（带默认值，旧调用点不改）：场景推荐/强度自适应/白平衡双模式/基准同步
    sceneLabel: String = "",
    recommendedPresetIds: List<String> = emptyList(),
    adaptiveEnabled: Boolean = true,
    onAdaptiveChange: (Boolean) -> Unit = {},
    wbAmbience: Boolean = false,
    onWbAmbienceChange: (Boolean) -> Unit = {},
    baselineLabel: String = "",
    onSetBaseline: () -> Unit = {},
    onSyncBaseline: () -> Unit = {},
    onClearBaseline: () -> Unit = {}
) {
    // ⚠️ 本控件输出的是一串**纵向兄弟节点**（分组标题 / chip 行 / 每个滑块各是一个节点），
    // 所以它必须**自己**提供一个纵向容器。这不是排版偏好，而是布局正确性的前提 ——
    // 真机反馈「人像下面的所有菜单和进度条全部挤在一行上，相互覆盖」的根因正是缺了这一层。
    //
    // 原因在上层：`EditorScreen` 用 `Crossfade` 淡换分类内容，而 `Crossfade` 的内容容器是
    // 一个 **`Box`**（`Transition.Crossfade` 的收尾就是 `Box(modifier) { ... }`，**没有**
    // 「不带动画时直接输出内容」的提前返回分支）。`Box` 会把**所有子节点叠在同一个位置**
    // ⇒ 上面那一串兄弟会全部落在面板左上角，互相覆盖。
    //
    // 包一层 `Column` 之后，`Crossfade` 拿到的就是**一个**节点。`ParamScopeBar` / `ParamSubBar`
    // 之所以从来没有这个问题，是因为它们在 `Crossfade` **外面**、直接就是滚动 `Column` 的子节点。
    // 统一纵向节奏：滑杆行 / 分组标题 / chip 行 / Hint 之间一律 xs 间隔，
    // 各控件自身的内边距只负责层级（标题上 m、Hint 上 s），不再各行其是。
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs)
    ) {
        // ⚠️ 层管理区排在**分类内容之前**，而且**空态分支也必须经过它** —— 否则用户在「细节」分类下
        // 会被困住：他既调不了参数，也看不到「移除本层」，只能先切回别的分类再回来。
        activeLayer?.let { layer ->
            LayerHeader(
                layer = layer,
                onChange = onLayerChange,
                onCommit = onLayerCommit,
                onRemove = onRemoveLayer,
                onDraggingChange = onDraggingChange
            )
        }

        // 对象作用域下的「细节 / 效果」：它们是**整幅阶段**，按对象施加讲不通
        // （`docs/OBJECT_TONE_DESIGN.md` §7）。显示说明而不是**灰掉的滑块** ——
        // 灰控件会让人以为是「暂时不可用」，于是反复找开关；一句话 + 明确的出口才诚实。
        //
        // ⚠️ 这里必须用 `else` 分支表达「其余分类」，**不能**用 `return` 提前退出：
        // 从这一行开始已经在 `Column` 的 lambda 里，而非内联 lambda 不允许非局部返回
        // （`return` 会直接编译不过 —— 这是唯一语法闸门之外最容易漏掉的一类改动）。
        if (activeScope != null && category.scopeMode == ScopeMode.WholeImageOnly) {
            WholeImageStageNotice(activeScope)
        } else {
            // AI 精修 / 滤镜与作用域的关系**不同**（P1-15：旧文案「不受当前作用域影响」否认了
            // 预设的实际写入路径 —— `EditorScreen:874/895` 传的是 `shownParams` + `writeParams`，
            // 在对象作用域下「滤镜」分组会写进当前层）。文案必须逐类说真话。
            if (activeScope != null && category.scopeMode == ScopeMode.NotApplicable) {
                when (category) {
                    EditorCategory.AiRetouch -> Hint(
                        "「AI精修」的精修状态写在整图上，不受当前作用域影响；" +
                            "对象作用域只管「调色」这些逐像素参数。"
                    )
                    else -> Hint(
                        "滤镜卡片与强度环作用于整图参数；「滤镜」分组（LUT / 强度）写进当前作用域图层。"
                    )
                }
            }

            when (category) {
                EditorCategory.AiRetouch -> AiRetouchParams(
                    retouch, selection, onSelectionChange,
                    autoMaskEnabled, oneClickAvailable, onOneClickChange,
                    onRetouchChange, onRetouchCommit, onAutoMaskChange, onDraggingChange,
                    wbAmbience = wbAmbience,
                    onWbAmbienceChange = onWbAmbienceChange,
                    oneClickTierLabel = oneClickTierLabel,
                    baselineLabel = baselineLabel,
                    onSetBaseline = onSetBaseline,
                    onSyncBaseline = onSyncBaseline,
                    onClearBaseline = onClearBaseline
                )

                EditorCategory.Filter -> PresetParams(
                    presets, activePresetId, presetThumbs, onPreset,
                    selection.presetTab, params, onParamChange, onParamCommit, onDraggingChange,
                    presetAmount, onPresetAmount,
                    customPresets = customPresets,
                    canSaveCurrent = canSaveCurrent,
                    onSaveCurrent = onSaveCurrentPreset,
                    onDeleteCustom = onDeleteCustomPreset,
                    onImport = onImportPresets,
                    sceneLabel = sceneLabel,
                    recommendedPresetIds = recommendedPresetIds,
                    adaptiveEnabled = adaptiveEnabled,
                    onAdaptiveChange = onAdaptiveChange
                )

                EditorCategory.Tone -> ToneParams(
                    params, selection, onSelectionChange,
                    onParamChange, onParamCommit, onDraggingChange, histogram,
                    inObjectScope = activeScope != null
                )

                EditorCategory.Detail -> DetailPageParams(
                    params, selection, onSelectionChange,
                    onParamChange, onParamCommit, onDraggingChange
                )

                EditorCategory.Tools -> ToolsParams(
                    retouchTool, brushRadius, inpaintRadius, eraseRadius, inpaintCount,
                    onToolChange, onBrushRadiusChange, onInpaintRadiusChange, onEraseRadiusChange,
                    onClearMask, onClearInpaint, onOpenCrop, onRotate, onDraggingChange,
                    blemishExclusionCount, onClearBlemishExclusions,
                    onToolUndo = onToolUndo,
                    onToolRedo = onToolRedo,
                    toolCanUndo = toolCanUndo,
                    toolCanRedo = toolCanRedo
                )
            }
        }
    }
}

/** 作用域行里「整图」那一格的文案。**与 `EditorScreen` 无关**：整图不是一个 `ObjectScope`，只是栈底。 */
private const val WHOLE_IMAGE_LABEL = "整图"

/** 作用域行的全部选项：`整图` + 8 个对象作用域。文件级 `val` ⇒ 全进程只建一次。 */
private val SCOPE_ITEMS: List<ObjectScope?> = listOf(null) + ObjectScope.entries

/**
 * 作用域 chip 行（批次 5，`docs/OBJECT_TONE_DESIGN.md` §9.1）。
 *
 * ## 为什么它必须**钉在滚动之外**（不是排版偏好，是安全约束）
 *
 * 这一行决定「下面那些滑块改的是谁」。若它跟着内容滚出屏幕，用户可能以为自己在调整图、
 * 实际在改背景 —— 这类错误**在画面上是可见的**（只有背景变了），但用户已经调了好几下才发现，
 * 而且第一个念头是「App 是不是坏了」。让「当前在编辑哪个作用域」永久留在视野里，
 * 是本批唯一能防住它的办法。代价是钉住高度约 48dp，用「只在 5 个逐像素分类下显示」压到最小
 * （见 `ScopeMode.showsScopeBar`）。
 *
 * ## 为什么没有「作用域」这三个字的标签
 *
 * 再加一行标题要多付约 20dp 的常驻高度，而 `整图 | 人物 | 皮肤 | 面部 | 身体 | 头发 | 衣服 | 配饰 | 背景`
 * 本身已经把语义说完了。取而代之的是：面板内容顶部会重复一次「作用域：面部」
 * （见 [LayerHeader]），进入对象作用域后不存在「不知道现在在哪个模式」的状态。
 *
 * ## 「已调整」用一个尾随圆点表示
 *
 * 而不是复用 [GlassChipRow] 的 `swatch` 色块槽：色块槽在**每个** chip 上都会占 12dp
 * （8dp 圆点 + 4dp 间距），没调整的那些会留出一圈看不懂的空白，而且色块槽的语义是
 * 「选项的颜色」（HSL 通道用），用来表达「已修改」是错用。文字后缀零 API 改动、也不会误读。
 *
 * @param current 当前作用域；`null` = 整图
 * @param available 对象识别是否可用（模型是否成功加载）。不可用时 8 个对象 chip **逐个禁用**，
 *   而「整图」保持可用 —— 用整行的 `enabled` 会把「整图」也灰掉，那等于告诉用户「功能坏了」。
 *   禁用是必须的：让用户点进一个注定不生效的作用域，他调半天的滑块一个像素都不会变。
 * @param emptyScopes 本图中「没有对象」的作用域（U4）。模型可用但图里没有该类时
 *   单独禁用该 chip —— 姿态是「禁用 + 一句说明」，绝不允许「能操作但无效果」。
 * @param adjusted 该作用域是否已有非中性参数（决定尾随圆点）
 *
 * ## ⚠️ 非 inline 分支已删除（死代码）
 *
 * 唯一调用点（`EditorScreen` 的 deck-top 合并行）用的是 `inline = true`；非 inline 分支里的
 * 准星按钮与「灰色作用域」提示行**从来没有被组合过**。准星与提示现在由 `EditorScreen` 的
 * deck-top 行自己承担（见 `pickAvailable` 那段），所以这里只留 chips 本体，
 * `inline` / `pickActive` / `onTogglePick` 三个形参一并移除。
 */
@Composable
fun ParamScopeBar(
    current: ObjectScope?,
    available: Boolean,
    adjusted: (ObjectScope) -> Boolean,
    onSelect: (ObjectScope?) -> Unit,
    modifier: Modifier = Modifier,
    // U4：本图「没有对象」的作用域集合（`ObjectMasks.coveredScopes` 算出）。
    // 模型可用 ≠ 每个作用域都有东西 —— 风景照里「面部/衣服」是空蒙版，
    // 让用户点进去调半天一个像素都不动，是「能操作但无效果」的最坏交互。
    emptyScopes: Set<ObjectScope> = emptySet()
) {
    GlassChipRow(
        items = SCOPE_ITEMS,
        selected = current,
        label = { sc ->
            val base = sc?.label ?: WHOLE_IMAGE_LABEL
            if (sc != null && adjusted(sc)) "$base •" else base
        },
        onSelect = onSelect,
        modifier = modifier,
        // 禁用口径（三层，从外到内）：
        // ① `available = false`（模型没加载）→ 8 个对象 chip 全禁，整图保持可用；
        // ② U4：该作用域在本图是**空蒙版** → 单独禁 —— 「图里没有这个对象」是物理事实，
        //    禁用 + 一句说明比「能点但不动」诚实。
        itemEnabled = { sc -> sc == null || (available && sc !in emptyScopes) },
        inline = true,
        compact = true
    )
}

/**
 * 对象作用域的层管理区（面板内容的第一块）。
 *
 * ## 为什么滑块位置会整体下移，而这是有意的
 *
 * 选中对象作用域后，分类内容上方多出约 90dp（标题 + 强度 + 说明）。这会**破坏**
 * `ParamPanel` 类文档里那条「同一个滑块永远出现在面板的同一个高度」的肌肉记忆。
 * 换取的是「用户时刻知道自己在改谁」+「一个把整层效果收一点的总旋钮」，
 * 而作用域本身就是一个**模式**，模式切换理应重新排版。面板头部只有 2 个控件，代价可接受。
 *
 * ## 为什么「移除本层」放在标题右侧而不是一个整行大按钮
 *
 * 与「重置」同一处位置、同一副样子（见 [GroupHeader]）—— 面板里的次要动作只有这一种形态。
 * 做成整行按钮的话，它就在滑块正下方，误触一次会丢掉整层的参数（层可以重建，参数不会回来）。
 */
@Composable
private fun LayerHeader(
    layer: ObjectLayer,
    onChange: (ObjectLayer) -> Unit,
    onCommit: () -> Unit,
    onRemove: () -> Unit,
    onDraggingChange: (Boolean) -> Unit
) {
    GroupHeader(
        text = "作用域：${layer.scope.label}",
        showReset = true,
        actionLabel = "移除本层",
        onReset = onRemove
    )
    ParamSlider(
        label = "层强度",
        value = layer.strength,
        valueRange = 0f..1f,
        step = 0.05f,
        format = PERCENT_U,
        onValueChange = { onChange(layer.copy(strength = it)) },
        onValueChangeFinished = onCommit,
        onDraggingChange = onDraggingChange
    )
    Hint("层强度 0% = 临时停用（参数保留，不会丢）。层是叠加量：作用在整图调色之后，整图 +0.5EV 加本层 +1EV ⇒ 这块共 +1.5EV。")
}

/**
 * 「细节 / 效果」在对象作用域下的空态说明（`docs/OBJECT_TONE_DESIGN.md` §7）。
 *
 * 说实话比给控件更重要：这两组的实现前提就是整幅的 —— 邻域算子要一张低频参考图，
 * 暗角是画面几何、颗粒是整幅确定性噪声。**「人脸的暗角」不是「暂未实现」，而是没有定义。**
 */
@Composable
private fun WholeImageStageNotice(scope: ObjectScope) {
    GroupLabel("整幅阶段")
    // ⚠️ 文案跟着 §4.0.10 的菜单重排走：原「效果」分类已并入「细节」（暗角/颗粒是其子页），
    //   这里再提一个不存在的分类名就是「文档腐化漏进 UI」。
    Hint("「细节」（锐化/降噪/清晰度/纹理）与「暗角 / 颗粒」作用在整幅画面上 —— 按「${scope.label}」施加讲不通。把上面的作用域切回「整图」即可调整。")
}

// ———————————————————————————————————————————————————————————————
// 各分类内容
// ———————————————————————————————————————————————————————————————

/**
 * 「AI精修」页（批次 D 默认落点；批次 I 拆二级）。
 *
 * ## 批次 I（2026-12-29）：一页平铺 → 五个二级页
 *
 * 批次 D 把它压成单页之后，这里成了全 App **唯一没有二级**的分类：9 个组标题 + 21 条滑杆
 * 平铺，走查脚本实测要滚 30 次才到底 —— 违反本文件自定的「任意时刻屏幕上只有 2~7 个滑块」。
 * 现在按 [AiTab] 拆页：二级 chip 行由 [ParamSubBar] 钉在滚动之外，每页只渲染自己那几组。
 *
 * **「一键精修」不进任何二级页** —— 它是整套自动建议的总闸，跨页常驻在顶部
 * （一键精修与原顶栏 wand 合并：开关打开按强度在「基线 → 自动建议」间插值应用，
 * 应用逻辑在 `EditorScreen`，本页只报状态变更，关闭恢复基线三项）。
 *
 * **控件与绑定字段一个没改**（纯 UI 重组，零引擎风险）：只是把原来的顺序切成
 * `肤质`（美颜）/ `面部`（眼部与牙齿 + 修形六项）/ `身材` / `妆容` /
 * `追色与一致性`（人物属性 + 追色 + 白平衡 + 基准张）五页。
 */
@Composable
private fun AiRetouchParams(
    retouch: RetouchState,
    selection: PanelSelection,
    onSelectionChange: (PanelSelection) -> Unit,
    autoMaskEnabled: Boolean,
    oneClickAvailable: Boolean,
    onOneClickChange: (Boolean, Float, Boolean) -> Unit,
    onRetouchChange: (RetouchState) -> Unit,
    onRetouchCommit: () -> Unit,
    onAutoMaskChange: (Boolean) -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    oneClickTierLabel: String = "",
    wbAmbience: Boolean = false,
    onWbAmbienceChange: (Boolean) -> Unit = {},
    baselineLabel: String = "",
    onSetBaseline: () -> Unit = {},
    onSyncBaseline: () -> Unit = {},
    onClearBaseline: () -> Unit = {}
) {
    // 基准同步：开关直写 GroupBaseline.holder.syncEnabled（与相机页同一开关）。
    // holder 不是 Compose 状态，故本地镜像一份；以 baselineLabel 为 key —— 设为基准 /
    // 清除基准都会改 label，镜像随之重读 holder，不会停在旧值上。
    val hasBaseline = GroupBaseline.holder.baselineParams != null
    var baselineSyncOn by remember(baselineLabel) {
        mutableStateOf(GroupBaseline.holder.syncEnabled)
    }
    val baselineStatus =
        if (baselineLabel.startsWith("已把基准") || baselineLabel.startsWith("还没有基准")) {
            baselineLabel
        } else {
            GroupBaseline.holder.describe()
        }

    // R1 双通道横拖：把人像核心滑杆也登记进当前二级页的登记簿（切二级页即换簿）。
    val rrtNow by rememberUpdatedState(retouch)
    val rrtWrite by rememberUpdatedState(onRetouchChange)
    val adjustHere = LocalParamAdjust.current
    SideEffect {
        if (adjustHere == null) return@SideEffect
        val items = listOf(
            Triple("磨皮强度", rrtNow.neutralGray.strength) { r: RetouchState, v: Float ->
                r.copy(neutralGray = r.neutralGray.copy(strength = v))
            },
            Triple("美白提亮", rrtNow.skinBrighten) { r: RetouchState, v: Float -> r.copy(skinBrighten = v) },
            Triple("自动祛痘", rrtNow.autoBlemish) { r: RetouchState, v: Float -> r.copy(autoBlemish = v) }
        )
        items.forEach { (label, value, write) ->
            adjustHere.register(
                ParamAdjustSpec(
                    label = label, range = 0f..1f, step = 0.05f, format = PERCENT_U,
                    value = value, applyRetouch = write
                )
            )
        }
    }

    GroupLabel("一键精修")
    ParamSwitchRow(
        title = "一键精修",
        subtitle = if (!oneClickAvailable) {
            "直方图就绪后可用"
        } else if (selection.oneClickEnabled) {
            "已按强度应用曝光/对比/色温+磨皮/美白/祛痘/眼部/牙齿+保守修形（当前档位：${oneClickTierLabel.ifBlank { "自动判定" }}；无脸/无关键点时修形不生效），关闭恢复打开前的值"
        } else {
            "曝光/对比/色温+磨皮/美白/祛痘/眼部/牙齿+保守修形（当前档位：${oneClickTierLabel.ifBlank { "Auto 自动判定" }}，儿童不修形）；打开后按下方强度应用"
        },
        checked = selection.oneClickEnabled,
        enabled = oneClickAvailable,
        onCheckedChange = {
            onSelectionChange(selection.copy(oneClickEnabled = it))
            onOneClickChange(it, selection.oneClickStrength, true)
        },
        colors = amberSwitchColors()
    )
    ParamSlider(
        label = "一键强度", value = selection.oneClickStrength,
        valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
        // 开关关时强度不参与任何计算：禁用而不是「能拖但没反应」。
        enabled = oneClickAvailable && selection.oneClickEnabled,
        onValueChange = {
            onSelectionChange(selection.copy(oneClickStrength = it))
            if (selection.oneClickEnabled) onOneClickChange(true, it, false)
        },
        onValueChangeFinished = {
            if (selection.oneClickEnabled) {
                onOneClickChange(true, selection.oneClickStrength, true)
            }
        },
        onDraggingChange = onDraggingChange
    )


    // —— 二级页：每页只渲染自己那几组（控件与绑定一字未改）——
    when (selection.aiTab) {
        AiTab.Skin -> {
            GroupLabel("美颜")
            // 自动蒙版开关决定「下面这些滑块作用在哪」，是前置语义而不是某个参数
            ParamSwitchRow(
                title = "自动蒙版（AI 皮肤识别）",
                subtitle = if (autoMaskEnabled) {
                    "磨皮/美型只作用于识别到的皮肤区，画笔涂抹可补正"
                } else {
                    "已关闭：仅作用于画笔涂抹区（未涂抹时不执行磨皮/美白/祛痘）"
                },
                checked = autoMaskEnabled,
                onCheckedChange = onAutoMaskChange,
                colors = amberSwitchColors()
            )
        ParamSlider(
            label = "磨皮强度", value = retouch.neutralGray.strength,
            valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
            onValueChange = {
                onRetouchChange(retouch.copy(neutralGray = retouch.neutralGray.copy(strength = it)))
            },
            onValueChangeFinished = onRetouchCommit,
            onDraggingChange = onDraggingChange
        )
        // U2 同口径：强度 0 = 磨皮整段跳过，阈值 / 半径是修饰量，禁用 + 说明。
        val smoothingOn = retouch.neutralGray.strength > 0f
        ParamSlider(
            label = "磨皮阈值", value = retouch.neutralGray.threshold.toFloat(),
            valueRange = 0f..64f, step = 1f, format = { "%.0f".format(it) },
            enabled = smoothingOn,
            onValueChange = {
                onRetouchChange(retouch.copy(neutralGray = retouch.neutralGray.copy(threshold = it.toInt())))
            },
            onValueChangeFinished = onRetouchCommit,
            onDraggingChange = onDraggingChange
        )
        ParamSlider(
            label = "磨皮半径", value = retouch.neutralGray.radiusNorm,
            valueRange = 0.002f..0.05f, step = 0.002f, format = { "%.3f".format(it) },
            enabled = smoothingOn,
            onValueChange = {
                onRetouchChange(retouch.copy(neutralGray = retouch.neutralGray.copy(radiusNorm = it)))
            },
            onValueChangeFinished = onRetouchCommit,
            onDraggingChange = onDraggingChange
        )
        if (!smoothingOn) Hint("磨皮强度 0% = 整段跳过：阈值 / 半径暂不参与。阈值是「多平才算皮肤」的判定线：低 = 只磨很平的区域（保细节），高 = 更激进的整片磨平。")
        ParamSlider(
            label = "美白提亮", value = retouch.skinBrighten,
            valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
            onValueChange = { onRetouchChange(retouch.copy(skinBrighten = it)) },
            onValueChangeFinished = onRetouchCommit,
            onDraggingChange = onDraggingChange
        )
        ParamSlider(
            label = "自动祛痘", value = retouch.autoBlemish,
            valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
            onValueChange = { onRetouchChange(retouch.copy(autoBlemish = it)) },
            onValueChangeFinished = onRetouchCommit,
            onDraggingChange = onDraggingChange
        )
        Hint("美白只作用于皮肤区并保护高光；自动祛痘检测暗红瑕疵并填充，误修的痣/雀斑可在「工具」页用「祛痘擦回」涂抹排除。")

        }

        AiTab.Face -> {
            val faceRNow by rememberUpdatedState(retouch)
            val faceW by rememberUpdatedState(onRetouchChange)
            SideEffect {
                adjustHere?.let { reg ->
                    reg.register(
                        ParamAdjustSpec(
                            label = "瘦脸", range = 0f..1f, step = 0.05f, format = PERCENT_U,
                            value = faceRNow.beauty.slimFace
                        ) { r, v -> r.copy(beauty = r.beauty.copy(slimFace = v)) }
                    )
                    reg.register(
                        ParamAdjustSpec(
                            label = "大眼", range = 0f..1f, step = 0.05f, format = PERCENT_U,
                            value = faceRNow.beauty.eyeEnlarge
                        ) { r, v -> r.copy(beauty = r.beauty.copy(eyeEnlarge = v)) }
                    )
                }
            }
                GroupLabel("眼部与牙齿")
                ParamSlider(
                    label = "黑眼圈/眼袋", value = retouch.beauty.underEyeBrighten,
                    valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = {
                        onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(underEyeBrighten = it)))
                    },
                    onValueChangeFinished = onRetouchCommit,
                    onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "眼神光", value = retouch.beauty.eyeSparkle,
                    valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = {
                        onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(eyeSparkle = it)))
                    },
                    onValueChangeFinished = onRetouchCommit,
                    onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "牙齿美白", value = retouch.beauty.teethWhiten,
                    valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = {
                        onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(teethWhiten = it)))
                    },
                    onValueChangeFinished = onRetouchCommit,
                    onDraggingChange = onDraggingChange
                )
                Hint("眼部/牙齿按人脸关键点逐脸定位（多人各修各的）；未检出关键点时不生效，状态行会标注。牙齿只提亮唇内低饱和像素，不漂唇色。")



                GroupLabel("修形")
                ParamSlider(
                    label = "瘦脸", value = retouch.beauty.slimFace, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(slimFace = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "收下颌", value = retouch.beauty.slimJaw, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(slimJaw = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "大眼", value = retouch.beauty.eyeEnlarge, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(eyeEnlarge = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "瘦鼻", value = retouch.beauty.noseSlim, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(noseSlim = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "瘦颧骨", value = retouch.beauty.cheekboneEnhance, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(cheekboneEnhance = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "下颌线", value = retouch.beauty.jawlineSlim, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(jawlineSlim = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                Hint("瘦脸/收下颌/大眼作用于自动蒙版/画笔圈定的皮肤区（有关键点时逐脸锚定）；瘦鼻/瘦颧骨/下颌线按关键点逐脸形变，未检出关键点时不生效。画笔在「工具」页。")
            }

            AiTab.Body -> {
                ParamSlider(
                    label = "瘦腰", value = retouch.beauty.waistSlender, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(waistSlender = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "瘦臂", value = retouch.beauty.armSlim, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(armSlim = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "拉腿", value = retouch.beauty.legStretch, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(legStretch = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                Hint(
                    "瘦腰/瘦臂按人物蒙版轮廓内收（瘦臂为上身轮廓近似，无姿态模型不分臂与躯干）；" +
                        "拉腿拉伸下半身，腿部背景纹理/直线复杂时自动降级不生效。" +
                        "人物蒙版不可用时三项不生效，状态行会标注。自动出片恒关身体修形。"
                )

        }

        AiTab.Makeup -> {
                GroupLabel("轻妆")
                ParamSlider(
                    label = "唇色", value = retouch.beauty.lipColor, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(lipColor = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                ParamSlider(
                    label = "腮红", value = retouch.beauty.cheekBlush, valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                    onValueChange = { onRetouchChange(retouch.copy(beauty = retouch.beauty.copy(cheekBlush = it))) },
                    onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                )
                Hint("唇色/腮红按关键点定位唇区/颧区，保守叠加；未检出关键点时不生效。自动出片与一键精修默认不带轻妆（无人盯着易显脏），手动滑杆可用。")

        }

        AiTab.Trace -> {
                GroupLabel("人物属性")
                GlassChipRow(
                    items = PersonAttribute.entries,
                    selected = retouch.personAttribute,
                    label = { it.label },
                    onSelect = {
                        onRetouchChange(retouch.copy(personAttribute = it))
                        onRetouchCommit()
                    }
                )
                Hint("自动 = 按画面判定（判不准用中性档）；手动选择优先。分档决定一键/自动的默认强度，手动滑杆不受影响。")



                GroupLabel("追色")
                GlassChipRow(
                    items = COLOR_TRANSFER_OPTIONS,
                    selected = COLOR_TRANSFER_OPTIONS.firstOrNull { it.first == retouch.colorTransfer.refId },
                    label = { it.second },
                    onSelect = { (id, _) ->
                        onRetouchChange(retouch.copy(colorTransfer = retouch.colorTransfer.copy(refId = id)))
                        onRetouchCommit()
                    }
                )
                if (retouch.colorTransfer.refId != "none") {
                    ParamSlider(
                        label = "追色强度", value = retouch.colorTransfer.intensity,
                        valueRange = 0f..1f, step = 0.05f, format = PERCENT_U,
                        onValueChange = {
                            onRetouchChange(retouch.copy(colorTransfer = retouch.colorTransfer.copy(intensity = it)))
                        },
                        onValueChangeFinished = onRetouchCommit, onDraggingChange = onDraggingChange
                    )
        }
        Hint("追色时皮肤区自动降权（有自动蒙版时），背景对齐不把脸带偏。")



        GroupLabel("自动白平衡")
        GlassChipRow(
            items = listOf(false, true),
            selected = wbAmbience,
            label = { if (it) "氛围（保留暖光）" else "标准（中性）" },
            onSelect = onWbAmbienceChange
        )
        Hint("氛围档保留室内暖光：自动流水线与一键精修的色温修正只小幅去暖。设置页同一开关。")



        GroupLabel("基准张同步")
        Hint(baselineStatus)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s)
        ) {
            TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = onSetBaseline) {
                Text("设为基准")
            }
            TextButton(
                modifier = Modifier.heightIn(min = 44.dp),
                enabled = hasBaseline,
                onClick = onSyncBaseline
            ) {
                Text("应用基准到当前照片")
            }
            TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = onClearBaseline) {
                Text("清除基准")
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    "后续出片同步",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    if (hasBaseline) {
                        "开 = 相机联机后续出片以基准为基底并对齐肤色（与相机页同一开关）"
                    } else {
                        "还没有基准：先「设为基准」，才能开启后续出片同步"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.xs)
                )
            }
            Switch(
                checked = baselineSyncOn,
                enabled = hasBaseline,
                onCheckedChange = {
                    baselineSyncOn = it
                    GroupBaseline.holder.syncEnabled = it
                },
                colors = amberSwitchColors()
            )
        }
        Hint(
            "「设为基准」存当前调法+肤色统计；「应用基准到当前照片」只改当前这张。" +
                "「后续出片同步」管的是之后联机出的片（同组 = 本次会话；" +
                "手动批量多选同步暂无现成入口，不在此假装）。"
        )
        }

        // AiTab.Background 故意不写分支：背景算子（虚化/换纯色底/背景清理）属
        // `DEV_PLAN.md` 批次 M，当前一个都不存在。给一个只有说明的空页，等于给一个
        // 点进去什么都没有的入口 —— 与「宁可不给，不给假的」相悖。批次 M 落地时再补。
    }
}

/** 面板内 Switch 的统一配色（琥珀软底选中语言，与 chip 的 primary 14% 底同口径）。 */
@Composable
private fun amberSwitchColors() = SwitchDefaults.colors(
    checkedThumbColor = MaterialTheme.colorScheme.primary,
    checkedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha),
    checkedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.35f),
    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
    uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    disabledCheckedThumbColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.38f),
    disabledCheckedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
    disabledCheckedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.18f),
    disabledUncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.38f),
    disabledUncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
    disabledUncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.3f)
)

/**
 * 「工具」页（批次 D）：低频手动工具归一处 —— 裁剪/旋转、画笔祛瑕、作用域图层入口。
 * 作用域行本身钉在面板顶部（deck-top），本页只给说明，不重复造一个选择器。
 */
@Composable
private fun ToolsParams(
    tool: String,
    brushRadius: Float,
    inpaintRadius: Float,
    eraseRadius: Float,
    inpaintCount: Int,
    onToolChange: (String) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onInpaintRadiusChange: (Float) -> Unit,
    onEraseRadiusChange: (Float) -> Unit,
    onClearMask: () -> Unit,
    onClearInpaint: () -> Unit,
    onOpenCrop: () -> Unit,
    onRotate: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    blemishExclusionCount: Int = 0,
    onClearBlemishExclusions: () -> Unit = {},
    onToolUndo: () -> Unit = {},
    onToolRedo: () -> Unit = {},
    toolCanUndo: Boolean = false,
    toolCanRedo: Boolean = false
) {
    GroupLabel("几何")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = onOpenCrop) {
            Text("裁剪")
        }
        TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = onRotate) {
            Text("旋转 90°")
        }
    }

    GroupLabel("画布工具")
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s)
    ) {
        TextButton(
            onClick = onToolUndo,
            enabled = toolCanUndo,
            modifier = Modifier.weight(1f).heightIn(min = 44.dp)
        ) { Text("撤销上一笔") }
        TextButton(
            onClick = onToolRedo,
            enabled = toolCanRedo,
            modifier = Modifier.weight(1f).heightIn(min = 44.dp)
        ) { Text("重做一笔") }
    }
    Hint("笔迹与清除支持工具内撤销（不占用顶部主撤销栈）；祛痘擦回本身随主撤销栈回退，也可用这里的独立撤销。")
    GlassChipRow(
        items = listOf(TOOL_NONE, TOOL_SKIN, TOOL_BLEMISH, TOOL_BLEMISH_ERASE),
        selected = tool,
        label = { id ->
            when (id) {
                TOOL_SKIN -> "皮肤画笔"
                TOOL_BLEMISH -> "祛瑕"
                TOOL_BLEMISH_ERASE -> "祛痘擦回"
                else -> "关闭"
            }
        },
        onSelect = onToolChange
    )
    when (tool) {
        TOOL_SKIN -> {
            ParamSlider(
                label = "笔刷大小", value = brushRadius,
                valueRange = 0.005f..0.15f, step = 0.005f, format = { "%.3f".format(it) },
                onValueChange = onBrushRadiusChange,
                // 刻意不提交：半径是**工具设置**不是图像参数，进撤销栈会制造
                // 「画面无变化的历史步骤」。
                onValueChangeFinished = {},
                onDraggingChange = onDraggingChange
            )
            ClearButton("清除皮肤蒙版", onClearMask)
        }
        TOOL_BLEMISH -> {
            ParamSlider(
                label = "瑕疵点半径", value = inpaintRadius,
                valueRange = 0.002f..0.04f, step = 0.002f, format = { "%.3f".format(it) },
                onValueChange = onInpaintRadiusChange,
                // 刻意不提交：同「笔刷大小」——工具设置不进撤销栈。
                onValueChangeFinished = {},
                onDraggingChange = onDraggingChange
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("已标记瑕疵点", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    inpaintCount.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    modifier = Modifier.widthIn(min = 32.dp)
                )
            }
            ClearButton("清除瑕疵点", onClearInpaint)
        }
        TOOL_BLEMISH_ERASE -> {
            ParamSlider(
                label = "擦回半径", value = eraseRadius,
                valueRange = 0.002f..0.04f, step = 0.002f, format = { "%.3f".format(it) },
                onValueChange = onEraseRadiusChange,
                onValueChangeFinished = {},
                onDraggingChange = onDraggingChange
            )
            Hint("在照片上点一下或按住拖动涂抹，把被自动祛痘误修的位置（痣/雀斑等）排除，该处不再填充。已排除 $blemishExclusionCount 处。")
            if (blemishExclusionCount > 0) {
                ClearButton("清除全部排除区", onClearBlemishExclusions)
            }
        }
        else -> Hint("选「皮肤画笔」涂抹蒙版，或选「祛瑕」点掉小瑕疵。")
    }

    GroupLabel("作用域图层")
    Hint("作用域行在面板顶部：选人物/皮肤/背景等对象后，「调色」滑杆只作用于该对象；切回「整图」恢复整图调色。")
}

/** 「高级」折叠层标题行：展开/收起只改选择态，不改任何参数。 */
@Composable
private fun AdvancedHeader(expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        GroupLabel("高级")
        TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = onToggle) {
            Text(if (expanded) "收起" else "展开")
        }
    }
}

/**
 * 「调色」页（批次 D）：常用 8 项平铺 + 高级折叠（明暗其余/HSL/分级/曲线）。
 * 8 项映射现有 [EditParams] 字段，引擎与预设格式不动；高级层老参数一个不少。
 * 四个明暗滑块的正方向统一为「往亮推」（Lightroom 口径，见 [EditParams] 类文档）。
 */
@Composable
private fun ToneParams(
    params: EditParams,
    selection: PanelSelection,
    onSelectionChange: (PanelSelection) -> Unit,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    histogram: Triple<FloatArray, FloatArray, FloatArray>? = null,
    // 对象作用域下「清晰」是整幅阶段参数、会被图层清洗剥掉（withoutWholeImageStages），
    // 必须禁用 + 说明，不能给一条调了没反应的滑杆。
    inObjectScope: Boolean = false
) {
    EditSlider("曝光", params.exposureEv, -2f, 2f, 0.1f, { p, v -> p.copy(exposureEv = v) }, params, onParamChange, onCommit, onDraggingChange, format = EV)
    EditSlider("对比", params.contrast, -1f, 1f, 0.05f, { p, v -> p.copy(contrast = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("高光", params.highlights, -1f, 1f, 0.05f, { p, v -> p.copy(highlights = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("阴影", params.shadows, -1f, 1f, 0.05f, { p, v -> p.copy(shadows = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("色温", params.temperature, -1f, 1f, 0.05f, { p, v -> p.copy(temperature = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("色调", params.tint, -1f, 1f, 0.05f, { p, v -> p.copy(tint = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("饱和", params.saturation, -1f, 1f, 0.05f, { p, v -> p.copy(saturation = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("清晰", params.clarity, -1f, 1f, 0.05f, { p, v -> p.copy(clarity = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT, enabled = !inObjectScope)
    Hint(
        if (inObjectScope) {
            "「清晰」是整幅阶段参数，对象作用域下不参与；切回「整图」可调。其余 7 项只作用于当前对象。"
        } else {
            "色温正 = 偏暖（增红减蓝）；色调正 = 偏品红。白黑/找回/混色/分级/曲线在「高级」里。"
        }
    )

    AdvancedHeader(selection.toneAdvanced) {
        onSelectionChange(selection.copy(toneAdvanced = !selection.toneAdvanced))
    }
    if (selection.toneAdvanced) {
        GlassChipRow(
            items = ToneAdvancedTab.entries,
            selected = selection.toneAdvancedTab,
            label = { it.label },
            onSelect = { onSelectionChange(selection.copy(toneAdvancedTab = it)) }
        )
        when (selection.toneAdvancedTab) {
            ToneAdvancedTab.Extra -> {
                EditSlider("白色色阶", params.whites, -1f, 1f, 0.05f, { p, v -> p.copy(whites = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
                EditSlider("黑色色阶", params.blacks, -1f, 1f, 0.05f, { p, v -> p.copy(blacks = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
                EditSlider("高光找回", params.highlightRecovery, 0f, 1f, 0.05f, { p, v -> p.copy(highlightRecovery = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
                EditSlider("自然饱和度", params.vibrance, -1f, 1f, 0.05f, { p, v -> p.copy(vibrance = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
                EditSlider("去朦胧", params.dehaze, -1f, 1f, 0.05f, { p, v -> p.copy(dehaze = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
                Hint("白/黑色阶动的是两端锚点；高光找回把线性域压肩起点往下移；自然饱和度护肤色，去朦胧是黑点 + 拉伸的一阶近似。")
            }

            ToneAdvancedTab.Hsl -> HslGroup(
                params, selection.hslBand,
                { onSelectionChange(selection.copy(hslBand = it)) },
                onParamChange, onCommit, onDraggingChange
            )

            ToneAdvancedTab.Grading -> GradingGroup(
                params, selection.gradeZone,
                { onSelectionChange(selection.copy(gradeZone = it)) },
                onParamChange, onCommit, onDraggingChange
            )

            ToneAdvancedTab.Curve -> {
                GlassChipRow(
                    items = CurveTab.entries,
                    selected = selection.curveTab,
                    label = { it.label },
                    onSelect = { onSelectionChange(selection.copy(curveTab = it)) }
                )
                CurveParams(
                    params, selection.curveTab, onParamChange, onCommit, onDraggingChange,
                    histogram
                )
            }
        }
    }
}

/**
 * 「细节」页（批次 D）：锐化/降噪/暗角/颗粒 4 项平铺 + 高级折叠（各修饰量与纹理）。
 * 「降噪」平铺杆同时写亮度+色度两路（显示两路均值）；要分开调进高级层。
 */
@Composable
private fun DetailPageParams(
    params: EditParams,
    selection: PanelSelection,
    onSelectionChange: (PanelSelection) -> Unit,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit
) {
    EditSlider("锐化", params.sharpenAmount, 0f, 1f, 0.05f, { p, v -> p.copy(sharpenAmount = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
    EditSlider(
        "降噪", (params.nrLuminance + params.nrColor) / 2f, 0f, 1f, 0.05f,
        { p, v -> p.copy(nrLuminance = v, nrColor = v) },
        params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U
    )
    EditSlider("暗角", params.vignetteAmount, -1f, 1f, 0.05f, { p, v -> p.copy(vignetteAmount = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("颗粒", params.grainAmount, 0f, 1f, 0.05f, { p, v -> p.copy(grainAmount = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
    Hint("暗角负 = 压暗四角。降噪平铺杆同时调亮度+色度两路，分开调在「高级」里；半径/细节/纹理等修饰量也在高级层。")

    AdvancedHeader(selection.detailAdvanced) {
        onSelectionChange(selection.copy(detailAdvanced = !selection.detailAdvanced))
    }
    if (selection.detailAdvanced) {
        GlassChipRow(
            items = DetailTab.entries,
            selected = selection.detailTab,
            label = { it.label },
            onSelect = { onSelectionChange(selection.copy(detailTab = it)) }
        )
        DetailParams(
            params, selection.detailTab, onParamChange, onCommit, onDraggingChange
        )
    }
}

/**
 * HSL 混色：8 个色相通道 × (色相 / 饱和度 / 明度)。
 *
 * 「先选通道、再调三项」而不是把 24 个滑块平铺 —— 后者正是这个面板要避免的形态。
 * 通道用**色块**当选项：让用户在「红 / 橙 / 黄」三个字里挑，远不如直接把颜色摆出来。
 */
@Composable
private fun HslGroup(
    params: EditParams,
    bandIndex: Int,
    onBandChange: (Int) -> Unit,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit
) {
    val i = bandIndex.coerceIn(0, HslBands.COUNT - 1)
    val hsl = params.hsl

    GroupHeader(
        text = "混色通道",
        showReset = hsl.hueOf(i) != 0f || hsl.satOf(i) != 0f || hsl.lumOf(i) != 0f,
        onReset = {
            onParamChange(params.copy(hsl = hsl.withHue(i, 0f).withSat(i, 0f).withLum(i, 0f)))
            onCommit()
        }
    )
    GlassChipRow(
        items = (0 until HslBands.COUNT).toList(),
        selected = i,
        label = { HslBands.LABELS[it] },
        swatch = { HUE_SWATCHES[it] },
        onSelect = onBandChange
    )
    EditSlider("色相偏移", hsl.hueOf(i), -1f, 1f, 0.05f, { p, v -> p.copy(hsl = hsl.withHue(i, v)) }, params, onParamChange, onCommit, onDraggingChange, format = HUE_DEG)
    EditSlider("饱和度", hsl.satOf(i), -1f, 1f, 0.05f, { p, v -> p.copy(hsl = hsl.withSat(i, v)) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    EditSlider("明度", hsl.lumOf(i), -1f, 1f, 0.05f, { p, v -> p.copy(hsl = hsl.withLum(i, v)) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    Hint("八个通道各自覆盖一段色相，相邻通道之间平滑过渡（不是硬切），所以渐变天空和肤色边缘都不会出块。色相偏移满量程只有 ±30° —— 再大就会把橙色肤色转成绿色，那是「看起来像坏了」而不是「效果很猛」。")
}

/**
 * 彩色分级（= 美图秀秀的「色调分离」）：4 个亮度分区各自染一个色 + 抬/压明度。
 *
 * 分区、色相各一行 chip，然后固定 4 个滑块 —— 切分区时**滑块的位置不变**，
 * 只有数值在换，这是「同一组控件反复用」而不是「每个分区一套控件」。
 */
@Composable
private fun GradingGroup(
    params: EditParams,
    zoneIndex: Int,
    onZoneChange: (Int) -> Unit,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit
) {
    val z = zoneIndex.coerceIn(0, ColorGrading.ZONE_COUNT - 1)
    val g = params.grading
    val band = g.band(z)

    GroupHeader(
        text = "分区",
        showReset = !band.isNeutral,
        onReset = {
            onParamChange(params.copy(grading = g.withBand(z, GradingBand())))
            onCommit()
        }
    )
    GlassChipRow(
        items = (0 until ColorGrading.ZONE_COUNT).toList(),
        selected = z,
        label = { ColorGrading.ZONE_LABELS[it] },
        onSelect = onZoneChange
    )
    GlassChipRow(
        items = (0 until HslBands.COUNT).toList(),
        // 色相永远显示「最接近的那一格」：参数里存的是任意角度的 hue，chip 行只有 8 个离散入口，
        // 显示最近格是唯一诚实的做法（选一格就会把 hue 吸附到该格的中心角）。
        selected = nearestHueIndex(band.hue),
        label = { HslBands.LABELS[it] },
        swatch = { HUE_SWATCHES[it] },
        // U3：着色强度 0 时该分区不参与渲染（`GradingBand.isNeutral` 只看 sat/lum），
        // 色相 chip 改了也没画面变化 —— 禁用 + 说明，不给「能点但无效」留位置。
        itemEnabled = { band.sat > 0f },
        onSelect = {
            onParamChange(params.copy(grading = g.withBand(z, band.copy(hue = HslBands.CENTERS[it] / 360f))))
            onCommit()
        }
    )
    if (band.sat == 0f) Hint("先给一点着色强度，色相才会生效（强度 0 的分区不参与渲染）。")
    EditSlider("着色强度", band.sat, 0f, 1f, 0.05f, { p, v -> p.copy(grading = g.withBand(z, band.copy(sat = v))) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
    EditSlider("明度", band.lum, -1f, 1f, 0.05f, { p, v -> p.copy(grading = g.withBand(z, band.copy(lum = v))) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)

    GroupHeader(
        text = "分区过渡",
        showReset = g.blending != 0.5f || g.balance != 0f,
        onReset = {
            onParamChange(params.copy(grading = g.copy(blending = 0.5f, balance = 0f)))
            onCommit()
        }
    )
    EditSlider("过渡锐度", g.blending, 0f, 1f, 0.05f, { p, v -> p.copy(grading = g.copy(blending = v)) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
    EditSlider("平衡", g.balance, -1f, 1f, 0.05f, { p, v -> p.copy(grading = g.copy(balance = v)) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
    Hint("一个分区 = 一档亮度范围，给它染一个颜色并抬/压明度。着色向量已减去自身亮度，所以中性灰不会被连带提亮 —— 这正是「电影感」的常见来源：阴影压青、高光偏橙。")
}

/** 内置 LUT（「滤镜」页的二级分组，见 [EditorCategory]）。 */
@Composable
private fun LutGroup(
    params: EditParams,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit
) {
    GroupLabel("滤镜")
    GlassChipRow(
        items = LUT_OPTIONS,
        selected = LUT_OPTIONS.firstOrNull { it.first == params.lutId },
        label = { it.second },
        onSelect = { (id, _) ->
            onParamChange(params.copy(lutId = id))
            onCommit()
        }
    )
    // U1：「无滤镜」时强度滑块是**空转** —— `PixelProgram` 对 `lutId == "none"` 整级跳过，
    // 滑块改 `lutIntensity` 一个像素都不会变。诚实的姿态是「没选滤镜就不出这个滑块」，
    // 而不是让用户对着一条无效滑块怀疑 App 坏了。选回任意滤镜后滑块原样回来（值保留）。
    if (params.lutId != "none") {
        EditSlider("滤镜强度", params.lutIntensity, 0f, 1f, 0.05f, { p, v -> p.copy(lutIntensity = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
        Hint("内置滤镜与 LUT 全部自研公式生成，可随包分发。强度 0% 等同关闭，方便对照效果。")
    }
}


/**
 * 「我的」预设页（v0.6.6 用户预设库）：保存当前 / 应用 / 管理删除。
 *
 * ## 保存语义
 *
 * 保存的是**整图参数 + 人像精修**（瑕疵描迹由 `CustomPreset.capture` 统一剥离 ——
 * 描迹属于「这张图的这个点」，换图无意义）；对象图层不保存（与内置预设同一口径）。
 *
 * ## 为什么应用行复用 [PresetThumbRow]
 *
 * 自定义预设转成 [Preset] 后与内置同型消费（编辑器 / 相机批量 / 系留三处），
 * 应用与强度环的交互就**不需要**任何新代码 —— 只有「保存 / 删除」是本页新增。
 */
@Composable
private fun MyPresetsSection(
    customPresets: List<CustomPreset>,
    activePresetId: String,
    presetThumbs: Map<String, Bitmap>,
    onPreset: (Preset) -> Unit,
    canSaveCurrent: Boolean,
    onSaveCurrent: (String) -> Unit,
    onDeleteCustom: (String) -> Unit,
    onImport: (android.net.Uri) -> Unit
) {
    var showSaveDialog by remember { mutableStateOf(false) }
    var showManage by remember { mutableStateOf(false) }
    var draftName by remember { mutableStateOf("") }
    val context = LocalContext.current

    val scope = rememberCoroutineScope()
    val exportPreset: (CustomPreset) -> Unit = { cp ->
        scope.launch(Dispatchers.IO) {
            try {
                val dir = File(context.cacheDir, "presets").apply { mkdirs() }
                val safe = cp.name.replace(Regex("[/:*?\"<>|]"), "_")
                val f = File(dir, safe + ".pcpreset.json")
                f.writeText(CustomPresets.encode(listOf(cp)))
                val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                withContext(Dispatchers.Main) {
                    context.startActivity(Intent.createChooser(intent, "分享预设文件"))
                }
            } catch (t: Throwable) {
                DebugLog.w(DebugLog.TAG_EDIT, "preset share failed", mapOf("err" to (t.message ?: t.javaClass.simpleName)))
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri)
    }
    GroupLabel("我的预设")
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
        TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { importLauncher.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) }, enabled = true) {
            Text("导入")
        }
    }
    if (canSaveCurrent) {
        TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { showSaveDialog = true; draftName = "" }) {
            Text("把当前调法存为预设")
        }
    } else {
        TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = {}, enabled = false) {
            Text("把当前调法存为预设")
        }
        Hint("当前参数与精修都是中性 —— 先调出一点风格再保存。")
    }

    if (customPresets.isEmpty()) {
        Hint("还没有自定义预设。调好一套参数后保存，它会出现在这里；相机批量与系留的默认参数也能选它。")
    } else {
        PresetThumbRow(
            items = customPresets.map { it.asPreset() },
            selected = customPresets.map { it.asPreset() }.firstOrNull { it.id == activePresetId },
            label = { it.name },
            thumb = { presetThumbs[it.id] },
            onSelect = onPreset
        )
        TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { showManage = true }) {
            Text("管理（删除）")
        }
    }

    if (showSaveDialog) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text("保存为自定义预设") },
            text = {
                Column {
                    Text(
                        "保存整图参数与人像精修（不含对象图层与瑕疵描迹）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = draftName,
                        onValueChange = { draftName = it },
                        label = { Text("预设名") },
                        singleLine = true
                    )
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 44.dp), 
                    enabled = draftName.isNotBlank(),
                    onClick = {
                        onSaveCurrent(draftName.trim())
                        draftName = ""
                        showSaveDialog = false
                    }
                ) { Text("保存") }
            },
            dismissButton = {
                TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { showSaveDialog = false }) { Text("取消") }
            }
        )
    }

    if (showManage && customPresets.isNotEmpty()) {
        // 删除确认（审计 B-12）：删除写的是持久化 JSON，一键即毁、没有撤销 ——
        // 弹确认窗让误触多一道闸；确认弹窗显示具体名字，删错对象也能在按下前发现。
        var pendingDelete by remember { mutableStateOf<CustomPreset?>(null) }
        AlertDialog(
            onDismissRequest = { showManage = false },
            title = { Text("管理自定义预设") },
            text = {
                Column {
                    for (cp in customPresets) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(cp.name, style = MaterialTheme.typography.bodyMedium)
                            Row {
                                TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { exportPreset(cp) }) {
                                    Text("导出")
                                }
                                TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { pendingDelete = cp }) {
                                    Text("删除")
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { showManage = false }) { Text("完成") }
            }
        )
        pendingDelete?.let { target ->
            AlertDialog(
                onDismissRequest = { pendingDelete = null },
                title = { Text("删除预设「${target.name}」？") },
                text = {
                    Text(
                        "删除后无法恢复。若相机批量或系留正把它设为默认参数，新照片将不自动导出，" +
                            "需要重新选择默认参数。"
                    )
                },
                confirmButton = {
                    TextButton(modifier = Modifier.heightIn(min = 44.dp), 
                        onClick = {
                            onDeleteCustom(target.id)
                            pendingDelete = null
                        }
                    ) { Text("删除") }
                },
                dismissButton = {
                    TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = { pendingDelete = null }) { Text("取消") }
                }
            )
        }
    }
}


/**
 * 曲线（调色高级层）：亮度曲线 + 红/绿/蓝三条分通道曲线，形态完全一致，只有作用对象不同。
 *
 * 三条分通道曲线**复用**同一套三锚点模型与同一个 [ColorMath.buildLumaLut]：
 * 「亮度曲线按比值整体缩放（保色相）」与「分通道曲线直接改该通道响应」是两件事，
 * 但它们的**参数形态**一模一样，所以控件也一模一样 —— 零新控件，见 `docs/TONING_DESIGN.md` §2.3.3。
 */
@Composable
private fun CurveParams(
    params: EditParams,
    tab: CurveTab,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    histogram: Triple<FloatArray, FloatArray, FloatArray>? = null
) {
    val points = when (tab) {
        CurveTab.Luma -> params.lumaPoints
        CurveTab.Red -> params.redPoints
        CurveTab.Green -> params.greenPoints
        CurveTab.Blue -> params.bluePoints
    }
    val title = when (tab) {
        CurveTab.Luma -> "亮度曲线"
        CurveTab.Red -> "红通道曲线"
        CurveTab.Green -> "绿通道曲线"
        CurveTab.Blue -> "蓝通道曲线"
    }
    val setPoints: (List<Pair<Int, Int>>) -> EditParams = when (tab) {
        CurveTab.Luma -> { pts -> params.copy(lumaPoints = pts) }
        CurveTab.Red -> { pts -> params.copy(redPoints = pts) }
        CurveTab.Green -> { pts -> params.copy(greenPoints = pts) }
        CurveTab.Blue -> { pts -> params.copy(bluePoints = pts) }
    }
    val black = ToneCurve.black(points)
    val mid = ToneCurve.mid(points)
    val white = ToneCurve.white(points)

    GroupHeader(
        text = title,
        showReset = !ToneCurve.isIdentity(points),
        onReset = {
            onParamChange(setPoints(ToneCurve.IDENTITY))
            onCommit()
        }
    )
    // 曲线本体（UI 3.0 §E）：拖这三个锚点就是改下面那三个数字，两者是同一份数据的
    // 图形/数字两种通道。**没有这一块时用户是在盲调** —— 只看得见「黑场 12」这种数字，
    // 看不见「这条线把输入映射成了什么形状」。
    // ⚠️ 必须经 onParamChange 写回：setPoints 是纯函数只返回新 EditParams，
    // 这里若写成 `{ setPoints(it) }`，返回值会被 (List)->Unit 的期望类型静默丢弃
    // —— 拖动锚点一次都不进状态（图形通道整个失效，只有数字滑块能用）。
    CurveEditor(
        points = points,
        onPointsChange = { onParamChange(setPoints(it)) },
        onCommit = onCommit,
        histogram = histogram
    )
    Spacer(Modifier.height(Spacing.s))
    EditSlider("黑场", black.toFloat(), ToneCurve.BLACK_RANGE.start, ToneCurve.BLACK_RANGE.endInclusive, 1f, { _, v -> setPoints(ToneCurve.points(v.toInt(), mid, white)) }, params, onParamChange, onCommit, onDraggingChange, format = BYTE)
    EditSlider("中间调", mid.toFloat(), ToneCurve.MID_RANGE.start, ToneCurve.MID_RANGE.endInclusive, 1f, { _, v -> setPoints(ToneCurve.points(black, v.toInt(), white)) }, params, onParamChange, onCommit, onDraggingChange, format = BYTE)
    EditSlider("白场", white.toFloat(), ToneCurve.WHITE_RANGE.start, ToneCurve.WHITE_RANGE.endInclusive, 1f, { _, v -> setPoints(ToneCurve.points(black, mid, v.toInt())) }, params, onParamChange, onCommit, onDraggingChange, format = BYTE)
    Hint(
        if (tab == CurveTab.Luma) {
            "亮度曲线按「曲线前后亮度之比」整体缩放，所以只改明暗、不动色相。三个锚点与预设、以及将来的 JSON 参数栈一一对应。"
        } else {
            "分通道曲线直接改该通道的响应：抬红通道的黑场 = 给暗部加红（去青），压蓝通道的白场 = 给高光去蓝（加黄）。它是查色偏最直接的一把尺子。"
        }
    )
}

/**
 * 细节高级层（批次 D）：锐化 / 降噪 / 暗角 / 质感 / 颗粒的修饰量。
 *
 * ## 为什么值一个独立的一级分类
 *
 * 锐化/降噪/质感是**邻域**算子（`DetailPass`）：输出的像素要问「你周围一圈长什么样」。
 * 这在界面上表现为**响应性质不同** —— 逐像素参数拖到哪儿就是哪儿，而邻域参数的实际量感
 * 还取决于画面自身的纹理密度（同一档锐化，拍羽毛和拍天空的效果完全不同）。
 * 暗角与颗粒（§4.0.10 并入）与它们同属**收尾阶段**：先定信息量，再加质感。
 *
 * ## 各二级分组各自守一个承诺
 *
 * - **锐化**：只加「细于 rFine」的高频，且有边缘蒙版 ⇒ 想锐哪儿锐哪儿，不把高 ISO 噪声一起提亮；
 * - **降噪**：唯一**往外抹**的一组，且**亮度 / 色度两条通路独立** —— 只拉色度就能压掉彩噪
 *   而几乎不糊细节，这是「要不要降噪」这个问题最实用的答案；
 * - **暗角 / 颗粒**：画面几何与整幅噪声，同为「加味道」的收尾动作（原效果分类）；
 * - **质感**：清晰度与纹理都作用在**中频**（`docs/TONING_DESIGN.md` §12），
 *   一个是让画面更立体、一个是让画面更耐看。
 *
 * ## ⚠️ 半径 / 细节 / 蒙版 / 保护都是**修饰量**，注意「强度」永远排第一位
 *
 * 在对应强度为 0 时，改这些滑块**不会改变任何一个像素**（见 `DetailPass.isNeutral`）。
 * 这不是缺陷而是唯一合理的语义：不知道「锐多少」时谈「锐多细」没有意义。所以每一组都把
 * 强度放第一位、修饰量放后面 —— 顺序本身在告诉用户「先动哪个」。
 *
 * ## 重置用的默认值必须与 [EditParams] 的字面量对齐
 *
 * 与 [GradingGroup]（`blending = 0.5f`）同一约定：改模型默认值时这几个 `copy`
 * 要一起改，否则「重置」会回到一个既不是旧默认、也不是新默认的值。
 */
@Composable
private fun DetailParams(
    params: EditParams,
    tab: DetailTab,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit
) {
    when (tab) {
        DetailTab.Sharpen -> {
            GroupHeader(
                text = "锐化",
                showReset = params.sharpenAmount != 0f ||
                    params.sharpenRadius != 1f ||
                    params.sharpenDetail != 0.5f ||
                    params.sharpenMasking != 0f,
                onReset = {
                    onParamChange(
                        params.copy(
                            sharpenAmount = 0f, sharpenRadius = 1f,
                            sharpenDetail = 0.5f, sharpenMasking = 0f
                        )
                    )
                    onCommit()
                }
            )
            // 批次 I：本页**不再**重复「强度」滑杆 —— 它与本页顶部的平铺「锐化」是同一个
            // `params.sharpenAmount`，两处各放一只可拖滑杆会让人改了一处、另一处跟着动却看不出
            // 对应关系（见 `UI_DESIGN.md` §4.5.4「同一个值不允许在两个地方各出现一次可拖滑杆」）。
            // 平铺项就在同一页顶部，不构成「找不到」的距离。
            Hint("「强度」在本页顶部的平铺「锐化」上；这里只放它的三个修饰量。")
            // U2：强度 0% 时整个锐化段被跳过（DetailPass 的设计），下面三个修饰量改了也不生效
            // —— 禁用 + 一句说明，不给「能操作但无效果」的滑块留位置。
            EditSlider("半径", params.sharpenRadius, 0.5f, 3f, 0.1f, { p, v -> p.copy(sharpenRadius = v) }, params, onParamChange, onCommit, onDraggingChange, enabled = params.sharpenAmount > 0f)
            EditSlider("细节", params.sharpenDetail, 0f, 1f, 0.05f, { p, v -> p.copy(sharpenDetail = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.sharpenAmount > 0f)
            EditSlider("蒙版", params.sharpenMasking, 0f, 1f, 0.05f, { p, v -> p.copy(sharpenMasking = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.sharpenAmount > 0f)
            if (params.sharpenAmount == 0f) Hint("强度 0% = 锐化整段跳过：半径 / 细节 / 蒙版暂不参与，先给一点强度再调它们。")
            Hint("半径按长边等比 ⇒ 预览与导出的锐度一致。蒙版拉高后只在有边缘处锐化（保住皮肤和天空）；「细节」把中频一并纳入，适合建筑与织物。")
        }

        DetailTab.Noise -> {
            GroupHeader(
                text = "降噪",
                showReset = params.nrLuminance != 0f || params.nrLuminanceDetail != 0.5f ||
                    params.nrColor != 0f || params.nrColorDetail != 0.5f,
                onReset = {
                    onParamChange(
                        params.copy(
                            nrLuminance = 0f, nrLuminanceDetail = 0.5f,
                            nrColor = 0f, nrColorDetail = 0.5f
                        )
                    )
                    onCommit()
                }
            )
            // 批次 I：平铺「降噪」与本页四项是**同一组参数**（平铺那只同时写亮度+色度两路）——
            // 这一处**保留**（平铺 = 快捷入口，这里 = 分开精调），但必须明说，否则用户会以为
            // 两处是两个独立效果。
            Hint("本页四项与顶部的平铺「降噪」是同一组参数：平铺那只同时调亮度 + 色度两路，这里分开精调。")
            EditSlider("亮度", params.nrLuminance, 0f, 1f, 0.05f, { p, v -> p.copy(nrLuminance = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
            EditSlider("亮度细节", params.nrLuminanceDetail, 0f, 1f, 0.05f, { p, v -> p.copy(nrLuminanceDetail = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.nrLuminance > 0f)
            EditSlider("色度", params.nrColor, 0f, 1f, 0.05f, { p, v -> p.copy(nrColor = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U)
            EditSlider("色度细节", params.nrColorDetail, 0f, 1f, 0.05f, { p, v -> p.copy(nrColorDetail = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.nrColor > 0f)
            if (params.nrLuminance == 0f && params.nrColor == 0f) Hint("两路强度都是 0% = 降噪整段跳过：两档「细节」暂不参与，先给一点强度再调。")
            Hint("亮度降噪会把细节一起抹平，所以把「细节」拉到 100% 时它完全不生效 —— 想保住细节就别动亮度这一路，只提色度：色度噪声是大块彩斑，单压它几乎不伤画面。")
        }

        DetailTab.Presence -> {
            GroupHeader(
                text = "质感",
                showReset = params.clarity != 0f || params.texture != 0f,
                onReset = {
                    onParamChange(params.copy(clarity = 0f, texture = 0f))
                    onCommit()
                }
            )
            // 批次 I：「清晰度」与「调色」页平铺的「清晰」是同一个 `params.clarity`
            // —— 跨分类各放一只可拖滑杆，用户改一处另一处跟着动却看不出对应关系。
            // 保留「调色」那一处（常用 8 项之一），这里只留真正只属于「质感」的「纹理」。
            Hint("「清晰度」在「调色」页的平铺「清晰」上（同一个参数）。")
            EditSlider("纹理", params.texture, -1f, 1f, 0.05f, { p, v -> p.copy(texture = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT)
            Hint("纹理动的是细密的重复结构；清晰度动的是大范围明暗过渡（让主体更立体）。两者都避开了边缘 ⇒ 不会像锐化过度那样出白边；负值可以做出柔焦感。")
        }

        // —— 以下两组来自原「效果」分类（§4.0.10 并入），参数与重置语义原样未动 ——
        DetailTab.Vignette -> {
            GroupHeader(
                text = "暗角",
                showReset = params.vignetteAmount != 0f ||
                    params.vignetteMidpoint != 0.5f ||
                    params.vignetteFeather != 0.5f ||
                    params.vignetteRoundness != 0f,
                onReset = {
                    onParamChange(
                        params.copy(
                            vignetteAmount = 0f, vignetteMidpoint = 0.5f,
                            vignetteFeather = 0.5f, vignetteRoundness = 0f
                        )
                    )
                    onCommit()
                }
            )
            // 批次 I：「强度」与本页顶部的平铺「暗角」是同一个 `params.vignetteAmount`，不再重复。
            Hint("「强度」在本页顶部的平铺「暗角」上；这里只放它的三个修饰量。")
            EditSlider("起点", params.vignetteMidpoint, 0f, 1f, 0.05f, { p, v -> p.copy(vignetteMidpoint = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.vignetteAmount != 0f)
            EditSlider("过渡", params.vignetteFeather, 0f, 1f, 0.05f, { p, v -> p.copy(vignetteFeather = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.vignetteAmount != 0f)
            EditSlider("圆度", params.vignetteRoundness, -1f, 1f, 0.05f, { p, v -> p.copy(vignetteRoundness = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT, enabled = params.vignetteAmount != 0f)
            if (params.vignetteAmount == 0f) Hint("强度 0% = 暗角整段跳过：起点 / 过渡 / 圆度暂不参与。")
            Hint("正 = 提亮四角（负 = 压暗），与四个影调滑块同一条符号约定。几何量按长边归一化 ⇒ 预览与导出的暗角范围完全一致；画面中心永远不动。")
        }

        DetailTab.Grain -> {
            GroupHeader(
                text = "颗粒",
                showReset = params.grainAmount != 0f ||
                    params.grainSize != 0.35f ||
                    params.grainRoughness != 0.5f,
                onReset = {
                    onParamChange(
                        params.copy(grainAmount = 0f, grainSize = 0.35f, grainRoughness = 0.5f)
                    )
                    onCommit()
                }
            )
            // 批次 I：「强度」与本页顶部的平铺「颗粒」是同一个 `params.grainAmount`，不再重复。
            Hint("「强度」在本页顶部的平铺「颗粒」上；这里只放它的两个修饰量。")
            EditSlider("尺寸", params.grainSize, 0f, 1f, 0.05f, { p, v -> p.copy(grainSize = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.grainAmount > 0f)
            EditSlider("对比", params.grainRoughness, 0f, 1f, 0.05f, { p, v -> p.copy(grainRoughness = v) }, params, onParamChange, onCommit, onDraggingChange, format = PERCENT_U, enabled = params.grainAmount > 0f)
            if (params.grainAmount == 0f) Hint("强度 0% = 颗粒整段跳过：尺寸 / 对比暂不参与。")
            Hint("亮度噪声（三通道同加），所以不会出现高 ISO 那种彩噪。尺寸按长边归一化 ⇒ 预览与导出的颗粒粗细一致；噪声是确定性哈希，拖动滑块时画面不会「沸腾」。")
        }
    }
}

/**
 * 滤镜页（批次 D 由「预设」更名，含三个二级分组）：
 * - **风格**（`docs/UI_DESIGN.md` §1.5 的 **A 档**）：卡片带**真实缩略图**的参数栈预设；
 * - **滤镜**：内置 LUT（从「颜色」迁入 —— LUT 就是一套固化调色，与预设同属「一键风格」）。
 *
 * 缩略图由上层按**原图**渲染（每个预设一张，只在换图时算一次）—— 所以这里的职责只是
 * 「怎么摆」，不含任何渲染逻辑。`presetThumbs` 缺失时 [PresetThumbRow] 会显示占位底色。
 */
@Composable
private fun PresetParams(
    presets: List<Preset>,
    activePresetId: String,
    presetThumbs: Map<String, Bitmap>,
    onPreset: (Preset) -> Unit,
    tab: PresetTab,
    params: EditParams,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    presetAmount: Float = 1f,
    onPresetAmount: (Float) -> Unit = {},
    // v0.6.6 用户预设库：自定义预设的保存/应用/删除
    customPresets: List<CustomPreset> = emptyList(),
    canSaveCurrent: Boolean = false,
    onSaveCurrent: (String) -> Unit = {},
    onDeleteCustom: (String) -> Unit = {},
    onImport: (android.net.Uri) -> Unit = {},
    sceneLabel: String = "",
    recommendedPresetIds: List<String> = emptyList(),
    adaptiveEnabled: Boolean = true,
    onAdaptiveChange: (Boolean) -> Unit = {}
) {
    when (tab) {
        PresetTab.My -> {
            MyPresetsSection(
                customPresets = customPresets,
                activePresetId = activePresetId,
                presetThumbs = presetThumbs,
                onPreset = onPreset,
                canSaveCurrent = canSaveCurrent,
                onSaveCurrent = onSaveCurrent,
                onDeleteCustom = onDeleteCustom,
                onImport = onImport
            )
        }
        PresetTab.Style -> {
            // 批次 G 场景推荐位：按画面场景启发式排序的推荐预设（可忽略，手动选择优先）。
            // 推荐的几个只在推荐位出现，下面的分组网格剔除它们，避免同一预设出现两次。
            val recommended = recommendedPresetIds
                .mapNotNull { id -> presets.firstOrNull { it.id == id } }
            val recommendedIds = recommended.map { it.id }.toSet()
            if (recommended.isNotEmpty()) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    GroupLabel(if (sceneLabel.isNotEmpty()) "适配画面 · $sceneLabel" else "适配画面")
                    // 「推荐」是独立小角标，不再拼进预设名（名字胶囊会被挤到截断）。
                    Text(
                        "推荐",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .padding(top = Spacing.m, bottom = Spacing.s)
                            .clip(Radius.pill)
                            .background(
                                MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha)
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
                PresetThumbRow(
                    items = recommended,
                    selected = recommended.firstOrNull { it.id == activePresetId },
                    label = { it.name },
                    thumb = { presetThumbs[it.id] },
                    onSelect = onPreset
                )
                Hint("按场景（亮度/色温/人像占比）启发式推荐，只是排序建议；手动选的预设永远优先。")
            }
            // 强度环 + 自适应开关：只在已套预设时出现，位置在推荐位下方、分组网格上方
            // —— 套上预设后调强度的入口不用再滚过整个网格去找。
            // 强度环（UI 3.0 §F）：只在套了预设时显示。改量 = 参数栈从基座等比回退。
            // v0.7.2 把此前的普通滑块换成规范的 96dp 圆环（审计 A-P3-7：lerp 引擎
            // 早已落地，UI 侧一直没跟上；步长 5% / 松手提交 / HUD 上报口径不变）。
            if (activePresetId != "none") {
                StrengthDial(
                    value = presetAmount,
                    onValueChange = onPresetAmount,
                    onValueChangeFinished = onCommit,
                    onDraggingChange = onDraggingChange,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.m),
                )
            }
            if (activePresetId != "none") {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.s),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "预设强度自适应",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        "画面已艳/对比已强时套用预设自动降强度（强度环可再调）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.xs)
                    )
                }
                Switch(
                    checked = adaptiveEnabled,
                    onCheckedChange = onAdaptiveChange,
                    colors = amberSwitchColors()
                )
            }
            }
            // 批次 I：54 套预设不再平铺成一片，而是按 [PresetCategory] 分 6 组。
            // `PresetCategory` 早已存在（`Presets.kt:40-52`）却从未被 UI 使用 ——
            // 平铺时 54 张卡片没有任何地标，用户找「黑白」只能逐张扫。
            //
            // ⚠️ **诚实的取舍：分组让这一页变高了**。原 54 张 / 3 列 = 18 行；
            // 现在 19 行网格 + 6 个组标题 ≈ 25 行（Deck 上限 330dp 约装 3 行 ⇒ 8+ 屏）。
            // 换来的是 6 个**地标** —— 找到某一类不再靠扫 54 张卡片。
            // 若真机反馈「滚动变累」，正确的下一步是把组标题改成**分类筛选 chip**
            // （同屏只显示选中那一类的 ≤12 张），而不是回退到平铺。
            //
            // ⚠️ 自定义预设（`PresetCategory.Custom`）**不再出现在本页**：它们在
            // 「我的预设」页有专属入口（[MyPresetsSection]，含导入 / 删除 / 导出管理），
            // 此前两页同时显示同一批自定义预设是**重复**。若发现用户依赖旧行为，
            // 把 `grouped` 改回包含 Custom 即可（下方过滤条件一行）。
            val grouped = PresetCategory.entries
                .filter { it != PresetCategory.Custom }
                .mapNotNull { cat ->
                    val items = presets.filter { it.category == cat && it.id !in recommendedIds }
                    if (items.isEmpty()) null else cat to items
                }
            grouped.forEach { (cat, items) ->
                GroupLabel(cat.label)
                PresetThumbRow(
                    items = items,
                    selected = items.firstOrNull { it.id == activePresetId },
                    label = { it.name },
                    thumb = { presetThumbs[it.id] },
                    onSelect = onPreset
                )
            }
            Text(
                if (activePresetId == "none") {
                    "缩略图按「当前照片」渲染，所以每个预设的效果是所见即所得。" +
                        "选一个作为起点，再在其它分类里微调；手动改动任一参数后高亮会取消。"
                } else {
                    "已套用预设；手动改动任一参数即视为「已偏离预设」，高亮取消。"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.s)
            )
        }

        PresetTab.Filter -> LutGroup(params, onParamChange, onCommit, onDraggingChange)
    }
}

// ———————————————————————————————————————————————————————————————
// 小工具
// ———————————————————————————————————————————————————————————————

/** 默认数值格式：两位小数。与 [ParamSlider] 的默认值一致。 */
private val DEFAULT_FORMAT: (Float) -> String = { "%.2f".format(it) }

/** −1..1 的滑块按**带符号**百分比显示（自然饱和度 +50% / 明度 −20%）。 */
private val PERCENT: (Float) -> String = { "%+.0f%%".format(it * 100f) }

/** 0..1 的滑块按无符号百分比显示（强度 80%）。带符号的「+80%」在这种量程上是噪音。 */
private val PERCENT_U: (Float) -> String = { "%.0f%%".format(it * 100f) }

/** 曝光：EV 是摄影里唯一有实际单位的量，写出来比「0.50」有用得多。 */
private val EV: (Float) -> String = { "%+.2f EV".format(it) }

/**
 * HSL 色相：显示成**真实旋转角**。
 *
 * 这是把「满量程 = ±30°」这个人为上限**变得可见**的唯一办法 ——
 * 否则用户只会看到滑块走到底，不知道到底转了多少度。
 */
private val HUE_DEG: (Float) -> String = { "%+.0f°".format(it * HslBands.HUE_SWING_DEG) }

/** 曲线锚点：整数 0..255。曲线是查表，小数位没有意义。 */
private val BYTE: (Float) -> String = { it.toInt().toString() }

/**
 * 色相环上的 8 个色块，与 [HslBands.CENTERS] 一一对应。
 *
 * 用 [ColorMath.hueToRgbUnit]（本项目自己、可 JVM 单测）而不是 Compose 的 `Color.hsv`：
 * 色块必须与引擎渲染出来的颜色**同源**，否则用户点了橙色却调出偏黄的效果，
 * 会以为是「点错了」。它是**文件级 `val`** ⇒ 全进程只算一次，之后每次重组只是读列表。
 */
private val HUE_SWATCHES: List<Color> = HslBands.CENTERS.map { deg ->
    val v = FloatArray(3)
    ColorMath.hueToRgbUnit(deg / 360f, v)
    Color(v[0], v[1], v[2])
}

/**
 * 色相（0..1）→ 色相环上**最接近**的 [HslBands] 通道下标。
 *
 * 环形距离：`|a − b|` 与 `360 − |a − b|` 取小，否则 350° 会被判成离 240°（蓝）最远而不是离 0°（红）。
 */
private fun nearestHueIndex(hue: Float): Int {
    val deg = (((hue % 1f) + 1f) % 1f) * 360f
    var best = 0
    var bestD = Float.MAX_VALUE
    for (i in HslBands.CENTERS.indices) {
        val raw = abs(deg - HslBands.CENTERS[i])
        val d = if (raw > 180f) 360f - raw else raw
        if (d < bestD) {
            bestD = d
            best = i
        }
    }
    return best
}

/**
 * 参数面板的滑块。把「(EditParams) -> EditParams」的写法收敛到一处，
 * 避免几十个滑块各写一遍 `params.copy(...)` 而在某一行写错字段。
 *
 * [apply] 收 `(EditParams, Float) -> EditParams`：`EditParams` 是**不可变** data class，
 * 只能靠 `copy(...)` 产出新值 —— 写成 `{ params.exposureEv = it }` 是编译不过的。
 *
 * @param format 数值显示格式。默认两位小数；区间有实际单位时（EV / 百分比 / 角度）显式传。
 */
@Composable
private fun EditSlider(
    label: String,
    value: Float,
    min: Float,
    max: Float,
    step: Float,
    apply: (EditParams, Float) -> EditParams,
    params: EditParams,
    onParamChange: (EditParams) -> Unit,
    onCommit: () -> Unit,
    onDraggingChange: (Boolean) -> Unit,
    format: (Float) -> String = DEFAULT_FORMAT,
    // U2（诚实界面）：修饰量在「强度 0% = 整段跳过」时禁用。禁用的滑块**不登记**
    // 双通道 —— 否则照片横拖仍在改一个画面上不会生效的参数。
    enabled: Boolean = true
) {
    // 双通道调节（UI 3.0）：把本滑块的规格登记进当前组的登记簿 ——
    // 照片上横拖即可调同一个参数。登记必须放 **SideEffect**（成功提交的组合才生效）：
    // 直接在组合期写 `specs`（mutableStateOf）的话，被丢弃的推测性组合也会留下写入 ——
    // 与 `ParamAdjust.kt` KDoc 声明的「SideEffect，每次重组都会用最新 value 刷新」对齐。
    // ⚠️ `CompositionLocal.current` 是 @Composable getter（v0.6.0 轮的实锤教训）：
    // 只能在组合期读、捕获成局部值，不能在 SideEffect lambda 里读。
    // 注册簿为 null 的场合（非编辑器 / 测试）直接跳过；禁用的滑块不登记（见上）。
    if (enabled) {
        val registry = LocalParamAdjust.current
        SideEffect {
            registry?.register(
                ParamAdjustSpec(
                    label = label,
                    range = min..max,
                    step = step,
                    format = format,
                    apply = apply,
                    value = value,
                )
            )
        }
    }
    val adjustRegistry = LocalParamAdjust.current
    ParamSlider(
        label = label,
        value = value,
        valueRange = min..max,
        step = step,
        format = format,
        onValueChange = {
            // 横拖激活跟随最后触摸的滑杆（此前永远是组内第一条）。
            adjustRegistry?.activate(label)
            onParamChange(apply(params, it))
        },
        onValueChangeFinished = onCommit,
        onDraggingChange = onDraggingChange,
        enabled = enabled
    )
}

/**
 * 分组标题 + 右侧动作。动作按钮**只在 [showReset] 为真时出现** ——
 * 常显会给面板添一圈永远点不动的灰按钮，那正是「控件很多但都很吵」的观感来源。
 *
 * [actionLabel] 默认「重置」（绝大多数分组如此）。批次 5 新增它，是因为作用域层管理区需要
 * 「移除本层」—— 那个动作与「重置」是**同一处位置、同一副样子**（面板里的次要动作只有这一种形态），
 * 但文案必须不同：把「移除本层」写成「重置」会让人以为只是清参数，实际整层都没了。
 */
@Composable
private fun GroupHeader(
    text: String,
    showReset: Boolean,
    onReset: () -> Unit,
    actionLabel: String = "重置"
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        GroupLabel(text)
        if (showReset) {
            TextButton(modifier = Modifier.heightIn(min = 44.dp), onClick = onReset) { Text(actionLabel) }
        }
    }
}

/**
 * 面板内的分组小标题（「影调」「色彩」「美型」…）。
 *
 * ## ⚠️ 2026-09-22 真机反馈修正：它原先与「数值标签」长得一模一样
 *
 * 原先用 `labelMedium` + `onSurfaceVariant` —— 而滑块右侧的**数值**用的也是
 * `labelMedium` + `onSurfaceVariant`。也就是说，面板里**唯一**表达层级的东西
 * 与最不重要的东西同规格，于是「影调 / 色彩」这些标题完全读不出来，
 * 整块面板被看成一坨平铺的控件。真机反馈的原话是「参数全部挤在一起，无法使用」。
 *
 * 现在改用 [SectionHeader]（`ui/components/GlassCard.kt`）的**同一套规格**：
 * `titleMedium` + `onSurface`。理由不是「大一点好看」，而是**同一个概念在全 App 只能有一套样式** ——
 * 设置页的分组标题走 `SectionHeader`，参数面板的分组标题没有理由另立一套。
 *
 * 代价是每个分组标题高 8dp（16sp/24 行高 vs 12sp/16），一个分类 2~5 个分组 ⇒ 最多 +40dp。
 * 这次面板同时多拿到约 135dp（见 `EditorScreen.SPLIT_DEFAULT`），净赚。
 */
@Composable
private fun GroupLabel(text: String) {
    // v0.7.3 眉题化（审计 A1）：面板内分组标题从 20sp 降到 13sp 眉题档 ——
    // 控制台内部不该出现与页面大标题同级的字（截图 05「L 档只露 1 条滑块」的根因之一，
    // 5 个组各省 ~22dp）。
    Text(
        text = text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = Spacing.m, bottom = Spacing.s)
    )
}

/**
 * 分组末尾的一句说明。**篇幅上限就是一句话** ——
 * 参数面板里的解释文字一旦超过两行，用户就不再读了，只会觉得「被挡了」。
 */
@Composable
private fun Hint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,  // 从 labelSmall 提升到 bodySmall，提高可读性
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        // 根 Column 的 xs 间隔之上再叠 s：与上一控件拉开，但不抢分组标题的 m 档
        modifier = Modifier.padding(top = Spacing.s)
    )
}

/** 面板内的次要动作用文字按钮，不用实心按钮 —— 实心按钮会把视线从预览图抢走。 */
@Composable
private fun ClearButton(text: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp)
    ) { Text(text) }
}
