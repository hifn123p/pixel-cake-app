package com.hifn.pixelcake

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.net.Uri
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import com.hifn.pixelcake.arw.ArwFullDecoder
import com.hifn.pixelcake.core.decode.DecodedImage
import com.hifn.pixelcake.core.decode.Decoder
import com.hifn.pixelcake.core.decode.Exporter
import com.hifn.pixelcake.session.ProjectArchive
import com.hifn.pixelcake.session.SessionStore
import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.edit.EditEngine
import com.hifn.pixelcake.core.edit.EditHistory
import com.hifn.pixelcake.core.edit.CropRect
import com.hifn.pixelcake.core.edit.EditCrop
import com.hifn.pixelcake.core.edit.EditRotation
import com.hifn.pixelcake.core.edit.RotatedMask
import com.hifn.pixelcake.core.edit.EditDocument
import com.hifn.pixelcake.core.edit.EditParams
import com.hifn.pixelcake.core.edit.SessionRecord
import com.hifn.pixelcake.core.edit.EditSnapshot
import com.hifn.pixelcake.core.edit.FullMask
import com.hifn.pixelcake.core.edit.InpaintStroke
import com.hifn.pixelcake.core.edit.InpaintSpot
import com.hifn.pixelcake.core.edit.ToolStrokeUndo
import com.hifn.pixelcake.core.edit.NeutralGrayParams
import com.hifn.pixelcake.core.edit.ObjectLayer
import com.hifn.pixelcake.core.edit.ObjectScope
import com.hifn.pixelcake.core.edit.RetouchMask
import com.hifn.pixelcake.core.edit.RetouchScale
import com.hifn.pixelcake.core.edit.RetouchState
import com.hifn.pixelcake.core.edit.buildLayerStack
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.core.edit.preset.CustomPreset
import com.hifn.pixelcake.core.edit.preset.CustomPresets
import com.hifn.pixelcake.core.edit.preset.Presets
import com.hifn.pixelcake.core.edit.retouch.RetouchLayer
import com.hifn.pixelcake.core.ml.FaceLandmarks
import com.hifn.pixelcake.core.ml.LandmarkFrame
import com.hifn.pixelcake.core.ml.MlFaceProvider
import com.hifn.pixelcake.core.ml.MlLandmarkProvider
import com.hifn.pixelcake.core.ml.MlMaskProvider
import com.hifn.pixelcake.core.ml.ObjectMasks
import com.hifn.pixelcake.diag.DebugLog
import com.hifn.pixelcake.ui.editor.EditorScreen
import com.hifn.pixelcake.ui.editor.EditorSessionLifecycle
import com.hifn.pixelcake.ui.nav.AppScreen
import com.hifn.pixelcake.ui.nav.NavStack
import com.hifn.pixelcake.ui.editor.EditorStatus
import com.hifn.pixelcake.ui.editor.StatusKind
import com.hifn.pixelcake.ui.home.HomeScreen
import com.hifn.pixelcake.ui.home.ResolutionProfile
import com.hifn.pixelcake.ui.home.probeCapabilities
import com.hifn.pixelcake.ui.home.resolutionProfile
import com.hifn.pixelcake.ui.camera.CameraOpenRequest
import com.hifn.pixelcake.ui.camera.CameraScreen
import com.hifn.pixelcake.ui.settings.AppSettings
import com.hifn.pixelcake.ui.settings.SettingsScreen
import com.hifn.pixelcake.ui.settings.rememberAppSettings
import com.hifn.pixelcake.ui.shell.AppShell
import com.hifn.pixelcake.ui.shell.PixelCakeTab
import com.hifn.pixelcake.ui.theme.LocalLowTransparency
import com.hifn.pixelcake.ui.theme.PixelCakeTheme
import com.hifn.pixelcake.ui.theme.PixelCakeWorkspaceTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

/** 滑块拖动时的重渲节流窗口（PHASE_DESIGN_HISTORY.md（审查台账） F08）。16ms ≈ 一帧，肉眼无感但能挡掉绝大多数中间值。 */
private const val RENDER_THROTTLE_MS = 16L

/** 皮肤画笔两描迹的最小归一化距离平方（避免一次拖动塞入成百上千条描迹，拖慢蒙版重建）。 */
private const val MIN_STROKE_DIST2 = 0.008f * 0.008f

/** 蒙版描迹条数上限（为 `RasterMask.fromStrokes` 的 O(n·r²) 重建耗时设上界）。 */
private const val MAX_BRUSH_STROKES = 3000

/**
 * 预设缩略图边长（像素）。
 *
 * UI 3.1 把预设网格从 2 列改成 3 列后，单格约 104dp，高密度屏（2.75x）上需要 ≈286px 才
 * 不会放大发虚；192px 会被放大约 1.5 倍。取 256 = 略低于 1:1 的折中：54 套内置
 * （外加用户自定义预设）合计约 14MB（原 192px 约 8MB），上界固定（预设套数）所以
 * 不做回收，交给 GC。
 */
private const val PRESET_THUMB_PX = 256

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 内容绘制到系统栏之下，配合主题中的透明状态栏
        enableEdgeToEdge()
        // 插相机把本 App 拉起来（清单的 USB_DEVICE_ATTACHED）：直接进相机页
        openCameraIfUsbLaunch(intent)
        setContent {
            // ⚠️ 设置对象必须建在**主题包装之外**：主题模式本身是一个设置项，
            // 主题要读它 ⇒ 它不能是主题的后代（否则「改主题要重组主题」形成循环依赖的写法）。
            val settings = rememberAppSettings()
            // v0.9.8：详细调试日志开关下发给 DebugLog（默认开；关掉后只剩常规 INFO/WARN/ERROR）
            LaunchedEffect(settings.verboseLog) { DebugLog.setVerbose(settings.verboseLog) }
            PixelCakeTheme(darkTheme = settings.themeMode.isDark(isSystemInDarkTheme())) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    // 「放大文本」（UI3.0 §6.1 红线，设置页有同名开关）：生效字号 =
                    // max(系统字号, 1.3×)。用 CompositionLocalProvider 覆写 LocalDensity，
                    // 全 App 的 sp 值与 fontScale 派生量（Deck 的 deckScale 等）一并跟随；
                    // 布局侧「只能长高不许裁」的 heightIn(min) 纪律保证不裁切。
                    val sysDensity = LocalDensity.current
                    val effDensity = if (settings.largeText && sysDensity.fontScale < 1.3f) {
                        Density(sysDensity.density, fontScale = 1.3f)
                    } else {
                        sysDensity
                    }
                    CompositionLocalProvider(LocalDensity provides effDensity) {
                        AppRoot(settings = settings)
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // App 已在前台时又插了一台设备：系统走 onNewIntent 而不是重建
        openCameraIfUsbLaunch(intent)
    }

    /**
     * 识别「插上 USB 设备把本 App 拉起来」的启动 Intent，并发出开相机页的信号。
     * 票据是一个全局快照状态（见 [CameraOpenRequest]）：[AppRoot] 在组合里读它、
     * 看到 nonzero 票号就 push `AppScreen.Camera` —— Intent 只在 Activity 手里，
     * 从这里到根组合之间没有现成的参数通道。
     */
    private fun openCameraIfUsbLaunch(launch: Intent?) {
        if (CameraOpenRequest.fromIntent(launch)) {
            DebugLog.i(DebugLog.TAG_CAMERA, "launched by usb device attach")
            CameraOpenRequest.request()
        }
    }
}

