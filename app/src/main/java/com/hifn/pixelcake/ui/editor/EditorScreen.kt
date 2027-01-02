package com.hifn.pixelcake.ui.editor

import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.TextButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hifn.pixelcake.core.decode.ExportFormat
import com.hifn.pixelcake.core.edit.CropRect
import com.hifn.pixelcake.core.edit.EditCrop
import com.hifn.pixelcake.core.edit.AutoEnhance
import com.hifn.pixelcake.core.edit.AutoParams
import com.hifn.pixelcake.core.edit.GroupBaseline
import com.hifn.pixelcake.core.edit.PresetAdapt
import com.hifn.pixelcake.core.edit.SceneClassifier
import com.hifn.pixelcake.core.edit.EditParams
import com.hifn.pixelcake.diag.DebugLog
import com.hifn.pixelcake.core.edit.Histogram
import com.hifn.pixelcake.core.edit.lerped
import com.hifn.pixelcake.core.edit.NormalizedStroke
import com.hifn.pixelcake.core.edit.ObjectLayer
import com.hifn.pixelcake.core.edit.PersonAttribute
import com.hifn.pixelcake.core.edit.PersonProfile
import com.hifn.pixelcake.core.ml.MlFaceProvider
import kotlinx.coroutines.launch
import com.hifn.pixelcake.core.edit.ObjectScope
import com.hifn.pixelcake.core.edit.RetouchState
import com.hifn.pixelcake.core.edit.hasScope
import com.hifn.pixelcake.core.edit.isAdjusted
import com.hifn.pixelcake.core.edit.upsert
import com.hifn.pixelcake.core.edit.without
import com.hifn.pixelcake.core.edit.preset.CustomPreset
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.core.ml.FloatGrid
import com.hifn.pixelcake.core.ml.MaskContour
import com.hifn.pixelcake.core.ml.ObjectMasks
import com.hifn.pixelcake.ui.components.CapsuleNote
import com.hifn.pixelcake.ui.components.LocalHudReporter
import com.hifn.pixelcake.ui.components.StrengthDial
import com.hifn.pixelcake.ui.theme.AmberSoftAlpha
import com.hifn.pixelcake.ui.theme.HistogramB
import com.hifn.pixelcake.ui.theme.HistogramG
import com.hifn.pixelcake.ui.theme.HistogramR
import com.hifn.pixelcake.ui.theme.LocalDarkTheme
import com.hifn.pixelcake.ui.theme.WorkspaceChromeColors
import com.hifn.pixelcake.ui.theme.Motion
import com.hifn.pixelcake.ui.theme.PaperChromeColors
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.WsOk
import com.hifn.pixelcake.ui.theme.blurredBackdrop
import com.hifn.pixelcake.ui.theme.glassSurface
import com.hifn.pixelcake.ui.theme.pressScale
import com.hifn.pixelcake.ui.theme.rememberGlassTint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * 顶栏高度：48dp = [Spacing.controlHeight]，顶栏与 Rail 同高，一上一下互相呼应。
 */
private val TOP_BAR_HEIGHT = Spacing.controlHeight

/** 胶囊提示自动淡出前的停留时长。够读完一句话，又不至于长期糊在照片上。 */
private const val NOTE_VISIBLE_MS = 3200L

/** 中央 HUD 松手后的停留时长（之后 300ms 淡出 —— 规范 §03 bighud 口径）。 */
private const val HUD_DWELL_MS = 800L

/**
 * 控制台（Deck）高度上限（UI3.1 §03 / §06-4：内容自适应，不再固定 S/L 档位）。
 *
 * 旧版是「S=176 / L=330」两档：档位是**按分类硬编码**的，内容比档位高就一定被底缘裁半
 * （第三个滑块 / 提示行 / 预设第二排）。现在 Deck 高度 = **内容实高**，只在超过本上限时
 * 才进内容区滚动；上限仍取规范 §06 的「任何时刻最多 330dp，永远看得见照片」。
 *
 * ⚠️ 高度随系统字号放宽（规范 §06：fontScale 1.3 时 330→356dp），见 [deckScale]。
 *
 * ## ⚠️ 拖动期布局静止
 *
 * 内容自适应意味着 Deck 高度只在**内容本身变化**时才变（切分类 / 换分组），滑块拖动期间
 * 内容实高恒定（`ParamSlider` 的数值放大走 `scale`，不改布局），所以拖动期不会跳。
 * 照片 fit 侧由 `lastFitWidth` 反向补偿兜住（见照片层那段）。
 */
private val DECK_MAX_HEIGHT = 330.dp

/** 拖拽把手能把 Deck 压到的最小高度（再往下就是「收起态」，由 Deck 收起分支接管）。 */
private val DECK_MIN_HEIGHT = 160.dp

/**
 * Deck 内容区底部的渐隐遮罩高度（UI3.1 §03 `.deck-fade`）。
 *
 * 它回答的是「下面还有内容」—— 固定高度、不参与命中测试（纯绘制），
 * 高度写死才不会在拖动期引发重排。
 */
private val DECK_FADE_HEIGHT = 28.dp

/**
 * 读数带高度（UI3.1 §03）：顶栏正下方固定 40dp 的横带。
 *
 * 直方图小卡靠左（132×40 胶囊，点按展开成全宽条）、状态胶囊靠右 ——
 * **两者都在照片上方**，照片保留区顶边 = 读数带底边（见 `photoTopPx`）。
 * 固定高度是硬要求：这条带子一旦随内容长高，照片保留区顶边就跟着下移 ⇒ 照片跳。
 */
private val READOUT_BAND_HEIGHT = 40.dp

/**
 * Rail（工具栏）高度：规范标注「悬浮胶囊，高 58dp」（UI3.0 §04）。
 *
 * ⚠️ 用 `heightIn(min = ...)` 而不是 `height(...)`：内容实高在 fontScale 1.0 时约 57dp
 * （图标 21 + 间距 3 + 文字行高 16 + 内边距 9 + Rail 自身 8），刚好塞进 58dp；
 * 但 **fontScale 1.3** 时文字行高变 20.8dp ⇒ 内容 61.8dp —— 若写死 `height(58.dp)`
 * 就会**裁掉标签的下半截**（UI3.0 §6.1 明令「fontScale 1.0–1.3 全量适配，布局不裁切」）。
 * ⇒ 固定值只当**下限**，超出就让它长高。
 */
// 58dp = 规范标注值；其 CSS 自算 64px 的「规范自相矛盾」与取舍过程见 Rail.kt 的 RailItem 注释（§9.4-1）。
private val RAIL_HEIGHT = 58.dp

/** 预览缩放上限。8x 已接近预览位图（长边 2048）的像素极限，再放大只会看到马赛克。 */
private const val MAX_PREVIEW_ZOOM = 8f

/** 双击放大档位（再次双击复位）。取 2.5x：人像看皮肤细节的常用档。 */
private const val DOUBLE_TAP_ZOOM = 2.5f

/** 双击的两次按下间隔上限（毫秒）。 */
private const val DOUBLE_TAP_MS = 280L


/**
 * 静态模糊底图的不透明度。刻意压得很低（0.26）：
 * 底图的作用是给玻璃层提供可透出的色彩信息，不是当壁纸。
 */
private const val BACKDROP_ALPHA = 0.26f

/**
 * 中央 HUD 读数的「数值 / 单位」拆分（规范 `.bighud .pv em` 的同构实现）：
 * 头部 = 带符号数字（含小数点/千位逗号），尾部 = 全部剩余字符（% / ° / K…）。
 * 整串不匹配（理论上不存在）时调用方回退为单段渲染。
 */
private val HUD_VALUE_SPLIT = Regex("^([+-]?[0-9.,]+)(.*)$")

/**
 * 编辑工作台 —— UI 3.0「Aperture」One-Surface 架构。
 *
 * ## 一个表面：从进入到导出只有一屏
 *
 * ```
 * ┌────────────────────────────┐
 * │ 顶栏（玻璃胶囊，悬浮）        │ ← 返回 撤销 重做 历史 分割 导出
 * │ 读数带 40dp（直方图卡+状态）  │ ← UI3.1 §03：两者都在照片**上方**，不压照片
 * │                            │
 * │      照片（全屏画布）        │ ← 缩放 / 平移 / 长按对比 / 涂抹
 * │   [中央 HUD：巨大读数]       │ ← 拖滑块时浮现
 * ├────────────────────────────┤
 * │ Deck 控制台（内容自适应）     │ ← 作用域 chips + 分组 chips + 当前组内容
 * │ Rail 工具栏（五类）        │ ← 图标 + 文字，琥珀选中
 * └────────────────────────────┘
 * ```
 *
 * 与 v2.1 分屏（预览 45% / 参数 55% + 分隔条）的本质区别：**面板不再与照片分蛋糕**。
 * 照片铺满整个屏幕（deck / rail 悬浮其上），「放大看细节」与「调参」不再互抢空间；
 * 分隔条退役，缩放的 fit 补偿逻辑保留（面板高度变化不改照片显示尺寸）。
 *
 * ## 读数带（UI3.1 §03）与照片保留区
 *
 * 顶栏正下方固定 40dp 的横带：直方图小卡靠左、状态胶囊靠右。**照片保留区顶边 = 读数带底边**
 * （`photoTopPx` 量的是「顶栏 + 读数带」之和）—— 原先浮在照片上沿的直方图卡与压在照片下沿的
 * `CapsuleNote` 全部改挂这里，浮层与照片不再争同一块像素。
 *
 * ## 拖动时隐藏非参数 UI（隐形式交互）
 *
 * 滑块拖动 → 顶栏 / 直方图条 / Rail 一起只降 alpha（绝不收高度）；Deck 是参数本身，
 * 保持可点。中央 HUD（[LocalHudReporter] 上报的参数名 + 等宽读数）随之浮现。
 *
 * ⚠️ `dragging` 不能卡在 true：`ParamSlider` 的 onValueChangeFinished 复位 + 组合销毁时
 * `DisposableEffect` 兜底（M3 Slider 在节点销毁时不回调 finished —— 见该文件）。
 *
 * ## 照片是唯一彩色主体
 *
 * 工作台底色由编辑页自画（外层 Surface 在 `PixelCakeWorkspaceTheme` 之外），
 * 底图是导入时一次性生成的静态模糊（拖动 / 滚动 / 切分类都不重算）。
 *
 * ## 层预算（对设计稿 §6.2「≤4」的诚实修正）
 *
 * 常驻**面**有 5 块（照片 / 顶栏 / 直方图条 / Deck / Rail），但「预算」真正约束的是
 * **同屏垂直叠加**：任一像素上最多 3 层（照片 + 一块 chrome + 浮层）——
 * 直方图条与顶栏不同位、不同时叠在照片同一区域，且与顶栏同组材质 / 同组 alpha（一起淡出）。
 * 设计稿写「≤4」时没把直方图条算进去（它是 §04-B 自己要求的）—— 两处已按本段口径对齐。
 */
