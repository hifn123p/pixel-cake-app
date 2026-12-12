package com.hifn.pixelcake.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hifn.pixelcake.camera.CameraBatch
import com.hifn.pixelcake.camera.CameraConnection
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.CameraPhotoList
import com.hifn.pixelcake.camera.PtpProtocol
import com.hifn.pixelcake.camera.CameraProbe
import com.hifn.pixelcake.camera.CameraSession
import com.hifn.pixelcake.camera.CameraSessionResult
import com.hifn.pixelcake.camera.UsbCameraScanner
import com.hifn.pixelcake.ui.settings.AppSettings
import com.hifn.pixelcake.camera.UsbDeviceSummary
import android.graphics.Bitmap
import android.net.Uri
import com.hifn.pixelcake.core.camera.TetherProcessor
import com.hifn.pixelcake.core.decode.Decoder
import com.hifn.pixelcake.core.decode.ExportFormat
import com.hifn.pixelcake.core.decode.Exporter
import com.hifn.pixelcake.core.edit.EditEngine
import com.hifn.pixelcake.core.edit.RetouchScale
import com.hifn.pixelcake.core.edit.lerped
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import com.hifn.pixelcake.core.edit.preset.CustomPreset
import com.hifn.pixelcake.core.edit.preset.CustomPresets
import com.hifn.pixelcake.core.edit.preset.Presets
import com.hifn.pixelcake.diag.DebugLog
import com.hifn.pixelcake.ui.components.GlassCard
import com.hifn.pixelcake.ui.components.amberChipColors
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * P2 相机直连面板：**检测 → 握手 → 列图 → 拉图**（单张导入编辑器 / 批量套预设导出）。
 *
 * 设计要点：
 * - 会话**常驻**：一次握手后 `CameraSession` 一直持有，浏览列表、拉单张、跑批量复用同一会话
 *   （每次操作重开会话都要「授权 + 打开设备 + OpenSession」重来，既慢又易在相机端留半开状态）。
 *   `DisposableEffect` 兜底释放 USB；另有显式「断开连接」。
 * - **只读**直到用户点拉取：列图只发 `GetObjectHandles/GetObjectInfo`，不写、不删相机文件。
 * - 批量**导完即删**临时文件（峰值磁盘 ≈ 一张）；取消只在**文件边界**生效
 *   （半途中断 `GetObject` 会让数据流与响应错位、会话作废）。
 *
 * ## §4.0.9 视觉迁移（原「独立待办」，见 `CameraSheet` 的注释）
 *
 * 本文件曾是 v2.0 之前的老视觉：`OutlinedCard` 描边卡 + 29 处裸 dp 间距 ——
 * 是全 App「拼凑感」最大的一块（放进标准 Sheet 后尤其明显）。现已迁移：
 * 容器 → [GlassCard]（实心容器色阶，无描边），间距全部走 [Spacing] token，
 * 字号早已走 `MaterialTheme.typography`，随 §4.0.9 的字阶回调自动生效。
 *
 * @param longEdge 导出长边上限，与编辑器导出口径一致（预览/导出所见即所得）。
 * @param onOpenLocalFile 单张拉取成功后回调本地缓存文件，由上层打开编辑器。
 */