@Composable
private fun AppRoot(settings: AppSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // v0.7.7（性能审计 P3-5）：probeCapabilities 是一组 DisplayManager/ActivityManager
    // binder 查询，不能在组合期同步跑 —— 先用保守档渲染首帧，IO 线程探测完热替换。
    var profile by remember { mutableStateOf(ResolutionProfile("mid", 4096, 1536)) }
    LaunchedEffect(Unit) {
        profile = withContext(Dispatchers.IO) { context.probeCapabilities().resolutionProfile() }
    }

    var tab by remember { mutableStateOf(PixelCakeTab.Darkroom) }
    // 编辑器是否打开。**刻意不用第三个 Tab**：编辑是全屏工作台，进入后 TabBar 直接消失，
    // 把画面整块交给预览区（`docs/UI_DESIGN.md` §3.3）。
    // T2 完整形态：编辑页开关由导航栈驱动（sealed AppScreen + NavStack，有单测）。
    // 加新页面 = 加枚举值 + push，而不是再发明一个 `xxOpen` 布尔。
    val nav = remember { NavStack<AppScreen>(AppScreen.Workspace) }
    val editorOpen = nav.current == AppScreen.Editor
    // 全屏相机直连（v0.9.7）：一条**盖在外壳之上**的全屏路由（渲染处在文件末尾的 else 分支）。
    val cameraOpen = nav.current == AppScreen.Camera
    // 插相机把本 App 拉起来（清单的 USB_DEVICE_ATTACHED → openCameraIfUsbLaunch → CameraOpenRequest）：
    // 根组合看到票号就进相机页，用户不用再自己找入口。
    // 编辑器开着时**不切**（票据留着，退出编辑器后再进）—— 那会把修到一半的编辑页换掉。
    val cameraTicket = CameraOpenRequest.ticket
    LaunchedEffect(cameraTicket, editorOpen) {
        // 票据取走即作废：否则下一次重组 / 回到首页时相机页会再弹一次
        if (!editorOpen && cameraTicket > 0 && CameraOpenRequest.take(cameraTicket) &&
            nav.current != AppScreen.Camera
        ) {
            nav.push(AppScreen.Camera)
        }
    }
    var imported by remember { mutableStateOf<DecodedImage?>(null) }
    // Q5 手动旋转：pristine = 导入原样（**永不旋转**的基准）；imported = 旋转后的会话源。
    // 旋转从 pristine 重推导（零累积损失），替换 imported ⇒ 渲染/ML/缩略图/对比全链路
    // 经 `LaunchedEffect(imported)` 自动重启 —— 不需要任何消费者感知旋转。
    var pristineDecoded by remember { mutableStateOf<DecodedImage?>(null) }
    var rotationQuarterTurns by remember { mutableStateOf(0) }
    // v0.8.0 自由裁剪：矩形在 **pristine（未旋转）空间**（与旋转解耦：转图不动裁剪框）。
    // 预览/导出全部经会话几何重推导自动一致；null = 未裁剪。
    var cropRect by remember { mutableStateOf<CropRect?>(null) }
    var srcUri by remember { mutableStateOf<Uri?>(null) }
    val history = remember { EditHistory() }
    // v0.7.3（审计 P3-5）：历史变更的可观察计数 —— 撤销/重做结构等值时 params 等不变化，
    // 无它则持久化位置与丝带都会停留在旧值。所有历史入口都推进它。
    var historyRev by remember { mutableStateOf(0) }
    var params by remember { mutableStateOf(EditParams()) }
    // 对象作用域图层（批次 5，`docs/OBJECT_TONE_DESIGN.md` §4）：每作用域至多一层，
    // 唯一性由 `upsert` / `without` 保证。与 `params` / `retouch` **并列** ——
    // 它是编辑的一部分（进 `EditSnapshot`，撤销会一起回退），不是工具选择态。
    var layers by remember { mutableStateOf(emptyList<ObjectLayer>()) }
    // 对象识别是否可用（模型是否加载成功）。作用域 chip 行据此**逐个禁用** 8 个对象作用域 ——
    // 见 `ParamScopeBar` 的 KDoc：让用户点进一个注定不生效的作用域，是本批最不能犯的错。
    var objectScopesAvailable by remember { mutableStateOf(false) }

    // 「图片代次」：每次导入新图 / 退出编辑器都 +1。
    //
    // ## 它解决的是什么
    //
    // 渲染协程是**异步**的（几百毫秒），而「退出编辑器」「换图」是主线程上的一次性动作。
    // 两者重叠时，已经算完但还没写回的那一批会把**上一张照片**的结果写进 `rendered` ——
    // 这比崩溃更隐蔽：用户退出后再进来，先看到的是刚关掉的那张图。
    //
    // ⚠️ 别指望「协程取消」能兜住这里：取消只在**挂起点**生效，而
    // `rendered = target` 这类赋值恰好不是挂起点 —— 协程被取消后仍会把它执行完。
    // 所以必须有一个显式的、由主线程推进的标记来作废在途批次。
    // （第七轮起渲染协程改用 `collect` 收集快照，能取消它的只剩「换图 / 退出编辑器」这一条路；
    //  那条路的取消同样**不保证**在赋值前生效 ⇒ 本标记一步都不能省。见渲染协程的注释。）
    //
    // 用 `AtomicInteger` 而不是 `var by mutableStateOf`：它是纯控制位，不需要驱动任何重组；
    // 而放进 Compose 快照会让「在 Default 线程上读它」变成一件需要留神的事。
    //
    // ⚠️ **声明必须在本函数的靠前位置**：下面的对象作用域预热 `LaunchedEffect` 会读它。
    // 局部变量按声明顺序可见，放在后面会得到 `Unresolved reference 'imageEpoch'`。
    val imageEpoch = remember { AtomicInteger(0) }
    // Q5 旋转的写回代次（与 imageEpoch 同口径、各自独立）：旋转是百毫秒级异步，
    // 发起时同步更新 rotationQuarterTurns —— 连点/撤销/换图/退出都要能作废
    // 在途旋转的写回，否则状态圈数与实际位图错位（详见 applySessionRotation 处注释）。
    val rotationEpoch = remember { AtomicInteger(0) }

    // 对象作用域的可用性**预热**（批次 5）。
    //
    // ## 为什么要在用户点开之前就探测
    //
    // 作用域 chip 行必须先知道「能不能用对象」才能决定禁用与否；若等到用户点了某个作用域再探测，
    // 就必然出现「点进去 → 转一下 → 弹出不可用」这种把失败当流程的交互。
    //
    // ## 为什么这次预热的代价可以忽略
    //
    // `MlMaskProvider` 按 key 缓存的是**原始 6 类概率**，皮肤蒙版与对象蒙版都从它构造
    // ⇒ 这次预热的产物会被之后的预览/导出渲染**直接复用**，不会重复推理。
    //
    // ## 为什么放在**独立**的 `LaunchedEffect` 里，而不是塞进渲染协程
    //
    // 渲染协程的首帧是用户真正在等的东西（几百毫秒），不该被这次探测（GPU ≈70ms / CPU ≈218ms）
    // 推后。两者并发进入时，`MlMaskProvider` 的 `@Synchronized` 会把它们串行化，
    // 后到的那个命中缓存 —— 无论谁先到，结果都只有一次推理。
    // 「点哪修哪」的命中测试数据源：探测 effect 顺手把 ObjectMasks 实例存下（同一份概率缓存，
    // 不多花一次推理）。换图 / 探测失败时置 null，拾取入口随之隐藏。
    var objectMasks by remember { mutableStateOf<ObjectMasks?>(null) }

    // U4：本图「没有对象」的作用域集合（探测 effect 顺手算出，一次概率扫描 ≈ 毫秒级）。
    // 模型可用 ≠ 每个作用域都有东西：风景照里「衣服/面部」全是空蒙版，让用户点进去
    // 调半天一个像素都不动，就是「能操作但无效果」的最坏交互 —— 禁用 + 一句说明。
    var emptyScopes by remember { mutableStateOf(emptySet<ObjectScope>()) }

    // v0.7.4：声明前移到 probe effect 之前 —— Kotlin 禁止 lambda 捕获「声明在后」的局部 var
    //
    // ⚠️ v0.9.x（双写者拆分）：`autoMaskNote` 原本被**两个互不相干的写者**共用 ——
    // ① 下面的对象作用域探测（一次性，只在换图时写）；② 渲染协程的**每一批**（见渲染协程末尾
    // `autoMaskNote = autoMaskNoteOut`）。后者的写入频率是「每帧」，于是 ① 刚写下的
    // 「灰色作用域 = 本图未检出该对象」会在下一帧被 ② 的 `""`（自动蒙版关闭时）或
    // 「自动蒙版已启用（GPU）」整条覆盖 —— 那句说明**一闪即逝**，用户永远读不到。
    // 两条通道各有自己的写者与生命周期，合并到同一个 `var` 里必然互相覆盖，
    // 所以拆成两个状态；显示端（EditorScreen 的 `autoMaskNote`）再把两者拼起来。
    var autoMaskNote by remember { mutableStateOf("") }
    /** 对象作用域探测的说明（「灰色 chip 不可用」）。只由下面的探测 effect 写。 */
    var emptyScopeNote by remember { mutableStateOf("") }
    LaunchedEffect(imported) {
        val src = imported ?: return@LaunchedEffect
        objectScopesAvailable = false
        objectMasks = null
        emptyScopes = emptySet()
        val key = mlCacheKey(srcUri, src.bitmap.width, src.bitmap.height, imageEpoch.get())
        val masks = withContext(Dispatchers.Default) {
            MlMaskProvider.objectMasksFor(context, src.bitmap, key)
        }
        objectScopesAvailable = masks != null
        objectMasks = masks
        // 只读缓存的原始概率（与网格构建共享同一份），不需要 `Grids` 的同步 —— 一次纯扫描。
        emptyScopes = if (masks != null) {
            withContext(Dispatchers.Default) { ObjectScope.entries.toSet() - masks.coveredScopes() }
        } else {
            emptySet()
        }
        if (masks != null && emptyScopes.isNotEmpty()) {
            // v0.7.4（用户审计 P1-3）：常驻提示删除后，空作用域信息改为一次性浮出。
            // ⚠️ 走**独立通道** `emptyScopeNote`（v0.9.x）：写 `autoMaskNote` 会被渲染协程
            // 的下一批整条覆盖（见上面的声明处注释），那句说明就一闪即逝。
            emptyScopeNote = "灰色作用域 = 本图未检出该对象（灰色 chip 不可用）"
        }
        DebugLog.i(
            DebugLog.TAG_ML, "object scopes probed",
            mapOf(
                "available" to (masks != null),
                "empty" to emptyScopes.map { it.label }.joinToString(",")
            )
        )
    }

    var rendered by remember { mutableStateOf<Bitmap?>(null) }
    // 双缓冲的第二块（长注释见渲染协程里选写入目标的那一段）：
    // `rendered` = 「正在被显示的那一块」，对渲染协程**只读**；`renderSpare` = 「下一批渲染的
    // 写入目标」。两者**永远不是同一个对象** —— 这条不变量就是「拖动时预览不会被写花」的全部依据。
    // 稳态下两块互相轮换 ⇒ 零额外分配；为了省内存去复用同一块的旧做法，代价正是屏幕上那根撕裂的横线。
    //
    // ⚠️ 一个仍然存在的边界（今天不打算在本次修复里动它）：导出时那条「拿不到全分辨率 ⇒
    // 直接把 `rendered` 交给编码器」的降级分支仍会读到前台缓冲。双缓冲只把它被改写的时间
    // 推后了一批（不再是「每批都写」），并没有让那条路径变安全 —— 但它**不会比改之前更差**。
    var renderSpare by remember { mutableStateOf<Bitmap?>(null) }
    // 状态行：**类别 + 文案一起**存（审计 M2）。UI 侧按 kind 取色，不再拿文案做判断。
    var status by remember { mutableStateOf(EditorStatus()) }
    var exporting by remember { mutableStateOf(false) }
    // 导出回执（UI 3.0 §I）：成功后弹出的那张卡片要「分享 / 完成」两个出口，
    // 而状态行只是一行文字、没有可点的目标。非 null 即表示回执在显示。
    var exportReceipt by remember { mutableStateOf<Uri?>(null) }
    // v0.7.5（流程审计 J5）：导出真实尺寸（回执显示用）
    var exportReceiptDims by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    var loading by remember { mutableStateOf(false) }
    val exportCancelled = remember { AtomicBoolean(false) }
    val renderMutex = remember { Mutex() }
    var renderStamp by remember { mutableStateOf(0) }

    // 「按住看原图」的对比基准 = **零编辑渲染图**（不是解码预览图）。
    // 为什么必须是它、而不是 `src.bitmap`，见 `EditorScreen` 的 compareBase 文档。
    var compareBase by remember { mutableStateOf<Bitmap?>(null) }
    // 本次导入是否还没留基线。抓一次就够，抓完置 false（避免每帧都复制一张代理图）。
    var baselinePending by remember { mutableStateOf(false) }

    // 「已导出」的成功态必须随**任何**编辑失效（v0.9.x）。
    //
    // 导出面板的主按钮是按 `status.kind == StatusKind.Success` 变形（「导出到相册」→「再导一次」），
    // 而这个状态此前**只有换导出格式**会清（见 `onExportFormatChange`）。于是用户改完参数、
    // 换尺寸档、撤销一次之后，面板仍写着「已经导出过了」—— 状态与画面脱节，正是最容易被误判的那类不一致。
    // 判据统一收在这一个 lambda 里：漏一个写入点就等于留一个「改完还显示已导出」的缺口，
    // 所以它刻意被写成「可以被到处调用」的样子，而不是散落的 `if (status.kind == ...)`。
    val clearExportSuccess: () -> Unit = {
        if (status.kind == StatusKind.Success) status = EditorStatus()
    }

    // ⚠️ 设置项**不要**先取成局部 `val` 再用：
    // `snapshotFlow { ... }` 靠「读快照状态」来订阅变化，读一个普通局部变量是**不可观察**的，
    // 会让「在设置页改自动蒙版 → 编辑器不重渲」这类问题静默出现。所以这里一律直接读 `settings.*`。
    // （`params` / `retouch` 这些局部 `var by mutableStateOf` 不受影响：读它们走的是委托的 getter，
    // 仍然是一次快照读。）

    // P1b-4：人像精修状态（tonal 的 EditParams 之外的附加层）
    var retouch by remember { mutableStateOf(RetouchState()) }
    var retouchTool by remember { mutableStateOf("none") }
    var brushRadius by remember { mutableStateOf(0.04f) }
    var brushStrokes by remember { mutableStateOf(emptyList<Pair<Float, Float>>()) }
    var inpaintRadius by remember { mutableStateOf(0.01f) }
    // 批次 I：「祛痘擦回」的排除区半径此前与「祛瑕」共用 inpaintRadius ——
    // 两个不同工具共用一个状态，调一个会静默改掉另一个（UI_DESIGN §4.5.4）。
    var eraseRadius by remember { mutableStateOf(0.02f) }
    // R1：每个祛瑕点自带归一化半径 rNorm（短边比例），半径滑杆只控制后续新点。
    var inpaintSpots by remember { mutableStateOf(emptyList<InpaintSpot>()) }
    // R1：工具内独立笔迹撤销（不改主 EditSnapshot 契约）——一次完整手势一笔。
    val brushToolUndo = remember { ToolStrokeUndo<Pair<Float, Float>>() }
    val inpaintToolUndo = remember { ToolStrokeUndo<InpaintSpot>() }
    val eraseToolUndo = remember { ToolStrokeUndo<com.hifn.pixelcake.core.edit.NormalizedStroke>() }
    var gestureBrushBefore by remember { mutableStateOf<List<Pair<Float, Float>>?>(null) }
    var gestureInpaintBefore by remember { mutableStateOf<List<InpaintSpot>?>(null) }
    var gestureEraseBefore by remember { mutableStateOf<List<com.hifn.pixelcake.core.edit.NormalizedStroke>?>(null) }
    var toolUndoRev by remember { mutableStateOf(0) }
    // 「描迹到上限」是否已经提示过（v0.9.x）。到 [MAX_BRUSH_STROKES] 之后新笔触被**静默丢弃** ——
    // 用户只会看到「我明明还在画，蒙版却不动了」，没有任何解释。这里给**一次**提示，
    // 用布尔位而不是每次到顶都写状态行：描迹回调是 60~120Hz 的，逐帧写状态会把状态行刷爆。
    // 清蒙版 / 清祛瑕 / 换图 / 退出编辑器时复位（上限重新变得可达）。
    var brushCapNotified by remember { mutableStateOf(false) }
    var inpaintCapNotified by remember { mutableStateOf(false) }
    // 当前生效的预设 id（用于 UI 高亮；用户手动改动任一参数即清空）
    var activePresetId by remember { mutableStateOf("none") }
    // P1p-1b：自动蒙版（AI 皮肤识别）的开关已上移到 `AppSettings.autoMask`（设置页与编辑页共用
    // 同一个状态，并持久化）。这里不再有局部副本 —— 两份状态必然漂移。
    // 自动蒙版状态提示：成功时显示加速器（GPU/CPU），失败时提示已回退。供真机验收核对。
    // P1p-2c：液化锚点来源提示（人脸检测 / 蒙版质心）。供真机验收核对「锚点到底来自哪」。
    var liquifyNote by remember { mutableStateOf("") }
    // UI-4b（A 档）：预设缩略图（id → 位图）。按**原图**渲染，只在换图时算一次。
    var presetThumbs by remember { mutableStateOf(emptyMap<String, Bitmap>()) }

    // v0.6.6 用户预设库：自定义预设（整图参数 + 人像精修）持久化于 files/custom_presets.json。
    // T1（EditSnapshotJson/@Serializable）解锁的第一批用户数据落盘。
    val customPresetStore = remember { CustomPresets.Store(File(context.filesDir, "custom_presets.json")) }
    var customPresets by remember { mutableStateOf(emptyList<CustomPreset>()) }
    LaunchedEffect(Unit) {
        customPresets = withContext(Dispatchers.IO) { customPresetStore.load() }
    }
    // 多次保存（连续保存/删除）必须按提交顺序串行落盘，否则并发 IO 可能乱序覆盖、
    // 且共用同一个 .tmp 文件会互相踩踏。Mutex 的挂起等待是 FIFO 的。
    val persistMutex = remember { Mutex() }
    // 统一构造当前编辑会话的记录：活动凭据 + 多项目档案走同一份数据，
    // 避免「防抖写活动、返回写档案」两套代码漂移（UI 优化第三批）。
    val sessionRecordOf: (
        uri: Uri, timeline: List<EditDocument>, position: Int
    ) -> SessionRecord = { uri, timeline, position ->
        SessionRecord(
            srcUri = uri.toString(),
            rotationQuarterTurns = rotationQuarterTurns,
            position = position,
            timeline = timeline,
            brushStrokes = brushStrokes,
            brushRadius = brushRadius,
            inpaintSpots = inpaintSpots,
            inpaintRadius = inpaintRadius,
            eraseRadius = eraseRadius,
            activePresetId = activePresetId,
            updatedAtMs = System.currentTimeMillis()
        )
    }
    val persistCustomPresets: (List<CustomPreset>) -> Unit = { list ->
        customPresets = list
        scope.launch(Dispatchers.IO) { persistMutex.withLock { customPresetStore.save(list) } }
    }
    // 内置 + 自定义合成一份给编辑器/缩略图/相机批量 —— 全部按 Preset 同型消费。
    val allPresets = remember(customPresets) { Presets.ALL + customPresets.map { it.asPreset() } }

    // 预设缩略图：**从原图渲染**，与当前编辑无关 —— 缩略图回答的是「这个预设会把照片变成什么样」，
    // 不是「在现有编辑上叠加会怎样」。否则用户一调参全部缩略图跟着变，就失去了参照意义。
    // 放在 IO/Default 线程：54 套 256×256 的渲染约几百毫秒，放主线程会卡一次首帧。
    LaunchedEffect(imported, customPresets) {
        val src = imported ?: return@LaunchedEffect
        // A6 修复：**不再持 `renderMutex`**。旧写法让首帧预览在锁外排队等 10 张缩略图
        //（打开大图的首帧被无谓推迟）。缩略图只读 `src.bitmap` —— 而 `src.bitmap` 按
        // `onBack` 的约定**从不手动回收**（读者不唯一，交 GC），所以它没有需要互斥的
        // 写者，也没有「回收竞态」可言。逐张渲染间检查 `isActive`：换图/退出立即让位。
        presetThumbs = withContext(Dispatchers.Default) {
            buildPresetThumbs(src.bitmap, Presets.ALL + customPresets.map { it.asPreset() }) { !isActive }
        }
        DebugLog.i(
            DebugLog.TAG_EDIT, "preset thumbs ready",
            mapOf("count" to presetThumbs.size, "px" to PRESET_THUMB_PX)
        )
    }

    // 参数 / retouch / 蒙版 / 自动蒙版开关变化 -> 异步把参数栈 + retouch 重渲到代理图。
    // 用 snapshotFlow + conflate 做节流（PHASE_DESIGN_HISTORY.md（审查台账） F08）。
    //
    // ⚠️ **刻意用 `collect` 而不是 `collectLatest`**（2026-10-01 第七轮真机反馈修）。
    //
    // `collectLatest` 会在**每一次**新快照到来时取消正在跑的那一帧，而拖滑块时 UI 以
    // 60~120Hz 连发快照 ⇒ 一帧 100~300ms 的重渲**几乎永远跑不到一半就被砍掉**。
    // 它带来两个后果，正好对应两条真机症状：
    //   1. 被砍掉的帧在目标位图上留下的是**写了一半**的分带结果（只写到第 k 带）；
    //      这样一个半成品只要被提交上屏，就是「上下一半颜色不一致的横线」，
    //      而每帧 k 都不同 ⇒ 拖动时持续**闪动**、看着像有**扫描条纹**穿过画面；
    //   2. 算力全花在「启动 → 被砍」的循环上，真正完整的帧一张都出不来 ⇒ **越拖越卡**。
    //
    // 换成 `collect` 后：`conflate()` 只保留**最新**一次快照（不排队、不积压），
    // 而**已经在跑的那一帧一定跑完** ⇒ 每张上屏的都是完整帧。
    // 重渲吞吐也从「~60 次/秒、全部作废」变成「~1/renderTime、次次有效」。
    //
    // 取消因此只剩一个正当用途：**整张图被换掉**（新导入 / 退出编辑器）—— 见下面的 `renderJob`。
    LaunchedEffect(imported) {
        val src = imported ?: return@LaunchedEffect
        // 注意 `brushRadius` / `inpaintRadius` 必须**在监听列表里**：它们参与蒙版/祛瑕的
        // 像素半径换算（见 buildRenderRetouch），漏掉会导致「只拖半径滑块，预览不跟随」——
        // 蒙版仍按旧半径渲染，要等下一次别的参数变化才刷新（自愈，但严格说是所见非所得）。
        snapshotFlow {
            listOf(
                // ⚠️ `settings.autoMask` 必须在这里**直接读**（属性读 = 快照读）。
                // 先取成局部 val 再用的话，snapshotFlow 看不到变化，设置页改了开关编辑器不会重渲。
                //
                // ⚠️ `layers`（批次 5）同理必须在列表里：它是**编辑的一部分**，
                // 漏掉的后果不是「不重渲」，而是「拖对象层的滑块画面完全不动」——
                // 滑块自己会动、数值也在变，只有照片不变。那比崩溃更难排查。
                params, retouch, layers, brushStrokes, inpaintSpots, settings.autoMask,
                brushRadius, inpaintRadius, eraseRadius, rotationQuarterTurns
            )
        }
            .conflate()
            .collect {
                // `delay` 在这里**不是**节流阀（节流由上面的 `conflate` 负责）：它是「让 UI 先落定」。
                // 下面读的所有状态都在 `delay` **之后**，所以每次开跑用的**一定是最新快照**，
                // 不会拿着一个已经过期的值去跑几百毫秒的整帧。
                delay(RENDER_THROTTLE_MS)
                // 取本协程的 job：它只在**整张图被换掉**时失效（`imported` 变了 ⇒ `LaunchedEffect`
                // 重启；或退出编辑器）。渲染器据此在下一个分带边界退出（协作取消，PHASE_DESIGN_HISTORY.md（审查台账） F08）。
                // ⚠️ 参数变化**不会**让它失效 —— 这正是上面改用 `collect` 的目的。
                val renderJob = currentCoroutineContext().job
                // 在主线程捕获最新状态，避免在 Dispatchers.Default 内跨线程读快照状态
                val p = params
                val rt = retouch
                val layerList = layers
                val strokes = brushStrokes
                val radius = brushRadius
                val inpSpots = inpaintSpots
                val autoOn = settings.autoMask
                // 取一次代次留到出锁后比对。位置刻意放在「已读完源图状态、尚未进入临界区」：
                // 只要期间有人推进了代次（退出编辑器 / 换图），这一批就该被整批丢弃。
                val epochAtStart = imageEpoch.get()
                val w = src.linear?.width ?: src.bitmap.width
                val h = src.linear?.height ?: src.bitmap.height
                // ML 蒙版缓存键：同一张图在预览与导出之间复用同一蒙版对象（P1p-1b）。
                // ⚠️ 尺寸必须用 `src.bitmap` 的，**不能**用上面的 `w`/`h` —— 那两个在 RAW 路径下
                // 是**线性代理尺寸**（`src.linear` 的），与导入探测 / 导出路径传的键不同
                // ⇒ 会把「同一张图」拆成两个键，缓存复用失效（每次导出重跑一遍推理）。
                // ⚠️ 代次用 `epochAtStart` 而不是 `imageEpoch.get()`：后者在换图期间已被推进，
                // 会把「上一张图的这一帧」算到新会话的键上。
                val mlKey = mlCacheKey(srcUri, src.bitmap.width, src.bitmap.height, epochAtStart)
                var autoMaskNoteOut = ""
                var liquifyNoteOut = ""
                val retouchNotes = ArrayList<String>()
                val batch = try {
                    renderMutex.withLock {
                        // ⚠️ 写入目标**绝不能**是正在被显示的那一块（`rendered`）。
                        //
                        // 这条约束比「省内存」硬得多。写入的是**分带**结果：`EditEngine` 每写完一带就
                        // `Bitmap.setPixels` 一次，而 `setPixels` 会推进位图的 generation id ——
                        // 正在显示的位图每被推进一次，合成器就会**重新上传一次纹理**。
                        // 于是屏幕上出现的是一张**写了一半**的图：当前带的边界就是那根
                        // 「上下颜色不一致的横线」，而每一批渲染它都从顶部重新扫下来，
                        // 拖动时于是持续闪动（真机反馈：「预览窗口有一根横线，上下颜色不一致，还会闪动」）。
                        //
                        // 双缓冲让这件事**结构性地不可能发生**：`rendered` 只读、`renderSpare` 只写，
                        // 算完再一次性换过来。稳态下**零额外分配**（两块互相轮换），
                        // 所以「为了省 11MB/批 的 GC 去复用同一块」这个旧做法没有任何必要 ——
                        // 它换来的正是上面那根横线。
                        //
                        // ⚠️ 被换下来的那块要等到**下一批**渲染才会被写，而那时它已经离开画面至少一帧，
                        // 合成器对它的最后一次读取早已结束 ⇒ 连「刚换下来就被写」的窗口也不存在。
                        val displayed = rendered
                        val spare = renderSpare
                        val bmp = if (spare != null && spare.width == w && spare.height == h && spare !== displayed) {
                            spare
                        } else {
                            // 尺寸不符（换图）或还没有备用缓冲 ⇒ 新建一块。
                            // 旧的那块**不手动回收**：它可能刚离开画面、合成器仍持有它，
                            // 而这个分支一张图最多走一次（约 11MB）—— 丢掉交 GC，
                            // 与 `src.bitmap` 同一个口径（见 `onBack` 的说明）。
                            Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        }
                        // 单帧渲染耗时（诊断用，零风险）：真机上「滑参数卡不卡」需要的是一条**数字**，
                        // 不是感觉。它跟着这一批走（见 `RenderBatch.ms`），出锁后连同 stamp 一起打点。
                        val renderT0 = System.nanoTime()
                        // ⚠️ 必须接住返回值：`false` = **这张位图没画完**，绝不能当成品提交。
                        val completed = withContext(Dispatchers.Default) {
                            val linear = src.linear
                            // 自动蒙版：首次真正需要时跑一次皮肤分割（失败返回 null → 自动回退画笔/整幅），
                            // 之后同一 key 命中 MlMaskProvider 缓存，不再重复推理。
                            val mlMask = if (autoOn) MlMaskProvider.skinMaskFor(context, src.bitmap, mlKey) else null
                            autoMaskNoteOut = when {
                                !autoOn -> ""
                                mlMask != null -> "自动蒙版已启用（${MlMaskProvider.accelerator ?: "?"}）"
                                else -> "自动蒙版不可用，已回退画笔/整幅"
                            }
                            val mask = buildSkinMask(w, h, strokes, radius, mlMask)
                            val renderRetouch = buildRenderRetouch(rt, w, h, inpSpots)
                            // 对象作用域图层（批次 5）：**只在真有层时才去取蒙版** ——
                            // 没有层的用户（绝大多数）在这里零额外开销，一个作用域网格都不会被构建。
                            // `objectMasksFor` 与上面的 `skinMaskFor` 共用同一份概率缓存 ⇒ 只推理一次。
                            val objMasks = if (layerList.isEmpty() &&
                                !renderRetouch.needsPersonMask
                            ) {
                                null
                            } else {
                                MlMaskProvider.objectMasksFor(context, src.bitmap, mlKey)
                            }
                            // 批次 H 身体修形的人物蒙版（与对象层共用同一份概率缓存）
                            val personMask = if (renderRetouch.needsPersonMask) {
                                objMasks?.maskFor(ObjectScope.Person)
                            } else {
                                null
                            }
                            // `buildLayerStack` 会剔掉「强度 0 / 参数全中性 / 拿不到蒙版」的层，
                            // 并且按**目标尺寸**建好每层的程序与蒙版；全被剔掉时返回 EMPTY
                            // ⇒ 逐像素路径退回「一次 applySrgb8」，与批次 4 完全一致。
                            val layerStack = buildLayerStack(layerList, { sc -> objMasks?.maskFor(sc) }, w, h)
                            // 液化锚点（P1p-2c）+ 关键点（批次 F）：**只在真的开了相关参数时**
                            // 才跑检测/关键点推理 —— 没人碰美型/眼部滑块时不付推理。
                            // 预览帧与检测帧同向，关键点归一化坐标直接可用。
                            val beautyOn = beautyActive(renderRetouch)
                            val faces = if (beautyOn) MlFaceProvider.facesFor(context, src.bitmap, mlKey) else null
                            val faceAnchor = faces?.firstOrNull()?.let {
                                RetouchLayer.FaceAnchor.fromDetection(it, src.bitmap.width, src.bitmap.height, w, h)
                            }
                            val landmarks = if (renderRetouch.needsLandmarks && !faces.isNullOrEmpty()) {
                                MlLandmarkProvider.landmarksFor(context, src.bitmap, mlKey, faces)
                            } else {
                                null
                            }
                            liquifyNoteOut = when {
                                !beautyOn -> ""
                                faces == null -> "液化锚点：蒙版质心（人脸检测不可用）" +
                                    if (renderRetouch.needsLandmarks) "；眼部/牙齿/修形未生效" else ""
                                faceAnchor == null -> "液化锚点：蒙版质心（未检测到人脸）" +
                                    if (renderRetouch.needsLandmarks) "；眼部/牙齿/修形未生效" else ""
                                renderRetouch.needsLandmarks && landmarks == null ->
                                    "关键点不可用：眼部/牙齿/修形未生效（液化锚点：人脸检测 · ${faces.size} 张脸）"
                                renderRetouch.needsLandmarks && landmarks.isNullOrEmpty() ->
                                    "未检出关键点：眼部/牙齿/修形未生效（液化锚点：人脸检测 · ${faces.size} 张脸）"
                                renderRetouch.needsLandmarks ->
                                    "关键点：${landmarks!!.size} 张脸（${MlLandmarkProvider.accelerator ?: "?"}）· 眼部/牙齿/修形逐脸生效"
                                else -> "液化锚点：人脸检测（${MlFaceProvider.accelerator ?: "?"}）· ${faces.size} 张脸"
                            }
                            // 批次 H 降级标注：身体修形/轻妆缺前置时明说，不静默
                            if (renderRetouch.needsPersonMask && personMask == null) {
                                liquifyNoteOut += "；瘦腰/瘦臂/拉腿未生效（人物蒙版不可用）"
                            }
                            if (renderRetouch.beauty.hasLightMakeup &&
                                landmarks.isNullOrEmpty()
                            ) {
                                liquifyNoteOut += "；唇色/腮红未生效（未检出关键点）"
                            }
                            if (linear != null) {
                                // 协作取消：`renderJob` 失效（换图 / 退出编辑器）时，这里会在下一带边界退出。
                                // ⚠️ 它的返回值**必须**往上传 —— `false` 意味着这张位图只写了前 k 带，
                                // 是**半成品**，绝不能当成品提交（见下面 `RenderBatch.completed`）。
                                // 注意：renderIntoLinear 内部已在物化目标 Bitmap 上跑过 retouch 整图 pass，
                                // 这里**不能**再调 RetouchLayer.apply，否则 RAW 预览会重复叠加（与导出不一致）。
                                EditEngine.renderIntoLinear(
                                    bmp, linear, p, renderRetouch, mask,
                                    faceAnchor = faceAnchor,
                                    landmarks = landmarks.orEmpty(),
                                    personMask = personMask, layers = layerStack,
                                    notesOut = retouchNotes,
                                    isCancelled = { !renderJob.isActive }
                                )
                            } else {
                                // ⚠️ 人像精修已经**收进** renderIntoSrgb：阶段顺序必须是
                                // `调色 → 精修 → 细节`，与两条 RAW 入口同序。
                                // 以前这里是「调色 → 细节」再由调用方补一趟精修，等于
                                // 「先锐化再磨皮」—— 磨皮把刚锐出的边缘糊掉，锐化量程被吃掉一半。
                                // 返回值必须接住：尺寸不匹配 = 这一帧不是成品。
                                EditEngine.renderIntoSrgb(
                                    bmp, src.bitmap, p, renderRetouch, mask,
                                    faceAnchor = faceAnchor,
                                    landmarks = landmarks.orEmpty(),
                                    personMask = personMask, layers = layerStack,
                                    notesOut = retouchNotes
                                )
                            }
                        }
                        // `reused` 用引用相等判定，不重算一遍尺寸条件：回收决策完全依赖
                        // 「这张位图是不是借来的」，重算等于多一处可能与上面那次判断不一致的地方。
                        // 借来的那一块是双缓冲的备用块（`renderSpare`），**归属权不在本协程**。
                        RenderBatch(
                            bmp = bmp,
                            reused = bmp === spare,
                            epoch = epochAtStart,
                            completed = completed,
                            ms = (System.nanoTime() - renderT0) / 1_000_000
                        )
                        }
                } catch (c: CancellationException) {
                    // 协程被取消（换图 / 退出编辑器）不是错误，必须原样抛出。
                    throw c
                } catch (t: Throwable) {
                    // ⚠️ 这一段里 `Bitmap.createBitmap`（11MB 级）、ML 推理、`EditEngine.renderInto*`、
                    // `RetouchLayer.apply`、`target.copy` 全都可能抛 —— 33MP 分配失败是 `OutOfMemoryError`
                    // （一个 `Error`，不是 `Exception`）。以前这里**没有兜底**，异常会取消整个
                    // `LaunchedEffect(imported)` ⇒ 这张图之后再也不重渲，界面停在旧帧上、状态栏无任何提示，
                    // 只能退回再进来。而 `CameraBatch` 早有 `catch Throwable`，两边口径不一致。
                    DebugLog.e(
                        DebugLog.TAG_EDIT, "render batch failed",
                        mapOf("err" to (t.message ?: t.javaClass.simpleName), "epoch" to epochAtStart)
                    )
                    status = EditorStatus(
                        StatusKind.Error,
                        "渲染失败（${t.javaClass.simpleName}），可退回后重试或换一张照片"
                    )
                    return@collect
                }
                // ⚠️ 出锁后的第一件事是**确认这一批还算不算一帧成品**。两个条件缺一不可。
                //
                // 1. `batch.epoch != imageEpoch.get()` —— 「没人要了」：用户完全可能在渲染的这几百
                //    毫秒里退出了编辑器或换了图，那样写回去就等于让用户先看到上一张照片
                //    （这比崩溃更隐蔽，因为它看起来只是「慢了半拍」）。
                // 2. `!batch.completed` —— 「压根没画完」（2026-10-01 第七轮真机反馈修）。
                //    这是**两个不同的维度**，过去只判了第 1 个，于是把半成品当了成品：
                //    `renderIntoLinear` 被取消时是**正常返回 `false`**（不是抛异常），
                //    那一帧只写了前 k 带、下半截还是上一张照片的像素。它一上屏就是
                //    「上下颜色不一致的横线」，而每帧 k 不同 ⇒ 拖动时闪动、像有扫描条纹。
                //    **判据必须取渲染器自报的完成位**，不能拿「这一批有没有被取消」反推 ——
                //    `imageEpoch` 跟踪的是**图片**代次，拖参数它一次都不会变。
                if (!batch.completed || batch.epoch != imageEpoch.get()) {
                    // 丢弃这一批。⚠️ 回收规则是**不对称**的，别写反：
                    // - `reused == false`：这张位图是本次新建、只有本协程持有 ⇒ 必须自己回收，
                    //   否则「拖完滑块立刻点返回」每来一次就漏一张代理图（约 11MB）；
                    // - `reused == true`：它是借来的 `renderSpare`，归属权不在本协程 ⇒
                    //   **绝不回收** —— 它还要当下一次渲染的写入目标，回收它等于把双缓冲拆成单缓冲。
                    //   （它里面留着半张图也无所谓：它此刻**不在画面上**，而 `renderSpare` 的唯一
                    //   读者就是这个渲染协程；只要下一批渲染画完，它就被整幅重写 —— 而「画完」
                    //   本身正是上面 `completed` 把关的那件事，所以「上屏的图一定是完整帧」这条
                    //   不变量不依赖它此刻的内容。）
                    if (!batch.reused) batch.bmp.recycle()
                    return@collect
                }
                val target = batch.bmp
                // 渲染完成后再赋值并递增 stamp：位图是**原位**被写满的，
                // 不触发重组的话 Compose 会一直显示赋值时那一帧（预览空白）。
                //
                // 双缓冲交换就在这一行：刚算好的那块换到前台，旧的**前台**块降级为下一批的写入目标。
                //
                // ⚠️ 这里读 `rendered` 是安全的：能走到这一行说明 `imageEpoch` 没变，而唯一会在
                // 别处改它的 `onBack` 一定会先推进代次 ⇒ 从进锁前到现在没有别人动过它。
                // 另外本段全程没有挂起点（`rendered =` / `renderSpare =` 都是快照写），
                // 所以「读旧值 → 换前台 → 定备用」这三步之间不可能插进另一批渲染。
                //
                // 尺寸与本次不符（换图）时干脆置空：那种场合它早已在 `onBack` 里退役并回收，
                // 这里的置空只是兜底 —— 宁可下一批多分配一次，也不能把一块尺寸不对的缓冲留成写入目标。
                val previous = rendered
                rendered = target
                renderSpare = if (
                    previous != null && previous !== target &&
                    previous.width == w && previous.height == h
                ) {
                    previous
                } else {
                    null
                }
                if (baselinePending) {
                    // 首次渲染用的参数就是 `EditParams()`（导入那一刻刚重置过），所以**这一帧本身就是零编辑图**，
                    // 直接留一份副本当对比基准即可 —— 不必为了对比再单独跑一趟渲染（代理图也要几百毫秒）。
                    //
                    // ⚠️ 刻意在**当前线程同步复制**，不切 `Dispatchers.Default`：
                    // 切线程会引入挂起点，而本协程仍可能在换图时被取消 ——
                    // 一旦在复制期间被取消，`compareBase` 永远是 null，「按住看原图」会静默退化成
                    // 拿解码预览图对比（正是这次要修的 bug）。复制量约 11MB、一次性、且紧跟在
                    // 一次几百毫秒的渲染之后，同步复制的代价可以忽略。
                    //
                    // 这里回收旧的 `compareBase` **不需要**进 `renderMutex`：它的读者只有主线程
                    // （编辑器预览绘制），没有任何后台协程读写它 —— 没有第二个线程就没有竞态可防。
                    // `rendered` 不同：它有后台写者，所以它的回收必须进锁（见 `onBack`）。
                    baselinePending = false
                    // ⚠️ 这里**当前必然是 null**（导入路径在置 `baselinePending` 之前刚把
                    // `compareBase` 摘掉），所以这是一条死分支 —— 但它是给未来留的入口，
                    // 一旦有人从这里补基线，裸 `recycle()` 就是一次 use-after-recycle。
                    // 加 `isRecycled` 守卫把这条陷阱堵掉。
                    compareBase?.let { if (!it.isRecycled) it.recycle() }
                    compareBase = target.copy(Bitmap.Config.ARGB_8888, false)
                }
                renderStamp++
                autoMaskNote = autoMaskNoteOut
                // R1：把 RetouchLayer 透出的具体降级原因（如拉腿背景复杂未生效）附上。
                val extraNotes = if (retouchNotes.isEmpty()) "" else "；" + retouchNotes.distinct().joinToString("；")
                liquifyNote = liquifyNoteOut + extraNotes
                // `ms` = 单帧渲染耗时（**完整帧**才算）。真机反馈「滑参数卡不卡」要看的就是它：
                // 拖动时预览每秒能上几帧，直接由这个数决定（`conflate` 只留最新快照，不排队）。
                DebugLog.d(
                    DebugLog.TAG_EDIT, "render done",
                    mapOf(
                        "w" to target.width, "h" to target.height,
                        "stamp" to renderStamp, "ms" to batch.ms, "layers" to layerList.size
                    )
                )
            }
    }

    val openInEditor: (Uri) -> Unit = { uri ->
        DebugLog.i(DebugLog.TAG_IMPORT, "pick", mapOf("uri" to DebugLog.shortUri(uri)))
        // 会话持久化（v0.7.2）：拿可持久化授权（SAF/Photo Picker 都带 persistable 标志；
        // 个别机型 picker 拒绝 ⇒ SecurityException，按「不可恢复」处理即可）。同时清掉
        // 上一条会话记录 —— 新图导入即新会话，旧记录不能在「新导入解码失败」时复活。
        runCatching {
            context.contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
        // 只清「活动一次性凭据」；最近项目档案按 srcUri 独立保留，换图不再抹掉历史进度。
        SessionStore.clear(context)
        scope.launch {
            loading = true
            status = EditorStatus(StatusKind.Info, "正在解码…")
            // ⚠️ 换图时必须释放**上一张**的 ARW 临时缓存（65MB/张）：`copyToCache` 每次都新建
            // `rawbridge_<nanoTime>.arw`，而 `releaseCache` 原先只有 `onBack` 一个调用点
            // ⇒ 连续打开 10 张 ARW 就在 cacheDir 里堆约 650MB，而且这些文件 mtime 很新、
            // 不容易被系统 trim 掉。放在解码**之前**取旧值：此时 `imported` 还是上一张。
            val staleRaw = imported?.rawCachePath
            // 取消必须原样上抛（Decoder 内部已按同一纪律 rethrow），runCatching 会把它
            // 重新吞掉、伪装成「无法解码该文件」——这里用显式 catch 与之对齐。
            val dec = try {
                Decoder.decodeToProxy(context, uri, profile.proxyLongEdge)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                DebugLog.w(
                    DebugLog.TAG_DECODE, "decode failed",
                    mapOf("uri" to DebugLog.shortUri(uri), "err" to (t.message ?: t.javaClass.simpleName))
                )
                null
            }
            if (dec == null) {
                loading = false
                status = EditorStatus(StatusKind.Error, "无法解码该文件")
                DebugLog.w(DebugLog.TAG_DECODE, "decode failed", mapOf("uri" to DebugLog.shortUri(uri)))
            } else {
                // 换图：作废在途渲染批次，并登记「等第一次渲染完成后留一份新基线」。
                // `baselinePending` 必须在 `imported = dec` **之前**设好 —— 渲染副作用以
                // `imported` 为 key，赋值后马上就会重启，可能抢在下一行之前跑完。
                imageEpoch.incrementAndGet()
                val staleBase = compareBase
                compareBase = null
                baselinePending = true
                if (staleBase != null) {
                    // 回收进 `renderMutex`：它可能与上一批在途渲染并发（读者是主线程的预览绘制，
                    // 但写者仍是渲染协程，所以口径与 `onBack` 一致）。
                    // ⚠️ 与 onBack 的 A4 修复**同口径**补上 `withFrameNanos`（审计 B-6）：
                    // `asImageBitmap` 包装可能还留在「换图那一帧」的最后组合里 —— 无锁竞争时
                    // `withLock` 不挂起，同步回收会抢在重组应用之前。先等当前帧结束再进锁，
                    // 与退出编辑器的回收顺序完全一致。
                    scope.launch {
                        withFrameNanos { }
                        renderMutex.withLock { staleBase.recycle() }
                    }
                }
                withContext(Dispatchers.Default) {
                    MlMaskProvider.invalidate()
                    MlFaceProvider.invalidate()
                    MlLandmarkProvider.invalidate()
                }
                loading = false
                imported = dec
                pristineDecoded = dec
                rotationQuarterTurns = 0
                cropRect = null
                // 在途旋转协程作废（同 editorOnBack 的口径）：编辑器内再导图时，
                // 旧图的旋转可能还在跑，晚到的写回会把 `imported` 盖回旧图。
                rotationEpoch.incrementAndGet()
                srcUri = uri
                // 异步释放上一张的 ARW 缓存（不阻塞解码收尾；IO 磁盘操作用 IO 调度器）
                if (staleRaw != null && staleRaw != dec.rawCachePath) {
                    scope.launch(Dispatchers.IO) { ArwFullDecoder.releaseCache(staleRaw) }
                }
                history.reset()
                params = EditParams()
                retouch = RetouchState()
                // 换图必须清空对象层：它们是**上一张照片**的分割结果上建出来的作用域，
                // 留在这里会让新图凭空多出几层（而且用的还是旧图的参数口径）。
                // `objectScopesAvailable` 不需要在这里复位：上面那个探测 effect 自己会先置 false
                // 再按新图的结果置位。
                layers = emptyList()
                brushStrokes = emptyList()
                retouchTool = "none"
                inpaintSpots = emptyList()
                brushToolUndo.clear(); inpaintToolUndo.clear(); eraseToolUndo.clear()
                inpaintRadius = 0.01f
                eraseRadius = 0.02f
                // brushRadius 与 inpaintRadius 同口径复位（编辑器内再导图时同样适用）
                brushRadius = 0.04f
                activePresetId = "none"
                // 预设缩略图同 editorOnBack 的口径：换图后、新缩略图算完前，
                // 不能让旧图的缩略图顶着新预设的名字显示（审计 B-5）
                presetThumbs = emptyMap()
                autoMaskNote = ""
                emptyScopeNote = ""
                liquifyNote = ""
                // 上限提示位随新会话复位（新图的描迹计数从 0 开始，上限重新可达）
                brushCapNotified = false
                inpaintCapNotified = false
                // 上一张的导出回执不能带进新会话：卡片盖在新照片上、分享的还是旧图 uri
                exportReceipt = null
                exportReceiptDims = null
                status = if (dec.linear != null) {
                    EditorStatus(StatusKind.Info, "RAW 已按 16-bit 线性管线载入")
                } else {
                    EditorStatus()
                }
                // 编辑器内再导图（Photo Picker）时已处于 Editor —— replaceTop 防止栈里
                // 堆叠两层 Editor（否则 onBack 一次退不出）。
                if (nav.current == AppScreen.Editor) nav.replaceTop(AppScreen.Editor)
                else nav.push(AppScreen.Editor)
                DebugLog.i(
                    DebugLog.TAG_DECODE,
                    "decoded",
                    mapOf(
                        "w" to dec.width, "h" to dec.height, "raw" to dec.isRaw,
                        "mime" to dec.mime, "linear" to (dec.linear != null)
                    )
                )
            }
        }
    }

    val photoLauncher = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        uri?.let(openInEditor)
    }
    val arwLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(openInEditor)
    }

    // T2：编辑器的退出流程提升为函数级 lambda —— 系统返回键（BackHandler）与
    // 顶栏「返回」按钮共用**同一条**安全回收路径。此前只有按钮走 onBack，
    // 系统返回没有任何处理（预测性返回手势下会直接退出 Activity）。
    val editorOnBack: () -> Unit = {
                        // 退出前立即落盘当前会话：防抖（1.2s）窗口内退出时，nav 变化会让下方
                        // 防抖收集器按「不在编辑器」直接跳过保存 ⇒ 最后一次编辑丢失。
                        val leavingUri = srcUri
                        if (leavingUri != null && imported != null) {
                            val (leavingTimeline, leavingPos) = history.exportTimeline()
                            val leavingDocs = leavingTimeline.map {
                                EditDocument(
                                    params = it.params, retouch = it.retouch, layers = it.layers,
                                    rotationQuarterTurns = it.rotationQuarterTurns,
                                    crop = it.crop
                                )
                            }
                            // 同步落盘：紧接返回后冷启动也必须读到这份快照
                            val leavingRecord = sessionRecordOf(leavingUri, leavingDocs, leavingPos)
                            runBlocking(Dispatchers.IO) {
                                persistMutex.withLock {
                                    SessionStore.save(context, leavingRecord)
                                    ProjectArchive.upsert(
                                        context, leavingRecord, leavingRecord.updatedAtMs
                                    )
                                }
                            }
                        }
                        // ⚠️ 退出编辑器是这个文件里最危险的一段回收，请按下面的顺序读。
                        //
                        // 触发场景非常常见：拖完滑块**立刻**点返回。此刻渲染协程正在
                        // `Dispatchers.Default` 上往 `rendered` 里写像素，而 `recycle()` 释放的
                        // 正是那块 native 像素内存 —— 两者并发就是 use-after-free：
                        // 表现为 native 崩溃，Java 层的 try/catch 兜不住，也留不下可读的堆栈。
                        //
                        // 三道保护，缺一不可：
                        // ① 推进代次 —— 在途渲染即使算完也不会写回（否则用户退出后再进来，
                        //    先看到的会是上一张照片）；
                        // ② 先摘引用、后回收 —— 主线程同步置 null，UI 立刻不再绘制它们；
                        //    回收延后到锁被授予时，返回键不会被在途渲染堵住几百毫秒；
                        // ③ 回收动作进 `renderMutex` —— 与所有像素写入串行化。
                        //    这是唯一能**证明**「回收那一刻没有写者」的办法，而「窗口很小」
                        //    不是理由：这个回收每次退出都会跑。
                        imageEpoch.incrementAndGet()
                        // 导出期间 `rendered` 还可能被编码路径读（拿不到全分辨率时的降级分支
                        // 会直接拿它去编码）—— 那段时间它的归属权是**共享的**，手动回收必须等导出结束。
                        // 用「导出中就不手动回收」而不是「给导出加锁」：导出要跑几秒，
                        // 让预览渲染去等它会把编辑器卡成幻灯片；这几张图交给 GC 是更划算的交换。
                        // ⚠️ `renderSpare` 必须与 `rendered` **同口径**一起退役：它同样是
                        // 「渲染协程写、生命周期由这一把锁管」的缓冲（见双缓冲那一段）。
                        // 漏掉它的后果有两层：每退出一次编辑器漏一块 11MB；而且那块缓冲里
                        // 还留着上一张照片的像素，下一次导入会把它当作写入目标，画面先脏一拍。
                        // T2：回收**决策**收进 EditorSessionLifecycle（纯函数，有单测）——
                        // 「导出期间不手动回收」不再是 1300 行里的一段注释，而是一个有名字的判据。
                        val retired: List<Bitmap> = EditorSessionLifecycle.planRetirement(
                            exporting, listOfNotNull(rendered, compareBase, renderSpare)
                        )
                        rendered = null
                        compareBase = null
                        renderSpare = null
                        baselinePending = false
                        if (retired.isNotEmpty()) {
                            scope.launch {
                                // A4 修复：先等**当前帧**结束再回收。旧写法在无锁竞争时
                                // `withLock` 不挂起 ⇒ 可能在 `editorOpen=false` 那次重组
                                // 应用之前就同步回收，而 `asImageBitmap` 包装还在组合里
                                //（低概率绘制已回收位图）。`withFrameNanos` 保证回收发生在
                                // 退出帧之后 —— 与「先摘引用、后回收」的顺序互补。
                                withFrameNanos { }
                                EditorSessionLifecycle.retireInLock(renderMutex, retired) { it.recycle() }
                            }
                        }
                        // 磁盘删除与导入路径（openInEditor 里 staleRaw 的释放）同口径：走 IO
                        // 调度器，别在主线程给返回手势加一拍磁盘 I/O。
                        val rawPathToRelease = imported?.rawCachePath
                        if (rawPathToRelease != null) {
                            scope.launch(Dispatchers.IO) {
                                ArwFullDecoder.releaseCache(rawPathToRelease)
                            }
                        }
                        // 退出编辑器：清掉 ML 缓存（下次打开重新推理，避免用错图）。
                        scope.launch(Dispatchers.Default) {
                            MlMaskProvider.invalidate()
                            MlFaceProvider.invalidate()
                            MlLandmarkProvider.invalidate()
                        }
                        // ⚠️ 刻意**不**回收 `src.bitmap`（导入代理图）。它与上面两张的关键区别是
                        // **读者不唯一**：预览渲染、预设缩略图、导出、ML 推理都要读它。
                        // 手动回收就得穷举全部读者并逐个串行化，漏掉任何一个都换来一次 native 崩溃；
                        // 而它只有约 11MB（2048×1366 ARGB_8888），与 33MP 全幅的 131MB
                        // 根本不是一个量级。交给 GC 是正确性明显更高的选择 —— GC 只在这张图
                        // 确实无人引用时才释放，不会误伤在途的读者。
                        //
                        // 上面的 `rendered` / `compareBase` 之所以仍走手动回收，正是因为它们的
                        // 读写者**只有渲染协程自己**：生命周期明确，一把锁就能管住。
                        imported = null
                        pristineDecoded = null
                        rotationQuarterTurns = 0
                        cropRect = null
                        // ⚠️ 与 imageEpoch 同一道工序：作废在途旋转协程的写回资格。旋转是
                        // 百毫秒级异步 —— 若退出后它才算完，会把刚被清空的 `imported`
                        // 复活成一块无人管理的新位图（泄漏 + 状态错位）。
                        rotationEpoch.incrementAndGet()
                        srcUri = null
                        retouch = RetouchState()
                        // 对象层与 retouch 同口径一起清（下一次导入本来也会清，这里是为了不让
                        // 「退出编辑器后仍留着一批上一张图的层」这种状态存在哪怕一帧的机会）。
                        layers = emptyList()
                        brushStrokes = emptyList()
                        retouchTool = "none"
                        inpaintSpots = emptyList()
                        brushToolUndo.clear(); inpaintToolUndo.clear(); eraseToolUndo.clear()
                        inpaintRadius = 0.01f
                        eraseRadius = 0.02f
                        // brushRadius 与 inpaintRadius 同口径复位：描迹已清、半径却沿用
                        // 上一张调过的值，是新会话里「一上来画笔粗细就不对」的来源。
                        brushRadius = 0.04f
                        activePresetId = "none"
                        // 预设缩略图也是**会话态**（审计 B-5）：44 张按上一张照片渲染的 192px
                        // 位图 (~6.5MB) 若不释放，回首页后一直被引用着；且下一张照片导入后、
                        // 新缩略图算完前，`PresetThumbRow` 会按 id 把**旧图**的缩略图显示成新预设的
                        // 预览 —— 「所见非所得」。与 exportReceipt 同一道复位工序。
                        presetThumbs = emptyMap()
                        autoMaskNote = ""
                        emptyScopeNote = ""
                        liquifyNote = ""
                        renderStamp = 0
                        brushCapNotified = false
                        inpaintCapNotified = false
                        // 导出回执 / 状态条是**编辑器会话态**：残留的「已导出」卡会盖在
                        // 下一张照片上，且卡上的「分享」分享的还是上一张图的 uri；
                        // 首页 message（= status.text）同理会残留上一会话的编辑器文案。
                        exportReceipt = null
                        exportReceiptDims = null
                        status = EditorStatus()
                        // v0.7.5（流程审计 J2-P1）：退出**不再清会话记录** —— 首页
                        // 「继续上次编辑」入口依赖它（误触返回不再等于数十分钟工作全损）。
                        // 记录的清除点收敛为：新导入 / 恢复成功后。
                        nav.pop()
    }
    // Q5：会话级旋转 —— 从 pristine 重推导 imported（bitmap + linear 一次性重排，零累积损失），
    // 替换 imported ⇒ 渲染协程 / ML 探测 / 缩略图 / compareBase 全部经 `LaunchedEffect(imported)`
    // 自动重启，全链路同转。导出端：sRGB 在全分辨率解码后预旋转；RAW 在 renderLinearFile 输出后
    // 一次性旋转，蒙版/液化锚点经 EditRotation 逆映射（RotatedMask 装饰器）保持位置一致。
    //
    // ⚠️ 旋转是异步写回（百毫秒级），而 `rotationQuarterTurns` 在发起时**同步**更新：
    // 快速连点会并发多个旋转协程、完成顺序不定 —— 若不加护栏，最后写进 `imported` 的
    // 可能是较早一次点击的结果，状态里的圈数与实际位图错位，导出端的蒙版/液化锚点
    // 映射（全部按 rotationQuarterTurns 计算）就会「所见非所得」。护栏沿用本文件
    // `imageEpoch` 的代次口径：每次发起推进代次，只有**最新代次**的协程允许写回。
    // v0.8.0：会话几何重推导（旋转 q × 裁剪 rect 复合）—— pristine → 旋转 → 裁剪。
    // bitmap + linear 一次性完成（零累积损失），替换 imported ⇒ 渲染协程 / ML 探测 /
    // 缩略图 / compareBase 全部经 `LaunchedEffect(imported)` 自动重启，全链路一致。
    // epoch 护栏沿用旋转的口径：发起时同步改状态，只有最新代次允许写回。
    // ———— 零编辑对比基线（「按住看原图」与分割对比的「之前」那一侧）————
    //
    // 为什么必须**单独渲染**一份，而不是抓「下一帧」：
    // 导入路径抓首帧可行（那一刻 params 刚重置成 `EditParams()`），但旋转 / 裁剪 / 会话恢复
    // 之后 params 已经是**已编辑**的，抓下一帧会让「之前」变成「编辑后」，对比看似坏了
    // （v0.7.5 J4-P2 在恢复路径上刻意避开的正是这件事）。
    // 而只把 `compareBase` 置 null 又不够：`EditorScreen` 会退回 `original`（= 解码预览图），
    // RAW 的预览走 linear 管线，拿解码图当原图是导入路径注释里点名的缺陷。
    // ⇒ 统一走这里：按预览的**同一条分支**渲染一次零编辑帧，代价是每次离散动作多一次
    // 后台预览级渲染（几百毫秒）。
    // 「这份基线是哪份源图渲出来的」—— 用于去重：撤销/重做跨旋转·裁剪边界时会连发多趟
    // `rederiveSession`，每趟都重跑一次预览级渲染（≈11MB + 几百毫秒）纯属浪费。
    // 用 `AtomicReference` 而不是快照状态：它只是控制位，不需要驱动重组。
    val baselineToken = remember { java.util.concurrent.atomic.AtomicReference<Bitmap?>(null) }
    // ⚠️ 写成**局部函数**而不是 `val ... : (DecodedImage) -> Unit = { … }`：
    // 赋给属性的 lambda 没有隐式标签，`return@launchZeroEditBaseline` 编译不过
    // （CI run 47663381577 实证：`Unresolved label`）。
    fun launchZeroEditBaseline(dec: DecodedImage) {
        if (baselineToken.get() === dec.bitmap && compareBase != null) return
        baselineToken.set(dec.bitmap)
        val rotEpoch = rotationEpoch.get()
        val imgEpoch = imageEpoch.get()
        scope.launch {
            val base = withContext(Dispatchers.Default) {
                // ⚠️ 目标尺寸必须与预览渲染**同口径**（`src.linear?.width ?: src.bitmap.width`）：
                // RAW 的 `linear` 是独立算的线性代理尺寸，与 `bitmap`（内嵌 JPEG 占位）不同。
                // 用 `bitmap` 的尺寸去接 `renderIntoLinear` 会被 `EditEngine` 首行的尺寸校验
                // 直接判 false ⇒ 基线恒为 null ⇒ RAW 静默退回解码占位图（正是要修的缺陷）。
                val w = dec.linear?.width ?: dec.bitmap.width
                val h = dec.linear?.height ?: dec.bitmap.height
                val target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                val cancelled = { rotationEpoch.get() != rotEpoch || imageEpoch.get() != imgEpoch }
                val ok = if (dec.linear != null) {
                    EditEngine.renderIntoLinear(target, dec.linear, EditParams(), isCancelled = cancelled)
                } else {
                    EditEngine.renderIntoSrgb(target, dec.bitmap, EditParams(), isCancelled = cancelled)
                }
                if (ok) target else { target.recycle(); null }
            }
            // 换图 / 再转一次 / 退出编辑器都会让这份基线过期：身份校验比代次更严，
            // 它同时覆盖「`imported` 已被别处换掉」这条路径。
            if (base == null || imported?.bitmap !== dec.bitmap) {
                base?.recycle()
                return@launch
            }
            val stale = compareBase
            compareBase = base
            if (stale != null) {
                // 回收纪律与导入路径一致：先等当前帧结束（`asImageBitmap` 包装可能还留在
                // 最后一次组合里），再进 `renderMutex` 与所有像素写者串行化。
                //
                // ⚠️ `withFrameNanos` 是**真实挂起点**：挂起期间别的路径（`rederiveSession`
                // 的置空回收 / `onBack` 的 `planRetirement`）可能已经把同一块位图收走了。
                // 这里必须再问一次 `isRecycled`，否则就是一次 double-recycle 崩溃。
                withFrameNanos { }
                renderMutex.withLock { if (!stale.isRecycled) stale.recycle() }
            }
        }
    }

    val rederiveSession: (Int, CropRect?) -> Unit = { q, rect ->
        val pristine = pristineDecoded
        val target = ((q % 4) + 4) % 4
        if (pristine != null) {
            rotationQuarterTurns = target
            val myEpoch = rotationEpoch.incrementAndGet()
            val cropping = rect != null && !rect.isFullFrame
            if (cropping) {
                status = EditorStatus(StatusKind.Info, "正在应用裁剪…")
            } else if (target != 0) {
                status = EditorStatus(StatusKind.Info, "正在旋转…")
            }
            scope.launch {
                val geom = withContext(Dispatchers.Default) {
                    val bmp0 = pristine.bitmap
                    val rot = if (target == 0) {
                        bmp0
                    } else {
                        val m = Matrix().apply { postRotate((target * 90f) % 360f) }
                        Bitmap.createBitmap(bmp0, 0, 0, bmp0.width, bmp0.height, m, true)
                    }
                    // 裁剪：pristine 矩形映射进旋转空间，按像素窗口裁位图与 16-bit 母版
                    val rectRot = if (cropping) {
                        EditCrop.rectToRotated(rect!!, target, bmp0.width, bmp0.height)
                    } else {
                        null
                    }
                    val win = rectRot?.let { EditCrop.renderWindow(it, rot.width, rot.height) }
                    val cropped = if (win != null && (win[2] != rot.width || win[3] != rot.height)) {
                        Bitmap.createBitmap(rot, win[0], win[1], win[2], win[3])
                    } else {
                        rot
                    }
                    val lin = pristine.linear?.let { lin0 ->
                        val r = if (target == 0) lin0 else lin0.rotateQuarter(target)
                        if (rectRot != null) EditCrop.cropLinear(r, rectRot) else r
                    }
                    Pair(cropped, lin)
                }
                if (rotationEpoch.get() != myEpoch) return@launch
                val (cropped, lin) = geom
                // v0.9.x（旋转/裁剪后对比基线不刷新）：`imported` 换了，旧的 `compareBase`
                // 仍是**旧朝向 / 旧画幅**的零编辑渲染图 ⇒ 「按住看原图」与分割对比都在拿
                // 上一版几何做比较（画面会整体歪掉，裁剪后更是左右对不上）。
                // 必须在换 `imported` **之前**摘引用（渲染副作用以 `imported` 为 key，
                // 赋值后马上重启，可能抢在下一行之前跑完 —— 与导入路径同一条纪律）。
                //
                // ⚠️ **刻意不置 `baselinePending`**：那会让下一批渲染（用的是**已编辑**的
                // params）把自己拷成新基线 ⇒ 「按住看原图」变成「编辑后 vs 编辑后」，对比看似坏了。
                // 这正是 v0.7.5（流程审计 J4-P2）在恢复路径上刻意避开的那件事（见 `restoreSession`）。
                // 置 null 之后 `EditorScreen` 会回落到 `original`（= 新的旋转/裁剪后源图），
                // 朝向与画幅都是对的，且仍是「未编辑」的图。
                //
                // 回收纪律与导入路径逐字一致：先等当前帧结束（`asImageBitmap` 包装可能还留在
                // 「换图那一帧」的最后组合里），再进 `renderMutex` 与所有像素写者串行化。
                val staleBase = compareBase
                compareBase = null
                if (staleBase != null) {
                    scope.launch {
                        withFrameNanos { }
                        renderMutex.withLock { staleBase.recycle() }
                    }
                }
                val next = DecodedImage(
                    bitmap = cropped,
                    mime = pristine.mime,
                    width = cropped.width,
                    height = cropped.height,
                    isRaw = pristine.isRaw,
                    linear = lin,
                    rawCachePath = pristine.rawCachePath
                )
                imported = next
                status = EditorStatus()
                launchZeroEditBaseline(next)
            }
        }
    }
    val applySessionRotation: (Int) -> Unit = { q -> rederiveSession(q, cropRect) }
    // v0.8.0：应用/清除裁剪。[uiRect] 在**当前预览空间**（可能已是上次裁剪的结果）——
    // 先复合回全幅、再转 pristine 空间存档。裁剪是编辑：进撤销栈。
    val onCropApply: (CropRect?) -> Unit = apply@{ uiRect ->
        val pristine = pristineDecoded ?: return@apply
        val rect = when {
            uiRect == null || uiRect.isFullFrame -> null
            else -> {
                val q = rotationQuarterTurns
                val prev = cropRect
                val fullRot = if (prev != null && !prev.isFullFrame) {
                    EditCrop.rectToRotated(prev, q, pristine.bitmap.width, pristine.bitmap.height)
                } else {
                    null
                }
                val inFull = if (fullRot != null) EditCrop.composeRects(uiRect, fullRot) else uiRect
                EditCrop.rectToUnrotated(inFull, q, pristine.bitmap.width, pristine.bitmap.height)
            }
        }
        val normalized = rect?.takeIf { !it.isFullFrame }
        if (normalized != cropRect) {
            cropRect = normalized
            rederiveSession(rotationQuarterTurns, normalized)
            history.push(EditSnapshot(params, retouch, layers, rotationQuarterTurns, crop = normalized)); historyRev++
            clearExportSuccess()
        }
    }
    val onRotate: () -> Unit = {
        val newQ = (rotationQuarterTurns + 1) % 4
        applySessionRotation(newQ)
        // 旋转是编辑的一部分：进撤销栈（撤销/重做会经 applySnapshot 恢复旋转）
        history.push(EditSnapshot(params, retouch, layers, rotationQuarterTurns = newQ, crop = cropRect)); historyRev++
        clearExportSuccess()
    }
    BackHandler(enabled = editorOpen) { editorOnBack() }

    // ———— 会话恢复（v0.7.2，§19.4 遗留项落地：进程死亡后无缝续上）————
    //
    // 冷启动读到存档 ⇒ 清除（一次性凭据）→ 重新解码源图 → 从 pristine 重推旋转 →
    // 重建整条时间线（含撤销/重做位置）→ 进编辑器。与 openInEditor 的差异只有两处：
    // 历史来自存档而非 reset，以及旋转经 applySessionRotation 的既有代次护栏重推。
    // 权限凭据失效（部分机型 picker 拒绝持久授权 / 相册被删）⇒ 解码失败按「无会话」处理，
    // 状态行明说，不留幽灵会话。
    // v0.7.5（流程审计 J2-P1）：恢复入口从「冷启动一次性」升级为**可随时触发** ——
    // 用户在编辑器误触返回后，首页的「继续上次编辑」胶囊就是回到会话的路。
    //
    // ⚠️ v0.9.x（「继续上次编辑」是死按钮）：存档**绝不缓存在 Compose 状态里**。
    // 旧版把 `SessionStore.load` 的结果放进 `pendingRestore`，而它是一次性消费的
    // （读完即置 null），`SessionStore.clear` 全仓却只在**导入路径**调用 ⇒ 首页胶囊常驻、
    // 第二次点没有任何反应。现在每次触发都**回读**存档（磁盘 I/O + JSON 解码走
    // `Dispatchers.IO`，不压在组合期），恢复成功后才清档。
    val restoreSession: (SessionRecord) -> Unit = { record ->
        scope.launch {
            loading = true
            status = EditorStatus(
                StatusKind.Info,
                if (record.updatedAtMs > 0L) "正在打开最近项目…" else "正在恢复上次的编辑会话…"
            )
            val uri = Uri.parse(record.srcUri)
            val dec = try {
                Decoder.decodeToProxy(context, uri, profile.proxyLongEdge)
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                DebugLog.w(
                    DebugLog.TAG_DECODE, "session restore decode failed",
                    mapOf("uri" to record.srcUri, "err" to (t.message ?: t.javaClass.simpleName))
                )
                null
            }
            if (dec == null) {
                // 解码失败 = 会话作废：必须清档，否则这条死记录会让每次冷启动都重跑
                // 恢复并报错，首页「继续上次编辑」也永远消不掉。
                withContext(Dispatchers.IO) {
                    SessionStore.clear(context)
                    if (record.updatedAtMs > 0L) ProjectArchive.remove(context, record.srcUri)
                }
                loading = false
                status = EditorStatus(StatusKind.Error, "上次会话的照片已无法访问，已开新会话")
                return@launch
            }
            imageEpoch.incrementAndGet()
            srcUri = uri
            imported = dec
            pristineDecoded = dec
            rotationQuarterTurns = 0
            cropRect = null
            // v0.7.5（流程审计 J4-P2）曾在这里刻意**不**抓对比基线 —— 那时的抓法是「留一份
            // 下一帧」，而恢复后的首帧用的是已编辑参数 ⇒「按住看原图」变成编辑后 vs 编辑后。
            // 现在改走 `launchZeroEditBaseline`：它**单独渲染**一份零编辑帧，与 params 无关。
            // ⚠️ 但**不能在这里无条件起**：下面若走 `applySessionRotation`（有旋转/裁剪），
            // 它会自增 `rotationEpoch` 把这份基线判死（白跑一次渲染），并且自己会起一份新的。
            // ⇒ 只在「不重推导」时由这里起。
            history.reset()
            // v0.7.3（审计 P2-1）：per-step rotation 从每步文档恢复（旧版把最终旋转
            // 盖到每一步上 ⇒ 「撤销回旋转之前」在恢复后失效）。
            val timeline = record.timeline.map { doc ->
                EditSnapshot(
                    params = doc.params, retouch = doc.retouch, layers = doc.layers,
                    rotationQuarterTurns = doc.rotationQuarterTurns,
                    crop = doc.crop
                )
            }
            history.importTimeline(timeline, record.position)
            val current = history.current
            params = current.params
            retouch = current.retouch
            layers = current.layers
            // v0.9.x（存档口径补齐到编辑口径）：画笔蒙版 / 祛瑕描迹 / 半径 / 预设选中态
            // 此前不入存档 ⇒ 恢复出来的画面与存档前不一致（蒙版没了、预设高亮没了）。
            // 它们是**会话级工具态**，只进存档、**不进撤销栈**（见 `SessionRecord` 的 KDoc）。
            brushStrokes = record.brushStrokes
            brushRadius = record.brushRadius
            inpaintSpots = record.inpaintSpots.ifEmpty {
                record.inpaintStrokes.map { InpaintSpot(it.first, it.second, record.inpaintRadius) }
            }
            brushToolUndo.clear(); inpaintToolUndo.clear(); eraseToolUndo.clear()
            inpaintRadius = record.inpaintRadius
            eraseRadius = record.eraseRadius
            activePresetId = record.activePresetId
            brushCapNotified = false
            inpaintCapNotified = false
            val restoreRot = history.current.rotationQuarterTurns
            // v0.8.0：裁剪先置状态再重推导（applySessionRotation 复合当前裁剪）
            cropRect = history.current.crop
            if (restoreRot != 0 || cropRect != null) {
                applySessionRotation(restoreRot)   // 重推导路径自己会起零编辑基线
            } else {
                launchZeroEditBaseline(dec)
            }
            loading = false
            status = EditorStatus(
                StatusKind.Info,
                if (record.updatedAtMs > 0L) "已打开最近项目" else "已恢复上次的编辑会话"
            )
            // 恢复成功即清「活动凭据」，但项目档案继续保留（可从首页最近列表再次进入）。
            withContext(Dispatchers.IO) {
                persistMutex.withLock {
                    SessionStore.clear(context)
                    ProjectArchive.upsert(
                        context,
                        sessionRecordOf(uri, record.timeline, record.position),
                        System.currentTimeMillis()
                    )
                }
            }
            nav.push(AppScreen.Editor)
            DebugLog.i(
                DebugLog.TAG_EDIT, "session restored",
                mapOf("steps" to timeline.size, "position" to record.position, "rot" to record.rotationQuarterTurns)
            )
        }
    }
    val resumeSession: () -> Unit = {
        scope.launch {
            // 每次触发都**回读**存档 —— 别依赖一次性缓存（那正是「死按钮」的成因）。
            val record = withContext(Dispatchers.IO) { SessionStore.load(context) }
            if (record == null) {
                // 胶囊是常驻入口，没有存档时必须明说，而不是静默无反应。
                status = EditorStatus(StatusKind.Info, "没有可恢复的上次会话")
                return@launch
            }
            restoreSession(record)
        }
    }
    // 冷启动自动恢复：**必须是一个 effect**，且「先 load 再恢复」。
    // 旧版拆成两个 `LaunchedEffect(Unit)`：前一个在 `withContext(IO)` 处挂起，后一个
    // 立刻跑、读到还没填好的 `pendingRestore`（null）直接返回 ⇒ 冷启动自动恢复**静默失效**。
    LaunchedEffect(Unit) {
        // v0.7.6（性能审计 P1-2）：磁盘 I/O + JSON 解码移出组合期（冷启动首帧前不放主线程阻塞工作）
        val record = withContext(Dispatchers.IO) { SessionStore.load(context) }
        // 没有存档时**不**写状态行：冷启动的首页不该凭空冒一句「没有可恢复的会话」。
        if (record != null) restoreSession(record)
    }

    // —— 会话持久化：编辑态变化防抖落盘（1.2s sample；单键覆盖写，无放大）——
    // 历史本身不可观察 ⇒ 借「历史操作必然伴随 params/retouch/layers/旋转/导航变化」
    // 这条不变式，用可观察态触发；落盘时现读时间线。
    LaunchedEffect(Unit) {
        snapshotFlow {
            // historyRev（审计 P3-5）：撤销/重做结构等值也必须触发重持久化
            //
            // ⚠️ v0.9.x（存档口径补齐）：画笔蒙版 / 祛瑕描迹 / 两个半径 / 预设选中态
            // 必须**在监听列表里**，否则「只画了蒙版没动参数」这类编辑根本不触发落盘，
            // 存档里也就没有蒙版 —— 恢复后画面与存档前不一致（见 `SessionRecord` 的 KDoc）。
            listOf(
                srcUri, rotationQuarterTurns, nav.current, params, retouch, layers, historyRev,
                brushStrokes, brushRadius, inpaintSpots, inpaintRadius, eraseRadius, activePresetId
            )
        }
            // v0.7.3（审计 P2-2）：debounce（静默 1.2s 才写）而非 sample（每 1.2s 必写一次）
            // —— 长拖动不再周期性落盘；编码挪到 Default（整条时间线的 JSON 在主线程 encode
            // 是 5-30ms 的周期性卡顿源）。
            .debounce(1200)
            .collect {
                val uri = srcUri ?: return@collect
                if (nav.current != AppScreen.Editor || loading) return@collect
                // 主线程捕获状态 → IO 编码 + commit 落盘（防抖已避开拖动期；
                // 项目档案用 commit 而非 apply，保证立刻冷启动也读得到）。
                val (timeline, position) = history.exportTimeline()
                val docs = timeline.map {
                    EditDocument(
                        params = it.params, retouch = it.retouch, layers = it.layers,
                        rotationQuarterTurns = it.rotationQuarterTurns,
                        crop = it.crop
                    )
                }
                val record = sessionRecordOf(uri, docs, position)
                withContext(Dispatchers.IO) {
                    persistMutex.withLock {
                        SessionStore.save(context, record)
                        ProjectArchive.upsert(context, record, record.updatedAtMs)
                    }
                }
            }
    }

    // 「降低透明度」的 provide 提升到**两个分支之外**（审计 C-F11）：原版只包住
    // Workspace 分支，编辑器（文本最密、玻璃面最多的一屏）反而收不到 ——
    // AppSettings 的 KDoc 写的是「全 App 生效」，文档必须与实现一致。
    // 编辑页是强制深色 + 自画 Surface，玻璃 tint 经 rememberGlassTint 读这个开关。
    CompositionLocalProvider(LocalLowTransparency provides settings.lowTransparency) {
    // UI 优化批次：编辑页进出不再整屏硬切明暗——Crossfade 240ms 过渡
    // （浅色首页 ↔ 深色工作台之间给眼睛一个缓冲；分支语义与原 if/else 一致）。
    Crossfade(targetState = editorOpen, animationSpec = tween(240), label = "editorRoute") { editorOpen ->
    if (editorOpen) {
        val src = imported
        // `val src = imported` 后必须再判一次 null：`imported` 是被多个 lambda 捕获并修改的
        // 局部 `var`，Kotlin 不允许对它做智能转换，只有拷进局部 val 才能安全解包。
        if (src != null) {
            // ⚠️ 撤销/重做必须**三层一起回填**。曾经只回填 params + retouch，于是：
            // ① 拖完对象层滑块 → 提交 → 撤销，画面上那层纹丝不动（而 `history.current.layers`
            //    已经变了）；② 之后再提交一次，`push` 记录的是错的「当前」；
            // ③ 连续撤销到栈底后 `history.current.layers` 与界面 `layers` 永久漂移。
            // 这与 `EditModel.kt` 里警告的「撤销一次，全部对象层消失」是同一类**接线漏项** ——
            // 抽成这一个局部 lambda，就是为了让「漏一层」这件事只有一处可发生。
            val applySnapshot: (EditSnapshot) -> Unit = { s ->
                params = s.params
                retouch = s.retouch
                layers = s.layers
                // Q5：撤销/重做恢复旋转；v0.8.0 裁剪同口径（先置 cropRect 再重推导，
                // applySessionRotation 复合当前裁剪状态）。
                if (s.rotationQuarterTurns != rotationQuarterTurns || s.crop != cropRect) {
                    cropRect = s.crop
                    applySessionRotation(s.rotationQuarterTurns)
                }
                activePresetId = "none"
            }
            // 编辑页**强制深色**：照片必须是页面上唯一的彩色主体（`docs/UI_DESIGN.md` §8 决策点 1）。
            PixelCakeWorkspaceTheme {
                EditorScreen(
                    original = src.bitmap,
                    // 「按住看原图」的基准：零编辑渲染图（首次渲染后留下的副本）。
                    compareBase = compareBase,
                    rendered = rendered,
                    renderVersion = renderStamp,
                    params = params,
                    retouch = retouch,
                    retouchTool = retouchTool,
                    brushRadius = brushRadius,
                    inpaintRadius = inpaintRadius,
                    eraseRadius = eraseRadius,
                    inpaintCount = inpaintSpots.size,
                    autoMaskEnabled = settings.autoMask,
                    wbAmbience = settings.wbAmbience,
                    onWbAmbienceChange = { settings.wbAmbience = it },
                    presetAdaptive = settings.presetAdaptive,
                    onPresetAdaptiveChange = { settings.presetAdaptive = it },
                    // 两条**独立通道**在这里合并成一句（v0.9.x）：
                    // `autoMaskNote` = 渲染协程每批写的「自动蒙版是否生效」；
                    // `emptyScopeNote` = 对象探测一次性写的「灰色作用域」说明。
                    // 合并只发生在显示端 —— 状态本身互不覆盖，那句说明才不会再一闪即逝。
                    autoMaskNote = listOf(emptyScopeNote, autoMaskNote)
                        .filter { it.isNotBlank() }
                        .joinToString(" · "),
                    liquifyNote = liquifyNote,
                    presets = allPresets,
                    activePresetId = activePresetId,
                    customPresets = customPresets,
                    canSaveCurrentPreset = params != EditParams() || retouch != RetouchState(),
                    onSaveCurrentPreset = { name ->
                        // 保存是元操作：不改 params/retouch，因此**不进撤销栈**（与「套用预设」不同）。
                        val cp = CustomPreset.capture(name, params, retouch, System.currentTimeMillis())
                        persistCustomPresets(customPresets + cp)
                        activePresetId = cp.id
                        DebugLog.i(DebugLog.TAG_EDIT, "custom preset saved",
                            mapOf("name" to name, "id" to cp.id, "count" to (customPresets.size + 1)))
                    },
                    onDeleteCustomPreset = { id ->
                        persistCustomPresets(customPresets.filterNot { it.id == id })
                        if (activePresetId == id) activePresetId = "none"
                    },
                    onRotate = onRotate,
                    onCropApply = onCropApply,
                    hasCrop = cropRect?.isFullFrame == false,
                    onImportPresets = { uri ->
                        scope.launch {
                            // v0.7.3（安全审计 低-1）：预设文件 5MB 上限 —— 用户被诱导导入
                            // 超大「预设」时 readText() 全量进内存会 OOM（DoS 本 App）。
                            val text = withContext(Dispatchers.IO) {
                                runCatching {
                                    val afd = context.contentResolver.openAssetFileDescriptor(uri, "r")
                                    val size = afd?.use { it.length } ?: -1L
                                    if (size < 0 || size > 5L * 1024 * 1024) return@runCatching null
                                    context.contentResolver.openInputStream(uri)
                                        ?.bufferedReader()?.use { it.readText() }
                                }.getOrNull()
                            }
                            // v0.9.x：两条失败路径此前**只写 DebugLog**（用户界面上完全静默）——
                            // 用户点了「导入预设」，然后什么都没发生，只能反复再点。改走状态行报错。
                            if (text == null) {
                                DebugLog.w(
                                    DebugLog.TAG_EDIT, "preset import failed (unreadable or >5MB)",
                                    mapOf("uri" to uri.toString())
                                )
                                status = EditorStatus(
                                    StatusKind.Error,
                                    "预设导入失败：文件无法读取或超过 5MB"
                                )
                                return@launch
                            }
                            val imported = CustomPresets.decode(text)
                            if (imported.isEmpty()) {
                                DebugLog.w(DebugLog.TAG_EDIT, "preset import failed (not a preset file)",
                                    mapOf("uri" to uri.toString()))
                                status = EditorStatus(
                                    StatusKind.Error,
                                    "预设导入失败：这不是有效的预设文件"
                                )
                                return@launch
                            }
                            val merged = CustomPresets.withFreshIdsWhereTaken(imported, customPresets)
                            persistCustomPresets(customPresets + merged)
                            status = EditorStatus(StatusKind.Info, "已导入 ${merged.size} 套预设")
                            DebugLog.i(DebugLog.TAG_EDIT, "preset imported", mapOf("count" to merged.size))
                        }
                    },
                    presetThumbs = presetThumbs,
                    // 对象作用域（批次 5）：可用性来自上面的预热探测；层列表是编辑状态的一部分。
                    objectScopesAvailable = objectScopesAvailable,
                    objectMasks = objectMasks,
                    // 与渲染协程同一缓存键：复用同一次人脸推理，且换图/退出必失效
                    faceCacheKey = mlCacheKey(
                        srcUri, src.bitmap.width, src.bitmap.height, imageEpoch.get()
                    ),
                    // P1-2 A2：直方图扫描与渲染/回收共用同一把锁（use-after-recycle 护栏）。
                    renderMutex = renderMutex,
                    // U4：图里没有对象的作用域在 chip 行逐个禁用。
                    emptyScopes = emptyScopes,
                    layers = layers,
                    canUndo = history.canUndo,
                    canRedo = history.canRedo,
                    // 历史丝带（UI 3.0 §09）：只报「第几步」。
                    // ⚠️ 跳步之后**必须** `applySnapshot` —— `seekTo` 只搬栈，
                    // 不碰界面持有的 params/retouch/layers；漏了这一步，界面会停在原处
                    // 而栈已经跑到另一格，正是 §7 里记过的「栈与界面永久漂移」同款。
                    historyStep = history.step,
                    historyDepth = history.depth,
                    onSeekHistory = { idx ->
                        if (history.seekTo(idx)) {
                            applySnapshot(history.current)
                            historyRev++
                            clearExportSuccess()
                        }
                    },
                    status = status,
                    exporting = exporting,
                    exportReceipt = exportReceipt,
                    exportedDims = exportReceiptDims,
                    onDismissExportReceipt = { exportReceipt = null },
                    exportFormat = settings.exportFormat,
                    jpegQuality = settings.jpegQuality.value,
                    exportLongEdge = settings.exportLongEdge,
                    // 换尺寸档 = 上一次导出结果不再代表「当前设置」——与换格式同口径清成功态
                    //（此前只有换格式清，两条口径不一致：切档后 Sheet 仍写着「已导出 / 再导一次」）。
                    onExportLongEdgeChange = { settings.exportLongEdge = it; clearExportSuccess() },
                    onParamChange = {
                        // F08：拖动过程中只更新参数，不进撤销栈
                        //
                        // ⚠️ 这里收到的**只是整图**参数：对象层的写入走下面的 `onLayersChange`
                        // （`EditorScreen` 的 `writeParams` 已按当前作用域分好路）。
                        // 若哪天有人在 `EditorScreen` 里把两者接错，表现是「拖对象层的滑块，
                        // 整图的参数在变」—— 画面会动，但动的是错的地方。
                        params = it
                        if (activePresetId != "none") activePresetId = "none"
                        clearExportSuccess()
                    },
                    // 强度环专用通道（运行时审计 P1-1）：写参数但**不清 activePresetId** ——
                    // 强度环是预设的一部分；撤销栈由环松手时的 onParamCommit 入栈。
                    onPresetParams = { params = it; historyRev++; clearExportSuccess() },
                    onParamCommit = { history.push(EditSnapshot(params, retouch, layers, rotationQuarterTurns, crop = cropRect)); historyRev++; clearExportSuccess() },
                    onRetouchChange = {
                        retouch = it
                        if (activePresetId != "none") activePresetId = "none"
                        clearExportSuccess()
                    },
                    // 强度环专用 retouch 写回（v0.9.x 跨文件契约）：与 `onRetouchChange` 的唯一区别
                    // = **不清 activePresetId**。强度环是预设的一部分 —— 旧版走 `onRetouchChange`，
                    // 第一格拖动就把预设取消、环在指下消失（节点销毁，连 commit 都发不出）。
                    onPresetRetouch = { retouch = it },
                    onRetouchCommit = { history.push(EditSnapshot(params, retouch, layers, rotationQuarterTurns, crop = cropRect)); historyRev++; clearExportSuccess() },
                    // 图层变更（拖动中）只改状态；离散动作由 `onLayersCommit` 单独入栈
                    //（两者分开的理由与 `onParamChange` / `onParamCommit` 完全一样：
                    // 拖动过程中每帧都入栈会把撤销栈撑爆）。
                    //
                    // 刻意**不**清 `activePresetId`：预设只描述「整图参数 + 人像精修」，
                    // 对象层是并列的结构 ⇒ 改层不算「偏离预设」（见 `PresetParams` 的说明）。
                    onLayersChange = { layers = it; clearExportSuccess() },
                    onLayersCommit = { history.push(EditSnapshot(params, retouch, layers, rotationQuarterTurns, crop = cropRect)); historyRev++; clearExportSuccess() },
                    onToolChange = { retouchTool = it },
                    onToolGestureStart = {
                        gestureBrushBefore = brushStrokes
                        gestureInpaintBefore = inpaintSpots
                        gestureEraseBefore = retouch.blemishExclusions
                    },
                    onToolGestureEnd = {
                        gestureBrushBefore?.let { before ->
                            if (before != brushStrokes) { brushToolUndo.record(before); toolUndoRev++ }
                        }
                        gestureInpaintBefore?.let { before ->
                            if (before != inpaintSpots) { inpaintToolUndo.record(before); toolUndoRev++ }
                        }
                        gestureEraseBefore?.let { before ->
                            if (before != retouch.blemishExclusions) { eraseToolUndo.record(before); toolUndoRev++ }
                        }
                        gestureBrushBefore = null
                        gestureInpaintBefore = null
                        gestureEraseBefore = null
                    },
                    onToolUndo = {
                        when (retouchTool) {
                            "skin" -> brushToolUndo.undo(brushStrokes)?.let { prev -> brushStrokes = prev; toolUndoRev++ }
                            "blemish" -> inpaintToolUndo.undo(inpaintSpots)?.let { prev -> inpaintSpots = prev; toolUndoRev++ }
                            "blemishErase" -> eraseToolUndo.undo(retouch.blemishExclusions)?.let {
                                retouch = retouch.copy(blemishExclusions = it); toolUndoRev++
                            }
                        }
                        clearExportSuccess()
                    },
                    onToolRedo = {
                        when (retouchTool) {
                            "skin" -> brushToolUndo.redo(brushStrokes)?.let { next -> brushStrokes = next; toolUndoRev++ }
                            "blemish" -> inpaintToolUndo.redo(inpaintSpots)?.let { next -> inpaintSpots = next; toolUndoRev++ }
                            "blemishErase" -> eraseToolUndo.redo(retouch.blemishExclusions)?.let {
                                retouch = retouch.copy(blemishExclusions = it); toolUndoRev++
                            }
                        }
                        clearExportSuccess()
                    },
                    toolCanUndo = run {
                        val rev = toolUndoRev
                        when (retouchTool) {
                            "skin" -> brushToolUndo.canUndo
                            "blemish" -> inpaintToolUndo.canUndo
                            "blemishErase" -> eraseToolUndo.canUndo
                            else -> false
                        }
                    },
                    toolCanRedo = run {
                        val rev = toolUndoRev
                        when (retouchTool) {
                            "skin" -> brushToolUndo.canRedo
                            "blemish" -> inpaintToolUndo.canRedo
                            "blemishErase" -> eraseToolUndo.canRedo
                            else -> false
                        }
                    },
                    onBrushStroke = { nx, ny ->
                        // 节流：与上一描迹太近则忽略；并设条数上限，防蒙版重建爆炸。
                        val last = brushStrokes.lastOrNull()
                        val far = last == null ||
                            (nx - last.first) * (nx - last.first) + (ny - last.second) * (ny - last.second) >= MIN_STROKE_DIST2
                        if (far) {
                            if (brushStrokes.size < MAX_BRUSH_STROKES) {
                                brushStrokes = brushStrokes + (nx to ny)
                                clearExportSuccess()
                            } else if (!brushCapNotified) {
                                // 到上限后新笔触被**静默丢弃**（v0.9.x）：用户只会看到「还在画，蒙版却不动了」。
                                // 给**一次**提示 —— 描迹回调是 60~120Hz 的，逐帧写状态行会把状态行刷爆。
                                brushCapNotified = true
                                status = EditorStatus(
                                    StatusKind.Info,
                                    "画笔蒙版已达 $MAX_BRUSH_STROKES 点上限，后续笔触不再生效；可清除蒙版后重画"
                                )
                            }
                        }
                    },
                    onBrushRadiusChange = { brushRadius = it; clearExportSuccess() },
                    onInpaintStroke = { nx, ny ->
                        if (inpaintSpots.size < MAX_BRUSH_STROKES) {
                            val last = inpaintSpots.lastOrNull()
                            if (last == null || (nx - last.nx) * (nx - last.nx) + (ny - last.ny) * (ny - last.ny) >= MIN_STROKE_DIST2) {
                                inpaintSpots = inpaintSpots + InpaintSpot(nx, ny, inpaintRadius)
                                clearExportSuccess()
                            }
                        } else if (!inpaintCapNotified) {
                            inpaintCapNotified = true
                            status = EditorStatus(
                                StatusKind.Info,
                                "祛瑕描迹已达 $MAX_BRUSH_STROKES 点上限，后续笔触不再生效；可清除后重画"
                            )
                        }
                    },
                    onInpaintRadiusChange = { inpaintRadius = it; clearExportSuccess() },
                    onEraseRadiusChange = { eraseRadius = it; clearExportSuccess() },
                    onClearMask = {
                        if (brushStrokes.isNotEmpty()) brushToolUndo.record(brushStrokes)
                        brushStrokes = emptyList(); brushCapNotified = false; toolUndoRev++; clearExportSuccess()
                    },
                    onClearInpaint = {
                        if (inpaintSpots.isNotEmpty()) inpaintToolUndo.record(inpaintSpots)
                        inpaintSpots = emptyList(); inpaintCapNotified = false; toolUndoRev++; clearExportSuccess()
                    },
                    onAutoMaskChange = { settings.autoMask = it },
                    onPreset = { p ->
                        historyRev++
                        params = p.params
                        retouch = p.retouch
                        activePresetId = p.id
                        // ⚠️ **刻意不动 `layers`**：预设给的是一套整图参数 + 人像精修，
                        // 而对象层是用户按**这张图的具体内容**搭出来的结构（「背景压暗」「面部提亮」）。
                        // 换个调色风格不该把这张图的分区结构拆掉 —— 那与「选一个作为起点」的语义相反。
                        // 但 `layers` 仍要进快照，否则这一步的撤销会把已有的层抹掉。
                        history.push(EditSnapshot(params, retouch, layers, rotationQuarterTurns, crop = cropRect))
                        clearExportSuccess()
                    },
                    onReset = {
                        historyRev++
                        params = EditParams()
                        retouch = RetouchState()
                        // 「重置」= 回到刚导入的状态 ⇒ 对象层也一起清（它同样是编辑的一部分）。
                        layers = emptyList()
                        brushToolUndo.record(brushStrokes)
                        inpaintToolUndo.record(inpaintSpots)
                        brushStrokes = emptyList()
                        inpaintSpots = emptyList()
                        toolUndoRev++
                        brushCapNotified = false
                        inpaintCapNotified = false
                        activePresetId = "none"
                        history.push(EditSnapshot(params, retouch, layers, rotationQuarterTurns, crop = cropRect))
                        clearExportSuccess()
                    },
                    onUndo = {
                        if (history.undo()) {
                            applySnapshot(history.current)
                            historyRev++
                            clearExportSuccess()
                        }
                    },
                    onRedo = {
                        if (history.redo()) {
                            applySnapshot(history.current)
                            historyRev++
                            clearExportSuccess()
                        }
                    },
                    onExport = {
                        // ⚠️ 这三行必须在 `scope.launch` **之前同步执行**，不能留在协程体里。
                        // `onBack` 靠 `exporting` 判断「导出的降级路径可能正在读 `rendered`，
                        // 此刻不能手动回收它」。若 `exporting = true` 落在协程里，
                        // 从「点导出」到「协程真正开跑」之间就存在一个窗口 ——
                        // 此刻点返回会立刻回收 `rendered`，而导出协程随后才去读它，
                        // 那是一次 native 层的 use-after-free。
                        exporting = true
                        exportCancelled.set(false)
                        status = EditorStatus(StatusKind.Info, "正在生成导出…")
                        scope.launch {
                            // 这里再判一次 null 是防御性的（编辑器只在 `imported != null` 时才组合出来）。
                            // ⚠️ 但这个分支必须**把 `exporting` 收回去**：上面那三行已经把 `exporting`
                            // 置成了 true，若在这里直接 return，按钮会永久停在「导出中」——
                            // 而且退出编辑器并不会清它，用户下次进来看到的还是「导出中」。
                            val decoded = imported
                            if (decoded == null) {
                                exporting = false
                                status = EditorStatus(StatusKind.Error, "没有可导出的图片")
                                return@launch
                            }
                            // 绑定成非空局部量：下面 `img.` 有十几处调用点，
                            // 全部依赖智能转换会让这段代码对「中间插一句赋值」极其敏感。
                            val img = decoded
                            // 在主线程捕获 retouch/mask 状态，避免跨线程读快照状态
                            val rt = retouch
                            // tonal 参数同批捕获：下面两处渲染入口都跑在 Dispatchers.Default，
                            // 直接读 `params` 既违反本文件自己的「Default 线程不读快照状态」纪律，
                            // 也会让导出在用户拖滑块时用到与预览不一致的参数。
                            val tonalParams = params
                            // 对象作用域图层（批次 5）：导出必须与预览用**同一套层参数**
                            // —— 这是「预览所见 = 导出所得」在对象层上的前提。
                            val layerList = layers
                            val strokes = brushStrokes
                            val radius = brushRadius
                            val inpSpots = inpaintSpots
                            val autoOn = settings.autoMask
                            // 在主线程把格式/质量/缓存键取出来：Dispatchers.Default 里不应读 Compose 快照状态
                            val fmt = settings.exportFormat
                            // v0.8.1 导出尺寸档位：0 = 原始（设备档位上限），2048/1080 = 分享档。
                            // 裁剪/旋转后按比例缩放（归一化窗口与尺寸无关）。
                            val exportEdge = if (settings.exportLongEdge > 0) settings.exportLongEdge else profile.fullResLongEdge
                            val quality = settings.jpegQuality.value
                            // P0-2 M-1：EXIF 回写的来源。在主线程捕获（Default 线程不读快照状态，
                            // 与 fmt/quality 同一条纪律）。
                            val exportSrcUri = srcUri
                            // 旋转/裁剪是 Compose 快照状态，必须在主线程（进入 withContext 之前）
                            // 捕获：否则长导出期间用户点旋转/裁剪，同一趟导出的蒙版映射与最终
                            // 旋转会用上两个不同圈数（且违反「Default 线程不读快照状态」纪律）。
                            val exportRotation = rotationQuarterTurns
                            val exportCrop = cropRect
                            val mlKey = mlCacheKey(srcUri, img.bitmap.width, img.bitmap.height, imageEpoch.get())
                            // 降级导出（拿不到全分辨率时用当前预览）的兜底位图**必须在主线程、
                            // 进入 withContext 之前**取好，两个理由：
                            // ① 跨线程读 Compose 快照状态本身就是错的；
                            // ② 更要命的是 `rendered ?: img.bitmap` —— 用户在导出期间点返回时，
                            // `onBack` 已把 `rendered` 置为 null，于是 `?:` 会落到**完全没有编辑的
                            // 代理图**上，而状态行照样显示「已导出（代理分辨率）」。
                            // 用户拿到的是错的图且毫不知情 —— 这比直接报错危险得多。
                            val proxyFallback = rendered
                            // A1 取证：导出起点（此刻蒙版/包围盒缓冲都还没分配）
                            DebugLog.i(DebugLog.TAG_EDIT, "export begin", memorySnapshot(context))
                            var failure: String? = null
                            // v0.9.x：回执「尺寸」必须报**实际导出位图**的尺寸。
                            // 旧版用 `fitLongEdge(pristineDecoded…)` —— 而 `pristineDecoded` 是
                            // **未旋转、未裁剪**的导入基准（`rederiveSession` 只换 `imported`，不更新它），
                            // 于是裁剪之后回执仍然报未裁剪的尺寸，与用户拿到的文件对不上。
                            // 这里是普通局部 var（不是快照状态），在 Default 线程里写是安全的。
                            var exportedSize: Pair<Int, Int>? = null
                            val result: Pair<Uri?, String> = try {
                                withContext(Dispatchers.Default) {
                                    // 用主线程捕获的局部值遮蔽快照状态：本块内所有对这两个名的读取都来自局部 val，
                                    // 既消除跨线程读快照，也保证整趟导出几何口径一致。
                                    val rotationQuarterTurns = exportRotation
                                    val cropRect = exportCrop
                                    val rawPath = img.rawCachePath
                                    if (rawPath != null) {
                                        // 全分辨率 RAW：边解码边分带渲染，不把 196MB 线性图搬进堆。
                                        // Q5：蒙版/液化/图层在**未旋转空间**渲染（ewU/ehU = 原始朝向尺寸），
                                        // 渲染完成后一次性旋转到会话方向 —— 蒙版经 RotatedMask 装饰器映射采样坐标，
                                        // 与预览（旋转空间）所见一致。
                                        val (ewU, ehU) = fitLongEdge(pristineDecoded?.width ?: img.width, pristineDecoded?.height ?: img.height, exportEdge)
                                        // v0.8.0 自由裁剪：矩形在 pristine（未旋转）空间 —— RAW 渲染也在该空间，
                                        // 零转换直用；分带窗口按裁剪收窄（暗角/颗粒按裁剪后画幅算，与 sRGB/预览一致）。
                                        // 蒙版/描迹/锚点全部换算到**裁剪后未旋转** (cwU, chU) 尺寸。
                                        val useCrop = cropRect?.takeIf { !it.isFullFrame }
                                        val (cwU, chU) = if (useCrop != null) EditCrop.croppedSize(useCrop, ewU, ehU) else (ewU to ehU)
                                        // 预览阶段的 ML 蒙版按 key 复用；resampleTo 只换尺寸、共享网格（无整幅分配）。
                                        val mlMask = if (autoOn) MlMaskProvider.skinMaskFor(context, img.bitmap, mlKey) else null
                                        // Q5：ML 蒙版网格在**旋转后（预览）空间** —— 渲染在未旋转空间采样，
                                        // 用 RotatedMask 装饰器映射（256×256 正方形网格 = 纯下标重排，零损失）。
                                        val mlMaskRender = if (rotationQuarterTurns != 0 && mlMask != null) {
                                            RotatedMask(mlMask, rotationQuarterTurns, cwU, chU)
                                        } else {
                                            mlMask
                                        }
                                        // Q5：画笔描迹在旋转后（预览）空间采集 —— 逆映射到未旋转空间建栅格。
                                        val unrotStrokes = if (rotationQuarterTurns != 0) {
                                            strokes.map { (u, v) ->
                                                EditRotation.unmapNormPoint(u, v, rotationQuarterTurns, cwU, chU)
                                            }
                                        } else {
                                            strokes
                                        }
                                        val mask = buildSkinMask(cwU, chU, unrotStrokes, radius, mlMaskRender)
                                        val renderRetouch = buildRenderRetouch(rt, cwU, chU, inpSpots)
                                        // 对象作用域图层（批次 5）：按**导出分辨率**重建。
                                        // 代价可以忽略：`ObjectMasks.maskFor` 的网格与目标尺寸无关，
                                        // `resampleTo(ew, eh)` 只换一个分母（零大分配），
                                        // 而每层只多一个 `PixelProgram`（几 KB 的 LUT）——
                                        // 换来的是暗角几何等依赖画面尺寸的量在导出尺寸下同样正确。
                                        val objMasks = if (layerList.isEmpty() &&
                                            !renderRetouch.needsPersonMask
                                        ) {
                                            null
                                        } else {
                                            MlMaskProvider.objectMasksFor(context, img.bitmap, mlKey)
                                        }
                                        // 批次 H 人物蒙版：同图层蒙版的旋转装饰口径
                                        val personMask = if (renderRetouch.needsPersonMask) {
                                            val m = objMasks?.maskFor(ObjectScope.Person)
                                            if (m != null && rotationQuarterTurns != 0) {
                                                RotatedMask(m, rotationQuarterTurns, cwU, chU)
                                            } else {
                                                m
                                            }
                                        } else {
                                            null
                                        }
                                        // Q5：图层蒙版在旋转后（预览）空间 —— RotatedMask 装饰器映射
                                        // 到未旋转渲染空间（网格为正方形，纯下标重排）。
                                        val layerStack = buildLayerStack(layerList, { sc ->
                                            val m = objMasks?.maskFor(sc)
                                            if (m != null && rotationQuarterTurns != 0) {
                                                RotatedMask(m, rotationQuarterTurns, cwU, chU)
                                            } else {
                                                m
                                            }
                                        }, cwU, chU)
                                        // 液化锚点（P1p-2c）：预览阶段若已跑过检测，这里直接命中 MlFaceProvider 缓存
                                        // （同一 mlKey）⇒ 零成本；锚点按**导出分辨率**重新换算（与预览尺寸不同）。
                                        val faceAnchor = if (beautyActive(renderRetouch)) {
                                            MlFaceProvider.facesFor(context, img.bitmap, mlKey)?.firstOrNull()?.let {
                                                // Q5：检测在旋转后（预览）空间 —— 锚点逆映射到未旋转渲染空间
                                                val a = RetouchLayer.FaceAnchor.fromDetection(
                                                    it, img.bitmap.width, img.bitmap.height, cwU, chU
                                                )
                                                if (a != null && rotationQuarterTurns != 0) {
                                                    val m = EditRotation.mapAnchorToRender(
                                                        a.faceX, a.faceY, a.eyeX, a.eyeY,
                                                        rotationQuarterTurns, cwU, chU
                                                    )
                                                    RetouchLayer.FaceAnchor(
                                                        faceX = m[0], faceY = m[1], eyeX = m[2], eyeY = m[3]
                                                    )
                                                } else {
                                                    a
                                                }
                                            }
                                        } else null
                                        // 批次 F 关键点：检测在旋转后（预览）帧、渲染在未旋转+裁剪帧，
                                        // 归一化坐标先逆旋转、再按裁剪窗口映射（LandmarkFrame）。
                                        // 拿不到（模型不可用/无脸）传空表：眼部/牙齿/修形整段跳过，
                                        // 预览侧已有降级文案，导出不静默假装生效。
                                        val exportLandmarks: List<FaceLandmarks> =
                                            if (renderRetouch.needsLandmarks) {
                                                val detFaces = MlFaceProvider.facesFor(
                                                    context, img.bitmap, mlKey
                                                )
                                                val rawLandmarks = if (!detFaces.isNullOrEmpty()) {
                                                    MlLandmarkProvider.landmarksFor(
                                                        context, img.bitmap, mlKey, detFaces
                                                    )
                                                } else {
                                                    null
                                                }
                                                val win = if (useCrop != null) {
                                                    EditCrop.renderWindow(useCrop, ewU, ehU)
                                                } else {
                                                    intArrayOf(0, 0, ewU, ehU)
                                                }
                                                rawLandmarks.orEmpty().map { face ->
                                                    LandmarkFrame.cropped(
                                                        LandmarkFrame.rotatedToUnrotated(
                                                            face, rotationQuarterTurns
                                                        ),
                                                        win[0], win[1], win[2], win[3], ewU, ehU
                                                    )
                                                }
                                            } else {
                                                emptyList()
                                            }
                                        // A1 取证：耗峰前一刻（画笔栅格已建，液化条带与包围盒尚未分配）
                                        DebugLog.i(DebugLog.TAG_EDIT, "raw export pre-render", memorySnapshot(context))
                                        val fullRendered = EditEngine.renderLinearFile(
                                            path = rawPath,
                                            maxLongSide = exportEdge,
                                            p = tonalParams,
                                            retouch = renderRetouch,
                                            mask = mask,
                                            faceAnchor = faceAnchor,
                                            landmarks = exportLandmarks,
                                            personMask = personMask,
                                            layers = layerStack,
                                            crop = useCrop
                                        ) { p ->
                                            if (p % 20 == 0 || p >= 100) {
                                                scope.launch(Dispatchers.Main) {
                                                    status = EditorStatus(StatusKind.Info, "正在生成导出… $p%")
                                                }
                                            }
                                            !exportCancelled.get()
                                        }
                                        // Q5：渲染在未旋转（且已按裁剪窗口收窄）空间完成（蒙版经 RotatedMask
                                        // 映射），这里一次性旋转到会话方向（导出低频，一次性重排可接受）。
                                        // v0.8.0：裁剪已在 renderLinearFile 带级完成，无需再裁位图。
                                        val full = if (fullRendered != null && rotationQuarterTurns != 0) {
                                            val m = Matrix().apply { postRotate((rotationQuarterTurns * 90f) % 360f) }
                                            Bitmap.createBitmap(fullRendered, 0, 0, fullRendered.width, fullRendered.height, m, true).also {
                                                if (it !== fullRendered) fullRendered.recycle()
                                            }
                                        } else {
                                            fullRendered
                                        }
                                        if (full == null) {
                                                                            null to "RAW 导出失败"
                                                                        } else {
                                                                            // v0.9.x：回执尺寸 = **实际导出位图**的尺寸
                                                                            //（已含旋转与裁剪），不再用未裁剪的 pristine 推算。
                                                                            exportedSize = full.width to full.height
                                                                            // ⚠️ `full` 是 33MP ≈ 132MB 的位图，`recycle()` 必须进 finally：
                                                                            // 下面 `Exporter.export`（compress）是 OOM 高发点，抛出去就泄漏一整块。
                                                                            try {
                                                                                val out = withContext(Dispatchers.IO) {
                                                                                    Exporter.export(
                                                                                        context, full, fmt, quality,
                                                                                        isCancelled = { exportCancelled.get() },
                                                                                        exifFrom = exportSrcUri
                                                                                    )
                                                                                }
                                                                                out to "全分辨率 RAW"
                                                                            } finally {
                                                                                full.recycle()
                                                                            }
                                                                        }
                                    } else {
                                        var fullBase: DecodedImage? = null
                                        var fullTarget: Bitmap? = null
                                        // R2：记录原始解码位图引用，旋转/裁剪生成新位图后在 finally 一并回收，
                                        // 避免 33MP 原始底图（~131MB）只丢引用等 GC。
                                        var rawDecodedBitmap: Bitmap? = null
                                        try {
                                            fullBase = srcUri?.let {
                                                val decoded = Decoder.decodeFullRes(context, it, exportEdge)
                                                if (decoded != null) rawDecodedBitmap = decoded.bitmap
                                                // Q5：会话旋转烘焙进全分辨率底图（与 EXIF 方向烘焙同一模式）
                                                // —— 下游蒙版/液化/参数全部在旋转后的空间一致工作。
                                                if (decoded != null && (rotationQuarterTurns != 0 || cropRect?.isFullFrame == false)) {
                                                    // Q5：会话旋转烘焙进全分辨率底图（与 EXIF 方向烘焙同一模式）
                                                    // —— 下游蒙版/液化/参数全部在旋转后的空间一致工作。
                                                    // v0.8.0：裁剪同块完成 —— 矩形映射进旋转空间按像素窗口裁位图，
                                                    // 渲染帧 = 裁剪后旋转空间，蒙版/描迹/锚点**零转换**直接可用。
                                                    val useCrop = cropRect?.takeIf { !it.isFullFrame }
                                                    val rot = if (rotationQuarterTurns != 0) {
                                                        val m = Matrix().apply { postRotate((rotationQuarterTurns * 90f) % 360f) }
                                                        Bitmap.createBitmap(decoded.bitmap, 0, 0, decoded.bitmap.width, decoded.bitmap.height, m, true)
                                                    } else {
                                                        decoded.bitmap
                                                    }
                                                    val rectRot = useCrop?.let {
                                                        EditCrop.rectToRotated(it, rotationQuarterTurns, decoded.bitmap.width, decoded.bitmap.height)
                                                    }
                                                    val win = rectRot?.let { EditCrop.renderWindow(it, rot.width, rot.height) }
                                                    val finalBmp = if (win != null && (win[2] != rot.width || win[3] != rot.height)) {
                                                        Bitmap.createBitmap(rot, win[0], win[1], win[2], win[3])
                                                    } else {
                                                        rot
                                                    }
                                                    if (finalBmp !== rot && rot !== decoded.bitmap) rot.recycle()
                                                    DecodedImage(
                                                        bitmap = finalBmp,
                                                        mime = decoded.mime,
                                                        width = finalBmp.width,
                                                        height = finalBmp.height,
                                                        isRaw = decoded.isRaw
                                                    )
                                                } else {
                                                    decoded
                                                }
                                            }
                                            if (fullBase != null) {
                                                // 尺寸先取出来：对象层要按**导出分辨率**建（见 RAW 分支的说明），
                                                // 所以「建层」必须排在 `renderIntoSrgb` 之前。
                                                val fw = fullBase.bitmap.width
                                                val fh = fullBase.bitmap.height
                                                fullTarget = Bitmap.createBitmap(
                                                    fw, fh, Bitmap.Config.ARGB_8888
                                                )
                                                // v0.9.x：回执尺寸 = 实际导出位图尺寸（已含旋转与裁剪）
                                                exportedSize = fw to fh
                                                val fobjMasks = if (layerList.isEmpty() &&
                                                    !rt.needsPersonMask
                                                ) {
                                                    null
                                                } else {
                                                    MlMaskProvider.objectMasksFor(context, img.bitmap, mlKey)
                                                }
                                                val flayerStack =
                                                    buildLayerStack(layerList, { sc -> fobjMasks?.maskFor(sc) }, fw, fh)
                                                // ⚠️ retouch 的三个参数必须**在** renderIntoSrgb **之前**算好：
                                                // 人像精修已经收进该函数内部（阶段顺序
                                                // `调色 → 精修 → 细节`，与两条 RAW 入口同序）。
                                                val fmlMask = if (autoOn) MlMaskProvider.skinMaskFor(context, img.bitmap, mlKey) else null
                                                val fmask = buildSkinMask(fw, fh, strokes, radius, fmlMask)
                                                val fretouch = buildRenderRetouch(rt, fw, fh, inpSpots)
                                                // 液化锚点（P1p-2c）：同上，按导出分辨率换算
                                                val fAnchor = if (beautyActive(fretouch)) {
                                                    MlFaceProvider.facesFor(context, img.bitmap, mlKey)?.firstOrNull()?.let {
                                                        RetouchLayer.FaceAnchor.fromDetection(
                                                            it, img.bitmap.width, img.bitmap.height, fw, fh
                                                        )
                                                    }
                                                } else null
                                                // 批次 F 关键点：检测帧 = 未裁剪旋转帧，
                                                // 渲染帧 = 裁剪后旋转帧（fw×fh）⇒ 只做裁剪窗口映射。
                                                // win/rot 在上方裁剪分支内算过但作用域已出，
                                                // 这里按同一口径重算窗口（纯几何，零分配级）。
                                                val fLandmarks: List<FaceLandmarks> =
                                                    if (fretouch.needsLandmarks) {
                                                        val detFaces = MlFaceProvider.facesFor(
                                                            context, img.bitmap, mlKey
                                                        )
                                                        val rawLandmarks =
                                                            if (!detFaces.isNullOrEmpty()) {
                                                                MlLandmarkProvider.landmarksFor(
                                                                    context, img.bitmap, mlKey, detFaces
                                                                )
                                                            } else {
                                                                null
                                                            }
                                                        val useCropF = cropRect?.takeIf { !it.isFullFrame }
                                                        val rectRotF = useCropF?.let {
                                                            EditCrop.rectToRotated(
                                                                it, rotationQuarterTurns,
                                                                img.width, img.height
                                                            )
                                                        }
                                                        // 未裁剪旋转帧尺寸：q 奇数宽高互换
                                                        val rotW = if (rotationQuarterTurns % 2 != 0) {
                                                            img.height
                                                        } else {
                                                            img.width
                                                        }
                                                        val rotH = if (rotationQuarterTurns % 2 != 0) {
                                                            img.width
                                                        } else {
                                                            img.height
                                                        }
                                                        val winF = rectRotF?.let {
                                                            EditCrop.renderWindow(it, rotW, rotH)
                                                        } ?: intArrayOf(0, 0, rotW, rotH)
                                                        rawLandmarks.orEmpty().map { face ->
                                                            LandmarkFrame.cropped(
                                                                face,
                                                                winF[0], winF[1], winF[2], winF[3],
                                                                rotW, rotH
                                                            )
                                                        }
                                                    } else {
                                                        emptyList()
                                                    }
                                                // A1 取证：整幅 retouch 前一刻（目标 Bitmap + 画笔栅格都在堆上，
                                                // 紧接着 beautyPhase 还会再开两份整幅级缓冲 ⇒ 这里是最可能的爆点）
                                                DebugLog.i(DebugLog.TAG_EDIT, "srgb export pre-retouch", memorySnapshot(context))
                                                // 局部名刻意**不叫** rendered：外层已有一个 Compose 状态 `rendered`，
                                                // 同名会被遮蔽，将来读代码的人极易误判自己在读哪个。
                                                val okFull = EditEngine.renderIntoSrgb(
                                                    fullTarget, fullBase.bitmap, tonalParams,
                                                    fretouch, fmask,
                                                    faceAnchor = fAnchor,
                                                    landmarks = fLandmarks,
                                                    personMask = if (fretouch.needsPersonMask) {
                                                        fobjMasks?.maskFor(ObjectScope.Person)
                                                    } else {
                                                        null
                                                    },
                                                    layers = flayerStack,
                                                    // P1-3 A3：sRGB 导出同样可取消（逐带检查）。
                                                    // 以前只有 RAW 路径能取消，JPEG/HEIF 的全分辨率渲染
                                                    // 是「点了取消也要跑完再压缩」的不可打断操作。
                                                    isCancelled = { exportCancelled.get() }
                                                )
                                                if (!okFull) null to "全分辨率渲染尺寸不匹配"
                                                else {
                                                    // B1「导出即回收」：compress 只需要渲染目标 ——
                                                    // 解码底图在此刻已经完成使命，先回收它，
                                                    // 编码期不再双持两张全幅（旗舰档 33MP：131MB×2 → 131MB）。
                                                    // 渲染期的双持是管线的固有代价，档位缓解见 ResolutionProfile。
                                                    fullBase.bitmap.recycle()
                                                    val out = withContext(Dispatchers.IO) {
                                                        Exporter.export(
                                                            context, fullTarget, fmt, quality,
                                                            isCancelled = { exportCancelled.get() },
                                                            exifFrom = exportSrcUri
                                                        )
                                                    }
                                                    out to "全分辨率"
                                                }
                                            } else if (proxyFallback != null) {
                                                // 降级导出：用**当前预览**那张，而不是「没有编辑的源图」。
                                                // `proxyFallback` 在主线程取好，这里只读局部 val，
                                                // 所以「导出期间用户点返回」不可能把它换成未编辑的图。
                                                exportedSize = proxyFallback.width to proxyFallback.height
                                                val out = withContext(Dispatchers.IO) {
                                                    Exporter.export(
                                                        context, proxyFallback, fmt, quality,
                                                        isCancelled = { exportCancelled.get() },
                                                        exifFrom = exportSrcUri
                                                    )
                                                }
                                                out to "代理分辨率（按当前预览）"
                                            } else {
                                                // 兜底也没了（预览已被释放）：必须**明确报错**，
                                                // 绝不能悄悄导出 `img.bitmap` —— 那是用户没编辑过的原图。
                                                null to "预览已释放，无法降级导出"
                                            }
                                        } finally {
                                            fullTarget?.recycle()
                                            fullBase?.bitmap?.recycle()
                                            val rawBmp = rawDecodedBitmap
                                            if (rawBmp != null && rawBmp !== fullBase?.bitmap && !rawBmp.isRecycled) {
                                                rawBmp.recycle()
                                            }
                                        }
                                    }
                                    }
                            } catch (c: CancellationException) {
                                // 取消（退出编辑器 / scope 被取消）不是失败，原样抛出。
                                throw c
                            } catch (t: Throwable) {
                                // ⚠️ 33MP 路径上的 OOM、Decoder/EditEngine 的 IllegalArgumentException…
                                // 以前这里**完全没有兜底**：异常会逃出协程，`exporting` 永不复位
                                // ⇒ 按钮永久停在「导出中」，而且 `onBack` 因为看到 `exporting == true`
                                // 会跳过位图回收，132MB 一起泄漏。OOM 是 `Error` 不是 `Exception`，
                                // 所以必须是 `Throwable`。
                                DebugLog.e(
                                    DebugLog.TAG_EDIT, "export threw",
                                    mapOf("err" to (t.message ?: t.javaClass.simpleName))
                                )
                                failure = t.javaClass.simpleName
                                null to "异常"
                            } finally {
                                // 无论成功、失败还是抛异常，`exporting` 都必须复位 ——
                                // 它同时是「导出期间不回收位图」的保护条件，漏复位等于把渲染判死。
                                exporting = false
                                DebugLog.i(DebugLog.TAG_EDIT, "export end", memorySnapshot(context))
                            }
                            val (exportedUri, label) = result
                            // 回执只在**真成功**时弹：`exportedUri != null` 已经排除了
                            // 「openOutputStream 返回 null」与「IS_PENDING 清不掉」两条静默失败路径
                            // （见 `Exporter.export` 的注释），所以这里不需要再判断一次。
                            if (exportedUri != null && !exportCancelled.get()) {
                                exportReceipt = exportedUri
                                // v0.7.5（流程审计 J5-P2）：回执报**导出真实尺寸**（全分辨率），
                                // 不是预览代理尺寸。
                                // v0.9.x：改成取**实际导出位图**的尺寸 —— 旧版用 `pristineDecoded`
                                // 推算，而它不随 `rederiveSession` 更新 ⇒ 裁剪后回执仍报未裁剪尺寸。
                                exportReceiptDims = exportedSize
                            }
                            status = when {
                                exportCancelled.get() -> EditorStatus(StatusKind.Info, "已取消导出")
                                exportedUri != null ->
                                    EditorStatus(StatusKind.Success, "已保存到相册（$label）")
                                else -> EditorStatus(
                                    StatusKind.Error,
                                    "导出失败（$label），可重试；仍失败可降一档长边或换 JPEG"
                                )
                            }
                            DebugLog.i(
                                DebugLog.TAG_EDIT, "export",
                                mapOf("ok" to (exportedUri != null), "tier" to label) + memorySnapshot(context)
                            )
                        }
                    },
                    onExportFormatChange = {
                        settings.exportFormat = it
                        // 换格式 = 上一次导出结果不再代表「当前设置」，把成功态清掉。
                        // 否则导出过 PNG 后再切到 JPEG，Sheet 还写着「已导出 / 再导一次」——
                        // 状态与设置脱节，正是让用户误判的那类不一致。
                        if (status.kind == StatusKind.Success) status = EditorStatus()
                    },
                    onCancelExport = {
                        exportCancelled.set(true)
                        status = EditorStatus(StatusKind.Info, "正在取消…")
                    },
                    onBack = editorOnBack,
                )
            }
        }
    } else {
        // 外壳：底部 2-Tab + 页面转场。编辑器**不套在这一层**（全屏工作台）。
        // 全屏相机页则**盖在这一层之上**、而不是替换它（v0.9.7）：
        // ① 它得盖住底部 Tab 条、够到屏幕底边 —— 挂在首页里的全屏层做不到，
        //    因为首页画在外壳的留白内容区里（走查截图实证：Tab 条压在相机页的吸底操作条上）；
        // ② 首页在下面保持组合，返回时不重建 —— 否则「接入后自动打开」的到场探测
        //    发现相机还插着，会把刚关掉的相机页立刻又推回来。
        Box(modifier = Modifier.fillMaxSize()) {
            AppShell(current = tab, onSelect = { tab = it }) { currentTab ->
                when (currentTab) {
                    PixelCakeTab.Darkroom -> HomeScreen(
                        settings = settings,
                        onResumeSession = { resumeSession() },
                        onOpenProject = { record -> restoreSession(record) },
                        onDeleteProject = { uri ->
                            scope.launch(Dispatchers.IO) { ProjectArchive.remove(context, uri) }
                        },
                        onImportPhoto = { photoLauncher.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                        onImportArw = { arwLauncher.launch(arrayOf("image/*", "application/octet-stream")) },
                        loading = loading,
                        // 首屏状态是**纯文案**（无类别取色需求）→ 取 .text 即可。
                        message = status.text,
                        onOpenCamera = {
                            if (nav.current != AppScreen.Camera) nav.push(AppScreen.Camera)
                        }
                    )

                    // 设置页直接持有 `AppSettings`：读写都走同一份状态，写即持久化。
                    // 逐项展开成参数的话，每加一个设置项都要改三处（AppRoot / 签名 / 调用点），
                    // 而它们之间没有任何语义差别 —— 属于会被遗忘的机械改动。
                    PixelCakeTab.Settings -> SettingsScreen(settings = settings)
                }
            }

            AnimatedVisibility(
                visible = cameraOpen,
                enter = fadeIn(tween(220)) + scaleIn(initialScale = 0.98f, animationSpec = tween(220)),
                exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.98f, animationSpec = tween(180))
            ) {
                CameraScreen(
                    settings = settings,
                    // 出片长边与编辑器导出同口径：AppRoot 这份 profile 正是为此探测的
                    longEdge = profile.fullResLongEdge,
                    // P2：相机直连拉取的缓存文件（file:// 于本进程内可读，ARW 由后缀路由到线性管线）
                    onOpenLocalFile = { file -> openInEditor(Uri.fromFile(file)) },
                    // 返回键（含断开后再返回）：弹掉相机路由；栈底保护由 NavStack 负责
                    onDismiss = { if (nav.current == AppScreen.Camera) nav.pop() }
                )
            }
        }
    }
    }
    }
}