@Composable
fun EditorScreen(
    original: Bitmap,
    compareBase: Bitmap? = null,
    rendered: Bitmap?,
    renderVersion: Int,
    params: EditParams,
    retouch: RetouchState,
    retouchTool: String,
    brushRadius: Float,
    inpaintRadius: Float,
    // 批次 I：「祛痘擦回」半径独立于「祛瑕」半径（此前两者共用 inpaintRadius）。
    eraseRadius: Float = 0.02f,
    inpaintCount: Int,
    autoMaskEnabled: Boolean,
    autoMaskNote: String,
    liquifyNote: String,
    presets: List<Preset>,
    activePresetId: String,
    presetThumbs: Map<String, Bitmap> = emptyMap(),
    // v0.6.6 用户预设库：保存/应用/删除
    customPresets: List<CustomPreset> = emptyList(),
    canSaveCurrentPreset: Boolean = false,
    onSaveCurrentPreset: (String) -> Unit = {},
    onDeleteCustomPreset: (String) -> Unit = {},
    onImportPresets: (android.net.Uri) -> Unit = {},
    // Q5 手动旋转：每次点击顺时针 90°。上层负责旋转会话源并入撤销栈。
    onRotate: () -> Unit = {},
    // v0.8.0 自由裁剪：应用/清除（rect = 当前预览空间的归一化矩形；null = 清除裁剪）。
    // 空间换算（预览→pristine）、会话重推导、撤销栈全部在上层。
    onCropApply: (CropRect?) -> Unit = {},
    // 当前会话已有裁剪（控制条「清除裁剪」入口的显隐）。
    hasCrop: Boolean = false,
    // v0.8.1 导出尺寸档位透传（0 = 原始）
    exportLongEdge: Int = 0,
    onExportLongEdgeChange: (Int) -> Unit = {},
    objectScopesAvailable: Boolean = false,
    // 「点哪修哪」的命中测试数据源（探测 effect 顺手存下的那份，无额外推理）。
    // null = 模型不可用 ⇒ 拾取入口隐藏。
    objectMasks: ObjectMasks? = null,
    // 人脸检测缓存键：与 MainActivity 渲染协程共用同一 mlCacheKey 口径（URI+尺寸+会话代次），
    // 避免一键精修自造无 URI/epoch 的键导致换图命中旧图人脸并顶掉渲染缓存。
    faceCacheKey: String = "",
    // P1-2 A2：与 MainActivity 的渲染/回收**同一把锁**。直方图 produceState 要读
    // `rendered` 的像素，而 `onBack` 会在锁内 recycle 它 —— 不进锁的话，「退出编辑器的
    // 瞬间直方图还在扫」就是一次真实的 use-after-recycle 崩溃窗口。
    renderMutex: Mutex = Mutex(),
    // U4：本图中**没有对象**的作用域集合（模型没检出该类）⇒ 作用域 chip 逐个禁用。
    // 空集 = 每个作用域都有对象。「能点但调了不动」的空作用域在这里被挡在入口。
    emptyScopes: Set<ObjectScope> = emptySet(),
    layers: List<ObjectLayer> = emptyList(),
    canUndo: Boolean,
    canRedo: Boolean,
    // 历史丝带（UI 3.0 §09）：当前位置 / 总步数 / 跳转。
    historyStep: Int = 0,
    historyDepth: Int = 0,
    onSeekHistory: (Int) -> Unit = {},
    status: EditorStatus,
    exporting: Boolean = false,
    // 导出回执（UI 3.0 §I）：非 null = 一张「已导出」卡正显示在屏幕上。
    exportReceipt: Uri? = null,
    // v0.7.5（流程审计 J5）：导出**真实**尺寸（全分辨率）—— 旧版报的是预览代理
    // 尺寸，与「全分辨率导出」的承诺冲突
    exportedDims: Pair<Int, Int>? = null,
    onDismissExportReceipt: () -> Unit = {},
    exportFormat: ExportFormat = ExportFormat.JPEG,
    onParamChange: (EditParams) -> Unit,
    // 强度环专用写回（v0.7.3）：与 onParamChange 的区别 = **不清 activePresetId**
    onPresetParams: (EditParams) -> Unit = {},
    onParamCommit: () -> Unit = {},
    onRetouchChange: (RetouchState) -> Unit,
    // 强度环专用 retouch 写回：与 onRetouchChange 的区别 = **不清 activePresetId**
    onPresetRetouch: (RetouchState) -> Unit = {},
    onRetouchCommit: () -> Unit = {},
    onToolChange: (String) -> Unit,
    onBrushStroke: (Float, Float) -> Unit,
    onBrushRadiusChange: (Float) -> Unit,
    onInpaintStroke: (Float, Float) -> Unit,
    onInpaintRadiusChange: (Float) -> Unit,
    onToolGestureStart: () -> Unit = {},
    onToolGestureEnd: () -> Unit = {},
    onToolUndo: () -> Unit = {},
    onToolRedo: () -> Unit = {},
    toolCanUndo: Boolean = false,
    toolCanRedo: Boolean = false,
    // 批次 I：「祛痘擦回」半径的回调（此前与 onInpaintRadiusChange 共用一个状态）。
    // ⚠️ 这一行是 CI run 52557700467 唯一一条编译错的根因：MainActivity 传了它、
    // 本函数却没声明 ⇒ `Unresolved reference 'it'`。本地静态闸门查不出这种
    // 「调用点传了、被调方没声明」的名字解析错（它只能证明语法树闭合）。
    onEraseRadiusChange: (Float) -> Unit = {},
    onClearMask: () -> Unit,
    onClearInpaint: () -> Unit,
    onAutoMaskChange: (Boolean) -> Unit,
    onPreset: (Preset) -> Unit,
    onLayersChange: (List<ObjectLayer>) -> Unit,
    onLayersCommit: () -> Unit,
    // 重置全部（参数 + 精修 + 图层 + 蒙版），入口在历史面板底部（U6 接线，MainActivity 实现）。
    // ⚠️ 历史备注：顶栏的重置按钮在 2026-11-01 移除时本参数一度没有使用点，当时的审计
    // 结论是「不要静默删除」—— 后由 U6 在历史面板给了新入口，这条「保留」决策被验证是对的。
    // 它与历史面板的「起始（未编辑）」不等价：后者只恢复 EditSnapshot，onReset 还会清
    // 运行时的画笔蒙版与预设选中态。
    onReset: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onExport: () -> Unit,
    onExportFormatChange: (ExportFormat) -> Unit = {},
    onCancelExport: () -> Unit = {},
    jpegQuality: Int = 92,
    // 批次 G（带默认值）：白平衡氛围档 / 预设强度自适应（与设置页同一状态）
    wbAmbience: Boolean = false,
    onWbAmbienceChange: (Boolean) -> Unit = {},
    presetAdaptive: Boolean = true,
    onPresetAdaptiveChange: (Boolean) -> Unit = {},
    onBack: () -> Unit
) {
    var showOriginal by remember { mutableStateOf(false) }
    // 批次 D：默认落点「AI精修」—— 打开编辑器的第一需求是「一键变好看」，
    // 不是曝光滑杆（菜单精简的出发点，见 UI_DESIGN.md §2.1 / ENGINEERING_NOTES.md §31.16）。
    var category by remember { mutableStateOf(EditorCategory.AiRetouch) }
    // 作用域（批次 5）：`null` = 整图。选择态不进快照；key=original 防跨图残留。
    var activeScope by remember(original) { mutableStateOf<ObjectScope?>(null) }
    val scope: ObjectScope? = activeScope?.takeIf { layers.hasScope(it) }
    val activeLayer: ObjectLayer? = scope?.let { sc -> layers.firstOrNull { it.scope == sc } }
    val shownParams: EditParams = activeLayer?.params ?: params
    val writeParams: (EditParams) -> Unit = { np ->
        val layer = activeLayer
        if (layer == null) onParamChange(np) else onLayersChange(layers.upsert(layer.copy(params = np)))
    }
    val selectScope: (ObjectScope?) -> Unit = { sc ->
        activeScope = sc
        if (sc != null && !layers.hasScope(sc)) {
            // ⚠️ 这里**不再** `onLayersCommit()`（UI3.1 §06 / 任务 B-10 历史噪音）：
            // 「选一个作用域」不是一次编辑，不该占一格撤销栈。空层只是把作用域行点亮，
            // 真正的入栈发生在该层第一次真的被改动时（滑块松手 → onLayersCommit）。
            onLayersChange(layers.upsert(ObjectLayer(sc)))
        }
    }
    var selection by remember { mutableStateOf(PanelSelection()) }
    var showExport by remember { mutableStateOf(false) }
    var dragging by remember { mutableStateOf(false) }
    // 强度环（UI 3.0 §F）：当前预设的强度（0..1）；切预设时重置为 1。
    // ⚠️ v0.7.3（运行时审计 P1-1）：必须走**专用通道** onPresetParams —— 旧版经
    // onParamChange，而 AppRoot 在 onParamChange 里无条件清 activePresetId ⇒
    // 第一格拖动就把预设取消、环在指下消失（node 销毁连 commit 都发不出）。
    // 强度环是预设的一部分，不是「手动改动」。
    // 批次 G：场景统计按原图算一次（不随编辑漂移）；推荐位与强度自适应共用。
    val sceneInfo = remember(original, objectMasks) {
        sceneInfoOf(original, objectMasks)
    }
    var presetSeq by remember { mutableStateOf(0) }
    var pendingPresetAmount by remember { mutableStateOf(1f) }
    var presetAmount by remember(activePresetId, presetSeq) {
        mutableStateOf(pendingPresetAmount)
    }
    // 手动选预设时按画面余量缩放初始强度（可关）；强度环显示缩放后的值，
    // 用户拖环仍从整套预设等比回退（口径不变）。日志标注缩放量。
    val onPresetAdaptive: (Preset) -> Unit = { p ->
        val stats = sceneInfo?.stats
        val factor = if (presetAdaptive && stats != null && p.id != "none") {
            PresetAdapt.factor(
                stats,
                p.params.saturation + p.params.vibrance,
                p.params.contrast + p.params.clarity
            )
        } else {
            1f
        }
        pendingPresetAmount = factor
        presetSeq++
        if (factor < 1f) {
            DebugLog.i(
                DebugLog.TAG_EDIT, "preset adaptive scaled",
                mapOf(
                    "preset" to p.id, "factor" to factor,
                    "scene" to (sceneInfo?.result?.scene?.label ?: "-")
                )
            )
            onPreset(
                p.copy(
                    params = p.params.lerped(factor),
                    retouch = p.retouch.lerped(factor)
                )
            )
        } else {
            onPreset(p)
        }
    }
    // 批次 G 基准张：与相机联机组共用 GroupBaseline（同组 = 本次会话）
    var baselineLabel by remember { mutableStateOf(GroupBaseline.holder.describe()) }
    val onSetBaseline: () -> Unit = {
        GroupBaseline.holder.setBaseline(
            params, retouch, sceneInfo?.skinStats, "编辑器当前调法"
        )
        baselineLabel = GroupBaseline.holder.describe()
        DebugLog.i(
            DebugLog.TAG_EDIT, "baseline set from editor",
            mapOf("hasSkinStats" to (sceneInfo?.skinStats != null))
        )
    }
    val onSyncBaseline: () -> Unit = {
        val holder = GroupBaseline.holder
        val bp = holder.baselineParams
        val br = holder.baselineRetouch
        if (bp != null && br != null) {
            onParamChange(bp)
            onRetouchChange(br)
            onParamCommit()
            baselineLabel = "已把基准参数同步到当前照片（${holder.baselineSource}）"
            DebugLog.i(DebugLog.TAG_EDIT, "baseline synced to editor photo", emptyMap())
        } else {
            baselineLabel = "还没有基准：先「设为基准」，或在相机页选基准张"
        }
    }
    val onClearBaseline: () -> Unit = {
        GroupBaseline.holder.clearAll()
        baselineLabel = GroupBaseline.holder.describe()
    }
    val onPresetAmount: (Float) -> Unit = { a ->
        presetAmount = a
        val preset = presets.firstOrNull { it.id == activePresetId }
        if (preset != null) {
            onPresetParams(preset.params.lerped(a))
            // retouch 同步回退（P3-8）：强度环回退「整套调法」，人像精修不该留在 100%。
            // ⚠️ 必须走**专用通道** onPresetRetouch：上层的 `onRetouchChange` 会无条件清
            // `activePresetId` ⇒ 环会被 `if (activePresetId != "none")` 摘掉，一拖就消失（P0）。
            onPresetRetouch(preset.retouch.lerped(a))
        }
    }
    // 「点哪修哪」拾取模式（UI 3.0 §D）：作用域行的准星按钮进入；
    // 激活期间照片单击 = 命中测试选作用域（双击缩放在此期间让位）。
    var pickActive by remember { mutableStateOf(false) }
    var pickNote by remember { mutableStateOf("") }
    // 拾取只对「可分层」的分类有意义（细节/效果是整幅阶段；人像/预设与作用域无关）
    val pickAvailable = objectScopesAvailable && objectMasks != null && category.scopeMode.layerable
    // ⚠️ 拾取的自愈：pickActive 为 true 期间若 pickAvailable 翻 false（切到
    // 整幅/无关分类、或模型变为不可用），准星按钮会随之消失（onTogglePick = null
    // / 作用域行整个不渲染）—— 不复位的话压暗层 + 提示胶囊留在屏上且**没有任何
    // 出口**，onPick 也已变 null，单击不再有响应。这里按「能力在，模式才在」复位。
    LaunchedEffect(pickAvailable) {
        if (!pickAvailable) {
            pickActive = false
            pickNote = ""
        }
    }

    // —— 预览缩放 / 平移（双指捏合 ≤8x、双击 2.5x、单指平移；换图整体复位）——
    var previewZoom by remember(original) { mutableStateOf(1f) }
    var previewPan by remember(original) { mutableStateOf(Offset.Zero) }
    val lastFitWidth = remember(original) { mutableStateOf(0f) }

    // 全屏画布实测尺寸：状态栏 / 导航栏 Insets 会让「屏幕高度」与可用高度差几十 dp，
    // fit / 缩放补偿都必须用实测值当分母。
    var screenW by remember { mutableStateOf(0) }
    var ownerHeightPx by remember { mutableStateOf(0) }
    // 照片可视区（除去 chrome 后的区域）—— fit 计算用这个而不是全屏
    var photoBoxSize by remember { mutableStateOf(IntSize.Zero) }

    // 对比基准：优先用上层给的零编辑渲染图（同管线同口径），缺省退回导入预览。
    val compareSource: Bitmap = compareBase ?: original

    // ———— 双通道调节（UI 3.0）：登记簿按「分类 × 二级分组」各一份 ————
    //
    // Deck 里的 EditSlider 在组合期把规格登记进当前组的簿子；照片上的横拖手势取
    // 「当前激活」规格（组内首个登记者 = 第一个滑块），走同一条 writeParams 通道。
    // key 含 selection 的分组字段 ⇒ 切组即换簿，旧组规格不可能泄漏。
    // （Crossfade 过渡期旧内容仍在组合 ⇒ 它们的登记用的是**它们自己的**簿子实例，
    // 不会污染新簿 —— 这是把 provide 放在 Crossfade lambda 内部的原因。）
    val adjustRegistries = remember { mutableMapOf<Pair<EditorCategory, String>, ParamAdjustRegistry>() }
    fun groupKeyOf(cat: EditorCategory): String = when (cat) {
        // 批次 I：AI精修 拆了二级（AiTab），但**这一页没有任何 tonal 滑杆** ——
        // 21 条全是 RetouchState 的 ParamSlider，而 ParamAdjust 只登记 EditParams
        // （见 `ParamAdjust.kt` 的「边界（v1）」）。所以登记簿恒为空，不需要按二级分簿；
        // 真的登记了 tonal 滑杆的那天，把这里改成 `selection.aiTab.name`（与「切组即换簿」同口径）。
        EditorCategory.AiRetouch -> "ai-" + selection.aiTab.name
        EditorCategory.Filter -> selection.presetTab.name
        // 高级折叠展开/切组即换登记簿，旧组规格不泄漏（与切二级分组同一口径）
        EditorCategory.Tone ->
            if (selection.toneAdvanced) "tone-" + selection.toneAdvancedTab.name else "tone"
        EditorCategory.Detail ->
            if (selection.detailAdvanced) "detail-" + selection.detailTab.name else "detail"
        EditorCategory.Tools -> "tools"
    }
    val activeAdjustKey = category to groupKeyOf(category)
    val activeRegistry = adjustRegistries.getOrPut(activeAdjustKey) { ParamAdjustRegistry() }
    val regFor: (EditorCategory) -> ParamAdjustRegistry = { cat ->
        adjustRegistries.getOrPut(cat to groupKeyOf(cat)) { ParamAdjustRegistry() }
    }
    // 手势协程里读「最新」状态的四个口（rememberUpdatedState：闭包捕获的是 State 对象，
    // 每次读都拿到最新值 —— pointerInput 不重启也能拿到新参数）。
    val regNow = rememberUpdatedState(activeRegistry)
    val writeNow = rememberUpdatedState(writeParams)
    val shownNow = rememberUpdatedState(shownParams)
    val screenWNow = rememberUpdatedState(screenW)

    // renderVersion 每次重渲自增；remember 钉住包装对象（裸调 asImageBitmap 每帧 new
    // 会让 BitmapPainter 失效重绘 —— 拖动期发闪的根因）。
    val display: ImageBitmap? = remember(renderVersion, showOriginal, compareSource, rendered) {
        if (showOriginal) compareSource.asImageBitmap() else rendered?.asImageBitmap()
    }

    // ———— 分割对比（`UI3.0.html` §09：「把『之前』钉在画面上」，分割线 = 逐列对比）————
    //
    // 规范写明「两条渲染位图都已存在，纯 UI 裁剪」—— 所以这里**不碰渲染管线**，
    // 只是把「之前 / 之后」同时画一遍：先画之后铺满，再把之前裁到分割线左侧。
    // 与 [showOriginal] 的区别：那个是整屏切换（看不出一半一半的差别），这个是并置。
    //
    // ⚠️ 两张位图都必须 `remember` 钉住：裸调 `asImageBitmap()` 每帧 new 会让
    // `BitmapPainter` 失效重绘 —— 拖动分割线时正好每帧都在重组，那就是发闪的根因
    // （与上面 [display] 同一条纪律）。
    var splitCompare by remember { mutableStateOf(false) }
    var splitPos by remember { mutableStateOf(0.5f) }
    val beforeBmp = remember(compareSource) { compareSource.asImageBitmap() }
    val afterBmp = remember(rendered) { rendered?.asImageBitmap() }

    // 历史丝带是否展开（UI 3.0 §09 顶栏「历史」）。
    var showHistory by remember { mutableStateOf(false) }
    // ———— H 自适应亮档（`UI3.0.html` §H / `.litchrome`）————
    //
    // 照片本身很亮时深色 chrome「压不住画面」，规范给的解法是把 chrome 切纸色
    // （米白底 + 墨字 + 棕色琥珀）。判据用直方图的**亮度重心**：
    // `Histogram.normalize` 是**乘性缩放**（整体除以峰值），不改变各 bin 的相对权重，
    // 所以归一化后的数据照样反映「整体偏亮还是偏暗」——不必再为它扫一遍像素。
    //
    // ⚠️ 双阈值滞回（0.66 / 0.58）：单阈值会让临界亮度的照片每帧横跳，整条 chrome 闪个不停。
    // ⚠️ 这里**只声明状态**：亮度重心的计算必须排在 `histogram` 的 produceState **之后**
    // （Kotlin 局部变量按声明顺序可见，提前引用 = Unresolved reference）。
    var lightChrome by remember { mutableStateOf(false) }

    // 隐形式：目标 0.32f 的「幽灵残影」（规范 §04-D），而不是完全消失 —— 残影保住空间感，
    // 且 `inertUnless` 仍保证残影不可点。回场 240ms（规范口径）比隐去 150ms 慢半拍：
    // 消失要果断、回来要温柔。⚠️ 绑定的是「滑块拖动」；规范还绑定了「照片上横拖调参」，
    // 那条手势通道属 P3（见 UI3.0.html §09），届时两条输入共用这一个状态。
    // v0.7.3（性能审计 P3-7）：消费点改 graphicsLayer lambda（deferred read），
    // 动画每帧只重绘不重组 —— 淡出影响的 5 条 modifier 链不再整树重组。
    val chromeAlpha by animateFloatAsState(
        targetValue = if (dragging) 0.32f else 1f,
        animationSpec = if (dragging) {
            tween(Motion.durationFor(Motion.fast), easing = Motion.easingOut)
        } else {
            tween(Motion.durationFor(Motion.base), easing = Motion.easingOut)
        },
        label = "chromeAlpha"
    )

    val backdrop = remember(original) { blurredBackdrop(original) }

    // —— 中央 HUD（UI 3.0）：滑块拖动时上报「参数名 + 格式化值」——
    // hud = 最近一次读数（松手**不清空**，供停留期继续显示）；hudActive = 手指还在拖。
    // 松手 → 停 800ms → hudShown=false 触发 300ms 淡出（规范 §03 bighud 口径）。
    // 800ms 内再次拖动 ⇒ hudActive 翻回 true，hudShown 保持，不闪断。
    var hud by remember { mutableStateOf<Pair<String, String>?>(null) }
    var hudActive by remember { mutableStateOf(false) }
    var hudShown by remember { mutableStateOf(false) }
    LaunchedEffect(hudActive) {
        if (hudActive) {
            hudShown = true
        } else if (hudShown) {
            delay(HUD_DWELL_MS)
            hudShown = false
        }
    }

    // —— 直方图数据：随每次渲染完成在后台重算（采样步长按像素数分档），
    // 顶部直方图条消费；读取失败（位图竞态兜底）时条不占位。
    //
    // ⚠️ 清空时机（审计 B-3，v0.7.2 修订）：原版在**每次**渲染批次都先 `value = null` ——
    // 拖滑块时每 100~300ms 一个批次，直方图条随之反复卸载，竖屏 Column 里
    // `Spacer(weight(1f))` 跟着一胀一缩：拖动期间 Deck / 拖高把手 / Rail 整体弹跳，
    // RGB 条与自动增强按钮闪烁。现在**只在换图时清**（`original` 引用变了才清）：
    // 同一张图内迟一帧的直方图对启发式（自动增强）是可接受的，跨图陈旧才必须作废。
    val lastHistogramSource = remember { AtomicReference<Bitmap?>(null) }
    val histogram by produceState<Triple<FloatArray, FloatArray, FloatArray>?>(null, renderVersion, rendered) {
        // P0-3 A8（修订）：换图先清旧值 —— 防止上一张图的陈旧直方图被一键精修消费
        if (lastHistogramSource.get() !== original) {
            value = null
            lastHistogramSource.set(original)
        }
        val bmp = rendered ?: return@produceState
        // 拖动期直方图让路：新帧到来会取消本次 produceState，200ms 内不进渲染锁，
        // 避免每帧与下一帧渲染串行排队；停手后更新（同图迟一帧可接受，见上）。
        delay(200)
        // P1-2 A2：三件事一起修 ——
        // ① 与渲染/回收**共用同一把 `renderMutex`**：`getPixels` 是位图像素读，
        //    必须与「onBack 里 recycle rendered」互斥（与预设缩略图协程同一条纪律）；
        // ② **按带累加**：一次只持有 32 行的带缓冲，逐带累计 256-bin 直方图 ——
        //    旧写法整幅 `IntArray(w*h)` + 三条 `ByteArray(w*h)` ≈ 19MB/帧的短命垃圾没了；
        // ③ **逐带 `isActive` 检查点**：换图 / 退出后，正在扫的那一次立即让位。
        value = renderMutex.withLock {
            withContext(Dispatchers.Default) {
                runCatching {
                    val w = bmp.width
                    val h = bmp.height
                    if (w <= 0 || h <= 0) return@runCatching null
                    val hr = IntArray(256)
                    val hg = IntArray(256)
                    val hb = IntArray(256)
                    val bandRows = 32
                    val band = IntArray(bandRows * w)
                    val step = if (w * h > 1_500_000) 8 else 4
                    var y = 0
                    while (y < h) {
                        if (!isActive) return@runCatching null
                        val rows = minOf(bandRows, h - y)
                        bmp.getPixels(band, 0, w, 0, y, w, rows)
                        val n = rows * w
                        var i = 0
                        while (i < n) {
                            val p = band[i]
                            hr[(p shr 16) and 0xff]++
                            hg[(p shr 8) and 0xff]++
                            hb[p and 0xff]++
                            i += step
                        }
                        y += rows
                    }
                    Triple(Histogram.normalize(hr), Histogram.normalize(hg), Histogram.normalize(hb))
                }.getOrNull()
            }
        }
    }

    // —— 一键精修（批次 D：原顶栏 wand 合并进 AI 精修页）——
    //
    // 打开时捕获基线参数 + 自动建议（AutoEnhance 三项），强度在两者间插值；
    // 关闭恢复基线三项（其余参数保留用户期间的改动）。建议只算一次并存住：
    // 应用后直方图已变，强度拖动时重算建议会漂移。换图复位开关与基线。
    var oneClickBaseline by remember(original) { mutableStateOf<EditParams?>(null) }
    var oneClickSuggestion by remember(original) { mutableStateOf<EditParams?>(null) }
    // 批次 E/F：一键同时给人像建议（磨皮/美白/祛痘/眼部/牙齿/保守修形 × 属性倍率），基线同理捕获/恢复
    var oneClickRetouchBaseline by remember(original) { mutableStateOf<RetouchState?>(null) }
    // R1：一键分档实际判定的属性（Auto 调 PersonProfile.resolve + 真实人脸占比/皮肤统计；判不出不强行猜）。
    val oneClickCtx = LocalContext.current
    var resolvedAutoAttr by remember(original) { mutableStateOf<PersonAttribute?>(null) }
    var oneClickTierLabel by remember(original) { mutableStateOf("") }
    LaunchedEffect(original) {
        if (selection.oneClickEnabled) {
            selection = selection.copy(oneClickEnabled = false)
        }
    }
    val onOneClickChange: (Boolean, Float, Boolean) -> Unit = { enabled, strength, commit ->
        if (enabled) {
            val h = histogram
            if (h != null) {
                if (oneClickBaseline == null) {
                    oneClickBaseline = params
                    oneClickSuggestion = AutoEnhance.suggest(h)
                    oneClickRetouchBaseline = retouch
                }
                val base = oneClickBaseline!!
                val sugg = oneClickSuggestion!!
                val k = strength.coerceIn(0f, 1f)
                // 批次 G 氛围档：一键的去暖分量打折，保留暖光（与自动流水线同口径）
                val tempDelta = AutoParams.scaleTemperatureDelta(
                    (sugg.temperature - base.temperature) * k,
                    if (wbAmbience) {
                        AutoParams.WhiteBalanceMode.Ambience
                    } else {
                        AutoParams.WhiteBalanceMode.Standard
                    }
                )
                onParamChange(
                    params.copy(
                        exposureEv = base.exposureEv + (sugg.exposureEv - base.exposureEv) * k,
                        contrast = base.contrast + (sugg.contrast - base.contrast) * k,
                        temperature = base.temperature + tempDelta
                    )
                )
                // 人像建议从基线算（不叠加）：强度拖动不累积；属性取当前选择
                oneClickRetouchBaseline?.let { rBase ->
                    val manual = retouch.personAttribute
                    val effAttr: PersonAttribute = when {
                        manual != PersonAttribute.Auto -> manual
                        resolvedAutoAttr != null -> resolvedAutoAttr!!
                        else -> PersonAttribute.Auto
                    }
                    oneClickTierLabel = when {
                        manual != PersonAttribute.Auto -> manual.label
                        resolvedAutoAttr != null && effAttr != PersonAttribute.Auto -> effAttr.label + "（自动识别）"
                        resolvedAutoAttr != null -> "中性成人档（未识别出儿童/长辈强信号）"
                        else -> "判定中（暂按中性档，识别完成后刷新）"
                    }
                    val suggested = PersonProfile.oneClickRetouch(rBase, k, effAttr)
                    onRetouchChange(
                        retouch.copy(
                            neutralGray = retouch.neutralGray.copy(
                                strength = suggested.neutralGray.strength
                            ),
                            skinBrighten = suggested.skinBrighten,
                            autoBlemish = suggested.autoBlemish,
                            // 批次 F：眼部/牙齿建议同批写入；修形进手动一键（保守分档，自动出片仍恒关）
                            beauty = retouch.beauty.copy(
                                underEyeBrighten = suggested.beauty.underEyeBrighten,
                                eyeSparkle = suggested.beauty.eyeSparkle,
                                teethWhiten = suggested.beauty.teethWhiten,
                                slimFace = suggested.beauty.slimFace,
                                slimJaw = suggested.beauty.slimJaw,
                                eyeEnlarge = suggested.beauty.eyeEnlarge,
                                noseSlim = suggested.beauty.noseSlim,
                                cheekboneEnhance = suggested.beauty.cheekboneEnhance,
                                jawlineSlim = suggested.beauty.jawlineSlim
                            )
                        )
                    )
                }
                if (commit) {
                    onParamCommit()
                    DebugLog.i(
                        DebugLog.TAG_EDIT, "one click retouch",
                        mapOf("strength" to k, "ev" to sugg.exposureEv, "c" to sugg.contrast)
                    )
                }
            }
        } else {
            val base = oneClickBaseline
            if (base != null) {
                onParamChange(
                    params.copy(
                        exposureEv = base.exposureEv,
                        contrast = base.contrast,
                        temperature = base.temperature
                    )
                )
                oneClickRetouchBaseline?.let { rBase ->
                    onRetouchChange(
                        retouch.copy(
                            neutralGray = retouch.neutralGray.copy(
                                strength = rBase.neutralGray.strength
                            ),
                            skinBrighten = rBase.skinBrighten,
                            autoBlemish = rBase.autoBlemish,
                            beauty = retouch.beauty.copy(
                                underEyeBrighten = rBase.beauty.underEyeBrighten,
                                eyeSparkle = rBase.beauty.eyeSparkle,
                                teethWhiten = rBase.beauty.teethWhiten,
                                slimFace = rBase.beauty.slimFace,
                                slimJaw = rBase.beauty.slimJaw,
                                eyeEnlarge = rBase.beauty.eyeEnlarge,
                                noseSlim = rBase.beauty.noseSlim,
                                cheekboneEnhance = rBase.beauty.cheekboneEnhance,
                                jawlineSlim = rBase.beauty.jawlineSlim
                            )
                        )
                    )
                }
                if (commit) onParamCommit()
            }
            oneClickBaseline = null
            oneClickSuggestion = null
            oneClickRetouchBaseline = null
        }
    }

    // R1：一键开启且人物属性为 Auto 时，在后台跑真实人脸检测 + 肤色统计的启发式分档。
    // 首次异步判定回来后若开关仍开着，自动重跑一次一键使「儿童不修形」真正生效。
    LaunchedEffect(selection.oneClickEnabled, original, sceneInfo) {
        if (!selection.oneClickEnabled || retouch.personAttribute != PersonAttribute.Auto) return@LaunchedEffect
        val ss = sceneInfo?.skinStats ?: return@LaunchedEffect
        val faces = withContext(Dispatchers.Default) {
            // 与渲染协程共用同一个 mlCacheKey（URI+尺寸+会话代次）：旧版自造无 URI/epoch 的键，
            // 同尺寸换图会命中旧图人脸，且会在单槽缓存上把渲染协程的结果顶掉。
            val key = faceCacheKey.ifEmpty { "oneclick-face#" + original.width + "x" + original.height }
            MlFaceProvider.facesFor(oneClickCtx, original, key)
        }
        val areaRatio = faces?.maxOfOrNull { it.area }?.let { it / (original.width.toFloat() * original.height) } ?: 0f
        val cov = sceneInfo?.stats?.skinCoverage?.takeIf { it >= 0f } ?: ss.coverage
        val resolved = PersonProfile.resolve(
            PersonAttribute.Auto,
            PersonProfile.Signals(
                faceAreaRatio = areaRatio,
                skinMeanR = ss.meanR, skinMeanG = ss.meanG, skinMeanB = ss.meanB,
                skinCoverage = cov, faceCount = faces?.size ?: 0
            )
        )
        val prev = resolvedAutoAttr
        resolvedAutoAttr = resolved
        if (prev == null && selection.oneClickEnabled) {
            onOneClickChange(true, selection.oneClickStrength, false)
        }
    }

    // —— 亮度重心：判「要不要切纸色 chrome」（§H）。
    // 必须排在 `histogram` 的 produceState 之后 —— 局部变量按声明顺序可见。
    // -1f = 还没算出直方图（首帧）：保持现状，别在打开编辑器的瞬间闪一下。
    val lumaCentroid = remember(histogram) {
        val h = histogram ?: return@remember -1f
        val bins = minOf(h.first.size, h.second.size, h.third.size)
        if (bins < 2) return@remember -1f
        var num = 0f
        var den = 0f
        for (i in 0 until bins) {
            val v = (h.first[i] + h.second[i] + h.third[i]) / 3f
            if (v > 0f) {
                num += v * i
                den += v
            }
        }
        if (den <= 0f) -1f else num / den / (bins - 1).toFloat()
    }
    LaunchedEffect(lumaCentroid) {
        if (lumaCentroid < 0f) return@LaunchedEffect
        if (!lightChrome && lumaCentroid > 0.66f) lightChrome = true
        else if (lightChrome && lumaCentroid < 0.58f) lightChrome = false
    }

    // Deck 高度**内容自适应**（UI3.1 §03 / §06-4）：Deck 高度 = 内容实高，只有超出
    // [DECK_MAX_HEIGHT] 才让内容区滚动兜底 —— 不再有「S / L 档位」这种按分类硬编码的高度，
    // 也就不会再有「第三个滑块 / 提示行 / 预设第二排被底缘裁半」。
    // ⚠️ 规范 §06（`docs/UI3.0.html`）：「fontScale 1.0–1.3 全量适配（布局不裁切）；
    // **控制台高度随缩放放宽（330→356dp）**」⇒ 上限必须跟着系统字号缩放走。
    // 330→356 是 **+7.9%**，不是线性放大 ⇒ 系数取「每 1.0 字号增量放宽 26%」。
    val fontScale = LocalDensity.current.fontScale
    val deckScale = 1f + (fontScale - 1f) * 0.26f
    val deckMaxH = DECK_MAX_HEIGHT * deckScale
    // Deck 用户拖高的覆盖值（竖屏专用；横屏侧栏恒满高，见 landscape 分支）。
    // `null` = 内容自适应（默认态）；非 null = 用户显式拖到的高度。
    // ⚠️ 上限 = **DECK_MAX_HEIGHT × deckScale**，不是以前的 520dp：规范 §08 硬约束
    // 「控制台任何时刻最多 330dp，永远看得见照片」——520dp 的自由度
    // 会把 6.7 寸屏的照片区压到不足一半。上限跟 deckScale 走，fontScale 1.3 时为 356dp
    // （与「控制台随字号放宽」的既有口径一致）；语义把手上的等价点击（默认↔最大）也用它。
    var deckHOverride by remember { mutableStateOf<Dp?>(null) }
    // Deck 实测高度（`onSizeChanged` 上报）：拖拽把手要「从当前高度接着拖」，而当前高度
    // 现在是**测出来的**而不是档位常量。只在手势闭包里读 ⇒ 不会让整棵树重组。
    var deckMeasuredH by remember { mutableStateOf(DECK_MIN_HEIGHT) }
    // v0.7.4：顶/底 chrome 实测高度（px）—— 照片保留区与 HUD/提示的定位都吃这两个值
    var photoTopPx by remember { mutableStateOf(252) }
    var photoBottomPx by remember { mutableStateOf(656) }
    // v0.7.4（用户审计 P1-2）：Deck **三档收起** —— 收起态 44dp 单行（展开钮 + 分组 chips），
    // 预览面积 49% → 65%。捏合放大（>1.5×）自动收起让位（Snapseed 惯例）。
    var deckCollapsed by remember { mutableStateOf(false) }
    // 横屏侧栏可收起：收起后只留 56dp 竖条（展开钮 + 五项 Rail），照片区跟着放大；
    // 展开仍为 400dp 满高。与竖屏 `deckCollapsed` 分开记账，转屏不会互相污染。
    var sidebarCollapsed by remember { mutableStateOf(false) }
    // —— v0.8.0 裁剪模式（覆盖层 + 底部控制条；应用经 onCropApply 上抛）——
    var cropMode by remember { mutableStateOf(false) }
    // 工作矩形在**当前预览空间**（可能是上次裁剪的结果）；比例 chip = 像素口径 w/h，null = 自由
    var cropWork by remember { mutableStateOf<CropRect?>(null) }
    var cropAspect by remember { mutableStateOf<Float?>(null) }
    val cropModeNow = rememberUpdatedState(cropMode)
    // 进入裁剪：复位缩放/平移（覆盖层与照片同框的前提）+ 全幅工作框
    val openCrop: () -> Unit = {
        // v0.9.2 审计埋点：模拟器探针实测「tap 裁剪后覆盖层未渲染」—— 状态链逐环上日志
        DebugLog.i(DebugLog.TAG_EDIT, "crop open requested")
        cropMode = true
        cropWork = CropRect(0f, 0f, 1f, 1f)
        cropAspect = null
        previewZoom = 1f
        previewPan = Offset.Zero
        // 与分割对比互斥：两者都改 display 的呈现，同开会互相干扰
        splitCompare = false
        // 裁剪期间收起 Deck：照片可视区最大化，控制条贴底
        deckCollapsed = true
    }
    // 裁剪外的几何/参数变化（撤销/重做、上层重推导）会让工作矩形失配 —— 有裁剪态
    // 翻转时把工作框复位成全幅（重新框选，安全基线）。
    LaunchedEffect(hasCrop, cropMode) {
        if (cropMode) {
            cropWork = CropRect(0f, 0f, 1f, 1f)
            DebugLog.i(
                DebugLog.TAG_EDIT, "crop mode on",
                mapOf("hasCrop" to hasCrop.toString())
            )
        }
    }

    val closeCrop: () -> Unit = {
        cropMode = false
        cropWork = null
        cropAspect = null
        // 退出裁剪后**恢复 Deck**（UI3.1 §06 / 任务 B-8）：进裁剪时收起只是为了把照片可视区
        // 最大化，裁剪结束这条理由就不存在了 —— 否则用户回来发现面板还收着，要多点一次才看到参数。
        deckCollapsed = false
    }
    LaunchedEffect(previewZoom) {
        if (previewZoom > 1.5f) deckCollapsed = true
    }
    // 直方图悬浮化（用户审计 P2-2）：默认收成 132×40 胶囊小卡（读数不是操作面，
    // 不该常驻挤压预览）；点按展开为全宽条。UI3.1 §03：这张小卡现在**停在读数带左侧**，
    // 不再浮在照片上沿。
    var histMini by remember { mutableStateOf(true) }

    // —— 读数带右侧的提示胶囊（UI3.1 §03）——
    // 自动蒙版 / 液化 / 拾取三条提示原先由 `PreviewNotes` 压在照片上（拾取提示另有一枚
    // 钉在照片顶部），现在全部改挂读数带右侧；数秒后自动淡出（key = 三条 note，内容变化重新计时）。
    var notesShown by remember { mutableStateOf(false) }
    LaunchedEffect(autoMaskNote, liquifyNote, pickNote, retouchTool) {
        if (autoMaskNote.isEmpty() && liquifyNote.isEmpty() && pickNote.isEmpty() && retouchTool == "none") {
            notesShown = false
            return@LaunchedEffect
        }
        notesShown = true
        delay(NOTE_VISIBLE_MS)
        notesShown = false
    }
    // 读数带右侧只放**一个**胶囊：40dp 横带放不下两枚，多了会把带子撑高 ⇒ 照片保留区
    // 顶边下移 ⇒ 照片跳。优先级：status（常驻状态）> 拾取回执 > 自动蒙版 > 液化。
    // R1：autoMaskNote 在开启自动蒙版时常驻「自动蒙版已启用（GPU）」，原先优先于 liquifyNote
    // 会把「拉腿背景复杂未生效」等降级原因永久盖住。 liquifyNote 非空（非中性「关键点…」提示外）
    // 时优先展示具体降级原因，工具模式提示次之。
    val toolModeText = when (retouchTool) {
        "skin" -> "皮肤画笔涂抹中（可在工具页撤销上一笔）"
        "blemish" -> "祛瑕工具开启：点一下或拖动涂抹修复（可撤销上一笔）"
        "blemishErase" -> "祛痘擦回开启：涂抹排除误修的痣/雀斑（可撤销上一笔）"
        else -> ""
    }
    val bandNoteText: String = when {
        pickNote.isNotEmpty() -> pickNote
        toolModeText.isNotEmpty() -> toolModeText
        liquifyNote.contains("未生效") || liquifyNote.contains("跳过") -> liquifyNote
        autoMaskNote.isNotEmpty() -> autoMaskNote
        else -> liquifyNote
    }

    // —— 照片横拖调参的松手提交（任务 B-6）——
    // ⚠️ 必须按**当前作用域**分路，与 `writeParams` 完全一致：
    // 整图参数走 `onParamCommit()`，对象作用域走 `onLayersCommit()`。
    // 用 `rememberUpdatedState`：`onParamDragEnd` 会被 `pointerInput` 捕获成长期闭包，
    // 直接读 `activeLayer` 会停在旧值上（作用域在拖动期间被换掉就提交到错的那条路）。
    val commitParamDrag: () -> Unit = {
        if (activeLayer == null) onParamCommit() else onLayersCommit()
    }
    val commitParamDragNow = rememberUpdatedState(commitParamDrag)

    // 回执「预设」行的显示名（审计 B-11）：内置预设查表、自定义预设查用户库，
    // 都查不到（理论不可达）才回退裸 id —— 自定义 id 是「custom:<uuid 片段>」，显示出来是乱码。
    val presetReceiptName: () -> String = {
        presets.firstOrNull { it.id == activePresetId }?.name
            ?: customPresets.firstOrNull { it.id == activePresetId }?.name
            ?: activePresetId
    }

    val hudSetter: (Pair<String, String>?) -> Unit = { p ->
        if (p == null) hudActive = false else { hud = p; hudActive = true }
    }

    CompositionLocalProvider(LocalHudReporter provides hudSetter) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { ownerHeightPx = it.height; screenW = it.width }
                .background(MaterialTheme.colorScheme.background)
                .drawBehind {
                    backdrop?.let { img ->
                        drawImage(
                            image = img,
                            dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                            alpha = BACKDROP_ALPHA,
                            filterQuality = FilterQuality.Low
                        )
                    }
                }
        ) {

            // T3 横屏最小可用（UI3.0 §L′）：宽 ≥600dp 且宽 > 高 ⇒ Deck 变**右侧栏**
            // （展开 400dp / 收起 56dp，满高且可一键切换）；直方图条与 Rail 收进左侧列；
            // 竖屏布局保持原样。判据：横握看 3:2 横构图时，直方图 + 3 条滑块同屏全可见。
            // Deck 调高手柄是竖屏专用（侧栏恒满高）。
            val landscape = maxWidth >= 600.dp && maxWidth > maxHeight
            val sidebarWidth = if (sidebarCollapsed) 56.dp else 400.dp
            // ———— 1. 照片层（全屏画布）————
            //
            // 手势挂在这一整层：deck / rail / 顶栏在其上（后声明的兄弟在 z 轴之上），
            // 各自消费自己的指针事件；它们之间的空隙（Spacer）事件自然落到本层 ——
            // 这是「空白处照样捏合缩放」的结构性保证。
            val density = LocalDensity.current
            val imagePx = display?.let { IntSize(it.width, it.height) } ?: IntSize.Zero
            val fit = fitContentRect(photoBoxSize, imagePx)

            // 分隔条已退役，但「面板高度变化不牵动已放大的图片」这条不变量仍在：
            // 框尺寸变化时按新旧 fit 之比反向补偿 zoom，绝对显示尺寸恒定。
            if (previewZoom > 1f && lastFitWidth.value > 0f && fit.width > 0f &&
                abs(fit.width - lastFitWidth.value) > 0.5f
            ) {
                previewZoom = ((previewZoom * lastFitWidth.value) / fit.width).coerceIn(1f, MAX_PREVIEW_ZOOM)
            }
            if (fit.width > 0f) lastFitWidth.value = fit.width

            val dispW = fit.width * previewZoom
            val dispH = fit.height * previewZoom
            // v0.9.2 审计埋点：覆盖层渲染条件三变量（cropMode 时逐次上日志）
            if (cropMode) {
                DebugLog.i(
                    DebugLog.TAG_EDIT, "crop overlay cond",
                    mapOf(
                        "workNull" to (cropWork == null).toString(),
                        "dispW" to dispW.toString(),
                        "dispH" to dispH.toString(),
                        "pan" to previewPan.toString()
                    )
                )
            }
            val clampedPan = clampPreviewPan(
                previewPan, photoBoxSize.width.toFloat(), photoBoxSize.height.toFloat(), dispW, dispH
            )
            if (clampedPan != previewPan) previewPan = clampedPan

            // —— 「点哪修哪」拾取回调：单击位置 → 内容归一化 → 六类概率 argmax → 选中作用域。
            // 命中 null（天空 / 纯背景）时**不改变**当前选择，只提示 —— 随手一点就清掉
            // 好不容易选中的作用域是更坏的体验（语义与 ObjectMasks.scopeAt 一致）。
            val masksNow = rememberUpdatedState(objectMasks)
            val selNow = rememberUpdatedState(selectScope)
            val boxNow = rememberUpdatedState(photoBoxSize)
            val imgNow = rememberUpdatedState(imagePx)
            val zoomNow = rememberUpdatedState(previewZoom)
            val panNow = rememberUpdatedState(previewPan)
            val onPickHandler: ((Offset) -> Unit)? = if (pickAvailable) {
                { pos ->
                    val norm = pointToContentNorm(
                        pos, boxNow.value, imgNow.value, zoomNow.value, panNow.value
                    )
                    if (norm != null) {
                        val hit = masksNow.value?.scopeAt(norm.first, norm.second)
                        if (hit != null) {
                            selNow.value(hit)
                            pickNote = "已选中：" + hit.label + "（点其它对象可切换，再按准星退出）"
                        } else {
                            pickNote = "这一点没有可识别的对象"
                        }
                    }
                }
            } else null

            // 照片框的预留区**按方向分流**（审计 B-1，v0.7.2）：
            // 竖屏 = 顶栏+直方图条（上）与 Deck+Rail（下）；横屏 Deck 是右侧栏，
            // 底部只剩 Rail ⇒ 预留高度若仍按竖屏算（330+58+16 ≈ 404dp），加上顶部 96dp
            // 会超过任何手机横屏的高度（≈412dp）⇒ 照片框实测高度归零、画面**整张消失**。
            // 同时横屏照片框右缘让开 400dp 侧栏：fit 矩形以「可见左列」为准，
            // 否则照片以全宽居中，右半被不透明侧栏盖住且不居中。
            // v0.7.4（用户审计 P1-1）：保留区**实测化** —— 旧版写死 96 / deck+58+16，
            // 与真实 chrome（直方图 60 + 把手 44 + Rail 容器 40）差出上 52dp / 下 68dp 的
            // 盲区：放大拖动时照片滑进这两条区域「被遮住看不到」。现在顶/底 chrome 各自
            // onSizeChanged 上报实测高度，fit 矩形与平移夹取都以实测可见区为准。
            // 初始值用旧估算兜底（首帧后即被实测值替换）。
            val photoTopPad = with(density) { photoTopPx.toDp() }
            val photoBottomPad = with(density) { photoBottomPx.toDp() } + 8.dp
            val photoEndPad = if (landscape) sidebarWidth else 0.dp
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(top = photoTopPad, bottom = photoBottomPad, end = photoEndPad)
                    .onSizeChanged { photoBoxSize = it }
                    .clipToBounds()
                    // T4 无障碍：画布手势是自绘交互，读屏用户需要知道这块能做什么。
                    .semantics {
                        contentDescription =
                            "照片画布：双指缩放与平移，双击放大" + (
                            if (activeRegistry.activeSpec() != null && retouchTool == "none") {
                                "；横拖调节「" + (activeRegistry.activeLabel ?: "当前参数") + "」"
                            } else ""
                        )
                    }
                    .previewGestures(
                        retouchTool = retouchTool,
                        boxPx = photoBoxSize,
                        contentSize = imagePx,
                        readZoom = { previewZoom },
                        readPan = { previewPan },
                        onTransform = { zoomFactor, panDelta ->
                            if (!cropModeNow.value) {
                                previewZoom = (previewZoom * zoomFactor).coerceIn(1f, MAX_PREVIEW_ZOOM)
                                previewPan += panDelta
                            }
                        },
                        onDoubleTapToggle = { tap ->
                            if (!cropModeNow.value) {
                                val f = fitContentRect(photoBoxSize, imagePx)
                                if (f.width > 0f && f.height > 0f) {
                                    val newZoom = if (previewZoom > 1.05f) 1f else DOUBLE_TAP_ZOOM
                                    previewPan = panAnchorAtPoint(
                                        tap, photoBoxSize.width.toFloat(), photoBoxSize.height.toFloat(),
                                        f.width, f.height, previewZoom, previewPan, newZoom
                                    )
                                    previewZoom = newZoom
                                }
                            }
                        },
                        onBrushStroke = onBrushStroke,
                        onInpaintStroke = onInpaintStroke,
                        onToolGestureStart = onToolGestureStart,
                        onToolGestureEnd = onToolGestureEnd,
                        onBlemishEraseStroke = { nx, ny ->
                            if (retouch.blemishExclusions.size < 256) {
                                onRetouchChange(
                                    retouch.copy(
                                        blemishExclusions = retouch.blemishExclusions +
                                            NormalizedStroke(nx, ny, eraseRadius)
                                    )
                                )
                                onRetouchCommit()
                            }
                        },
                        // —— 双通道：照片上横拖 = 调「当前激活参数」（量程全宽 = 全程）——
                        // 增量按「位移 / 画布宽 × 量程」换算，deck 滑块与 HUD 实时同步；
                        // 拖动起止即隐形式开关（chrome 退到 32% 残影）。
                        onParamAdjust = if (retouchTool == "none" && !cropMode) {
                            { dx ->
                                val spec = regNow.value.activeSpec()
                                if (spec != null) {
                                    val span = spec.range.endInclusive - spec.range.start
                                    var nv = spec.value + dx / maxOf(1, screenWNow.value).toFloat() * span
                                    nv = nv.coerceIn(spec.range.start, spec.range.endInclusive)
                                    if (spec.step > 0f) nv = (nv / spec.step).roundToInt() * spec.step
                                    nv = nv.coerceIn(spec.range.start, spec.range.endInclusive)
                                    val retFn = spec.applyRetouch
                                    if (retFn != null) {
                                        onRetouchChange(retFn(retouch, nv))
                                    } else {
                                        writeNow.value(spec.apply(shownNow.value, nv))
                                    }
                                    regNow.value.updateValue(spec.label, nv)
                                    hudSetter(Pair(spec.label, spec.format(nv)))
                                }
                            }
                        } else null,
                        onParamNoTarget = {
                            hudSetter(
                                if (retouchTool != "none") Pair("画布工具", "当前为工具涂抹模式，退出后可横拖调参")
                                else Pair("横拖调参", "当前页无可横拖参数（请用面板滑杆）")
                            )
                            hudActive = true
                        },
                        onParamDragStart = { dragging = true },
                        onParamDragEnd = {
                            dragging = false
                            hudActive = false // 松手 → HUD 停留 800ms 再淡出（状态机在上方）
                            // ⚠️ 松手必须**提交**（任务 B-6）：原版只复位 dragging / hudActive，
                            // 横拖调出来的参数**从来不进撤销栈** ⇒ 撤销一次退不回去。
                            // 分路与 `writeParams` 一致：整图 → onParamCommit，对象层 → onLayersCommit。
                            commitParamDragNow.value()
                        },
                        // 分割对比期间禁用「按住看原图」：那个动作会把 display 整屏切成「之前」，
                        // 而分割线右侧本该是「之后」—— 两者叠加的结果是两侧一模一样，读起来像功能坏了。
                        onPressChanged = { pressed -> if (!splitCompare && !cropModeNow.value) showOriginal = pressed },
                        pickMode = pickActive,
                        onPick = onPickHandler,
                    ),
                contentAlignment = Alignment.Center
            ) {
                if (display != null && fit.width > 0f && fit.height > 0f) {
                    // 相框（尺寸 / 平移 / 圆角 / 描边）四件事在两种形态下完全一致，
                    // 抽成同一个 Modifier 才不会让分割对比看起来像「另一个控件」。
                    val frame = Modifier
                        .size(
                            with(density) { dispW.toDp() },
                            with(density) { dispH.toDp() }
                        )
                        .offset { IntOffset(previewPan.x.roundToInt(), previewPan.y.roundToInt()) }
                        .clip(Radius.chip)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, Radius.chip)

                    if (splitCompare && afterBmp != null) {
                        // 规范 §09：分割线 = **逐列对比**。先铺「之后」，再把「之前」裁到线左侧 ——
                        // 两条位图同尺寸同缩放，所以这是一次纯 clipRect，不需要第二套坐标换算
                        // （这正是规范说「纯 UI 裁剪」的原因）。
                        val handleHalfPx = with(density) { 22.dp.toPx() }
                        Box(modifier = frame) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val dst = IntSize(size.width.toInt(), size.height.toInt())
                                drawImage(afterBmp, dstSize = dst)
                                val x = size.width * splitPos
                                clipRect(right = x) { drawImage(beforeBmp, dstSize = dst) }
                                // 分割线 + 中部手柄：白色实心，靠画面自身的高对比被看见，
                                // 不用强调色（琥珀在这里会与「选中」语义混淆）。
                                drawLine(
                                    color = Color.White.copy(alpha = 0.92f),
                                    start = Offset(x, 0f),
                                    end = Offset(x, size.height),
                                    strokeWidth = 1.5.dp.toPx()
                                )
                                drawCircle(
                                    color = Color.White,
                                    // 规范 §09：grip 36px（此前 18dp 偏小，捏在手势密集区不好认）
                                    radius = 18.dp.toPx(),
                                    center = Offset(x, size.height / 2f)
                                )
                                drawCircle(
                                    color = Color.Black.copy(alpha = 0.28f),
                                    radius = 2.5.dp.toPx(),
                                    center = Offset(x - 3.dp.toPx(), size.height / 2f)
                                )
                                drawCircle(
                                    color = Color.Black.copy(alpha = 0.28f),
                                    radius = 2.5.dp.toPx(),
                                    center = Offset(x + 3.dp.toPx(), size.height / 2f)
                                )
                            }
                            // 拖动手柄：**只在分割模式存在**的 44dp 宽热区。
                            //
                            // ⚠️ 这里刻意用 `detectHorizontalDragGestures` 而不是把它并进
                            // `previewGestures` 状态机：后者是全屏手势，混进一个「只在中线附近生效」
                            // 的分支会重新引入 v0.5.0 修掉的「捏合被当成单指拖动」那类冲突。
                            // 子级先拿到事件并消费 ⇒ 手柄区域不会触发父级的手势分支，两者天然隔离。
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterStart)
                                    .size(44.dp, with(density) { dispH.toDp() })
                                    .offset { IntOffset((dispW * splitPos - handleHalfPx).roundToInt(), 0) }
                                    // ⚠️ key 必须是 `dispW` 而不是 `Unit`：`pointerInput` 只在 key 变化时
                                    // 重建闭包，而 `dispW` 是**每帧重算的普通局部量**（不是 State）。
                                    // 写 `Unit` 会让闭包一直用首帧的 `dispW`（那时布局还没测量，通常是 0）
                                    // ⇒ `if (dispW > 0f)` 恒假 ⇒ 分割线**拖不动且不报错**，
                                    // 与 `snapshotFlow` 里先取局部 `val` 那类静默失效同源。
                                    .pointerInput(dispW) {
                                        detectHorizontalDragGestures { _, dx ->
                                            if (dispW > 0f) {
                                                splitPos = (splitPos + dx / dispW).coerceIn(0.02f, 0.98f)
                                            }
                                        }
                                    }
                            )
                            // 规范 §09「两端『修后 / 原图』标签」：线的两侧谁是谁（审计 A-P3-8）。
                            // 规范未指明锚点，这里取相框两上角 —— 分割线靠近边缘时依然可读。
                            SplitTag("原图", Modifier.align(Alignment.TopStart))
                            SplitTag("修后", Modifier.align(Alignment.TopEnd))
                        }
                    } else {
                        Image(
                            bitmap = display,
                            contentDescription = "编辑预览",
                            contentScale = ContentScale.Fit,
                            modifier = frame
                        )
                    }
                } else {
                    Text("渲染中…", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }

                // 拾取模式：整幅照片压暗 + 顶部提示（设计 §D）；单击命中后由 pickNote 回显结果
                    // —— v0.8.0 裁剪覆盖层：与照片同框（进入时已复位 zoom/pan）——
                    // scrim 压暗框外、三分线辅助构图、四角手柄拖拽（比例约束时锁定）、框内拖动移框。
                    // 覆盖层在上层消费全部触摸 ⇒ 画布缩放/平移/双通道手势不并发。
                    if (cropMode && cropWork != null && dispW > 0f && dispH > 0f) {
                        // v0.9.2 诊断：组合事实 vs LaunchedEffect 读数 —— 区分「没组合」与「组合了但 dump 看不见」
                        SideEffect {
                            DebugLog.i(DebugLog.TAG_EDIT, "crop overlay COMPOSED")
                        }
                        val cropFrame = Modifier
                            .size(with(density) { dispW.toDp() }, with(density) { dispH.toDp() })
                            .offset { IntOffset(previewPan.x.roundToInt(), previewPan.y.roundToInt()) }
                        Box(cropFrame) {
                            CropOverlayCanvas(
                                rect = cropWork!!,
                                aspectPx = cropAspect,
                                onRect = { cropWork = it },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                        // 控制条：比例 chips + 操作按钮，贴照片区底部（deck 已收起）
                        Column(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(
                                    "自由" to null,
                                    "1:1" to 1f,
                                    "3:4" to 3f / 4f,
                                    "4:3" to 4f / 3f,
                                    "2:3" to 2f / 3f,
                                    "3:2" to 3f / 2f,
                                    "9:16" to 9f / 16f,
                                    "16:9" to 16f / 9f
                                ).forEach { (label, ratio) ->
                                    CropChip(label = label, selected = cropAspect == ratio) {
                                        cropAspect = ratio
                                        if (ratio != null && cropWork != null && dispW > 0f && dispH > 0f) {
                                            cropWork = EditCrop.aspectFit(cropWork!!, ratio, dispW, dispH)
                                        }
                                    }
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (hasCrop) {
                                    CropActionButton(label = "清除裁剪", filled = false) {
                                        onCropApply(null)
                                        closeCrop()
                                    }
                                }
                                CropActionButton(label = "重置", filled = false) {
                                    cropWork = CropRect(0f, 0f, 1f, 1f)
                                    cropAspect = null
                                }
                                CropActionButton(label = "取消", filled = false) { closeCrop() }
                                CropActionButton(label = "应用裁剪", filled = true) {
                                    onCropApply(cropWork)
                                    closeCrop()
                                }
                            }
                        }
                    }

                if (pickActive) {
                    Box(Modifier.fillMaxSize().background(Color(0x73000000)))
                    // —— 蒙版可视化（规范 §D「琥珀虚线轮廓」/ §05「琥珀填充 14%」；
                    //     审计 A-P2-2：此前拾取命中后只有压暗层与文字，AI 认出了什么完全是黑箱）——
                    // v1 实现：把选中作用域的蒙版网格物化成 256² 琥珀位图（`maskFor` 懒构建的
                    // 那份共享网格，一次 ≈ 256KB），按照片同一 fit 变换叠在压暗层之上；
                    // 400ms alpha 生长做「描完」的观感。虚线描边轮廓需要 marching-squares，
                    // 本版先不做（填充已能表达「AI 认出了什么」），记录为后续打磨项。
                    // ⚠️ 坐标口径与 `scopeAt` / 渲染蒙版一致：推理输入 letterbox 到 256²
                    // （审计 02 P1-2），`sample(x, y)` 已按归一化坐标换算到有效内容矩形，
                    // 这里物化的方图即图像归一化蒙版，可直接按照片 fit 变换叠加。
                    val pickMask by produceState<Pair<ImageBitmap, List<List<Pair<Float, Float>>>>?>(null, objectMasks, scope) {
                        val masksNow = objectMasks ?: return@produceState
                        val sc = scope ?: return@produceState
                        value = null
                        value = withContext(Dispatchers.Default) {
                            runCatching {
                                val side = masksNow.gridSide
                                val m = masksNow.maskFor(sc).resampleTo(side, side)
                                val bmp = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
                                val px = IntArray(side * side)
                                val data = FloatArray(side * side)
                                var i = 0
                                for (y in 0 until side) {
                                    for (x in 0 until side) {
                                        val v = m.sample(x, y)
                                        data[i] = v
                                        val a = (v * 0.26f * 255f).roundToInt().coerceIn(0, 255)
                                        px[i] = if (a > 0) ((a shl 24) or 0xFFB454) else 0
                                        i++
                                    }
                                }
                                bmp.setPixels(px, 0, side, 0, 0, side, side)
                                // v0.7.2：marching squares 琥珀虚线轮廓（规范 §D）—— 与填充同源网格，
                                // 阈值 0.5 与蒙版羽化口径一致；几何层有 JVM 单测（MaskContourTest）
                                val loops = MaskContour.contours(FloatGrid(data, side, side))
                                Pair(bmp.asImageBitmap(), loops)
                            }.getOrNull()
                        }
                    }
                    val maskAlpha by animateFloatAsState(
                        targetValue = if (pickMask != null) 1f else 0f,
                        animationSpec = tween(Motion.durationFor(400), easing = Motion.easingOut),
                        label = "pickMaskAlpha"
                    )
                    val maskFrame = Modifier
                        .size(with(density) { dispW.toDp() }, with(density) { dispH.toDp() })
                        .offset { IntOffset(previewPan.x.roundToInt(), previewPan.y.roundToInt()) }
                        .clip(Radius.chip)
                        .alpha(maskAlpha)
                    // 轮廓用色在组合期捕获（Canvas draw lambda 不是 composable 上下文）
                    val contourColor = MaterialTheme.colorScheme.primary
                    pickMask?.let { (bmp, loops) ->
                        Image(
                            bitmap = bmp,
                            contentDescription = "当前作用域蒙版预览",
                            contentScale = ContentScale.FillBounds,
                            modifier = maskFrame
                        )
                        if (loops.isNotEmpty()) {
                            // v0.7.7（性能审计 P3-3）：marching-squares 轮廓环逐帧逐点
                            // lineTo + Path 分配 → 按蒙版代次/显示尺寸缓存 Path，
                            // Canvas 里只画不建。（dispW/dispH 是 px；Canvas 尺寸 =
                            // 同值经 Dp 往返，误差 <0.001px，不可见。）
                            val contourPaths = remember(pickMask, dispW, dispH) {
                                loops.map { loop ->
                                    Path().apply {
                                        loop.forEachIndexed { idx, (u, v) ->
                                            val px = u * dispW
                                            val py = v * dispH
                                            if (idx == 0) moveTo(px, py) else lineTo(px, py)
                                        }
                                        close()
                                    }
                                }
                            }
                            Canvas(modifier = maskFrame) {
                                val strokeW = 2.dp.toPx()
                                for (path in contourPaths) {
                                    drawPath(
                                        path,
                                        contourColor,
                                        style = Stroke(
                                            width = strokeW,
                                            pathEffect = PathEffect.dashPathEffect(
                                                floatArrayOf(strokeW * 5f, strokeW * 3.5f)
                                            )
                                        )
                                    )
                                }
                            }
                        }
                    }
                    // 「点一下要调整的对象」提示已改挂**读数带右侧**（UI3.1 §03）：
                    // 它原先钉在照片顶部（statusBarsPadding + 96dp），压住照片上沿。
                }
            }

            // ———— 2. Chrome 层（顶栏 + 直方图条 + Deck + Rail）————
            //
            // Deck 内容两态共用这一份（两处各写一遍必然漂移，同 GlassChipRow 的教训）。
            //
            // v0.7.3（审计 C1）：作用域行 + 分组行合并为**一条** deck-top（规范 §04-B `.deck-top`
            // 的结构：作用域 chips + 分组 chips 同一横滚 + 准星钉尾）。原先两条钉住行（40+56=96dp）
            // 合并为一行（40dp）—— 这 56dp 是「S 档 248 → 176」预算的主要来源。
            // 提示行同步收敛：只在对象识别异常 / 存在空作用域时出现一行（原先常驻）。
            // v0.7.4（用户审计 P1-3）：常驻「灰色作用域」提示删除（信息改为
            // ML 探测后的一次性浮出提示，见 autoMaskNote 通道）——钉住行只留 chips。
            val deckTopHint = if (!objectScopesAvailable) "对象识别不可用，仅支持整图。" else null
            // ⚠️ `fillHeight`：内容自适应（默认）时外层只给上限，这里**不能** `fillMaxSize()`
            // —— 否则永远顶满上限，等于没做自适应（UI3.1 §06-4）。
            // 反过来，用户把 Deck 拖高 / 横屏侧栏恒满高时必须 `fillMaxSize()`，
            // 否则内容会顶在上半截、下面留一条空白带。
            val deckInner: @Composable (Boolean) -> Unit = { fillHeight ->
                Column(
                    modifier = if (fillHeight) Modifier.fillMaxSize() else Modifier.fillMaxWidth()
                ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = Spacing.cardInner, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (category.scopeMode.showsScopeBar) {
                                    ParamScopeBar(
                                        current = scope,
                                        available = objectScopesAvailable,
                                        emptyScopes = emptyScopes,
                                        adjusted = { sc -> layers.isAdjusted(sc) },
                                        onSelect = selectScope
                                    )
                                    Box(
                                        modifier = Modifier
                                            .padding(horizontal = 8.dp)
                                            .width(1.dp)
                                            .height(16.dp)
                                            .background(MaterialTheme.colorScheme.outlineVariant)
                                    )
                                }
                                ParamSubBar(
                                    category = category,
                                    selection = selection,
                                    onSelectionChange = { selection = it },
                                    inline = true
                                )
                            }
                            if (pickAvailable) {
                                val tint = MaterialTheme.colorScheme.primary
                                Box(
                                    modifier = Modifier
                                        .padding(start = Spacing.s)
                                        .size(44.dp)
                                        .clip(Radius.pill)
                                        .background(
                                            if (pickActive) tint.copy(alpha = 0.14f) else Color.Transparent
                                        )
                                        .border(
                                            1.dp,
                                            if (pickActive) tint.copy(alpha = 0.45f)
                                            else MaterialTheme.colorScheme.outlineVariant,
                                            Radius.pill
                                        )
                                        .clickable(
                                            interactionSource = null,
                                            indication = null
                                        ) {
                                            pickActive = !pickActive
                                            pickNote = ""
                                        }
                                        .semantics {
                                            contentDescription =
                                                if (pickActive) "退出点选作用域" else "点选作用域（在照片上点一下要修的对象）"
                                        },
                                    contentAlignment = Alignment.Center
                                ) {
                                    PathIcon(
                                        def = AppIcons.Target,
                                        tint = if (pickActive) tint
                                        else MaterialTheme.colorScheme.onSurfaceVariant,
                                        size = 19.dp
                                    )
                                }
                            }
                        }
                        deckTopHint?.let {
                            Text(
                                it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(
                                    start = Spacing.cardInner,
                                    end = Spacing.cardInner,
                                    bottom = Spacing.xs
                                )
                            )
                        }
                        // UI 优化第一批：风格预设页的强度环钉在 Deck 顶部（滚动之外），
                        // 往下翻 54 张预设后仍可随时调强度，不再滚回推荐位下方找环。
                        // 仅在「调色 / 风格预设 / 已套预设」时出现，与旧版触发条件一致。
                        if (category == EditorCategory.Filter &&
                            selection.presetTab == PresetTab.Style &&
                            activePresetId != "none"
                        ) {
                            StrengthDial(
                                value = presetAmount,
                                onValueChange = onPresetAmount,
                                onValueChangeFinished = onParamCommit,
                                onDraggingChange = { dragging = it },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = Spacing.cardInner, vertical = Spacing.xs)
                            )
                        }
                        // —— 内容区：内容自适应 + 底部 28dp 渐隐遮罩（UI3.1 §03 / §06-4）——
                        //
                        // `weight(1f, fill = false)`：父 Column 的最大高度来自外层 Deck 的
                        // `heightIn(max = deckMaxH)`，钉住行先量完，剩下的高度作为**上限**交给
                        // 这一块；`fill = false` ⇒ 不够高就按内容实高收缩（自适应），
                        // 够高就由 `verticalScroll` 兜住（可滚）。
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f, fill = false)
                        ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(horizontal = Spacing.cardInner)
                                // v0.7.5（视觉审计 V4）/ UI3.1 §03：底部裁切（白场行 / 第三排预设
                                // 切半）的根因是内容贴 Deck 底缘 —— 下边距加大到 xxl(32dp)，
                                // 再叠一层 28dp 渐隐遮罩提示「还有内容」。
                                .padding(bottom = Spacing.xxl)
                        ) {
                            Crossfade(
                                targetState = category,
                                // 规范 §05：「内容交叉淡入 **120ms**」——原 240ms（Motion.base）是
                                // 拿全局档位顺手写重了；页签切换要轻快（审计 A-P3-13）。
                                animationSpec = tween(Motion.durationFor(120), easing = Motion.easingOut),
                                label = "paramCategory"
                            ) { cat ->
                                // 每个分类自己的登记簿实例：Crossfade 过渡期新旧内容同在组合，
                                // 各自登记进各自的簿子才不会互相污染（见 ParamAdjust 的 KDoc）。
                                val catRegistry = regFor(cat)
                                CompositionLocalProvider(LocalParamAdjust provides catRegistry) {
                                ParamPanel(
                                    category = cat,
                                    params = shownParams,
                                    retouch = retouch,
                                    retouchTool = retouchTool,
                                    brushRadius = brushRadius,
                                    inpaintRadius = inpaintRadius,
                                    eraseRadius = eraseRadius,
                                    inpaintCount = inpaintCount,
                                    autoMaskEnabled = autoMaskEnabled,
                                    presets = presets,
                                    activePresetId = activePresetId,
                                    customPresets = customPresets,
                                    canSaveCurrent = canSaveCurrentPreset,
                                    onSaveCurrentPreset = onSaveCurrentPreset,
                                    onDeleteCustomPreset = onDeleteCustomPreset,
                                    onImportPresets = onImportPresets,
                                    selection = selection,
                                    activeScope = scope,
                                    activeLayer = activeLayer,
                                    presetThumbs = presetThumbs,
                                    // 与直方图条**同一份**数据：曲线页要把它垫在曲线底下（UI 3.0 §E），
                                    // 两处各算一次会得到两个形状不同的分布，而它们会同屏可见。
                                    histogram = histogram,
                                    onSelectionChange = { selection = it },
                                    onParamChange = writeParams,
                                    onParamCommit = onParamCommit,
                                    onRetouchChange = onRetouchChange,
                                    onRetouchCommit = onRetouchCommit,
                                    onToolChange = onToolChange,
                                    onBrushRadiusChange = onBrushRadiusChange,
                                    onInpaintRadiusChange = onInpaintRadiusChange,
                                    onEraseRadiusChange = onEraseRadiusChange,
                                    onClearMask = onClearMask,
                                    onClearInpaint = onClearInpaint,
                                    onToolUndo = onToolUndo,
                                    onToolRedo = onToolRedo,
                                    toolCanUndo = toolCanUndo,
                                    toolCanRedo = toolCanRedo,
                                    oneClickTierLabel = oneClickTierLabel,
                                    onAutoMaskChange = onAutoMaskChange,
                                    onPreset = onPresetAdaptive,
                                    sceneLabel = sceneInfo?.result?.scene?.label ?: "",
                                    recommendedPresetIds = sceneInfo?.let {
                                        SceneClassifier.recommendedPresetIds(it.result.scene)
                                    } ?: emptyList(),
                                    adaptiveEnabled = presetAdaptive,
                                    onAdaptiveChange = onPresetAdaptiveChange,
                                    wbAmbience = wbAmbience,
                                    onWbAmbienceChange = onWbAmbienceChange,
                                    baselineLabel = baselineLabel,
                                    onSetBaseline = onSetBaseline,
                                    onSyncBaseline = onSyncBaseline,
                                    onClearBaseline = onClearBaseline,
                                    onLayerChange = { onLayersChange(layers.upsert(it)) },
                                    onLayerCommit = onLayersCommit,
                                    oneClickAvailable = histogram != null,
                                    onOneClickChange = onOneClickChange,
                                    onOpenCrop = openCrop,
                                    onRotate = onRotate,
                                    blemishExclusionCount = retouch.blemishExclusions.size,
                                    onClearBlemishExclusions = {
                                        onRetouchChange(
                                            retouch.copy(blemishExclusions = emptyList())
                                        )
                                        onRetouchCommit()
                                    },
                                    onRemoveLayer = {
                                        scope?.let { sc ->
                                            onLayersChange(layers.without(sc))
                                            activeScope = null
                                            onLayersCommit()
                                        }
                                    },
                                    onDraggingChange = { dragging = it }
                                )
                                }
                            }
                        }
                        // 底部渐隐遮罩（UI3.1 §03 `.deck-fade`）：28dp，从透明渐变到 Deck 底色。
                        // ⚠️ 它**没有**任何 pointerInput 修饰符 ⇒ 不参与命中测试，
                        // 滚动手势照旧落到下面的滚动列上（alpha/绘制与命中是两件事）。
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .fillMaxWidth()
                                .height(DECK_FADE_HEIGHT)
                                .background(
                                    Brush.verticalGradient(
                                        listOf(
                                            Color.Transparent,
                                            MaterialTheme.colorScheme.surface
                                        )
                                    )
                                )
                        )
                        }
                    }
                }
            Column(modifier = Modifier.fillMaxSize()) {
                // —— 顶栏 + 读数带（UI3.1 §03）——
                // 顶栏：只降 alpha、不收高度（收高度会改照片 fit，画面跳两下）。
                // v0.7.4（用户审计 P1-1）：onSizeChanged 实测高度 → 照片保留区顶部。
                // ⚠️ UI3.1 §03：照片保留区顶边改成**读数带底边** ⇒ 这里量的是
                // 「顶栏 + 读数带」两块之和（外层 Column 包住两者）。
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .onSizeChanged { photoTopPx = it.height }
                ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .inertUnless(enabled = !dragging)
                        .graphicsLayer { alpha = chromeAlpha }
                ) {
                    EditorTopBar(
                        canUndo = canUndo,
                        canRedo = canRedo,
                        onOpenHistory = { showHistory = true },
                        exporting = exporting,
                        lightChrome = lightChrome,
                        onBack = onBack,
                        onUndo = onUndo,
                        onRedo = onRedo,
                        splitCompare = splitCompare,
                        // 进入分割对比时收起「看原图」：两者都改 display，同时开着会让
                        // 「之前」那张变成整屏（分割线左右看起来一样），用户会以为功能没生效。
                        onToggleSplit = {
                            splitCompare = !splitCompare
                            if (splitCompare) showOriginal = false
                        },
                        onExport = { showExport = true }
                    )
                }
                // 读数带：直方图小卡靠左 + 状态胶囊靠右 + 横拖目标常驻提示，**都在照片上方**。
                val dragTargetLabel = if (retouchTool == "none") activeRegistry.activeSpec()?.label else null
                ReadoutBand(
                    histMini = histMini,
                    onToggleHist = { histMini = !histMini },
                    histogram = histogram,
                    status = status,
                    noteText = bandNoteText,
                    notesShown = notesShown,
                    pickActive = pickActive,
                    dragTargetLabel = dragTargetLabel,
                    dragging = dragging,
                    chromeAlpha = chromeAlpha,
                    lightChrome = lightChrome
                )
                }

                if (landscape) {
                    Row(modifier = Modifier.fillMaxWidth().weight(1f)) {
                        Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        // v0.7.4：直方图改**悬浮小卡**（见顶部 overlay），横屏不再占流式版面。
                            Spacer(Modifier.weight(1f))
                        // ———— Rail 工具栏（五类，图标 + 文字）————
                        // Rail 同 deck 一起进亮档（审计 A-P2-1）：它是悬浮 chrome，
                        // 亮照片上石墨色玻璃同样「压不住」。
                        ChromeSkin(lightChrome) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .inertUnless(enabled = !dragging)
                                .graphicsLayer { alpha = chromeAlpha }
                                .navigationBarsPadding()
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            EditorRail(
                                selected = category,
                                onSelect = {
                                    // 切类目 = 离开裁剪模式（工具语义互斥，恢复 Deck）
                                    if (cropModeNow.value) closeCrop()
                                    // R1：切分类同时退出临时画布工具，避免工具跨分类「隐形卡住」横拖手势
                                    if (retouchTool != "none") onToolChange("none")
                                    category = it
                                },
                                modifier = Modifier.heightIn(min = RAIL_HEIGHT)
                            )
                        }
                        }
                        }
                        // 亮档覆盖面（审计 A-P2-1，v0.7.2）：规范 §H「控制台与顶栏的明暗
                        // **跟随照片**」，deck 是「控制台」本体 —— 侧栏一并进 ChromeSkin。
                        // §12.1 原记录「规范只要求 .tb/.histstrip 两处」引用有误，已更正。
                        ChromeSkin(lightChrome) {
                            Box(
                                modifier = Modifier
                                    .fillMaxHeight()
                                    .width(sidebarWidth)
                                    .background(
                                        MaterialTheme.colorScheme.surface,
                                        RoundedCornerShape(topStart = 20.dp)
                                    )
                            ) {
                                if (sidebarCollapsed) {
                                    // 收起态 56dp：44dp 展开钮 + 竖向提示，照片右侧不再被 400dp 挡住
                                    Column(
                                        modifier = Modifier.fillMaxSize(),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(56.dp)
                                                .clickable(
                                                    interactionSource = null,
                                                    indication = null
                                                ) { sidebarCollapsed = false }
                                                .semantics {
                                                    contentDescription = "展开参数侧栏"
                                                },
                                            contentAlignment = Alignment.Center
                                        ) {
                                            PathIcon(
                                                def = IconDef(listOf(IconPath("M14,6l-6,6 6,6"))),
                                                tint = MaterialTheme.colorScheme.primary,
                                                size = 18.dp
                                            )
                                        }
                                        Text(
                                            "参数",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                } else {
                                    Column(modifier = Modifier.fillMaxSize()) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .height(44.dp)
                                                .clickable(
                                                    interactionSource = null,
                                                    indication = null
                                                ) { sidebarCollapsed = true }
                                                .semantics {
                                                    contentDescription = "收起参数侧栏"
                                                },
                                            contentAlignment = Alignment.CenterEnd
                                        ) {
                                            PathIcon(
                                                def = IconDef(listOf(IconPath("M10,6l6,6-6,6"))),
                                                tint = MaterialTheme.colorScheme.primary,
                                                size = 18.dp,
                                                modifier = Modifier.padding(end = 12.dp)
                                            )
                                        }
                                        Box(modifier = Modifier.weight(1f)) {
                                            // 横屏侧栏恒满高 ⇒ 内容区跟着铺满
                                            deckInner(true)
                                        }
                                    }
                                }
                            }
                        }
                    }
                } else {
                // R1 修复：删除 fillMaxSize 列上的 onSizeChanged 写入（它会把 Spacer 空白算进
                // 底部保留区，与下方把手的「屏底 − 把手顶沿」双源打架）。只保留把手测量单一数据源。
                Column(
                    modifier = Modifier.fillMaxSize()
                ) {
                Spacer(Modifier.weight(1f))
                // ———— Deck 拖拽调高手柄（用户可自由调整 Deck 高度）————
                // 上拖 = Deck 变高（更多参数可见），下拖 = 变矮（更多照片可见）。
                // 拖拽只改 deckHOverride，不触发动画（跟手）。上限见 deckHOverride 的 KDoc。
                // v0.7.7（性能审计 P3-6）：deckScale 是普通 val —— 用 rememberUpdatedState 转活。
                // 手势 key 归 Unit：收起/展开动画每帧改高度不再重启手势
                //（旧 key 下动画每一帧都杀掉进行中的拖动）。
                val deckScaleNow by rememberUpdatedState(deckScale)
                val deckDragHandle = Modifier
                    .fillMaxWidth()
                    // v0.7.3（审计 B2）：触控 20→44dp。
                    // v0.7.5（复测审计 E1）：photoBottomPx 锚把手顶沿 = 屏底 − 把手 y
                    //（旧实测点在 fillMaxSize 列上，把 Spacer 空白也算进保留区，
                    //  fit 崩 + HUD 被顶飞 —— 40c 截图实证）。
                    .onGloballyPositioned { coords ->
                        if (ownerHeightPx > 0) {
                            photoBottomPx =
                                (ownerHeightPx - coords.positionInWindow().y.toInt()).coerceAtLeast(0)
                        }
                    }
                    .height(44.dp)
                    // ⚠️ 拖拽只做「钳位」，**不再**试图在拖到底时切到收起态：
                    // 旧版的收起阈值是 `DECK_HEIGHT_S - 40.dp`（136dp），而 `next` 已被
                    // `coerceIn(160.dp, …)` 钳到 ≥160 ⇒ 该分支**永远进不去**（死代码）。
                    // 收起态现在由「裁剪模式」「捏合放大 >1.5×」两条既有通道负责，
                    // 收起条上也有显式的展开钮 —— 不在这里重新引入一条半死不活的通道。
                    .pointerInput(Unit) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            val current = deckHOverride ?: deckMeasuredH
                            deckHOverride = (current - dragAmount.toDp())
                                .coerceIn(DECK_MIN_HEIGHT, DECK_MAX_HEIGHT * deckScaleNow)
                        }
                    }
                Box(
                    modifier = deckDragHandle
                        // T4 无障碍：拖拽手柄对读屏不可用 —— 给名称 + 一个等价的点击动作
                        //（在默认高度与最大高度间切换，双击/单击由读屏用户决定）。
                        .semantics {
                            contentDescription = "调整参数面板高度，点按可在默认与最大高度间切换"
                        }
                        .clickable(
                            interactionSource = null,
                            indication = null
                        ) {
                            deckHOverride = if (deckHOverride != null) null else DECK_MAX_HEIGHT * deckScale
                        },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(36.dp)
                            .height(4.dp)
                            .clip(Radius.pill)
                            .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.3f))
                    )
                }

                // ———— Deck 控制台（高度可调）————
                //
                // v0.7.3（审计 C2，owner 拍板）：恢复规范的**悬浮卡**形态 —— 左右 10dp 边距、
                // 四角 20dp 圆角（规范 22 不在梯，取 card 档）。高度由拖拽手柄或分类切换决定。
                // 作用域/分组 chips 钉在滚动之外；内容区滚动兜底。
                // ⚠️ 这里是参数的一部分（决定「改谁 / 改什么」），**不**随 chrome 淡出。
                if (deckCollapsed) {
                    // —— 收起态 44dp 单行：展开钮 + 作用域行 + 二级 chips（可原地换组，不必展开）——
                    //
                    // ⚠️ 批次 I 修复：此前收起态**只**渲染 `ParamSubBar`，而它对
                    // 调色 / 细节 / 工具三类返回 `Unit` ⇒ **作用域 chip 在收起态完全消失**。
                    // `ParamPanel.ParamScopeBar` 的 KDoc 把「作用域必须永久留在视野里」
                    // 写成**安全约束**（「用户会在不知道当前作用于谁的情况下拖滑杆」），
                    // 而预览放大 >1.5×（`:882`）与进入裁剪模式（`:860`）都会触发收起态
                    // —— 即「放大看细节时调色，作用域已经看不见了」。
                    // 现在收起态与展开态渲染同一套钉住行，作用域永远在。
                    ChromeSkin(lightChrome) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp)
                                .height(44.dp)
                                .background(MaterialTheme.colorScheme.surface, Radius.card)
                                .clickable(
                                    interactionSource = null,
                                    indication = null
                                ) { deckCollapsed = false },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(44.dp, 44.dp)
                                    .clickable(
                                        interactionSource = null,
                                        indication = null
                                    ) { deckCollapsed = false }
                                    .semantics {
                                        contentDescription = "展开参数面板"
                                    },
                                contentAlignment = Alignment.Center
                            ) {
                                PathIcon(
                                    def = IconDef(listOf(IconPath("M6,14l6,-6 6,6"))),
                                    tint = MaterialTheme.colorScheme.primary,
                                    size = 18.dp
                                )
                            }
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .horizontalScroll(rememberScrollState()),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (category.scopeMode.showsScopeBar) {
                                    ParamScopeBar(
                                        current = scope,
                                        available = objectScopesAvailable,
                                        emptyScopes = emptyScopes,
                                        adjusted = { sc -> layers.isAdjusted(sc) },
                                        onSelect = selectScope
                                    )
                                    Box(
                                        modifier = Modifier
                                            .padding(horizontal = 8.dp)
                                            .width(1.dp)
                                            .height(16.dp)
                                            .background(MaterialTheme.colorScheme.outlineVariant)
                                    )
                                }
                                ParamSubBar(
                                    category = category,
                                    selection = selection,
                                    onSelectionChange = { selection = it },
                                    inline = true
                                )
                            }
                        }
                    }
                } else {
                ChromeSkin(lightChrome) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp)
                        // UI3.1 §06-4：内容自适应 —— `deckHOverride` 为 null 时只给上限
                        // （`heightIn(max = …)`），Deck 高度 = 内容实高；用户显式拖过把手
                        // 才有确定高度。`animateContentSize` 只在**内容本身**变化时（切分类 /
                        // 换分组）做一次空间弹簧，拖滑块期间内容实高恒定 ⇒ 布局静止。
                        .then(
                            if (deckHOverride != null) Modifier.height(deckHOverride!!)
                            else Modifier.heightIn(max = deckMaxH)
                        )
                        .animateContentSize(animationSpec = Motion.springSpatial())
                        .onSizeChanged { deckMeasuredH = with(density) { it.height.toDp() } }
                        .background(
                            MaterialTheme.colorScheme.surface,
                            Radius.card
                        )
                ) {
                    // 用户显式拖过把手 ⇒ 有确定高度，内容区铺满它；否则内容自适应。
                    deckInner(deckHOverride != null)
                }
                }
                }
                // ———— Rail 工具栏（五类，图标 + 文字）————
                ChromeSkin(lightChrome) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .inertUnless(enabled = !dragging)
                        .graphicsLayer { alpha = chromeAlpha }
                        .navigationBarsPadding()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    EditorRail(
                        selected = category,
                        onSelect = {
                            if (cropModeNow.value) closeCrop()
                            if (retouchTool != "none") onToolChange("none")
                            category = it
                        },
                        modifier = Modifier.heightIn(min = RAIL_HEIGHT)
                    )
                }
                }
                }
                }
            }
            // 必须在 chrome 之后声明（z 轴更高），否则会被 Deck 盖住。
            Box(modifier = Modifier.fillMaxSize()) {
                // 直方图小卡与三条提示胶囊已改挂**读数带**（UI3.1 §03）—— 它们不再压在照片上，
                // 所以这里不再有「浮在照片上沿的直方图卡」与 `PreviewNotes`。
                if (previewZoom > 1.01f) {
                    val tint = rememberGlassTint(opaque = true)
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            // ⚠️ 去掉 `statusBarsPadding()`：`photoTopPx` 实测的已经是
                            // 「状态栏 + 顶栏 + 读数带」的总高，再叠一次会把复位胶囊顶到照片里。
                            .padding(top = with(density) { photoTopPx.toDp() } + 8.dp, end = 12.dp)
                            .clip(Radius.pill)
                            .clickable(
                                interactionSource = null,
                                indication = null
                            ) {
                                previewZoom = 1f
                                previewPan = Offset.Zero
                            }
                            .glassSurface(tint, Radius.pill)
                            // v0.7.3（审计 B7）：触控 ≥44dp
                            .heightIn(min = 44.dp)
                            .padding(horizontal = Spacing.m, vertical = Spacing.s),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "已放大 ${(previewZoom * 100).roundToInt()}% · 复位",
                            style = MaterialTheme.typography.labelSmall,
                            color = tint.content
                        )
                    }
                }

                // 中央 HUD：拖动时随读数更新浮现；松手**停 800ms 再 300ms 淡出**
                // （规范 `.bighud` 口径：读数要让人读完，不是闪一下就跑）。
                // 数据来自 LocalHudReporter；位置固定在 Deck 上方、照片下三分之一。
                //
                // v0.7.2 对齐规范三处（§03 `.bighud`）：
                // ① 进场带 `translateY(14px) scale(.94)` 上浮，不再只有纯 fadeIn；
                // ② 退场的裸 `tween(300)` 补上 `Motion.durationFor`（系统关动画时必须坍缩，
                //    硬约定见 Motion.kt：「漏写就会出现系统关了动画、App 还在动」）；
                // ③ 读数双色 = **墨白数值 + 琥珀单位**（`.pv{color:var(--ink)} .pv em{color:var(--amber)}`）：
                //    整串琥珀违反「琥珀只出现在四处」纪律，且 46sp 的大字琥珀压在照片上偏脏。
                //    尾部非数字段（% / ° / K…）单独 17sp 琥珀 —— 与规范的 `<em>` 结构同构。
                // 保留胶囊底（规范没有）：HUD 直接压在照片上，无底白字在亮部照片上会读不清，
                // 这条作为有意取舍记录（对应审计 A-P3-1 的「二选一」）。
                AnimatedVisibility(
                    visible = hudShown,
                    enter = fadeIn(tween(Motion.durationFor(Motion.fast), easing = Motion.easingOut)) +
                        slideInVertically(
                            animationSpec = tween(Motion.durationFor(Motion.base), easing = Motion.easingOut),
                            initialOffsetY = { full -> (full * 0.14f).roundToInt() }
                        ) +
                        scaleIn(
                            initialScale = 0.94f,
                            animationSpec = tween(Motion.durationFor(Motion.base), easing = Motion.easingOut)
                        ),
                    exit = fadeOut(tween(Motion.durationFor(300), easing = Motion.easingOut)),
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        // v0.7.4：实测底部 chrome（含收起态/拖高），读数不再压到 Deck 上沿
                        .padding(bottom = with(density) { photoBottomPx.toDp() } + 18.dp)
                ) {
                    hud?.let { (name, value) ->
                        Column(
                            modifier = Modifier
                                .clip(Radius.pill)
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))
                                .padding(horizontal = 24.dp, vertical = 12.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Text(
                                text = name,
                                style = MaterialTheme.typography.labelMedium.copy(
                                    // 规范 `.pn` letter-spacing .1em（13sp × 0.1 ≈ 1.3sp）
                                    letterSpacing = 1.3.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            val hudParts = HUD_VALUE_SPLIT.matchEntire(value)
                            if (hudParts != null) {
                                val (num, unit) = hudParts.destructured
                                Row(verticalAlignment = Alignment.Bottom) {
                                    Text(
                                        text = num,
                                        // 规范 `.bighud .pv{font-size:46px;font-weight:300;line-height:1.15}`
                                        // ⇒ 46sp / **Light(300)**、数值墨白。`tnum` 保持数值等宽。
                                        style = TextStyle(
                                            fontFamily = FontFamily.Monospace,
                                            fontWeight = FontWeight.Light,
                                            fontSize = 46.sp,
                                            lineHeight = 53.sp,
                                            fontFeatureSettings = "tnum"
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    if (unit.isNotEmpty()) {
                                        Text(
                                            text = unit,
                                            style = TextStyle(
                                                fontFamily = FontFamily.Monospace,
                                                fontWeight = FontWeight.Light,
                                                fontSize = 17.sp,
                                                fontFeatureSettings = "tnum"
                                            ),
                                            color = MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.padding(start = 6.dp, bottom = 8.dp)
                                        )
                                    }
                                }
                            } else {
                                Text(
                                    text = value,
                                    style = TextStyle(
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Light,
                                        fontSize = 46.sp,
                                        lineHeight = 53.sp,
                                        fontFeatureSettings = "tnum"
                                    ),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
                // 自动蒙版 / 液化 / 拾取三条提示胶囊已改挂**读数带右侧**（UI3.1 §03），
                // 不再有压在照片下沿的 `PreviewNotes`。
            }
        }
    }

    if (showExport) {
        ExportSheet(
            exportFormat = exportFormat,
            onExportFormatChange = onExportFormatChange,
            exporting = exporting,
            status = status,
            onExport = onExport,
            onCancelExport = onCancelExport,
            onDismiss = { showExport = false },
            jpegQuality = jpegQuality,
            exportLongEdge = exportLongEdge,
            onExportLongEdgeChange = onExportLongEdgeChange
        )
    }

    // ———— 4. 导出回执（`UI3.0.html` §I）————
    //
    // 规范：已导出 / 成片已保存到系统相册 / 格式·质量 / 尺寸 / 预设 / 分享 · 完成。
    // 声明在 `showExport` **之后** = z 轴最高：导出面板关掉的那一刻回执必须已经在那儿，
    // 否则用户会经历「面板消失 → 一秒后才有东西出现」的空窗。
    //
    // 只依赖 `exportReceipt != null`：上面 `MainActivity` 已排除「openOutputStream 返回 null」
    // 与「IS_PENDING 清不掉」两条静默失败（否则相册里会有 0 字节图、界面还报成功）。
    // T2：弹层打开时系统返回**先关弹层**而不是退出编辑器。预测性返回手势下
    // 没有 BackHandler 的弹层等于「一按返回 App 没了」—— 导出单与历史面板都一样。
    // ⚠️ 导出进行中返回**不关面板**（审计 B-9）：BackHandler 走的这条路不经过
    // `onDismissRequest` 的 exporting 门，原版一按返回就把进度与「取消导出」一起藏掉，
    // 导出还在后台跑，用户只能干等。
    BackHandler(enabled = showExport && !exporting) { showExport = false }
    BackHandler(enabled = showHistory) { showHistory = false }
    // 拾取模式有自己的出口（准星按钮）：系统返回先退出拾取，而不是整个编辑器
    // （审计 B-8 —— 原版拾取中按返回直接退掉会话，正在选的对象与未保存的调整一起丢失）。
    BackHandler(enabled = pickActive) {
        pickActive = false
        pickNote = ""
    }

    // ———— 5. 历史丝带（`UI3.0.html` §09 顶栏「历史」）————
    //
    // 只显示「第 N 步」，**不给每一步起名字**：那需要给 `EditHistory.push()` 加标签，
    // 而它有 6 个调用点（参数 / 精修 / 图层 / 预设 / 自动 / 相机批量），改签名会扩散到
    // 所有编辑入口。位置本身就有信息量 —— 用户要的是「回到刚才那一步」，不是那步的名字。
    //
    // 列表用 `heightIn(max) + verticalScroll`：连续拖滑块几十次就有几十步，
    // 不设上限会把卡片撑出屏幕（而 `Dialog` 式的固定高度又会浪费短历史的空间）。
    if (showHistory) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                .clickable(interactionSource = null, indication = null) { showHistory = false },
            contentAlignment = Alignment.Center
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.page)
                    .clip(RoundedCornerShape(28.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    // 吃掉卡片内的点击，否则点列表空白处会穿透到底下遮罩、把面板关掉。
                    .clickable(interactionSource = null, indication = null) { }
                    .padding(Spacing.m),
                verticalArrangement = Arrangement.spacedBy(Spacing.xs)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "历史",
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    // v0.7.3（审计 C4）：撤销/重做迁入 —— 顶栏 8 枚 48dp 在 392dp 屏放不下；
                    // 这里是栈语义的家，两枚 48dp 与丝带构成同一问题的同一处答案。
                    Row(horizontalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                        IconAction(
                            def = AppIcons.Undo, label = "撤销",
                            enabled = canUndo, onClick = onUndo
                        )
                        IconAction(
                            def = AppIcons.Redo, label = "重做",
                            enabled = canRedo, onClick = onRedo
                        )
                        IconAction(
                            def = AppIcons.Rotate, label = "旋转 90°",
                            onClick = onRotate
                        )
                        // v0.8.0 裁剪与旋转同住编辑动作行（v0.7.4 拍板：顶栏容量有限，
                        // 历史头部本就是撤销/重做/旋转的家；顶栏不再回到 8 元素）。
                        IconAction(
                            def = AppIcons.Crop, label = "裁剪",
                            onClick = { openCrop(); showHistory = false }
                        )
                    }
                }
                Text(
                    "共 ${historyDepth + 1} 个状态 · 当前第 $historyStep 步",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                // 「重置」的归宿：顶栏那个按钮移走后，功能由列表里的**「起始（未编辑）」**承担。
                // 比原来的 `history.reset()` 更好 —— `reset()` 会清空整个栈（不可撤销），
                // 而「跳到起始」只是往回走，用户随时可以再跳回来。
                Text(
                    "点任意一步跳回；「起始」即重置全部参数",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(Spacing.s))
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    // 从「起始」到最远的一步，全程可见 —— 包括重做方向的那些：
                    // 撤销掉三步之后，那三步仍在 `depth` 里，用户能一键跳回去。
                    for (i in 0..historyDepth) {
                        val isCurrent = i == historyStep
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                // v0.7.3（审计 B8）：行触控 ≥44dp
                                .heightIn(min = 44.dp)
                                .clip(Radius.chip)
                                .background(
                                    if (isCurrent) MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha)
                                    else Color.Transparent
                                )
                                .clickable(interactionSource = null, indication = null) {
                                    onSeekHistory(i)
                                    showHistory = false
                                }
                                .padding(horizontal = Spacing.m, vertical = Spacing.s),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                if (i == 0) "起始（未编辑）" else "第 $i 步",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isCurrent) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.onSurface
                            )
                            Spacer(Modifier.weight(1f))
                            if (isCurrent) {
                                Text(
                                    "当前",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                    }
                }
                // U6：`onReset` 重新接线。顶栏按钮移走后它一直悬空（实现体零调用点），
                // 与「起始（未编辑）」**不等价** —— 后者只跳栈，不清运行时的画笔蒙版 /
                // 瑕疵描迹 / 预设选中态。两个入口并存：想反悔用列表跳步，想彻底重来用这里。
                TextButton(
                    onClick = {
                        onReset()
                        showHistory = false
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text("重置全部（参数 + 蒙版 + 图层）")
                }
            }
        }
    }

    if (exportReceipt != null) {
        val ctx = LocalContext.current
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.55f))
                // 点遮罩即关闭：这是一个「确认型」弹层，不是必须二选一的操作。
                .clickable(interactionSource = null, indication = null) { onDismissExportReceipt() },
            contentAlignment = Alignment.BottomCenter
        ) {
            // v0.7.2 对齐规范 §I（审计 A-P3-9）：radius 24（shell 档）、行间 1px 分隔、
            // 数值行改墨白（.rv 是 ink，不再是灰的 onSurfaceVariant）、
            // 「分享」改中性描边次级样式（琥珀只给「完成」主操作）。
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(Spacing.page)
                    .clip(Radius.shell)
                    .background(MaterialTheme.colorScheme.surface)
                    .clickable(interactionSource = null, indication = null) { /* 吃掉点击，别穿透到底下遮罩 */ }
                    .padding(Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.s)
            ) {
                Text(
                    "已导出",
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                ReceiptRow("成片已保存到系统相册")
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                // ⚠️ PNG 没有「质量」这回事（无损）—— 旧版在这里照样报 `PNG · 92`，
                // 用户会以为「质量 92」对 PNG 生效（任务 B-9）。
                ReceiptRow(
                    if (exportFormat == ExportFormat.PNG) "格式　PNG（无损）"
                    else "格式 / 质量　${exportFormat.name} · $jpegQuality"
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                // 导出的是**全分辨率**，所以要报原图尺寸而不是预览尺寸 ——
                // 报预览尺寸会让用户以为「导出变小了」。
                ReceiptRow(
                    "尺寸　" + (exportedDims?.let { "${it.first} × ${it.second}" }
                        ?: "${original.width} × ${original.height}")
                )
                if (activePresetId != "none") {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    ReceiptRow(
                        // 预设行显示**名字**而不是裸 id（审计 B-11）：自定义预设的 id 是
                        // 「custom:<uuid 片段>」，直接显示对用户是乱码；查不到才回退 id。
                        "预设　" + presetReceiptName()
                    )
                }
                Spacer(Modifier.height(Spacing.s))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                ) {
                    // 分享：直接交给系统 chooser。`EXTRA_STREAM` + 读权限是 MediaStore uri
                    // 能被其它 App 打开的两个必要条件，缺一个对方就拿到「无法访问」。
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Radius.pill)
                            .border(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant,
                                Radius.pill
                            )
                            .clickable(
                                interactionSource = null,
                                indication = null
                            ) {
                                val send = Intent(Intent.ACTION_SEND).apply {
                                    type = "image/*"
                                    putExtra(Intent.EXTRA_STREAM, exportReceipt)
                                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                }
                                ctx.startActivity(Intent.createChooser(send, "分享成片"))
                                onDismissExportReceipt()
                            }
                            .padding(vertical = Spacing.m),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "分享",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(Radius.pill)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable(interactionSource = null, indication = null) { onDismissExportReceipt() }
                            .padding(vertical = Spacing.m),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "完成",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                    }
                }
            }
        }
    }
}

