package com.hifn.pixelcake.ui.camera

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.hifn.pixelcake.camera.CameraBatch
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.CameraProbe
import com.hifn.pixelcake.camera.CameraSession
import com.hifn.pixelcake.camera.CameraSessionResult
import com.hifn.pixelcake.camera.UsbCameraScanner
import com.hifn.pixelcake.camera.UsbDeviceSummary
import com.hifn.pixelcake.camera.gateway.CameraGateway
import com.hifn.pixelcake.camera.gateway.RealCameraGateway
import com.hifn.pixelcake.camera.gateway.SimCameraGateway
import com.hifn.pixelcake.camera.SonyRemote
import com.hifn.pixelcake.core.camera.TetherProcessor
import com.hifn.pixelcake.core.edit.preset.CustomPresets
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.core.edit.preset.Presets
import com.hifn.pixelcake.diag.DebugLog
import com.hifn.pixelcake.ui.settings.AppSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** 取景状态（界面只认这几个值，不读散落的布尔）。 */
sealed interface LiveStatus {
    data object Starting : LiveStatus
    // ⚠️ 继承 interface 不能写 `()`（接口没有构造器）：`: LiveStatus()` 编译不过
    class Running(val fps: Float) : LiveStatus
    data object Paused : LiveStatus
    class Unavailable(val reason: String) : LiveStatus
    class Failed(val reason: String) : LiveStatus
}

/**
 * 相机页的状态与逻辑（界面只负责画）。
 *
 * ## 三个循环，各管一件事
 *
 * | 循环 | 节奏 | 职责 |
 * |---|---|---|
 * | [runLiveLoop] | 随机身出帧（≈10fps） | 拉 JPEG 帧 → 解码 → 换画面 |
 * | [runStatusLoop] | 400ms | 读电量 / 曝光；机身一有「刚拍的片子」就取预览 |
 * | [runTetherLoop] | 事件唤醒或 2.5s | 卡上一有新片就「套预设 → 出片」 |
 *
 * 三者共用同一条 USB 会话（[CameraGateway] 内部串行），所以节拍刻意错开：
 * 取景帧连发、状态慢轮询、自动出片被事件唤醒 —— 而不是三个定时器一起抢。
 *
 * ## 线程
 *
 * 本类的所有状态写入都发生在 [scope]（主线程）上。来自后台线程的回调
 * （进度 / USB 事件）一律 `scope.launch` 转一手再写 —— 跨线程写快照是 A5 审计的老账。
 */