/**
 * ML 缓存键：源图 uri + 尺寸 + **会话代次** `epoch`（= `imageEpoch`）。
 *
 * ## 为什么不能拿 `Bitmap` 的实例身份（`identityHashCode` / `generationId`）当键
 *
 * 两条都是硬伤，任一条单独成立就足以否掉这个方案：
 *
 * 1. **`identityHashCode` 会碰撞，而且碰撞模式恰好命中本项目。**
 *    它是 32 位、由对象地址派生，**不是唯一 ID**。而本项目的位图生命周期正好是
 *    「导入 → 编辑 → 退出 → 交 GC（`src.bitmap` 明确不手动回收，见 `onBack`）→ 再导入」——
 *    前一块被回收后，新的 `Bitmap` 极可能落在**同一地址** ⇒ `identityHashCode` 相同。
 *    若两次的 `uri` 与尺寸也相同（同一张照片重开、或连拍都是同尺寸），键就**完全相等** ⇒
 *    命中缓存 ⇒ 用上一张的旧人脸/分割结果。**这正是本次要修的症状，那样写修不掉它。**
 * 2. **`generationId` 的语义不是「这是哪张图」。** 它跟踪的是「像素**内容**被改动过」
 *    （`setPixels` / `eraseColor` 推进它）。用它当键，等于把「图换了」与「图被改了一笔」
 *    混成一件事；而 `EditEngine` 渲染**每 32 行**就 `setPixels` 一次（`BAND_ROWS = 32`）——
 *    一旦哪天有调用点传进来的是渲染目标而非源图，键就会每帧变化。
 * 3. **最现实的反面作用：缓存会永不命中。** `uri` + 尺寸相同时，每次 `decodeToProxy`
 *    都产生**新实例** ⇒ 实例身份必不同。而本缓存的核心价值就是「预览与导出之间复用同一蒙版，
 *    只推理一次」（见 `MlMaskProvider` 类 KDoc 第 3 条）—— 预览传 `src.bitmap`、
 *    导出传 `img.bitmap`（**不同实例**，见调用点）⇒ 复用**全部失效**，
 *    每次导出都白跑一遍人脸检测与皮肤分割（几百 ms ~ 数秒）。
 *
 * ## `epoch` 为什么恰好是对的那个量
 *
 * `imageEpoch` 的语义就是「**换图 / 退出编辑器**时 +1」，因此它在**一次编辑会话内恒定**：
 *  - 同一张图的预览、导出、对象作用域探测 ⇒ **键相同 ⇒ 复用生效**（性能前提保住）；
 *  - 换成另一张图（或同一 URI 内容被替换后重开）⇒ `epoch` 已 +1 ⇒ **必然失效**；
 *  - 不碰撞、不依赖地址复用、不依赖 GC 时机。
 *
 * ⚠️ 调用点必须在 `imageEpoch.incrementAndGet()` **之后**取值（导入路径即如此），
 * 否则取到的是上一张图的代次。
 */