// ———————————————————————————————————————————————————————————————
// 顶栏
// ———————————————————————————————————————————————————————————————

/**
 * 给 chrome 组件套皮肤（UI 3.0 §H 自适应亮档）。
 *
 * 深色路径**原样输出内容**：零包裹、零开销、零回归 —— 只有照片偏亮时才多一层覆盖。
 *
 * 之所以做成「每个组件各自包一层」而不是包住整条 chrome 列：后者要动一个几百行 `Column`
 * 的收尾括号，而那是本项目最容易错的地方（括号闸门能过、缩进也对，但语义范围可能错位）。
 *
 * ⚠️ 两个必须同时下发的值：
 * 1. `LocalContentColor` —— 它**只有 `Surface` 会 provide**，嵌套 `MaterialTheme` 不下发。
 *    漏了它，纸色底上会继承深色主题的 contentColor ⇒ 浅底浅字、**文字消失**
 *    （编辑页在 v0.4.2 栽过同款，见 `ENGINEERING_NOTES` §2.5）。
 * 2. `LocalDarkTheme = false` —— 玻璃材质的 tint 由它决定，漏了会得到「纸色底 + 深色玻璃」。
 */
@Composable
private fun ChromeSkin(light: Boolean, content: @Composable () -> Unit) {
    // UI 优化批次：明暗 chrome 不再硬切——关键色逐项 animateColorAsState 插值，
    // 拖曝光跨过亮度阈值时顶栏/Deck/Rail 平滑过渡而不是整套跳变。
    val target = if (light) PaperChromeColors else WorkspaceChromeColors
    val spec = ChromeColorTween
    val primary by animateColorAsState(target.primary, spec, label = "chromePrimary")
    val onSurface by animateColorAsState(target.onSurface, spec, label = "chromeOnSurface")
    val surface by animateColorAsState(target.surface, spec, label = "chromeSurface")
    val surfaceVariant by animateColorAsState(target.surfaceVariant, spec, label = "chromeSurfaceVariant")
    val onSurfaceVariant by animateColorAsState(target.onSurfaceVariant, spec, label = "chromeOnSurfaceVariant")
    val outline by animateColorAsState(target.outline, spec, label = "chromeOutline")
    val outlineVariant by animateColorAsState(target.outlineVariant, spec, label = "chromeOutlineVariant")
    val background by animateColorAsState(target.background, spec, label = "chromeBackground")
    val scheme = target.copy(
        primary = primary, onSurface = onSurface, surface = surface,
        surfaceVariant = surfaceVariant, onSurfaceVariant = onSurfaceVariant,
        outline = outline, outlineVariant = outlineVariant, background = background
    )
    CompositionLocalProvider(
        LocalDarkTheme provides !light,
        LocalContentColor provides onSurface
    ) {
        MaterialTheme(colorScheme = scheme) { content() }
    }
}