@Composable
fun CameraPanel(
    longEdge: Int,
    settings: AppSettings,
    onOpenLocalFile: (File) -> Unit = {},
    // v0.7.2（审计 C-F1）：把「面板正忙」上报给容器 —— CameraSheet 据此拦截关闭手势，
    // 让 KDoc 里「批量过程中不要关本面板」从一句提示变成真实约束。
    onBusyChange: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var devices by remember { mutableStateOf(emptyList<UsbDeviceSummary>()) }
    var selectedName by remember { mutableStateOf<String?>(null) }
    var scanned by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // 忙态上报（审计 C-F1）：busy 在十来处被写，逐处插回调必漏；单一 effect 出口。
    // v0.9.6（功能审计）：**系留运行期**同样算忙 —— 此前系留循环从不写 busy，
    // 而 CameraSheet 的「批量进行中本面板被锁定」文案与关闭拦截都只看 busy，
    // 于是系留期间用户能随手把面板关掉，USB 会话与在途下载一起被释放。
    var tetherRunning by remember { mutableStateOf(false) }
    LaunchedEffect(busy, tetherRunning) { onBusyChange(busy || tetherRunning) }
    var phase by remember { mutableStateOf("") }
    var lines by remember { mutableStateOf(emptyList<String>()) }

    var session by remember { mutableStateOf<CameraSession?>(null) }
    var photoList by remember { mutableStateOf<CameraPhotoList?>(null) }
    var selected by remember { mutableStateOf(emptySet<Int>()) }
    // —— v0.9.5 图库化（对标正版图库页标记体系）：星标挑选 + 状态徽章 ——
    // 星标 = 挑图（culling）口径；已拉取/已导出 = 本会话内的状态追踪。
    // 会话切换即清空（句柄是存储卡口径，跨会话不保证稳定）。
    var starredHandles by remember { mutableStateOf(emptySet<Int>()) }
    var pulledHandles by remember { mutableStateOf(emptySet<Int>()) }
    var exportedHandles by remember { mutableStateOf(emptySet<Int>()) }
    var galleryFilter by remember { mutableStateOf("all") }
    LaunchedEffect(session) {
        if (session == null) {
            starredHandles = emptySet()
            pulledHandles = emptySet()
            exportedHandles = emptySet()
            galleryFilter = "all"
        }
    }
    // v0.9.6（功能审计）：批量链路的预设**初始值**取设置里的默认修图参数，与系留一致 ——
    // 旧版写死 "none"，设置页「默认修图参数」只喂系留，用户在设置里选了预设、
    // 批量却仍然「不套用」。面板内仍可临时改（本地状态），不改设置。
    var presetId by remember { mutableStateOf(settings.cameraDefaultPresetId) }
    var progress by remember { mutableStateOf<CameraBatch.Progress?>(null) }
    var batchLines by remember { mutableStateOf(emptyList<String>()) }
    // —— 系留出片（UI3.0 §J/K/L）——
    var tetherOn by remember { mutableStateOf(false) }
    // v0.7.2（§M）：默认修图参数上移到 AppSettings —— 设置页「相机直连」组与这里
    // 读写**同一个键**（两份状态必漂移的教训）；本文件只读，写入经设置项 setter。
    var defaultPresetId by settings::cameraDefaultPresetId
    var tetherParams by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var arrivalLog by remember { mutableStateOf(emptyList<String>()) }
    // —— v0.9.1 联机拍摄体验批 ——
    // 快门唤醒通道（CONFLATED：连按合并为一轮拉图）。轮询节拍 3s 不变；
    // 遥控快门成功后 trySend 立即唤醒，不等节拍 —— 「按快门 → 1~2s 出片」。
    val captureWake = remember { Channel<Unit>(Channel.CONFLATED) }
    var capturing by remember { mutableStateOf(false) }
    var sessionShots by remember { mutableStateOf(0) }
    // 到达流日志的状态级写手（快门流程在 LaunchedEffect 之外，与 effect 内的 log 同口径）
    val uiLog: (String) -> Unit = { m -> arrivalLog = (arrivalLog + m).takeLast(30) }
    val onShutter: () -> Unit = onShutter@{
        val sn = session ?: return@onShutter
        if (!capturing && tetherOn) {
            scope.launch {
                capturing = true
                try {
                    val outcome = sn.initiateCapture()
                    if (outcome.ok) {
                        uiLog("遥控快门 ✓ 等待新片落卡…")
                        captureWake.trySend(Unit)
                        // 写卡延迟兜底：大 RAW/连拍落卡慢，4s 后再唤醒一轮
                        delay(4000)
                        captureWake.trySend(Unit)
                    } else {
                        val msg = when (outcome.code) {
                            PtpProtocol.RC_DEVICE_BUSY -> "相机正忙（可能在写卡），稍候再按"
                            PtpProtocol.RC_ACCESS_DENIED -> "相机拒绝：请在机身上开启「PC 遥控/联机」模式后重试"
                            else -> "快门失败：" + outcome.name
                        }
                        uiLog(msg)
                    }
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    uiLog("快门异常: " + (t.message ?: t.javaClass.simpleName))
                } finally {
                    capturing = false
                }
            }
        }
    }
    // 批 5 可测化：轮询的「谁是新片 / 坏对象记账 / 基线播种」决策抽进 TetherProcessor
    //（纯 JVM 可测，K1/K2/K3 各有一条会红的回归测试）；本组件只保留下载/渲染/导出。
    // v0.7.6（性能审计 P1-3）：App 后台时系留轮询暂停（省电；恢复前台自动续跑）
    var foreground by remember { mutableStateOf(true) }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            foreground = event == Lifecycle.Event.ON_RESUME
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }
    
    val tether = remember {
        // ⚠️ 必须具名传 `log`：TetherProcessor 的**最后一个**参数是 maxPerRound，
        // 尾随 lambda 会绑到它身上（CI 两红才定位到的绑定规则）。
        TetherProcessor(log = { m -> arrivalLog = (arrivalLog + m).takeLast(30) })
    }
    // v0.6.6 用户预设库：批量与系留共用编辑器保存的自定义预设（同一份 json 文件）
    val customPresetStore = remember { CustomPresets.Store(File(context.filesDir, "custom_presets.json")) }
    var customPresets by remember { mutableStateOf(emptyList<CustomPreset>()) }
    LaunchedEffect(Unit) {
        customPresets = withContext(Dispatchers.IO) { customPresetStore.load() }
    }
    val allPresets = remember(customPresets) { Presets.ALL + customPresets.map { it.asPreset() } }
    val batchCancel = remember { AtomicBoolean(false) }
    // 「取消」按钮只在**批量**场景显示：单张拉取路径没有取消消费者（CameraSession.download
    // 无取消参数），曾出现过「拉单张时也显示取消、点了毫无效果」的空壳按钮。
    var batchRunning by remember { mutableStateOf(false) }
    // 系留轮询每轮现读的最新预设：切预设（含自定义预设库重载）**不得**重启轮询 effect ——
    // 重启会重跑基线播种，把在途/刚落卡的新片记为已知而静默漏导（见轮询 effect 的注释）。
    val tetherPreset = rememberUpdatedState(allPresets.firstOrNull { it.id == defaultPresetId })

    // 系留仪表盘快照：连接后拉一次（电量/ISO/光圈）
    LaunchedEffect(session) {
        session?.let { s ->
            tetherParams = s.tetherSnapshot()
        }
    }

    // —— 系留轮询（UI3.0 §J/K/L）：检测新拍摄 → 下载 → 套预设 → 导出 ——
    //
    // P1-5 K2/K3 校准版，五件事一起修：
    // ① **开系留先播种基线**：卡上已有对象全部记为已知 —— 否则把开关合上之前拍的旧片
    //    全部当成「新片」重新下载导出一遍；
    // ② **坏对象记账**：读不到 Info / 不是照片的对象也进 knownHandles —— 否则它会永远
    //    占住 take(3) 的名额，新片排在它后面永远进不来；
    // ③ **位图回收进 finally**：Exporter 抛出时位图不能泄漏（导出是 OOM 高发点）；
    // ④ **消费 renderIntoSrgb 返回值**：false = 尺寸不匹配，绝不能把一块从未被写过的
    //    黑位图当成品导出。
    // ⑤ **key 只含 (session, tetherOn)**：预设经 tetherPreset 每轮现读。曾把
    //    defaultPresetId/customPresets 放进 key —— 切预设即重启 effect 即重跑播种，
    //    重启瞬间在途/刚落卡的新片被记为「已知」而静默漏导（arrivalLog 无任何解释）。
    LaunchedEffect(session, tetherOn) {
        // 先复位：effect 被取消（关开关 / 换会话 / 面板销毁）时不会有 finally 来收尾，
        // 下一轮 effect 开头的这一句就是唯一可靠的复位点。
        tetherRunning = false
        val sn = session ?: return@LaunchedEffect
        if (!tetherOn) return@LaunchedEffect
        val storageId = sn.storageIds.firstOrNull() ?: run {
            // v0.7.2（审计 C-F4）：无存储（卡未插/未挂载）时原版静默 return —— 开关看着开着、
            // 什么都不发生，与「坏了」无法区分。给出与播种失败同款的可见反馈。
            arrivalLog = (arrivalLog + "无可用存储（存储卡未插或未挂载），无法开启系留").takeLast(30)
            DebugLog.w(DebugLog.TAG_CAMERA, "tether on without storage", mapOf("session" to "1"))
            tetherOn = false
            return@LaunchedEffect
        }
        // 到达流日志上界：P2 债里「arrivalLog 无上界」的最小修 —— 界面只显示最后 5 条，
        // 内存里也只留最后 30 条，长会话不会无限增长。
        val log: (String) -> Unit = { m -> arrivalLog = (arrivalLog + m).takeLast(30) }
        // 新一轮系留下达：本次拍摄计数归零（会话口径 = 系留开启以来的张数）
        sessionShots = 0
        // ① 基线播种。失败（PTP 失步 / 拔线）时**不进入轮询**：无基线的轮询会把全卡
        //    当成新片，比「不工作」糟糕得多 —— 提示用户重开开关重试。
        try {
            val base = sn.objectHandles(storageId).handles.toSet()
            tether.seedBaseline(base)
            log("系留已就绪：卡上已有 ${base.size} 个对象（不计入新片）")
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "tether baseline failed",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
            log("基线播种失败（${t.message ?: t.javaClass.simpleName}），请关闭再打开系留开关重试")
            return@LaunchedEffect
        }
        // v0.9.6（功能审计）：系留运行期上报忙态 —— CameraSheet 据此锁定关闭手势，
        // 「系留中别关面板」从一句提示变成真实约束（否则在途下载随作用域静默取消）。
        tetherRunning = true
        while (tetherOn) {
            // v0.9.1：轮询改为「唤醒或超时」—— 遥控快门成功即唤醒拉图（不等节拍）；
            // 超时就是常规节拍（前台 3s / 后台 5s，v0.7.6 语义不变）。
            if (!foreground) {
                withTimeoutOrNull(5000) { captureWake.receive() }
                continue
            }
            withTimeoutOrNull(3000) { captureWake.receive() }
            // 每轮现读最新预设（tetherPreset 经 rememberUpdatedState）：effect 的 key 只有
            // (session, tetherOn)，切预设 / 自定义预设库重载不会重启本 effect —— 重启 =
            // 重跑基线播种，会把在途/刚落卡的新片记成「已知」而**静默漏导**。
            // v0.7.3（审计 P2-3）：默认预设被删（悬空 id 现在会持久化）时回落到内置第一档
            // 并给出可见反馈，而不是静默 continue（旧口径连下载都不发生）。
            val preset = tetherPreset.value ?: run {
                settings.cameraDefaultPresetId = "portra"
                log("默认修图参数已失效（预设被删？），回落为「波特拉」")
                Presets.byId("portra") ?: continue
            }
            try {
                val query = sn.objectHandles(storageId)
                // ②/K3：新片收集与坏对象记账都在 TetherProcessor 里（有单测钉住）。
                val newPhotos = tether.collectNewPhotos(query.handles) { h -> sn.objectInfo(h) }
                // v0.9.2（审计 P2）：计数口径 = **出片数**（轮询拉到多少张算多少，
                // 机身快门/遥控快门两个来源一致）—— 快门侧不再自增（旧口径漏机身拍摄）。
                if (newPhotos.isNotEmpty()) sessionShots += newPhotos.size
                for (photo in newPhotos) {
                    log(photo.info.filename + " · 传输中...")
                    val target = CameraBatch.newSingleTarget(context, photo)
                    try {
                        val outcome = sn.download(photo.handle, target) { _, _ -> }
                        if (!outcome.ok) {
                            log(photo.info.filename + " · 传输失败")
                            // v0.7.2（审计 C-F3）：交还重试 —— 原口径「先记账后下载」让一次
                            // USB 抖动等于这张照片永久漏导。渲染失败不交还（确定性错误）。
                            tether.releaseForRetry(photo.handle)
                            continue
                        }
                        pulledHandles += photo.handle
                        // v0.7.3（审计 P2-4）：自动导出闸门**前置** —— 关闭时不再白跑
                        // 全分辨率解码 + 渲染（数秒 + ~100MB churn），文件留缓存待手动批量导出。
                        if (!settings.tetherAutoExport) {
                            log(photo.info.filename + " · 已下载（自动导出已关闭，留在缓存待手动导出）")
                            continue
                        }
                        log(photo.info.filename + " · 套「" + preset.name + "」")
                        // P0-1 修复：ARW 走 LibRaw 线性管线（decodeFullRes 对 .arw 设计上返回 null）
                        if (photo.isRaw) {
                            val (tw, th) = RetouchScale.fitLongEdge(photo.info.imageWidth, photo.info.imageHeight, longEdge)
                            val lr = preset.retouch.lerped(1f)
                            val rawBmp = EditEngine.renderLinearFile(
                                target.absolutePath, longEdge,
                                preset.params.lerped(1f),
                                RetouchScale.toRenderState(lr, tw, th),
                            )
                            if (rawBmp == null) {
                                log(photo.info.filename + " · RAW 渲染失败")
                                continue
                            }
                            // ③ 回收进 finally：compress 是 OOM 高发点，抛出去就泄漏一整块
                            try {
                                // v0.7.2（§M「完成后自动导出」）：开关关闭 = 只下载到面板缓存，
                                // 用户在批量链路里手动导出；下载本身是系留的固有语义，不受此开关影响。
                                if (settings.tetherAutoExport) {
                                    val expUri = Exporter.export(context, rawBmp, ExportFormat.JPEG, 92)
                                    if (expUri != null) exportedHandles += photo.handle
                                    log(photo.info.filename + if (expUri != null) " · 已导出 ✓" else " · 导出失败")
                                } else {
                                    log(photo.info.filename + " · 已下载（自动导出已关闭，留在缓存待手动导出）")
                                }
                            } finally {
                                rawBmp.recycle()
                            }
                        } else {
                            val decoded = Decoder.decodeFullRes(context, Uri.fromFile(target), longEdge)
                            if (decoded == null) {
                                log(photo.info.filename + " · 解码失败")
                                continue
                            }
                            try {
                                val lp = preset.params.lerped(1f)
                                val lr = preset.retouch.lerped(1f)
                                val bmp = Bitmap.createBitmap(decoded.bitmap.width, decoded.bitmap.height, Bitmap.Config.ARGB_8888)
                                try {
                                    // ④ 消费返回值（P1-15）：false = 尺寸不匹配 —— 旧代码无视它，
                                    //    会把一块从未被写过的黑位图当成品导出进相册。
                                    val okRender = withContext(Dispatchers.Default) {
                                        EditEngine.renderIntoSrgb(
                                            bmp, decoded.bitmap, lp,
                                            RetouchScale.toRenderState(lr, bmp.width, bmp.height)
                                        )
                                    }
                                    if (!okRender) {
                                        log(photo.info.filename + " · 渲染尺寸不匹配")
                                        continue
                                    }
                                    if (settings.tetherAutoExport) {
                                        val expUri = Exporter.export(context, bmp, ExportFormat.JPEG, 92)
                                        if (expUri != null) exportedHandles += photo.handle
                                        log(photo.info.filename + if (expUri != null) " · 已导出 ✓" else " · 导出失败")
                                    } else {
                                        log(photo.info.filename + " · 已下载（自动导出已关闭，留在缓存待手动导出）")
                                    }
                                } finally {
                                    // 单一出口覆盖全部路径：渲染失败 continue / 渲染或导出抛异常 / 成功
                                    bmp.recycle()
                                }
                            } finally {
                                decoded.bitmap.recycle()
                            }
                        }
                    } finally {
                        // 临时文件导完即删（与批量链路同一纪律）：成功、失败、抛异常都不留半截文件占存储
                        target.delete()
                    }
                }
            } catch (c: kotlinx.coroutines.CancellationException) {
                // 关面板 / 切会话导致的取消不是「轮询异常」，原样上抛（吞 CE 是静态闸门红线）。
                throw c
            } catch (t: Throwable) {
                // K3 校准版：曾经的空 catch —— 异常被无声吞掉，界面上表现为「轮询静默死亡」。
                // 现在双写：DebugLog 供回传定位，arrivalLog 供现场直接看到是哪一步挂了。
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "tether poll failed",
                    mapOf("err" to (t.message ?: t.javaClass.simpleName))
                )
                log("轮询异常: " + (t.message ?: t.javaClass.simpleName))
            }
        }
        // 正常退出兜底（实际上关开关会让 effect 被取消，由下一轮开头的复位接手）。
        tetherRunning = false
    }

    // 会话常驻 → 离开面板必须兜底释放 USB（HomeScreen 的 LazyColumn 滑出也会触发）。
    // D1 修复：`close()` 内部是 `synchronized(ioLock)`，而 ioLock 被 256KB 分块传输短暂持有
    //（最坏一次 DATA_TIMEOUT=10s）——绝不能在主线程同步抢这把锁（ENGINEERING_NOTES §2 同一条
    // 纪律）。改为 daemon 线程后台释放；面板销毁后 UI 状态无所谓，只要 USB 最终被释放。
    DisposableEffect(Unit) {
        onDispose {
            val s = session
            if (s != null) {
                Thread {
                    runCatching { s.close() }.onFailure {
                        DebugLog.w(
                            DebugLog.TAG_CAMERA, "camera close on dispose failed",
                            mapOf("err" to (it.message ?: it.javaClass.simpleName))
                        )
                    }
                }.apply { isDaemon = true; name = "pxcake-cam-close" }.start()
            }
            DebugLog.i(DebugLog.TAG_CAMERA, "camera panel disposed", mapOf("connected" to (s != null)))
        }
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Text(
            // Q2（hy4 §6）：对外措辞从「相机直连（P2）」改为「从相机导入」——
            // 真系留（liveview 边拍边看）需要 CRSDK/ScalarWebAPI，是另一个项目；
            // 当前能力是「USB 传输照片 + 批量处理」，措辞按实际能力走。
            "从相机导入（Sony USB · 拉图 + 批量套预设）",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            "把 A7C2 用 USB 连上手机，机身「USB 连接」设为 MTP。握手后可浏览卡内照片：" +
                "单张拉进编辑器精修，或选中多张 + 一个预设一键批量导出到相册。列图全程只读。",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs)
        )

        // ---------------- 1. 检测 ----------------
        // v0.7.5（流程审计 J6-P3）：打开面板**即自动扫描** —— 旧版要用户自己发现
        // 并点这个按钮，空态文案也没说「可重扫」。
        // v0.9.6（功能审计）：这里曾重复声明 `foreground` / `lifecycleOwner`（遮蔽组件顶层
        // 那一份，内层只写不读）—— 已删除，用的是上面那个真正被系留轮询读取的状态。
    LaunchedEffect(Unit) {
            if (!scanned && !busy) {
                busy = true
                phase = "读取 USB 设备…"
                scope.launch {
                    try {
                        val list = UsbCameraScanner.scan(context)
                        devices = list
                        scanned = true
                        if (list.none { it.deviceName == selectedName }) {
                            selectedName = list.firstOrNull { CameraProbe.isSonyCamera(it) }?.deviceName
                        }
                    } catch (c: CancellationException) {
                        throw c
                    } catch (t: Throwable) {
                        DebugLog.w(DebugLog.TAG_CAMERA, "auto scan failed",
                            mapOf("err" to (t.message ?: t.javaClass.simpleName)))
                    } finally {
                        busy = false
                        phase = ""
                    }
                }
            }
        }
        OutlinedButton(
            onClick = {
                val list = UsbCameraScanner.scan(context)
                devices = list
                scanned = true
                if (list.none { it.deviceName == selectedName }) {
                    selectedName = list.firstOrNull { CameraProbe.isSonyCamera(it) }?.deviceName
                }
                DebugLog.i(DebugLog.TAG_CAMERA, "usb scan", mapOf("count" to list.size))
                for (d in list) {
                    DebugLog.i(
                        DebugLog.TAG_CAMERA, "usb device",
                        mapOf(
                            "vendorId" to CameraProbe.hex(d.vendorId),
                            "productId" to CameraProbe.hex(d.productId),
                            "ifs" to d.interfaceClasses.joinToString(","),
                            "mode" to CameraProbe.modeHint(d)
                        )
                    )
                }
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(top = Spacing.m)
        ) {
            Text("1. 检测 USB 设备")
        }

        if (scanned) {
            if (devices.isEmpty()) {
                Text(
                    "未检测到 USB 设备。请依次检查：① 机身「USB 连接」设为 MTP（仅充电不上总线）；" +
                        "② 数据线（纯充电线不传数据）；③ 一加/ColorOS 机型的设置里「OTG 连接」开关" +
                        "（部分机型闲置 10 分钟会自动关闭）。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.m)
                )
            } else {
                Column(modifier = Modifier.padding(top = Spacing.s)) {
                    for (d in devices) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                // ⚠️ 必须显式传 `indication = null`：只写 `clickable(enabled) {}`
                                // 会落到「取 LocalIndication」的那个重载（foundation 里
                                // **没有 indication 参数**、写死 useLocalIndication = true），
                                // 编译与 lint 都一声不响，真机上表现为「按下出现灰色矩形」
                                // —— 灰底 + 直角 + 与旁边 RadioButton 的涟漪两个反馈源叠加。
                                // 本行不做按下缩放，所以 `interactionSource` 一并传 null
                                // （走 Clickable 的快路径，不建指示节点）。
                                .clickable(
                                    interactionSource = null,
                                    indication = null,
                                    enabled = !busy
                                ) { selectedName = d.deviceName },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = d.deviceName == selectedName,
                                onClick = { selectedName = d.deviceName },
                                enabled = !busy
                            )
                            Text(
                                (if (CameraProbe.isSonyCamera(d)) "★ " else "") + CameraProbe.describe(d),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }

        // ---------------- 2. 握手（建立常驻会话） ----------------
        Button(
            onClick = {
                val name = selectedName ?: return@Button
                val device = UsbCameraScanner.find(context, name)
                if (device == null) {
                    lines = listOf("设备已从 USB 总线断开，请重新检测。")
                    return@Button
                }
                busy = true
                phase = "连接并握手…（首次会弹出 USB 授权框，请点「允许」）"
                lines = emptyList()
                photoList = null
                selected = emptySet()
                batchLines = emptyList()
                DebugLog.i(DebugLog.TAG_CAMERA, "ptp connect start", mapOf("device" to name))
                scope.launch {
                    // D2：无论内部怎么失败/被取消，busy/phase 都必须复位 ——
                    // 否则界面永久停在「连接并握手…」，所有按钮不可用。
                    try {
                        val steps = ArrayList<String>()
                        when (val opened = CameraSession.open(context, device) { steps.add(it) }) {
                            is CameraSessionResult.Failed -> {
                                lines = steps + "✗ 失败：${opened.reason}"
                                DebugLog.w(
                                    DebugLog.TAG_CAMERA, "ptp connect failed",
                                    mapOf("reason" to opened.reason)
                                )
                            }
                            is CameraSessionResult.Ok -> {
                                val s = opened.session
                                session = s
                                phase = "读取照片列表 + 协议体检…"
                                // 连上即做一次体检（PoC-2/3 报告：各存储对象数 + 末尾样本）
                                // 并读一次列表，省去用户再点一下。
                                val report = CameraConnection.inspect(s, steps)
                                lines = report.summaryLines()
                                val list = s.listPhotos()
                                photoList = list
                                selected = list.photos.map { it.handle }.toSet()
                                DebugLog.i(
                                    DebugLog.TAG_CAMERA, "ptp connect ok",
                                    mapOf(
                                        "device" to s.deviceLabel,
                                        "storages" to s.storageIds.size,
                                        "objects" to report.handleCounts.values.sum(),
                                        "photos" to list.photos.size,
                                        "inspectMs" to report.elapsedMs
                                    )
                                )
                            }
                        }
                    } finally {
                        busy = false
                        phase = ""
                    }
                }
            },
            enabled = !busy && selectedName != null && session == null,
            modifier = Modifier.fillMaxWidth().padding(top = Spacing.m)
        ) {
            Text("2. 连接并握手（建立会话）")
        }

        // ---------------- 已连接：列图 / 拉图 / 批量 ----------------
        val s = session
        if (s != null) {
            
            // —— 默认修图参数（§J 系留仪表盘）——
            // v0.7.2（审计 C-F10）：整行 toggleable（读屏合并语义 + 点行任意处可拨），
            // Switch 本体 onCheckedChange = null 防双焦点。
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = tetherOn,
                        role = Role.Switch,
                        // ⚠️ 必须显式传 `indication = null`：只写 `toggleable(value, role, onValueChange)`
                        // 会**静默**落到取 `LocalIndication` 的那个重载，按下出现灰色矩形。
                        interactionSource = null,
                        indication = null,
                        onValueChange = { tetherOn = it }
                    ),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("系留自动套预设", style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
                Switch(checked = tetherOn, onCheckedChange = null)
            }
            if (tetherOn) {
                Row(modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("portra" to "波特拉", "jp" to "日系", "none" to "不套用").forEach { (id, name) ->
                        FilterChip(
                            selected = defaultPresetId == id,
                            onClick = { defaultPresetId = id },
                            label = { Text(name) },
                            colors = amberChipColors(),
                        )
                    }
                    // v0.6.6：自定义预设也能作为系留默认修图参数
                    customPresets.forEach { cp ->
                        FilterChip(
                            selected = defaultPresetId == cp.id,
                            onClick = { defaultPresetId = cp.id },
                            label = { Text(cp.name) },
                            colors = amberChipColors(),
                        )
                    }
                }
                // —— v0.9.1 遥控快门（主按）：64dp 圆钮 + 存储余量 + 本次拍摄计数 ——
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = Spacing.s),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    val canShoot = !capturing && tetherOn && s.storageIds.isNotEmpty()
                    Box(
                        modifier = Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .border(
                                3.dp,
                                if (canShoot) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.outlineVariant,
                                CircleShape
                            )
                            .clickable(
                                // ⚠️ 同上：必须显式传 `indication = null`，否则按下是灰色矩形。
                                interactionSource = null,
                                indication = null,
                                enabled = canShoot
                            ) { onShutter() }
                            // T4 无障碍：自绘快门钮必须给名称（TalkBack 读不出形状）
                            .semantics { contentDescription = "遥控快门" },
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .size(44.dp)
                                .clip(CircleShape)
                                .background(
                                    if (capturing) MaterialTheme.colorScheme.outlineVariant
                                    else MaterialTheme.colorScheme.primary
                                )
                        )
                    }
                    Column {
                        Text(
                            when {
                                capturing -> "快门触发中…"
                                else -> "遥控快门"
                            },
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            buildString {
                                append("本次出片 ")
                                append(sessionShots)
                                append(" 张")
                                s.storages.firstOrNull()?.let { st ->
                                    append(" · 存储余 ")
                                    append("%.1f".format(st.freeSpaceBytes / 1e9))
                                    append("GB ≈ ")
                                    append(st.freeSpaceImages)
                                    append(" 张")
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            "若快门被拒绝，请在相机上开启「PC 遥控/联机」模式",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            // v0.9.6（功能审计）：到达流日志移出 `if (tetherOn)` —— 无存储 / 基线播种失败
            // 这两条失败路径会把 tetherOn 置回 false，日志若留在该 if 里 ⇒ 失败原因永远看不见
            //（开关看着是关的、日志一行没有，与「什么都没发生」无法区分）。
            if (arrivalLog.isNotEmpty()) {
                Column(modifier = Modifier.padding(top = Spacing.s)) {
                    for (line in arrivalLog.takeLast(5)) {
                        Text(line, style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            HorizontalDivider(modifier = Modifier.padding(top = Spacing.m))

            Text(
                "已连接：${s.deviceLabel}",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = Spacing.s)
            )
            if (s.storages.isNotEmpty()) {
                Text(
                    "存储：${s.storagesSummary()}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // —— 相机参数行（系留仪表盘 §J）——
            if (tetherParams.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    tetherParams.forEach { (name, value) ->
                        Text(
                            "$name: $value",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.s),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s)
            ) {
                OutlinedButton(
                    onClick = {
                        busy = true
                        phase = "读取照片列表…"
                        scope.launch {
                            try {
                                val list = s.listPhotos()
                                photoList = list
                                selected = list.photos.map { it.handle }.toSet()
                            } catch (c: CancellationException) {
                                throw c
                            } catch (t: Throwable) {
                                // 与批量/系留同一道护栏（审计 C-F2）：会话层逃出的非 CE Throwable
                                // 若不接住会崩掉整个进程，而不是落进日志行。
                                lines = lines + "刷新列表失败：${t.message ?: t.javaClass.simpleName}"
                                DebugLog.w(DebugLog.TAG_CAMERA, "refresh failed",
                                    mapOf("err" to (t.message ?: t.javaClass.simpleName)))
                            } finally {
                                busy = false
                                phase = ""
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("刷新照片列表")
                }
                OutlinedButton(
                    onClick = {
                        busy = true
                        phase = "正在断开…"
                        scope.launch {
                            try {
                                runCatching { s.closeGracefully() }
                                s.close()
                                session = null
                                photoList = null
                                selected = emptySet()
                                progress = null
                                lines = lines + "已断开连接"
                            } finally {
                                busy = false
                                phase = ""
                            }
                        }
                    },
                    enabled = !busy,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("断开连接")
                }
            }

            val list = photoList
            if (list != null) {
                Text(
                    list.summaryLines().joinToString("\n"),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = Spacing.s)
                )

                if (list.photos.isEmpty()) {
                    Text(
                        "未识别到可拉取的照片（卡内可能没有照片，或只检查了最新的一段对象）。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.s)
                    )
                } else {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "选择要处理的照片（已选 ${selected.size} / ${list.photos.size}）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        TextButton(modifier = Modifier.heightIn(min = 44.dp), 
                            onClick = {
                                selected = if (selected.size == list.photos.size) {
                                    emptySet()
                                } else {
                                    list.photos.map { it.handle }.toSet()
                                }
                            },
                            enabled = !busy
                        ) {
                            Text(if (selected.size == list.photos.size) "全不选" else "全选")
                        }
                    }

                    // v0.9.5 图库化：筛选 chips（全部 / ★ 星标）—— 正版图库页的
                    // 标记/筛选体系在连机会话里的最小移植（旗标/色标列后续）。
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = galleryFilter == "all",
                            onClick = { galleryFilter = "all" },
                            label = { Text("全部 ${list.photos.size}") },
                            colors = amberChipColors()
                        )
                        FilterChip(
                            selected = galleryFilter == "starred",
                            onClick = { galleryFilter = "starred" },
                            label = { Text("★ ${starredHandles.size}") },
                            colors = amberChipColors()
                        )
                    }
                    val visiblePhotos = if (galleryFilter == "starred") {
                        list.photos.filter { it.handle in starredHandles }
                    } else {
                        list.photos
                    }
                    // v0.9.6（UI 3.1 §05）：照片列表改**有界** LazyColumn ——
                    // ⚠️ CameraSheet 外层是 verticalScroll 的 Column，同向嵌套滚动会崩
                    // （「Vertically scrollable component was measured with an infinity
                    // maximum height constraints」），所以内层必须限高，不能 fillMaxHeight。
                    if (visiblePhotos.isEmpty()) {
                        Text(
                            "当前筛选下没有照片。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = Spacing.xs)
                        )
                    }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 320.dp)
                    ) {
                        items(visiblePhotos, key = { it.handle }) { photo ->
                            // 照片行：勾选 + 星标 + 状态徽章 + 单张导入
                            CameraPhotoRow(
                                photo = photo,
                                checked = photo.handle in selected,
                                starred = photo.handle in starredHandles,
                                pulled = photo.handle in pulledHandles,
                                exported = photo.handle in exportedHandles,
                                enabled = !busy,
                                onCheckedChange = { checked ->
                                    selected = if (checked) selected + photo.handle
                                    else selected - photo.handle
                                },
                                onToggleStar = {
                                    starredHandles = if (photo.handle in starredHandles) {
                                        starredHandles - photo.handle
                                    } else {
                                        starredHandles + photo.handle
                                    }
                                },
                                onImport = {
                                    busy = true
                                    // 卫生复位：单张路径虽不读 batchCancel，但残留 true 会让
                                    // 下一批批量一开跑就「已被取消」。清在源头，不赌时序。
                                    batchCancel.set(false)
                                    phase = "正在拉取 ${photo.filename}…"
                                    scope.launch {
                                        // D2（审计：第 4 处）：下载失败/取消都不能把 busy 卡死。
                                        try {
                                            val target = CameraBatch.newSingleTarget(context, photo)
                                            // A5：download 的进度回调从 Dispatchers.IO 里触发，
                                            // 直接写 Compose 状态是跨线程写快照 —— 经 scope（Main）转一手。
                                            val outcome = s.download(photo.handle, target) { done, total ->
                                                scope.launch {
                                                    progress = CameraBatch.Progress(
                                                        1, 1, photo.filename, "拉取中", done, total
                                                    )
                                                }
                                            }
                                            progress = null
                                            if (outcome.ok) {
                                                pulledHandles += photo.handle
                                                lines = lines +
                                                    "已拉取 ${photo.filename}（${outcome.bytes / 1024 / 1024}MB）→ 打开编辑器"
                                                DebugLog.i(
                                                    DebugLog.TAG_CAMERA, "single pull ok",
                                                    mapOf("file" to target.name, "bytes" to outcome.bytes)
                                                )
                                                onOpenLocalFile(target)
                                            } else {
                                                lines = lines + "拉取 ${photo.filename} 失败：${outcome.message}"
                                                DebugLog.w(
                                                    DebugLog.TAG_CAMERA, "single pull failed",
                                                    mapOf("handle" to photo.handle, "msg" to outcome.message)
                                                )
                                            }
                                        } catch (c: CancellationException) {
                                            throw c
                                        } catch (t: Throwable) {
                                            // 与批量/系留同一道护栏（审计 C-F2）
                                            lines = lines + "拉取 ${photo.filename} 异常：${t.message ?: t.javaClass.simpleName}"
                                            DebugLog.w(DebugLog.TAG_CAMERA, "single pull error",
                                                mapOf("file" to photo.filename, "err" to (t.message ?: t.javaClass.simpleName)))
                                        } finally {
                                            progress = null
                                            busy = false
                                            phase = ""
                                        }
                                    }
                                }
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(top = Spacing.m))

                    Text(
                        "批量：选中照片 + 一个预设 → 一键套用并导出到相册",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(top = Spacing.s)
                    )
                    Text(
                        "注：批量链路不提供画笔蒙版，因此「磨皮 / 瘦脸」等需要蒙版作用域的算子不会生效" +
                            "（只应用调色、祛瑕与追色）。需要皮肤类效果请在编辑器里涂抹蒙版后单张精修导出。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = Spacing.xs)
                    )
                    // 44 套预设保持横向滚动（换成换行的 GlassChipRow 会让 Sheet 膨胀 6~8 行高，
                    // 与「模态里少滚动」冲突）；chip 内距与字号走主题默认，随 §4.0.9 字阶统一缩放。
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                            .padding(top = Spacing.xs),
                        horizontalArrangement = Arrangement.spacedBy(Spacing.s)
                    ) {
                        for (p in allPresets) {
                            FilterChip(
                                selected = p.id == presetId,
                                onClick = { presetId = p.id },
                                enabled = !busy,
                                label = { Text(p.name) },
                                colors = amberChipColors(),
                            )
                        }
                    }

                    val chosen = list.photos.filter { it.handle in selected }
                    val rawCount = chosen.count { it.isRaw }
                    val otherCount = chosen.size - rawCount
                    val preset = allPresets.firstOrNull { it.id == presetId } ?: allPresets.first()

                    Button(
                        onClick = {
                            busy = true
                            batchRunning = true
                            batchCancel.set(false)
                            batchLines = emptyList()
                            progress = null
                            phase = "批量处理中…"
                            scope.launch {
                                // 兜底：无论批量内部如何失败，finally 都必须复位 busy/phase，
                                // 否则界面永久停在「批量处理中…」。取消信号原样抛出。
                                try {
                                    val summary = CameraBatch.run(
                                        context = context,
                                        session = s,
                                        photos = chosen,
                                        preset = preset,
                                        longEdge = longEdge,
                                        // A5：批量进度从 Dispatchers.IO 回调，经 scope（Main）转一手再写状态
                                        onProgress = { p -> scope.launch { progress = p } },
                                        isCancelled = { batchCancel.get() }
                                    )
                                    batchLines = summary.summaryLines()
                                    // v0.9.6（功能审计）：批量完成后回写「已拉取 / 已导出」徽章 ——
                                    // 此前只有系留与单张路径写这两个集合，批量跑完列表里一张徽章都不亮
                                    //（用户只能靠结果文字判断哪张成了）。Summary.ItemResult 不带句柄，
                                    // 用与批量同口径的 targetName 反查。
                                    val byName = chosen.associateBy { CameraBatch.targetName(it) }
                                    for (item in summary.items) {
                                        val photo = byName[item.filename] ?: continue
                                        // 拉取阶段就失败的不算「已拉取」（批量链路的失败文案统一以「拉取失败」开头）
                                        if (!item.message.startsWith("拉取失败")) pulledHandles += photo.handle
                                        if (item.ok) exportedHandles += photo.handle
                                    }
                                    DebugLog.i(
                                        DebugLog.TAG_CAMERA, "batch done",
                                        mapOf(
                                            "ok" to summary.okCount, "total" to summary.items.size,
                                            "cancelled" to summary.cancelled, "ms" to summary.elapsedMs
                                        )
                                    )
                                } catch (c: kotlinx.coroutines.CancellationException) {
                                    throw c
                                } catch (t: Throwable) {
                                    DebugLog.e(
                                        DebugLog.TAG_CAMERA, "batch crashed",
                                        mapOf("err" to (t.message ?: t.javaClass.simpleName))
                                    )
                                    batchLines = listOf(
                                        "批量异常中断：${t.javaClass.simpleName} ${t.message.orEmpty()}".trim()
                                    )
                                } finally {
                                    progress = null
                                    busy = false
                                    batchRunning = false
                                    phase = ""
                                }
                            }
                        },
                        enabled = !busy && chosen.isNotEmpty(),
                        modifier = Modifier.fillMaxWidth().padding(top = Spacing.s)
                    ) {
                        Text(
                            "3. 批量导入并套「${preset.name}」（${chosen.size} 张 · " +
                                "RAW $rawCount / 其他 $otherCount）"
                        )
                    }

                    // v0.9.6（UI 3.1 §05）：进度 / 取消 / 结果反馈紧贴批量按钮 ——
                    // 此前它们排在整张照片列表之后，批量跑起来时「取消」在屏幕外点不到。
                    PanelFeedback(
                        busy = busy,
                        phase = phase,
                        progress = progress,
                        batchRunning = batchRunning,
                        batchLines = batchLines,
                        lines = lines,
                        onCancel = { batchCancel.set(true) }
                    )
                }
            }
        }

        // 反馈块的另一处落点：没有照片列表时（检测 / 握手 / 刷新阶段）留在卡片末尾。
        // 与上面那一处**互斥** —— 同一时刻只渲染一处。
        val feedbackInList = photoList?.photos?.isNotEmpty() == true
        if (!feedbackInList) {
            PanelFeedback(
                busy = busy,
                phase = phase,
                progress = progress,
                batchRunning = batchRunning,
                batchLines = batchLines,
                lines = lines,
                onCancel = { batchCancel.set(true) }
            )
        }
    }
}

/**
 * 面板的忙碌 / 进度 / 取消 / 结果反馈块（v0.9.6 UI 3.1 §05）。
 *
 * 抽出来是因为它要在两处渲染（紧贴批量按钮 / 卡片末尾），且两处**互斥**：
 * 放在列表后时用户点不到「取消」，放在按钮下时检测 / 握手阶段又看不到进度。
 *
 * ⚠️ 进度条用 `Box(contentAlignment = Center)` 居中，而不是 `Modifier.align(CenterHorizontally)` ——
 * 后者只在 `ColumnScope` 内可用，本函数不是 Column 的直接子项。
 */
@Composable
private fun PanelFeedback(
    busy: Boolean,
    phase: String,
    progress: CameraBatch.Progress?,
    batchRunning: Boolean,
    batchLines: List<String>,
    lines: List<String>,
    onCancel: () -> Unit
) {
    // ---------------- 忙碌 / 进度 ----------------
    if (busy) {
        Spacer(Modifier.height(Spacing.m))
        Row(
            horizontalArrangement = Arrangement.spacedBy(Spacing.s),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                phase.ifEmpty { "处理中…" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    val p = progress
    if (p != null) {
        Spacer(Modifier.height(Spacing.s))
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (p.bytesTotal > 0L) {
                LinearProgressIndicator(
                    progress = { p.percent / 100f },
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(3.dp)
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth(0.72f)
                        .height(3.dp)
                )
            }
        }
        Text(
            p.text(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs)
        )
    }

    // 取消只承诺「批量」语义（batchCancel 的唯一消费者是 CameraBatch.run）：
    // 单张拉取（下载无取消参数）不显示这个按钮 —— 显示一个点了没反应的取消
    // 比没有取消更糟（诚实界面纪律）。
    if (busy && progress != null && batchRunning) {
        TextButton(
            onClick = onCancel,
            modifier = Modifier
                .heightIn(min = 44.dp)
                .padding(top = Spacing.xs)
        ) {
            Text("取消（当前文件处理完即停）")
        }
    }

    if (!busy && batchLines.isNotEmpty()) {
        Spacer(Modifier.height(Spacing.m))
        Column {
            for (line in batchLines) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }

    if (!busy && lines.isNotEmpty()) {
        Spacer(Modifier.height(Spacing.m))
        Column {
            for (line in lines) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 一行照片：勾选 + 名称/徽章 + 星标 + 单张导入（v0.9.6：随列表改 LazyColumn 抽出）。 */
@Composable
private fun CameraPhotoRow(
    photo: CameraPhoto,
    checked: Boolean,
    starred: Boolean,
    pulled: Boolean,
    exported: Boolean,
    enabled: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    onToggleStar: () -> Unit,
    onImport: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Checkbox(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                photo.label(),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (photo.isRaw) GalleryBadge("RAW")
                if (pulled) GalleryBadge("已拉取")
                if (exported) GalleryBadge("已导出")
                if (starred) GalleryBadge("★")
            }
        }
        TextButton(
            modifier = Modifier.heightIn(min = 44.dp),
            onClick = onToggleStar,
            enabled = enabled
        ) {
            Text(
                if (starred) "★" else "☆",
                color = if (starred) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
        TextButton(
            modifier = Modifier.heightIn(min = 44.dp),
            onClick = onImport,
            enabled = enabled
        ) {
            Text("导入")
        }
    }
}

/** v0.9.5 图库徽章：状态标识（RAW / 已拉取 / 已导出 / ★），描边小 pill。 */
@Composable
private fun GalleryBadge(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), Radius.pill)
            .padding(horizontal = 6.dp, vertical = 1.dp)
    )
}