private fun mlCacheKey(uri: Uri?, w: Int, h: Int, epoch: Int): String =
    "${uri ?: "-"}#${w}x$h#$epoch"

/**
 * 一次预览渲染的产物（连同它的「身份」、「归属」与「完整性」）。
 *
 * 把这几样东西包在一起返回，是因为**出锁之后才需要判断该不该写回**：
 * 判断依据是 [epoch]（这一批还算不算数）与 [completed]（这一批画完了没有），
 * 而丢弃时该不该回收取决于 [reused]（这张图归谁）。
 * 若只返回一个 `Bitmap`，这些信息在锁外就都丢了 —— 而它们各自对应一个真实缺陷：
 * 「退出编辑器瞬间 native 崩溃」、「换图后每批漏一张代理图」，
 * 以及「拖动时预览上下一半颜色不一致的横线 + 闪动」（第七轮真机反馈）。
 *
 * @param bmp 渲染结果。`renderInto*` 是**原位修改**，所以它就是位图本身、不是副本。
 * @param reused `true` 表示这张位图是从 `rendered` **借来复用**的（尺寸刚好一致）；
 *   `false` 表示是本次新建。**只有新建的那些才归本批所有、才允许在丢弃时回收。**
 * @param epoch 进入临界区之前读到的图片代次，用来在写回前核对这一批还有没有人要。
 *   注意它跟踪的是**图片**（换图 / 退出编辑器），拖参数它不会变。
 * @param completed 渲染器是否**画完了整幅**。`false` = 只写了前 k 带，是半成品，
 *   一律不得提交上屏。⚠️ 这一位**必须**取渲染器自报的返回值，不能拿 [epoch] 反推：[epoch]
 *   管「还有没有人要」，本字段管「画完了没有」，两者是互相独立的两个维度。
 * @param ms 单帧渲染耗时（诊断用，配合 `EditEngine.BAND_ROWS` 与 `layers` 一起读日志）。
 */