/** chrome 明暗插值的动画规格（模块级常量：重组时不重复创建）。 */
private val ChromeColorTween = tween<Color>(durationMillis = 280)

/**
 * 顶栏：`← 编辑 … 撤销 重做 重置 对比 导出`（玻璃胶囊，悬浮于全屏画布上）。
 *
 * 图标 + 34dp 热区的次级动作（[IconAction]）承担撤销/重做/重置/对比——图标比文字
 * 少占一半宽度；「对比」是双态（长按照片也可以临时看原图）。
 * 「导出」是唯一强调色元素（[ExportPill]）。
 */
@Composable
private fun EditorTopBar(
    // 批次 I：原有两个形参 `showOriginal` / `onRotate` **传了但函数体内从未使用**
    // （`onRotate` 的真实入口在历史面板头部，`showOriginal` 已由「按住看原图」承担）——
    // 留着只会让人以为顶栏还挂着这两个动作。已删除，调用点同步。
    canUndo: Boolean,
    canRedo: Boolean,
    onOpenHistory: () -> Unit,
    exporting: Boolean,
    lightChrome: Boolean,
    onBack: () -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    splitCompare: Boolean,
    onToggleSplit: () -> Unit,
    onExport: () -> Unit
) {
    ChromeSkin(lightChrome) {
        val tint = rememberGlassTint()
        Box(modifier = Modifier.fillMaxWidth()) {
            Box(
                modifier = Modifier
                    .statusBarsPadding()
                    .padding(horizontal = 10.dp, vertical = 8.dp)
                    .glassSurface(tint, Radius.pill)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(TOP_BAR_HEIGHT)
                        .padding(horizontal = Spacing.s),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconAction(def = AppIcons.Back, label = "返回", onClick = onBack)
                    // ⚠️ 这里**不再有「编辑」标题文字**：顶栏元素已经到 7 个，而标题是唯一
                    // 占宽的长文字（约 40dp）。编辑器是全 App 唯一的编辑界面，照片 + 工具栏
                    // 本身已经说明「你在哪」—— 省下的宽度留给操作本身。
                    Spacer(Modifier.weight(1f))
                    // v0.7.4（用户审计 P2-3）：撤销/重做**回归顶栏** —— LR/Snapseed 用户
                    // 改坏了第一反应是找撤销，不该埋进历史面板。旋转迁入历史面板头部
                    // （历史头部本就有撤销/重做一对，凑成编辑动作行）。
                    IconAction(def = AppIcons.Undo, label = "撤销", enabled = canUndo, onClick = onUndo)
                    IconAction(def = AppIcons.Redo, label = "重做", enabled = canRedo, onClick = onRedo)
                    IconAction(def = AppIcons.History, label = "历史", onClick = onOpenHistory)
                    // 「重置」已从顶栏移走（移到历史面板底部）：全局重置是低频且破坏性的动作，
                    // 不该和撤销/重做挤在一起；而它本质上是「跳到第 0 步」，归到历史里更自洽。
                    // v0.7.5 复测：移除「对比原图」顶栏按钮 —— 按住照片即可看原图
                    //（按压语义内建于 previewGestures），按钮是冗余的第二入口；
                    // 顶栏 8 元素曾把导出 pill 挤成竖排（复测截图 23b 实证）。
                    // 分割对比（UI 3.0 §09 顶栏入口之一）。`AppIcons.Split` 此前是**声明未使用**
                    // 的悬空图标，正是为这个入口准备的 —— 接上之后它才有意义。
                    IconAction(
                        def = AppIcons.Split,
                        label = "分割对比",
                        selected = splitCompare,
                        onClick = onToggleSplit
                    )
                    // 批次 D：原顶栏 wand（自动增强）与 AI 精修页「一键精修」合并，
                    // 顶栏不再留第二个「自动」入口。
                    // v0.7.4：旋转迁入历史面板头部（顶栏容量有限，历史头部本就是
                    // 编辑动作行：撤销/重做/旋转）。
                    Spacer(Modifier.width(Spacing.s))
                    ExportPill(
                        enabled = !exporting,
                        exporting = exporting,
                        onClick = onExport,
                        // weight(1f, fill=false)：剩余空间全给 pill 作 max 约束，
                        // 但 pill 尺寸仍由内容决定 —— 无论前面挤不挤，pill 永不被压到竖排
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
        }
    }
}

/**
 * 顶栏图标动作：34dp 热区 + 20dp 图标；不做按下缩放 ⇒ indication / interactionSource
 * 一并传 null（全 App 统一口径）。禁用态与选中态只动颜色。
 */
@Composable
private fun IconAction(
    def: IconDef,
    label: String,
    enabled: Boolean = true,
    selected: Boolean = false,
    onClick: () -> Unit
) {
    val tint = when {
        selected -> MaterialTheme.colorScheme.primary
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(
        modifier = Modifier
            // v0.7.5 复测修订：44→40→**44dp**（顶栏去掉对比按钮后 6 枚 ×44+导出
            // pill = 364 ≤ 391 放得下；40dp 触控偏小是用户复测反馈的可量化问题）
            .size(44.dp)
            .clip(Radius.chip)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            // ⚠️ `label` 从 v0.4 起就一直传进来了，但**从来没有被使用过** ——
            // 顶栏那 6 个图标对读屏是无声的（`PathIcon` 只画路径，不带任何语义）。
            // 图标化程度越高，这一行越是必需品：这是这些按钮对无障碍**唯一**的名称来源。
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center
    ) {
        PathIcon(def = def, tint = tint, size = 20.dp)
    }
}

/**
 * 「导出」——顶栏的主操作：琥珀软底胶囊（primary 16% 底 + 45% 描边 + primary 文字）。
 * 全屏里唯一填充色块，主次一眼可辨。「导出中」变禁用 + 文案变化（进度在 Sheet 里）。
 */
@Composable
private fun ExportPill(
    enabled: Boolean,
    exporting: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            // v0.7.3（审计 B5）：主操作热区 34→44dp（顶栏 Row 48dp 内可容）
            .height(44.dp)
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .alpha(if (enabled) 1f else 0.4f)
            .background(
                // 规范 `--amber-soft: rgba(255,180,84,.14)` ⇒ 14%
                MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha),
                Radius.pill
            )
            .border(
                1.dp,
                MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                Radius.pill
            )
            .padding(horizontal = Spacing.s),
        contentAlignment = Alignment.Center
    ) {
        // v0.7.5 复测：maxLines/softWrap 参数防不了 **布局挤压**（Row 放不下时把
        // pill 压到 25dp，文本仍被逐字竖排 —— 复测截图 23b 实证）。结构级修复：
        // Text 显式宽度 + 居中，任何挤压下都保持单行水平形态。
        Text(
            text = if (exporting) "导出中" else "导出",
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            color = MaterialTheme.colorScheme.primary,
            maxLines = 1,
            softWrap = false,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            modifier = Modifier.widthIn(min = 52.dp)
        )
    }
}

// ———————————————————————————————————————————————————————————————
// 直方图条
// ———————————————————————————————————————————————————————————————

/** 三通道用色已入库降饱和（见 theme/HistogramR/G/B），不再硬编码高饱和色。 */
private val HIST_R = HistogramR
private val HIST_G = HistogramG
private val HIST_B = HistogramB

/** 回执数值行（规范 §I：标签墨白 13sp）。 */
@Composable
private fun ReceiptRow(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurface
    )
}