class CameraController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val settings: AppSettings,
    private val longEdge: Int
) {

    // ———————————————— 连接前 ————————————————

    var devices by mutableStateOf<List<UsbDeviceSummary>>(emptyList())
        private set

    var scanned by mutableStateOf(false)
        private set

    var selectedDevice by mutableStateOf<String?>(null)

    var connecting by mutableStateOf(false)
        private set

    /** 连接步骤的实时日志（哪一步卡住，当场可见）。 */
    var steps by mutableStateOf<List<String>>(emptyList())
        private set

    var connectError by mutableStateOf<String?>(null)
        private set

    // ———————————————— 已连接 ————————————————

    var gateway by mutableStateOf<CameraGateway?>(null)
        private set

    /** 用户是否要取景画面（关 = 暂停拉帧，省电；机身快门与自动出片不受影响）。 */
    var liveWanted by mutableStateOf(true)

    var liveStatus by mutableStateOf<LiveStatus>(LiveStatus.Starting)
        private set

    /** 当前取景帧（只读；解码器内部轮转复用，界面不要 recycle）。 */
    var liveFrame by mutableStateOf<Bitmap?>(null)
        private set

    var liveState by mutableStateOf<SonyRemote.CameraState?>(null)
        private set

    /** 系统报了 USB 设备拔出：立即把会话视为已断（比等 Bulk 读超时快十几秒）。 */
    var linkLost by mutableStateOf(false)
        private set

    var photos by mutableStateOf<List<CameraPhoto>>(emptyList())
        private set

    var photosLoading by mutableStateOf(false)
        private set

    var selectedHandles by mutableStateOf<Set<Int>>(emptySet())

    var starredHandles by mutableStateOf<Set<Int>>(emptySet())

    var exportedHandles by mutableStateOf<Set<Int>>(emptySet())
        private set

    /** 刚拍的那张（遥控快门或机身快门）：预览 + 出片进度。 */
    data class LastShot(
        val title: String,
        val status: String,
        val ok: Boolean? = null,
        val preview: Bitmap? = null
    )

    var lastShot by mutableStateOf<LastShot?>(null)

    /** 拍完自动出片（本次连接内的开关；是否真的写相册仍由设置里的「完成后自动导出」决定）。 */
    var tetherOn by mutableStateOf(true)

    var shutterBusy by mutableStateOf(false)
        private set

    var busy by mutableStateOf(false)
        private set

    /** 批量出片进行中：返回键被拦（中断会留下半张的临时文件）。 */
    var batchRunning by mutableStateOf(false)
        private set

    var progressText by mutableStateOf<String?>(null)
        private set

    /** 一次性提示（界面自动淡出）。 */
    var notice by mutableStateOf<String?>(null)

    /** 诊断行（连接 / 轮询 / 出片的关键事件，可在界面展开）。 */
    var diagLines by mutableStateOf<List<String>>(emptyList())
        private set

    var allPresets by mutableStateOf<List<Preset>>(Presets.ALL)
        private set

    /** 缩略图缓存（句柄 → 位图）。 */
    val thumbs = mutableStateMapOf<Int, Bitmap>()

    private val thumbFailed = HashSet<Int>()
    private val thumbMutex = Mutex()
    private val batchCancel = AtomicBoolean(false)
    private val tetherWake = Channel<Unit>(Channel.CONFLATED)

    private var capturedSeen = false
    private var shotPending = false

    /** 当前会话所在的 USB 设备名（演示模式为 null）—— 插拔广播据此比对「动的是不是相机」。 */
    private var sessionDevice: String? = null

    /** 出片预设：与设置页「相机直连 → 默认修图参数」是**同一个键**。 */
    var presetId: String
        get() = settings.cameraDefaultPresetId
        set(value) {
            settings.cameraDefaultPresetId = value
        }

    val selectedPhotos: List<CameraPhoto>
        get() = photos.filter { it.handle in selectedHandles }

    fun currentPreset(): Preset =
        allPresets.firstOrNull { it.id == presetId } ?: Presets.byId("none") ?: Presets.ALL.first()

    fun consumeNotice() {
        notice = null
    }

    private fun appendDiag(line: String) {
        diagLines = (diagLines + line).takeLast(DIAG_KEEP)
    }

    /** 返回键：批量出片中拦住（与旧版「批量进行中面板锁定」同一约束）。 */
    fun onBack(onDismiss: () -> Unit) {
        if (batchRunning) {
            notice = "批量出片进行中，完成或取消后才能离开"
            return
        }
        onDismiss()
    }

    // ———————————————— 连接 ————————————————

    /**
     * 扫描 USB 设备（相机页首扫 / 「重新检测」/ 插拔广播共用）。
     *
     * [autoConnect] 且场上有一台**已经拿到 USB 授权**的 Sony 机身时直接连接 ——
     * 「打开相机页 → 取景」不再需要点一下「连接相机」。授权弹窗必须由用户的显式动作触发，
     * 所以还没授权时只把设备选中，留给用户点（那一下会弹授权框）。
     */
    fun scan(autoConnect: Boolean = false) {
        val list = UsbCameraScanner.scan(context)
        devices = list
        scanned = true
        if (selectedDevice == null || list.none { it.deviceName == selectedDevice }) {
            selectedDevice = list.firstOrNull { CameraProbe.isSonyCamera(it) }?.deviceName
                ?: list.firstOrNull()?.deviceName
        }
        DebugLog.i(DebugLog.TAG_CAMERA, "usb scan", mapOf("count" to list.size, "auto" to autoConnect))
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
        if (autoConnect && gateway == null) {
            val target = list.firstOrNull { CameraProbe.isSonyCamera(it) }?.deviceName ?: return
            if (hasUsbPermission(target)) connect(target)
        }
    }

    private fun hasUsbPermission(deviceName: String): Boolean {
        val device = UsbCameraScanner.find(context, deviceName) ?: return false
        val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager ?: return false
        return manager.hasPermission(device)
    }

    /** 插拔广播里「动的那一台」（[UsbManager.EXTRA_DEVICE]）；系统偶尔不带，返回 null。 */
    private fun Intent?.usbDevice(): UsbDevice? =
        this?.getParcelableExtra(UsbManager.EXTRA_DEVICE, UsbDevice::class.java)

    /**
     * 系统报「USB 设备接入」：刷新列表；来的是 Sony 机身且当前没有会话就直接连（插线即用）。
     * 这里有权限就直接连、没权限就弹授权框 —— 用户刚把线插上，弹框是他预期内的下一步。
     *
     * 广播自带「刚插上的那一台」：不是 Sony 机身（U 盘 / 扩展坞）就只刷新列表，
     * 不替用户发起连接 —— 那一下可能毫无来由地弹出相机的授权框。
     */
    fun onUsbAttached(intent: Intent?) {
        scan()
        if (gateway != null || connecting) return
        val arrived = intent.usbDevice()
        val target = when {
            arrived == null -> devices.firstOrNull { CameraProbe.isSonyCamera(it) }?.deviceName
            arrived.vendorId != CameraProbe.SONY_VENDOR_ID -> null
            // 用广播里那台的名字：[connect] 按名字回查设备对象，不必等列表刷新
            else -> arrived.deviceName
        } ?: return
        selectedDevice = target
        connect(target)
    }

    /**
     * 系统报「USB 设备拔出」：会话已经死了，当场关掉并回到连接页。
     *
     * 不关的后果是「拔了重插连不上」：重插时 [onUsbAttached] 看到「还有会话」直接跳过，
     * 用户得先点「断开」再点「连接相机」，而屏幕上没有任何提示叫他这么做。
     *
     * 广播自带「被拔的那一台」：与当前会话不是同一台（扩展坞上的别的设备）就只刷新列表。
     * 批量出片进行中不打断（取消只在文件边界生效），批量收场时再关（见 [exportSelected]）。
     */
    fun onUsbDetached(intent: Intent?) {
        val g = gateway
        if (g != null && g.simulated) return
        // 没会话时也要刷新：连接页上的设备列表不该还列着已经拔掉的机身
        scan()
        if (g == null) return
        val gone = intent.usbDevice()
        val mine = sessionDevice
        if (gone != null && mine != null && gone.deviceName != mine) return
        linkLost = true
        appendDiag("系统报 USB 设备拔出")
        DebugLog.w(DebugLog.TAG_CAMERA, "usb device detached")
        if (batchRunning) {
            notice = "相机已拔出，剩余照片将出片失败"
            return
        }
        notice = "相机已断开，重新插上会自动重连"
        disconnect()
    }

    fun connect(deviceName: String) {
        if (connecting) return
        val device = UsbCameraScanner.find(context, deviceName)
        if (device == null) {
            connectError = "设备已从 USB 总线断开，请重新检测"
            scan()
            return
        }
        connecting = true
        connectError = null
        steps = emptyList()
        diagLines = emptyList()
        DebugLog.i(DebugLog.TAG_CAMERA, "ptp connect start", mapOf("device" to deviceName))
        scope.launch {
            try {
                val opened = CameraSession.open(context, device) { step ->
                    // onStep 来自 IO 线程：转回主线程再写快照
                    scope.launch { steps = steps + step }
                }
                when (opened) {
                    is CameraSessionResult.Failed -> {
                        connectError = opened.reason
                        DebugLog.w(
                            DebugLog.TAG_CAMERA, "ptp connect failed",
                            mapOf("reason" to opened.reason)
                        )
                    }
                    is CameraSessionResult.Ok -> {
                        sessionDevice = deviceName
                        adopt(RealCameraGateway(context, opened.session))
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                connectError = "连接异常：${t.message ?: t.javaClass.simpleName}"
                DebugLog.e(
                    DebugLog.TAG_CAMERA, "ptp connect crashed",
                    mapOf("err" to (t.message ?: t.javaClass.simpleName))
                )
            } finally {
                connecting = false
            }
        }
    }

    /** 演示模式：不接相机，画面由程序生成（只在 debug 构建露出入口）。 */
    fun connectDemo() {
        sessionDevice = null
        adopt(SimCameraGateway(context))
        appendDiag("演示模式：未连接相机，画面与照片均为程序生成")
    }

    private fun adopt(g: CameraGateway) {
        gateway = g
        linkLost = false
        photos = emptyList()
        selectedHandles = emptySet()
        starredHandles = emptySet()
        exportedHandles = emptySet()
        lastShot = null
        liveFrame = null
        liveState = null
        thumbs.clear()
        capturedSeen = false
        shotPending = false
        liveWanted = true
        // 机身新增对象的事件可能来自 USB 事件线程：转回主线程再唤醒自动出片
        g.onObjectAdded = { scope.launch { tetherWake.send(Unit) } }
        scope.launch { loadPresets() }
        scope.launch { refreshPhotos(g) }
    }

    private suspend fun loadPresets() {
        val custom = try {
            withContext(Dispatchers.IO) {
                CustomPresets.Store(File(context.filesDir, "custom_presets.json")).load()
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 自定义预设读不出来就只用内置的；IO 异常不是取消（CE 已在上一臂重抛）
            emptyList()
        }
        allPresets = Presets.ALL + custom.map { it.asPreset() }
    }

    private suspend fun refreshPhotos(g: CameraGateway) {
        photosLoading = true
        try {
            photos = g.photos()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            appendDiag("读取照片列表失败：${t.message ?: t.javaClass.simpleName}")
        } finally {
            photosLoading = false
        }
    }

    fun refreshPhotos() {
        val g = gateway ?: return
        scope.launch { refreshPhotos(g) }
    }

    fun disconnect() {
        val g = gateway
        if (g == null || batchRunning) return
        gateway = null
        sessionDevice = null
        liveFrame = null
        liveStatus = LiveStatus.Paused
        scope.launch {
            try {
                g.close()
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "disconnect close failed",
                    mapOf("err" to (t.message ?: t.javaClass.simpleName))
                )
            }
            scan()
        }
    }

    /**
     * 离开相机页：**必须释放 USB 会话**（相机端不留半开状态）。
     * 关闭可能要等一次 USB 往返（最坏一次 Bulk 超时），所以放到守护线程上做，不拖组合的销毁。
     */
    fun shutdown() {
        val g = gateway ?: return
        gateway = null
        sessionDevice = null
        Thread {
            try {
                runBlocking { g.close() }
            } catch (t: Throwable) {
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "camera close on dispose failed",
                    mapOf("err" to (t.message ?: t.javaClass.simpleName))
                )
            }
        }.apply { isDaemon = true; name = "pxcake-cam-close" }.start()
        DebugLog.i(DebugLog.TAG_CAMERA, "camera screen disposed", mapOf("real" to (!g.simulated)))
    }

    // ———————————————— 取景 ————————————————

    private fun isDead(g: CameraGateway): Boolean =
        g.isBroken || (linkLost && !g.simulated)

    private suspend fun awaitLiveReady(g: CameraGateway): Boolean {
        repeat(READY_POLLS) {
            val state = g.state()
            if (state?.liveViewReady == true) {
                liveState = state
                return true
            }
            if (isDead(g)) {
                liveStatus = LiveStatus.Failed("相机连接已断开，请重新连接")
                return false
            }
            delay(READY_POLL_MS)
        }
        liveStatus = LiveStatus.Unavailable(
            "机身没有进入取景状态。请确认机身停在拍摄画面（不是回放），" +
                "并把机身的「USB 连接」设为「PC Remote」后重新连接"
        )
        return false
    }

    /** 取景循环：由界面的 `LaunchedEffect(gateway, liveWanted)` 驱动，离开组合 / 暂停即取消。 */
    suspend fun runLiveLoop(g: CameraGateway) {
        if (!liveWanted) {
            liveStatus = LiveStatus.Paused
            return
        }
        if (!g.remoteReady) {
            liveStatus = LiveStatus.Unavailable(
                g.remoteUnavailableReason ?: "机身未开放远程取景"
            )
            return
        }
        liveStatus = LiveStatus.Starting
        try {
            if (!awaitLiveReady(g)) return
            val decoder = FrameDecoder(LIVE_EDGE)
            var lastJpeg: ByteArray? = null
            var windowStart = System.currentTimeMillis()
            var windowFrames = 0
            while (true) {
                val jpeg = g.liveFrame()
                if (isDead(g)) {
                    liveStatus = LiveStatus.Failed("相机连接已断开，请重新连接")
                    return
                }
                // 机身没出新帧时会重发同一张 JPEG：不重复解码、不重绘
                if (jpeg != null && (lastJpeg == null || !jpeg.contentEquals(lastJpeg))) {
                    lastJpeg = jpeg
                    val bitmap = withContext(Dispatchers.Default) { decoder.decode(jpeg) }
                    if (bitmap != null) {
                        liveFrame = bitmap
                        windowFrames += 1
                    }
                }
                val now = System.currentTimeMillis()
                if (now - windowStart >= 1000) {
                    liveStatus = LiveStatus.Running(windowFrames * 1000f / (now - windowStart))
                    windowFrames = 0
                    windowStart = now
                }
                delay(FRAME_GAP_MS)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "live loop failed",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
            liveStatus = LiveStatus.Failed("取景中断：${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** 状态循环：电量 / 曝光读数 + 「刚拍的片子」预览。取景暂停时它照常跑。 */
    suspend fun runStatusLoop(g: CameraGateway) {
        if (!g.remoteReady) return
        try {
            while (true) {
                val state = g.state()
                if (state != null) {
                    liveState = state
                    val ready = state.capturedImageReady
                    if (ready && (shotPending || !capturedSeen)) {
                        shotPending = false
                        maybeFetchCaptured(g)
                    }
                    capturedSeen = ready
                }
                if (isDead(g)) return
                delay(STATUS_POLL_MS)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "status loop failed",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
        }
    }

    private suspend fun maybeFetchCaptured(g: CameraGateway) {
        val bytes = g.capturedPreview() ?: return
        val bitmap = withContext(Dispatchers.Default) { decodeJpeg(bytes, SHOT_PREVIEW_EDGE) } ?: return
        val base = lastShot ?: LastShot("机身快门", "已拍到")
        lastShot = base.copy(
            preview = bitmap,
            status = when {
                base.ok != null -> base.status
                tetherOn -> "正在套「${currentPreset().name}」出片…"
                else -> "已存入相机存储卡"
            }
        )
    }

    // ———————————————— 快门 / 自动出片 ————————————————

    fun capture() {
        val g = gateway ?: return
        if (shutterBusy || batchRunning) return
        shutterBusy = true
        scope.launch {
            try {
                lastShot = LastShot("刚拍的", "快门触发中…")
                val outcome = g.shutter()
                if (outcome.ok) {
                    shotPending = true
                    lastShot = lastShot?.copy(status = "已触发，等待新片…")
                    DebugLog.i(DebugLog.TAG_CAMERA, "remote shutter ok", mapOf("sim" to g.simulated))
                } else {
                    lastShot = lastShot?.copy(status = outcome.message, ok = false)
                    notice = outcome.message
                    DebugLog.w(
                        DebugLog.TAG_CAMERA, "remote shutter failed",
                        mapOf("msg" to outcome.message)
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                lastShot = lastShot?.copy(status = "快门异常", ok = false)
                notice = "快门异常：${t.message ?: t.javaClass.simpleName}"
            } finally {
                shutterBusy = false
            }
        }
    }

    /** 自动出片循环：由界面的 `LaunchedEffect(gateway, tetherOn)` 驱动。 */
    suspend fun runTetherLoop(g: CameraGateway) {
        val processor = TetherProcessor(log = { line -> appendDiag(line) })
        try {
            // 开启时先播种基线：卡上已有的对象全部记为已知，绝不把旧片当新片
            val base = g.objectHandles()
            processor.seedBaseline(base)
            appendDiag("自动出片已就绪：卡上已有 ${base.size} 个对象（不计入新片）")
            while (true) {
                withTimeoutOrNull(TETHER_POLL_MS) { tetherWake.receive() }
                if (isDead(g)) {
                    notice = "相机连接已断开，自动出片已停止"
                    return
                }
                val fresh = processor.collectNewPhotos(g.objectHandles()) { h -> g.objectInfo(h) }
                for (photo in fresh) {
                    processNewPhoto(g, photo)
                    if (isDead(g)) return
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "tether loop failed",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
            appendDiag("自动出片异常：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private suspend fun processNewPhoto(g: CameraGateway, photo: CameraPhoto) {
        val base = lastShot?.takeIf { it.ok == null } ?: LastShot(photo.filename, "处理中…")
        lastShot = base.copy(title = base.title.ifBlank { photo.filename }, status = "套「${currentPreset().name}」出片中…")
        if (settings.tetherAutoExport) {
            val summary = g.batch(listOf(photo), currentPreset(), longEdge, {}, { false })
            val item = summary.items.firstOrNull()
            if (item != null && item.ok) {
                exportedHandles = exportedHandles + photo.handle
                lastShot = lastShot?.copy(status = "已导出到相册 ✓", ok = true)
            } else {
                lastShot = lastShot?.copy(status = "出片失败：${item?.message ?: "无结果"}", ok = false)
            }
        } else {
            val file = g.pull(photo)
            lastShot = if (file != null) {
                lastShot?.copy(status = "已下载到缓存（设置里关闭了自动导出）", ok = true)
            } else {
                lastShot?.copy(status = "下载失败", ok = false)
            }
        }
        // 新片插到列表最前（就地插入，不为一张新片重读整张卡）
        photos = listOf(photo) + photos.filter { it.handle != photo.handle }
    }

    // ———————————————— 相册 / 选择 / 出片 ————————————————

    fun toggleSelect(handle: Int) {
        selectedHandles = if (handle in selectedHandles) selectedHandles - handle else selectedHandles + handle
    }

    fun toggleStar(handle: Int) {
        starredHandles = if (handle in starredHandles) starredHandles - handle else starredHandles + handle
    }

    fun selectAllOrNone() {
        selectedHandles = if (selectedHandles.size == photos.size && photos.isNotEmpty()) {
            emptySet()
        } else {
            photos.map { it.handle }.toSet()
        }
    }

    /** 加载一张缩略图（已加载 / 已判定失败则立即返回）。 */
    suspend fun ensureThumb(g: CameraGateway, handle: Int) {
        if (thumbs.containsKey(handle) || handle in thumbFailed) return
        val bitmap = thumbMutex.withLock {
            if (thumbs.containsKey(handle)) return
            val bytes = g.thumb(handle)
            if (bytes == null) {
                thumbFailed.add(handle)
                return
            }
            // 缩略图与取景帧共用同一条 USB 会话：让出一拍，取景先走
            delay(THUMB_YIELD_MS)
            withContext(Dispatchers.Default) { decodeJpeg(bytes, THUMB_EDGE) }
        } ?: run {
            thumbFailed.add(handle)
            return
        }
        if (thumbs.size > THUMB_CACHE_MAX) thumbs.clear()
        thumbs[handle] = bitmap
    }

    /** 把一张照片拉到本地缓存并交给编辑器。 */
    fun importToEditor(photo: CameraPhoto, onOpen: (File) -> Unit) {
        val g = gateway ?: return
        if (busy || batchRunning) return
        busy = true
        progressText = "正在拉取 ${photo.filename}…"
        scope.launch {
            try {
                val file = g.pull(photo)
                if (file == null) {
                    notice = "拉取失败：${photo.filename}（详见诊断）"
                } else {
                    onOpen(file)
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                notice = "拉取异常：${t.message ?: t.javaClass.simpleName}"
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "import to editor failed",
                    mapOf("file" to photo.filename, "err" to (t.message ?: t.javaClass.simpleName))
                )
            } finally {
                busy = false
                progressText = null
            }
        }
    }

    /** 选中照片批量出片（拉取 → 套预设 → 导出到相册）。 */
    fun exportSelected() {
        val g = gateway ?: return
        val chosen = selectedPhotos
        if (chosen.isEmpty() || busy || batchRunning) return
        busy = true
        batchRunning = true
        batchCancel.set(false)
        scope.launch {
            try {
                val summary = g.batch(
                    chosen, currentPreset(), longEdge,
                    // 进度从后台线程回调：转回主线程再写快照
                    { p -> scope.launch { progressText = p.text() } },
                    { batchCancel.get() }
                )
                val byName = chosen.associateBy { CameraBatch.targetName(it) }
                for (item in summary.items) {
                    val photo = byName[item.filename] ?: continue
                    // 拉取阶段就失败的不算「已出片」
                    if (item.ok) exportedHandles = exportedHandles + photo.handle
                }
                appendDiag("批量完成：成功 ${summary.okCount} / ${summary.items.size} 张")
                notice = if (summary.cancelled) {
                    "批量已取消：成功 ${summary.okCount} / ${summary.items.size} 张"
                } else {
                    "批量完成：成功 ${summary.okCount} / ${summary.items.size} 张"
                }
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "batch done",
                    mapOf(
                        "ok" to summary.okCount, "total" to summary.items.size,
                        "cancelled" to summary.cancelled, "ms" to summary.elapsedMs
                    )
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                notice = "批量异常中断：${t.message ?: t.javaClass.simpleName}"
                DebugLog.e(
                    DebugLog.TAG_CAMERA, "batch crashed",
                    mapOf("err" to (t.message ?: t.javaClass.simpleName))
                )
            } finally {
                progressText = null
                busy = false
                batchRunning = false
                // 批量途中拔了线：拔出时不打断批量（见 [onUsbDetached]），收场后补上这一刀
                if (linkLost && gateway === g && !g.simulated) disconnect()
            }
        }
    }

    fun cancelBatch() {
        batchCancel.set(true)
        progressText = "正在取消（当前照片处理完即停）…"
    }

    private companion object {
        /** 取景就绪等待：50 × 100ms = 5s。 */
        const val READY_POLLS = 50
        const val READY_POLL_MS = 100L

        /** 两帧之间的让步：机身决定出帧节奏，这里只保证循环可被及时取消。 */
        const val FRAME_GAP_MS = 12L
        const val STATUS_POLL_MS = 400L
        const val TETHER_POLL_MS = 2_500L
        const val THUMB_YIELD_MS = 30L

        /** 取景帧解码上限（屏宽 × 密度 ≈ 1100~1300px，1024 的帧不会被放大太多）。 */
        const val LIVE_EDGE = 1280
        const val SHOT_PREVIEW_EDGE = 1024
        const val THUMB_EDGE = 320
        const val THUMB_CACHE_MAX = 300
        const val DIAG_KEEP = 60
    }
}