private data class RenderBatch(
    val bmp: Bitmap,
    val reused: Boolean,
    val epoch: Int,
    val completed: Boolean,
    val ms: Long
)

/**
 * 堆内存快照（审计 A1 的取证手段，零风险、先做）。
 *
 * 33MP 全分辨率导出的峰值是否真的逼近堆上限，**靠真机日志判断，不靠推算**。
 * 判读口径：
 * - 失败时 `heapPct` 已接近 100 ⇒ 真 OOM，需要按 A1 的方案削峰；
 * - 失败但 `heapPct` 明显偏低 ⇒ 另有原因（例如系统拒绝分配大 Bitmap、或 native 侧失败），
 *   此时去改 retouch 的内存纪律是白费功夫。
 *
 * `maxMB` 即堆上限（`largeHeap` 未开启时约等于 dalvik.vm.heapgrowthlimit）。
 */
private fun memorySnapshot(context: Context? = null): Map<String, Any> {
    val r = Runtime.getRuntime()
    val max = (r.maxMemory() / 1_048_576).coerceAtLeast(1)
    val used = (r.totalMemory() - r.freeMemory()) / 1_048_576
    val snap = LinkedHashMap<String, Any>(
        mapOf(
            "usedMB" to used,
            "totalMB" to r.totalMemory() / 1_048_576,
            "maxMB" to max,
            "heapPct" to (used * 100 / max)
        )
    )
    // M-4：热状态观测。「拖滑块越用越卡」此前既没有观测手段也没有降档策略 ——
    // 至少先把 thermal headroom 记进日志，真机复现时有数据可对。
    if (context != null) {
        try {
            val pm = context.getSystemService(Context.POWER_SERVICE) as? android.os.PowerManager
            if (pm != null && android.os.Build.VERSION.SDK_INT >= 31) {
                snap["thermalHeadroom"] = "%.2f".format(pm.getThermalHeadroom(2))
            }
        } catch (_: Throwable) {
            // 非 suspend：观测失败不影响主流程（无 CE 可吞）
        }
    }
    return snap
}