/**
 * 分割对比两端的角标胶囊（规范 §09「修后 / 原图」）。
 * 11sp 白字 + 半透明黑底：它标在照片上，白线/白柄同款「靠画面自身对比被看见」的口径。
 */
@Composable
private fun SplitTag(text: String, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .padding(8.dp)
            .clip(Radius.pill)
            .background(Color.Black.copy(alpha = 0.45f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White
        )
    }
}

// ———————————————————————————————————————————————————————————————
// 通用 Modifier
// ———————————————————————————————————————————————————————————————

/**
 * 「隐身即不可点」：`enabled` 为 `false` 时把整棵子树变成**哑的** —— 不再接收任何指针事件。
 *
 * alpha 只作用于绘制，命中测试照旧——一张 alpha=0 的「重置」照样点得中。
 * 在父节点 Initial 趟消费全部变更，子节点（含将来的任何形态）都收不到事件；
 * 且它必须排在 padding 之前，否则只盖得住内边距以内的部分。
 */
private fun Modifier.inertUnless(enabled: Boolean): Modifier = pointerInput(enabled) {
    if (enabled) return@pointerInput
    awaitPointerEventScope {
        while (true) {
            awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
        }
    }
}

// ———————————————————————————————————————————————————————————————
// 预览区手势
// ———————————————————————————————————————————————————————————————