/**
 * 编辑器侧的皮肤蒙版（P1p-1b）：委托 [RetouchScale.editorSkinMask]，与相机批处理共用**同一换算口径**。
 *
 * 合成口径（`docs/PHASE_DESIGN_HISTORY.md`（P1+ 部分） §7，R2 新口径）：
 * - [autoMask] 为 `null`（自动蒙版关闭/不可用）：无描迹 ⇒ `null`（皮肤类算子不执行）；有描迹 ⇒ 画笔栅格；
 * - [autoMask] 非 `null`：无描迹 ⇒ ML 蒙版；有描迹 ⇒ `max(ML, 画笔)`。
 *
 * 返回 `null` 表示无作用域（不执行）或尺寸非法；需要全幅效果（如预设缩略图）的调用点显式传
 * [com.hifn.pixelcake.core.edit.FullMask]，与相机批量链路的 `mask = null` 语义一致。
 */
private fun buildSkinMask(
    w: Int,
    h: Int,
    strokes: List<Pair<Float, Float>>,
    radiusNorm: Float,
    autoMask: RetouchMask? = null
): RetouchMask? = RetouchScale.editorSkinMask(w, h, strokes, radiusNorm, autoMask)

/** 把 UI 的 RetouchState 换算为渲染态：磨皮半径按短边比例 → 像素半径；UI 归一化祛瑕点 → 像素描迹。
 *  beauty / colorTransfer 已是分辨率无关参数，直接透传，保证预览/导出所见即所得。 */
private fun buildRenderRetouch(
    rt: RetouchState,
    w: Int,
    h: Int,
    inpaintSpots: List<InpaintSpot> = emptyList()
): RetouchState {
    val minDim = min(w, h)
    val inpaint = inpaintSpots.map { spot ->
        val r = (spot.rNorm * minDim).toInt().coerceIn(1, com.hifn.pixelcake.core.edit.retouch.Inpaint.MAX_RADIUS)
        InpaintStroke((spot.nx * w).toInt(), (spot.ny * h).toInt(), r)
    }
    return rt.copy(
        neutralGray = NeutralGrayParams(
            strength = rt.neutralGray.strength,
            radiusPx = (rt.neutralGray.radiusNorm * minDim).toInt().coerceAtLeast(1),
            threshold = rt.neutralGray.threshold
        ),
        inpaint = inpaint
    )
}

/**
 * 预设缩略图（`docs/UI_DESIGN.md` §1.5 的 A 档）。
 *
 * ## 三个刻意的口径
 *
 * 1. **从原图渲染，与当前编辑无关** —— 缩略图回答「这个预设会把照片变成什么样」。
 *    若叠在当前编辑之上，用户每调一次参数全部缩略图都跟着变，参照系就没了。
 * 2. **只应用影调 + 磨皮 + 追色，丢掉液化与祛瑕**：几何形变需要人脸锚点，
 *    而缩略图阶段**不跑检测**（那是一次 GPU 推理，为 10 张 192px 小图付这个代价不值）。
 *    没有锚点时「蒙版质心猜」会把小图拧得很难看，反而失真 —— 那就不如不显示。
 * 3. **只在换图时算一次**（10 张 192×192，几十毫秒），不随参数变化重算。
 *
 * ## 尺寸与内存
 *
 * 中心方裁 + 缩放到 [PRESET_THUMB_PX]，**用 `Canvas` 画进全新位图**。
 * 不能用 `Bitmap.createBitmap(src, x, y, w, h)` 或 `createScaledBitmap` —— 当裁剪区域等于整幅 /
 * 目标尺寸等于原尺寸时，它们会**返回同一个实例**，后续 `setPixels` 会就地改掉用户的照片
 * （`ui/theme/Backdrop.kt` 踩过同一个坑，见那里的注释）。
 *
 * @return 预设 id → 缩略图；某一条渲染失败会被跳过（调用方按「缺缩略图」占位处理）。
 *   [isCancelled] 逐张检查（A6）：换图 / 退出编辑器时立即让位，返回已完成的部分。
 */