/**
 * 按 [ContentScale.Fit] 反算图片在给定空间内的**实际绘制矩形**（两个调用点共用）：
 * 1. 照片层定尺；2. 手势落点换算。internal 供 JVM 单测（FitContentRectTest）。
 */
internal fun fitContentRect(box: IntSize, image: IntSize): Rect {
    if (box.width <= 0 || box.height <= 0 || image.width <= 0 || image.height <= 0) return Rect.Zero
    val scale = minOf(
        box.width.toFloat() / image.width,
        box.height.toFloat() / image.height
    )
    val w = image.width * scale
    val h = image.height * scale
    val left = (box.width - w) / 2f
    val top = (box.height - h) / 2f
    return Rect(left, top, left + w, top + h)
}

/**
 * 预览区的指针交互（单协程状态机，UI 3.0 与 v2.1 同一实现）。
 *
 * | 手势 | 查看模式 | 画笔 | 祛瑕 |
 * |---|---|---|---|
 * | 双指捏合/拖动 | 缩放+平移 | 缩放+平移 | 缩放+平移 |
 * | 单指拖动（已放大） | 平移 | **涂抹**（挪图交给双指） | 平移 |
 * | 单指按住 | 看原图 | 涂抹 | — |
 * | 双击 | 2.5x ↔ 1x（点击处为锚） | — | 落祛瑕点 |
 *
 * ⚠️ pointerInput 的 key 带 boxPx/contentSize（首帧零尺寸），**绝不**带 zoom/pan
 * （平移中每帧变 ⇒ 协程重启 ⇒ 平移断掉）——它们经 readZoom/readPan 读活值。
 * key 里的 `onPick != null` 同理：拾取回调是普通 lambda 参数，若拾取可用性
 * 翻转而 key 不变，重启时机不存在的闭包会一直捕获旧值（null 或旧 handler）。
 */
private fun Modifier.previewGestures(
    retouchTool: String,
    boxPx: IntSize,
    contentSize: IntSize,
    readZoom: () -> Float,
    readPan: () -> Offset,
    onTransform: (zoomFactor: Float, panDelta: Offset) -> Unit,
    onDoubleTapToggle: (Offset) -> Unit,
    pickMode: Boolean = false,
    onPick: ((Offset) -> Unit)? = null,
    onParamAdjust: ((Float) -> Unit)? = null,
    onParamNoTarget: () -> Unit = {},
    onParamDragStart: () -> Unit = {},
    onParamDragEnd: () -> Unit = {},
    onBrushStroke: (Float, Float) -> Unit,
    onInpaintStroke: (Float, Float) -> Unit,
    onBlemishEraseStroke: (Float, Float) -> Unit = { _, _ -> },
    onToolGestureStart: () -> Unit = {},
    onToolGestureEnd: () -> Unit = {},
    onPressChanged: (Boolean) -> Unit
): Modifier = pointerInput(retouchTool, boxPx, contentSize, pickMode, onParamAdjust != null, onPick != null) {
    val slopPx = 8.dp.toPx()
    var lastTapUp = 0L
    awaitEachGesture {
        val first = awaitFirstDown(requireUnconsumed = false)
        first.consume()
        var toolActive = retouchTool != "none"
        if (toolActive) onToolGestureStart()
        var noTargetNotified = false
        var mode = 0
        var dragged = false
        var paramDragging = false
        var comparing = false
        // 「看原图」对比：按下即进入（v2.1 已验收行为）；横拖调参在首次位移时取消它。
        // 拾取模式期间对比让位（单击 = 命中测试）。
        // ⚠️ 规范写的是「按住 350ms 才进入」—— 那需要 AwaitPointerEventScope 的事件等待
        // 重构（PointerInputScope 不是 CoroutineScope，不能 launch 子任务做计时器），
        // 先按 v2.1 即时口径保正确性，350ms 手感列真机调优项（UI3.0 §05 微调候选）。
        if (retouchTool == "none" && !pickMode) {
            comparing = true
            onPressChanged(true)
        }
        try {
            while (true) {
                val event = awaitPointerEvent()
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    if (comparing) {
                        comparing = false
                        onPressChanged(false)
                    }
                    if (paramDragging) {
                        paramDragging = false
                        onParamDragEnd()
                    }
                    mode = 2
                    // ⚠️ 多指手势必须标记为「拖过」（审计 B-2）：原版只有这里的 zoom/pan
                    // 更新，`dragged` 保持 false ⇒ 每次捏合结束都会落进下面的 tap 判定 ——
                    // 瑕疵工具捏一下会在捏合原点盖一个祛瑕点、拾取模式捏一下会误触发一次
                    // 命中测试、280ms 内两次捏合（或点+捏）还会引爆双击缩放跳档。
                    dragged = true
                    val zf = event.calculateZoom()
                    val pd = event.calculatePan()
                    if (zf != 1f || pd != Offset.Zero) {
                        onTransform(zf, pd)
                        event.changes.forEach { it.consume() }
                    }
                } else {
                    val c = pressed[0]
                    val delta = c.positionChange()
                    if (delta != Offset.Zero) {
                        if (mode == 2) {
                            // 双指抬到单指：继续平移（随时可再落回双指）
                            onTransform(1f, delta)
                            c.consume()
                        } else if (retouchTool == "skin") {
                            // clampToContent：手指划出画面不断笔（旧 detectDragGestures 的语义）
                            pointToContentNorm(
                                c.position, boxPx, contentSize, readZoom(), readPan(),
                                clampToContent = true
                            )?.let { onBrushStroke(it.first, it.second) }
                            dragged = true
                            c.consume()
                        } else if (retouchTool == "blemish" || retouchTool == "blemishErase") {
                            // R1：祛瑕与祛痘擦回支持按住连续涂抹（节流在回调里按距离判重）
                            pointToContentNorm(
                                c.position, boxPx, contentSize, readZoom(), readPan(),
                                clampToContent = true
                            )?.let { (nx, ny) ->
                                if (retouchTool == "blemish") onInpaintStroke(nx, ny) else onBlemishEraseStroke(nx, ny)
                            }
                            dragged = true
                            c.consume()
                        } else if (readZoom() > 1f) {
                            onTransform(1f, delta)
                            dragged = true
                            c.consume()
                        } else if (!pickMode && onParamAdjust != null &&
                            abs(delta.x) >= abs(delta.y)
                        ) {
                            // —— 双通道：横拖调参（位移方向锁定一次即成立，竖拖不触发）——
                            // 首次位移会先取消刚进入的「看原图」对比（按下即看的既有口径）
                            if (comparing) {
                                comparing = false
                                onPressChanged(false)
                            }
                            if (!paramDragging) {
                                paramDragging = true
                                onParamDragStart()
                            }
                            onParamAdjust(delta.x)
                            dragged = true
                            c.consume()
                        } else {
                            if (comparing) {
                                comparing = false
                                onPressChanged(false)
                            }
                            if ((c.position - first.position).getDistance() > slopPx) {
                                if (!noTargetNotified && retouchTool == "none" && !pickMode &&
                                    onParamAdjust == null && abs(delta.x) > abs(delta.y) * 2
                                ) {
                                    noTargetNotified = true
                                    onParamNoTarget()
                                }
                                dragged = true
                            }
                        }
                    }
                    mode = if (mode == 2) 2 else 1
                }
            }
        } finally {
            if (comparing) {
                comparing = false
                onPressChanged(false)
            }
            if (paramDragging) onParamDragEnd()
        }
        // 结束本次工具笔迹，把「落笔前快照」记入工具内独立撤销栈
        if (toolActive) {
            onToolGestureEnd()
            toolActive = false
        }
        // —— 抬指判定：没拖过、没进过多指 ⇒ 是一次 tap ——
        if (!dragged && !paramDragging) {
            // 单击落点同样要成一笔可撤销记录
            val tapTool = retouchTool == "blemish" || retouchTool == "blemishErase"
            if (tapTool) onToolGestureStart()
            if (retouchTool == "blemish") {
                pointToContentNorm(first.position, boxPx, contentSize, readZoom(), readPan())
                    ?.let { onInpaintStroke(it.first, it.second) }
            } else if (retouchTool == "blemishErase") {
                pointToContentNorm(first.position, boxPx, contentSize, readZoom(), readPan())
                    ?.let { onBlemishEraseStroke(it.first, it.second) }
            } else if (retouchTool == "none") {
                if (pickMode) {
                    // 拾取模式：单击即命中测试（双击缩放在此期间让位）
                    onPick?.invoke(first.position)
                } else {
                    val now = System.currentTimeMillis()
                    if (now - lastTapUp < DOUBLE_TAP_MS) {
                        onDoubleTapToggle(first.position)
                        lastTapUp = 0L
                    } else {
                        lastTapUp = now
                    }
                }
            }
            if (tapTool) onToolGestureEnd()
        } else {
            lastTapUp = 0L
        }
    }
}