private fun buildPresetThumbs(
    base: Bitmap,
    presets: List<Preset>,
    isCancelled: () -> Boolean = { false }
): Map<String, Bitmap> {
    if (base.width <= 0 || base.height <= 0) return emptyMap()
    val side = PRESET_THUMB_PX
    val square = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
    val crop = min(base.width, base.height)
    val left = (base.width - crop) / 2
    val top = (base.height - crop) / 2
    Canvas(square).drawBitmap(
        base,
        Rect(left, top, left + crop, top + crop),
        Rect(0, 0, side, side),
        Paint(Paint.FILTER_BITMAP_FLAG)
    )

    val out = LinkedHashMap<String, Bitmap>(presets.size)
    for (preset in presets) {
        if (isCancelled()) {
            square.recycle()
            return out
        }
        val target = square.copy(Bitmap.Config.ARGB_8888, true) ?: continue
        // retouch：缩略图上作用域取**整幅**（FullMask）—— 预设的磨皮/追色必须可见，
        // 不能因为「没画蒙版」就整段跳过（那正是 mask = null 的语义）。
        // ⚠️ 它必须在渲染**之前**算好并作为参数传入：人像精修已收进 renderIntoSrgb 内部，
        // 以保证 `调色 → 精修 → 细节` 的顺序与预览/导出完全一致。
        val rt = buildRenderRetouch(
            preset.retouch.copy(beauty = BeautyParams(), inpaint = emptyList()),
            side, side
        )
        // 影调 + 精修 + 细节：与预览/导出同一条 sRGB 管线（retouch 在内部按 FullMask 生效）。
        EditEngine.renderIntoSrgb(target, square, preset.params, rt, FullMask)
        out[preset.id] = target
    }
    square.recycle()
    return out
}

/** 按长边上限计算全分辨率目标尺寸（与 RawLinearSource 解码尺寸同口径）。 */
private fun fitLongEdge(srcW: Int, srcH: Int, longEdge: Int): Pair<Int, Int> {
    if (srcW <= 0 || srcH <= 0) return longEdge to longEdge
    return if (srcW >= srcH) {
        longEdge to (srcH * longEdge / srcW)
    } else {
        (srcW * longEdge / srcH) to longEdge
    }
}

/**
 * 液化参数是否**真的启用**（P1p-2c）。
 *
 * 用来决定「要不要为了液化锚点多跑一次人脸检测」：三个滑块都为 0 时
 * `RetouchLayer.beautyPhase` 会整段跳过，此时检测出来的锚点根本用不上，
 * 白花一次推理（Pixel 6 基准 GPU ≈71ms / CPU ≈218ms，大图更久）。
 */
/**
 * 是否要跑人脸检测（液化锚点 + 批次 F 关键点）。
 *
 * ⚠️ 必须与 `RetouchLayer` 的判据**逐字一致**（蒙版液化走
 * [BeautyParams.hasWiredLiquify]、关键点项走 [RetouchState.needsLandmarks]）
 * —— 否则会出现「白跑一次几十毫秒~数秒的检测」，或者更糟：
 * 「液化/眼部生效但没喂锚点/关键点」而静默降级。
 */
private fun beautyActive(rt: RetouchState): Boolean =
    rt.beauty.hasWiredLiquify || rt.needsLandmarks