/**
 * 平移钳位：图片不许脱出预览框（internal 供 JVM 单测 PreviewZoomTest）。
 */
internal fun clampPreviewPan(pan: Offset, boxW: Float, boxH: Float, dispW: Float, dispH: Float): Offset {
    val mx = maxOf(0f, (dispW - boxW) / 2f)
    val my = maxOf(0f, (dispH - boxH) / 2f)
    return Offset(pan.x.coerceIn(-mx, mx), pan.y.coerceIn(-my, my))
}

/**
 * 预览框内指针坐标 → 照片内容的 [0..1] 归一化坐标（缩放 / 平移感知）。
 * 祛瑕：越界返回 null（不落点）；画笔（clampToContent=true）：越界 clamp 不断笔。
 * internal 供 JVM 单测 PreviewZoomTest。
 */
internal fun pointToContentNorm(
    pos: Offset,
    boxPx: IntSize,
    contentSize: IntSize,
    zoom: Float,
    pan: Offset,
    clampToContent: Boolean = false
): Pair<Float, Float>? {
    val fit = fitContentRect(boxPx, contentSize)
    if (fit.width <= 0f || fit.height <= 0f) return null
    val dispW = fit.width * zoom
    val dispH = fit.height * zoom
    val left = boxPx.width / 2f - dispW / 2f + pan.x
    val top = boxPx.height / 2f - dispH / 2f + pan.y
    val nx = (pos.x - left) / dispW
    val ny = (pos.y - top) / dispH
    if (clampToContent) return nx.coerceIn(0f, 1f) to ny.coerceIn(0f, 1f)
    if (nx < 0f || nx > 1f || ny < 0f || ny > 1f) return null
    return nx to ny
}

/**
 * 双击切换缩放档时的平移换算：点住的照片内容在切换前后不动。
 * internal 供 JVM 单测 PreviewZoomTest。
 */
internal fun panAnchorAtPoint(
    tap: Offset,
    boxW: Float,
    boxH: Float,
    fitW: Float,
    fitH: Float,
    oldZoom: Float,
    oldPan: Offset,
    newZoom: Float
): Offset {
    val dispW = fitW * oldZoom
    val dispH = fitH * oldZoom
    val left = boxW / 2f - dispW / 2f + oldPan.x
    val top = boxH / 2f - dispH / 2f + oldPan.y
    val cx = if (dispW > 0f) (tap.x - left) / dispW else 0.5f
    val cy = if (dispH > 0f) (tap.y - top) / dispH else 0.5f
    val ndW = fitW * newZoom
    val ndH = fitH * newZoom
    val nLeft = tap.x - cx * ndW
    val nTop = tap.y - cy * ndH
    return Offset(nLeft - (boxW / 2f - ndW / 2f), nTop - (boxH / 2f - ndH / 2f))
}

// ———————————————————————————————————————————————————————————————
// 读数带（UI3.1 §03）
// ———————————————————————————————————————————————————————————————

/**
 * 读数带：顶栏正下方固定 [READOUT_BAND_HEIGHT] 的横带。
 *
 * - **左**：直方图小卡 —— 默认 132×40 胶囊，点按展开成全宽条（沿用 [histMini] 语义）。
 * - **右**：状态胶囊 —— `EditorStatus`（原先只在 ExportSheet 里可见）与自动蒙版 / 液化 /
 *   拾取三条提示（原先压在照片上）。右侧只放**一个**胶囊：40dp 横带放不下两枚，
 *   多了会把带子撑高 ⇒ 照片保留区顶边下移 ⇒ 照片跳。
 *
 * ## ⚠️ 为什么这条带子必须「定高」
 *
 * 照片保留区顶边 = 读数带底边（`photoTopPx` 量的是「顶栏 + 读数带」之和）。
 * 带子一旦随文案长高，照片的 fit 矩形就变 ⇒ 正在放大的照片会跳。
 * 所以胶囊一律 `maxLines = 1 + Ellipsis`，宽度由 `weight(1f, fill = false)` 限死在剩余空间内。
 *
 * @param histMini    直方图是否为小卡形态（false = 全宽条，此时右侧胶囊让位）
 * @param status      上层状态（结构化类别取色，绝不按文案前缀猜 —— 审计 M2）
 * @param noteText    三条提示里按优先级挑出的那一条（空串 = 无）
 * @param notesShown  提示是否还在停留期（数秒后自动淡出）
 * @param pickActive  拾取模式中：没有别的可说时提示「点一下要调整的对象」
 * @param dragTargetLabel 当前照片横拖会调的参数名（常驻显示；null = 当前无可横拖项）
 */
@Composable
private fun ReadoutBand(
    histMini: Boolean,
    onToggleHist: () -> Unit,
    histogram: Triple<FloatArray, FloatArray, FloatArray>?,
    status: EditorStatus,
    noteText: String,
    notesShown: Boolean,
    pickActive: Boolean,
    dragTargetLabel: String? = null,
    dragging: Boolean = false,
    chromeAlpha: Float = 1f,
    lightChrome: Boolean = false
) {
    // 右侧只放一个胶囊。优先级：**拾取引导 > 横拖目标 > 一次性提示 > status**。
    //
    // ⚠️ status 不能排在最前：`StatusKind.Info` 是**常驻**的（「RAW 已按 16-bit 线性管线载入」
    // 整个会话都在、「已恢复上次的编辑会话」「已自动增强」也都不自动清除），而提示只有
    // 3.2s 停留期 —— status 在前会把自动蒙版 / 液化 / 拾取三类提示永久遮死。
    // Success / Error 仍优先于提示与横拖目标：它们是需要用户看见的结果。
    // 横拖目标优先于一次性提示：用户碰过滑杆后必须一直知道横拖会改哪一项，
    // 而不是 3.2s 后又被常驻 Info（或另一条提示）顶掉。
    val rightText: String? = when {
        status.visible && status.kind != StatusKind.Info -> status.text
        pickActive -> "点一下要调整的对象"
        dragTargetLabel != null -> "横拖:$dragTargetLabel"
        notesShown && noteText.isNotEmpty() -> noteText
        status.visible -> status.text
        else -> null
    }
    // 圆点只跟「实际显示的是不是 status」走：成功/失败用语义色，其余一律不画。
    // （导出面板在深色工作台里，成功色必须用 `WsOk` #4CC38A，对比 8.46:1。）
    val showingStatus = rightText != null && status.visible && status.text == rightText
    val rightDot: Color? = when {
        !showingStatus -> null
        status.kind == StatusKind.Success -> WsOk
        status.kind == StatusKind.Error -> MaterialTheme.colorScheme.error
        else -> null
    }

    // 与顶栏同组材质 / 同组亮档（§H：照片偏亮时 chrome 切纸色）。
    ChromeSkin(lightChrome) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(READOUT_BAND_HEIGHT)
            .padding(horizontal = 10.dp)
            .inertUnless(enabled = !dragging)
            .graphicsLayer { alpha = chromeAlpha }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // —— 左：直方图小卡（132×40 胶囊 / 点按展开全宽条）——
            Box(
                modifier = Modifier
                    .then(
                        if (histMini) Modifier.width(132.dp) else Modifier.fillMaxWidth()
                    )
                    .height(READOUT_BAND_HEIGHT)
                    .clip(if (histMini) Radius.pill else Radius.chip)
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.82f))
                    .clickable(
                        interactionSource = null,
                        indication = null
                    ) { onToggleHist() }
                    .semantics {
                        contentDescription = "RGB 直方图，点按切换小卡 / 全宽条"
                    }
                    .padding(horizontal = 10.dp, vertical = 2.dp),
                contentAlignment = Alignment.Center
            ) {
                if (histogram != null) {
                    // v0.7.7（性能审计 P3-3）：面积 Path 逐帧重建（3 × 256 lineTo）
                    // → 按直方图代次缓存；坐标存单位方块，绘制时 scale 变换
                    //（fill 无描边，缩放不影响视觉）。
                    val histPaths = remember(histogram) {
                        val (r, g, b) = histogram
                        listOf(r, g, b).map { arr ->
                            val n = arr.size
                            Path().apply {
                                if (n < 2) return@apply
                                moveTo(0f, 1f)
                                for (i in 0 until n) {
                                    lineTo(i.toFloat() / (n - 1), 1f - arr[i].coerceIn(0f, 1f))
                                }
                                lineTo(1f, 1f)
                                close()
                            }
                        }
                    }
                    Canvas(modifier = Modifier.fillMaxWidth().height(22.dp)) {
                        val colors = listOf(HIST_R, HIST_G, HIST_B)
                        for ((i, path) in histPaths.withIndex()) {
                            if (path.isEmpty) continue
                            withTransform({
                                scale(size.width, size.height, pivot = Offset.Zero)
                            }) {
                                drawPath(path, colors[i].copy(alpha = 0.42f))
                            }
                        }
                    }
                }
            }
            // —— 右：状态 / 提示胶囊（只放一个；直方图展开成全宽条时让位）——
            if (histMini && rightText != null) {
                CapsuleNote(
                    text = rightText,
                    dotColor = rightDot,
                    // weight(1f, fill = false)：胶囊按内容取宽，但**上限**是直方图卡之外
                    // 的剩余空间 ⇒ 超长文案省略号收尾，绝不把带子撑高。
                    modifier = Modifier.weight(1f, fill = false)
                )
            }
        }
    }
    }
}

// ———— v0.8.0 自由裁剪：覆盖层画布与控制件 ————

/** 裁剪覆盖层：scrim 压暗框外 + 边框 + 三分线 + 四角手柄 + 拖拽手势。 */
@Composable
private fun CropOverlayCanvas(
    rect: CropRect,
    aspectPx: Float?,
    onRect: (CropRect) -> Unit,
    modifier: Modifier = Modifier
) {
    var dragKind by remember { mutableStateOf<EditCrop.CropDrag?>(null) }
    val rectNow = rememberUpdatedState(rect)
    val aspectNow = rememberUpdatedState(aspectPx)
    val onRectNow = rememberUpdatedState(onRect)
    val cornerR = 24.dp
    // Canvas draw lambda 非 composable 上下文 —— 用色在组合期捕获（与 pickMask 轮廓同口径）
    val handleColor = MaterialTheme.colorScheme.primary

    Box(
        modifier
            .pointerInput(Unit) {
                detectDragGestures(
                    onDragStart = { pos ->
                        val w = size.width.toFloat().coerceAtLeast(1f)
                        val h = size.height.toFloat().coerceAtLeast(1f)
                        val r = cornerR.toPx()
                        dragKind = EditCrop.hitKind(pos.x / w, pos.y / h, rectNow.value, r / w)
                    },
                    onDragEnd = { dragKind = null },
                    onDragCancel = { dragKind = null }
                ) { change, amt ->
                    change.consume()
                    val kind = dragKind ?: return@detectDragGestures
                    val w = size.width.toFloat().coerceAtLeast(1f)
                    val h = size.height.toFloat().coerceAtLeast(1f)
                    onRectNow.value(
                        EditCrop.dragRect(
                            kind, rectNow.value,
                            amt.x / w, amt.y / h,
                            aspectNow.value,
                            w / h
                        )
                    )
                }
            }
            // T4 无障碍：裁剪交互自绘，读屏用户需要名称
            .semantics { contentDescription = "裁剪框：拖角调整大小，框内拖动移动位置" }
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val r = rectNow.value
            val rl = r.l * size.width
            val rt = r.t * size.height
            val rr = r.r * size.width
            val rb = r.b * size.height
            // scrim：全帧 − 框内（Path.op 双路径差集）
            val framePath = Path().apply { addRect(Rect(0f, 0f, size.width, size.height)) }
            val holePath = Path().apply { addRect(Rect(rl, rt, rr, rb)) }
            val scrim = Path()
            scrim.op(framePath, holePath, PathOperation.Difference)
            drawPath(scrim, Color.Black.copy(alpha = 0.55f))
            // 边框
            drawRect(
                Color.White,
                topLeft = Offset(rl, rt),
                size = androidx.compose.ui.geometry.Size(rr - rl, rb - rt),
                style = Stroke(width = 1.5.dp.toPx())
            )
            // 三分线
            val thirdW = (rr - rl) / 3f
            val thirdH = (rb - rt) / 3f
            for (i in 1..2) {
                drawLine(
                    Color.White.copy(alpha = 0.35f),
                    Offset(rl + thirdW * i, rt), Offset(rl + thirdW * i, rb), 1f
                )
                drawLine(
                    Color.White.copy(alpha = 0.35f),
                    Offset(rl, rt + thirdH * i), Offset(rr, rt + thirdH * i), 1f
                )
            }
            // 四角 L 手柄（琥珀，与选中语言一致）
            val arm = 18.dp.toPx()
            val sw = 2.5.dp.toPx()
            listOf(
                Offset(rl, rt) to Pair(1f, 1f),
                Offset(rr, rt) to Pair(-1f, 1f),
                Offset(rl, rb) to Pair(1f, -1f),
                Offset(rr, rb) to Pair(-1f, -1f)
            ).forEach { (c, dir) ->
                drawLine(handleColor, c, Offset(c.x + arm * dir.first, c.y), sw)
                drawLine(handleColor, c, Offset(c.x, c.y + arm * dir.second), sw)
            }
        }
    }
}

/** 裁剪控制条组件：比例/操作 chip（触控 ≥40dp）。 */
@Composable
private fun CropChip(label: String, selected: Boolean, onClick: () -> Unit) {
    val bg = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha)
    else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
    val fg = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .clip(Radius.pill)
            .background(bg)
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

@Composable
private fun CropActionButton(label: String, filled: Boolean, onClick: () -> Unit) {
    val bg = if (filled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surface.copy(alpha = 0.72f)
    val fg = if (filled) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface
    Box(
        modifier = Modifier
            .clip(Radius.pill)
            .background(bg)
            .clickable(interactionSource = null, indication = null, onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = fg)
    }
}


/** 批次 G 编辑器场景信息：场景统计 + 分类 + 肤色统计（基准张用）。 */
private data class SceneInfo(
    val stats: SceneClassifier.SceneStats,
    val result: SceneClassifier.Result,
    val skinStats: AutoParams.SkinStats?
)

/**
 * 从原图缩略采样算场景统计（只算一次/换图重算，不随编辑漂移 ——
 * 推荐位若跟着已编辑画面跳，用户选预设时推荐自己变脸）。
 * 人物/皮肤覆盖与肤色均值来自对象蒙版采样；蒙版不可用时覆盖记未知（-1）。
 */
private fun sceneInfoOf(original: Bitmap, objectMasks: ObjectMasks?): SceneInfo? {
    return runCatching {
        val side = 160
        val scale = side.toFloat() / maxOf(original.width, original.height)
        val tw = (original.width * scale).toInt().coerceAtLeast(1)
        val th = (original.height * scale).toInt().coerceAtLeast(1)
        val thumb = Bitmap.createScaledBitmap(original, tw, th, true)
        try {
            val pixels = IntArray(tw * th)
            thumb.getPixels(pixels, 0, tw, 0, 0, tw, th)
            val personMask = objectMasks?.maskFor(ObjectScope.Person)?.resampleTo(tw, th)
            val skinMask = objectMasks?.maskFor(ObjectScope.Skin)?.resampleTo(tw, th)
            var n = 0.0
            var lumaSum = 0.0
            var lumaSq = 0.0
            var dark = 0.0
            var bright = 0.0
            var rSum = 0.0
            var bSum = 0.0
            var satSum = 0.0
            var personSum = 0.0
            var skinWeight = 0.0
            var skinR = 0.0
            var skinG = 0.0
            var skinB = 0.0
            for (y in 0 until th) {
                for (x in 0 until tw) {
                    val p = pixels[y * tw + x]
                    val r = ((p shr 16) and 0xff) / 255.0
                    val g = ((p shr 8) and 0xff) / 255.0
                    val b = (p and 0xff) / 255.0
                    val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
                    n += 1.0
                    lumaSum += luma
                    lumaSq += luma * luma
                    if (luma < 0.18) dark += 1.0
                    if (luma > 0.82) bright += 1.0
                    rSum += r
                    bSum += b
                    val maxC = maxOf(r, g, b)
                    val minC = minOf(r, g, b)
                    satSum += if (maxC > 0.0) (maxC - minC) / maxC else 0.0
                    if (personMask != null) personSum += personMask.sample(x, y)
                    if (skinMask != null) {
                        val wgt = skinMask.sample(x, y).toDouble()
                        if (wgt > 0.05) {
                            skinWeight += wgt
                            skinR += wgt * r
                            skinG += wgt * g
                            skinB += wgt * b
                        }
                    }
                }
            }
            if (n <= 0.0) return@runCatching null
            val mean = lumaSum / n
            val skinCoverage = if (skinMask != null) {
                (skinWeight / n).toFloat()
            } else {
                -1f
            }
            val skinStats = if (skinWeight > 0.0) {
                AutoParams.SkinStats(
                    meanR = (skinR / skinWeight).toFloat(),
                    meanG = (skinG / skinWeight).toFloat(),
                    meanB = (skinB / skinWeight).toFloat(),
                    coverage = skinCoverage.coerceAtLeast(0f)
                )
            } else {
                null
            }
            val meanR = rSum / n
            val meanB = bSum / n
            val stats = SceneClassifier.SceneStats(
                meanLuma = mean.toFloat(),
                darkFrac = (dark / n).toFloat(),
                brightFrac = (bright / n).toFloat(),
                warmth = if (meanR + meanB > 0.01) {
                    ((meanR - meanB) / (meanR + meanB)).toFloat()
                } else {
                    0f
                },
                meanSaturation = (satSum / n).toFloat(),
                contrastStd = kotlin.math.sqrt(
                    (lumaSq / n - mean * mean).coerceAtLeast(0.0)
                ).toFloat(),
                personCoverage = if (personMask != null) {
                    (personSum / n).toFloat()
                } else {
                    -1f
                },
                skinCoverage = skinCoverage,
                skinLuma = skinStats?.luma ?: -1f,
                faceCount = -1
            )
            SceneInfo(stats, SceneClassifier.classify(stats), skinStats)
        } finally {
            if (thumb !== original) thumb.recycle()
        }
    }.getOrNull()
}
