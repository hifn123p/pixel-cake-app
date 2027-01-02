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
import com.hifn.pixelcake.camera.CameraBatchLedger
import com.hifn.pixelcake.camera.CameraBatchLedgerStore
import com.hifn.pixelcake.camera.resultText
import com.hifn.pixelcake.camera.CameraPreviewStore
import android.graphics.BitmapFactory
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
import com.hifn.pixelcake.core.camera.PhotoSelection
import com.hifn.pixelcake.core.camera.TetherProcessor
import com.hifn.pixelcake.core.edit.AutoParams
import com.hifn.pixelcake.core.edit.AutoPipelineOptions
import com.hifn.pixelcake.core.edit.GroupBaseline
import com.hifn.pixelcake.core.edit.preset.CustomPresets
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.core.edit.preset.Presets
import com.hifn.pixelcake.core.ml.MlFaceProvider
import com.hifn.pixelcake.core.ml.MlLandmarkProvider
import com.hifn.pixelcake.core.ml.MlMaskProvider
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
        val preview: Bitmap? = null,
        /** 批次 J：本次修后代理图（非机身原图）；非 null 时 LastShotCard 默认展示它。 */
        val retouched: Bitmap? = null,
        val originalForCompare: Bitmap? = null,
        val paramSummary: String = "",
        val handle: Int = 0
    )

    var lastShot by mutableStateOf<LastShot?>(null)

    /** 批次 J：胶片条优先显示的修后代理图（handle → 解码后的位图，有界缓存）。 */
    val retouchedThumbs = androidx.compose.runtime.mutableStateMapOf<Int, Bitmap>()

    /** 批量数值进度 0..100（-1 = 未开始/非批量）；供吸底 LinearProgressIndicator 使用。 */
    var batchProgressPct by mutableStateOf(-1)
        private set

    /** 现场出片快捷参数直接读写 AppSettings（与设置页同一键，现场不用断开相机去改设置）。 */
    var quickAutoRetouch: Boolean
        get() = settings.cameraAutoRetouch
        set(v) { settings.cameraAutoRetouch = v }

    var quickWbAmbience: Boolean
        get() = settings.wbAmbience
        set(v) { settings.wbAmbience = v }

    var quickPresetAdaptive: Boolean
        get() = settings.presetAdaptive
        set(v) { settings.presetAdaptive = v }

    /** 取消自动出片（当前这张结束后停止后续自动出片并打断批量循环）。 */
    fun cancelAutoOutput() {
        batchCancel.set(true)
        // 系留自动出片的 isCancelled 读的是 tetherCancelRequested（不是 batchCancel）：
        // 只置 batchCancel 时确认按钮对自动出片实际是死代码。
        tetherCancelRequested.set(true)
    }

    private suspend fun applyItemPreview(item: CameraBatch.ItemResult) {
        if (!item.ok) return
        // 降采样解码：代理图磁盘上是 1440/1280px，直接 decodeFile 再把 60+ 张缓进
        // retouchedThumbs 峰值可达数百 MB。缩略图缓存只要 THUMB_EDGE，大图只留当前一张。
        val proxyThumb = item.proxyPath?.let { p ->
            withContext(Dispatchers.IO) { decodeScaledFile(p, THUMB_EDGE) }
        }
        if (proxyThumb != null) {
            if (retouchedThumbs.size > 60) retouchedThumbs.clear()
            retouchedThumbs[item.handle] = proxyThumb
        }
        val proxyLarge = item.proxyPath?.let { p ->
            withContext(Dispatchers.IO) { decodeScaledFile(p, LAST_SHOT_EDGE) }
        } ?: proxyThumb
        val origLarge = item.originalPath?.let { p ->
            withContext(Dispatchers.IO) { decodeScaledFile(p, LAST_SHOT_EDGE) }
        }
        val h = item.handle
        val prev = lastShot
        val sameShot = prev?.handle == h
        // 每张成功结果都刷新 LastShot（旧判据在批量里第一张就把 handle 锁死，
        // 后续照片的预览永远上不了 LastShotCard）。
        lastShot = LastShot(
            title = if (sameShot) prev?.title?.ifBlank { item.filename } ?: item.filename else item.filename,
            status = (if (item.outUri != null) "已导出到相册 ✓" else "修后预览已生成 ✓") + " · ${item.status}",
            ok = true,
            preview = if (sameShot) prev?.preview else null,
            retouched = proxyLarge,
            originalForCompare = origLarge ?: if (sameShot) {
                prev?.originalForCompare ?: prev?.preview
            } else null,
            paramSummary = item.paramSummary.ifBlank {
                if (sameShot) prev?.paramSummary ?: "" else ""
            },
            handle = h
        )
    }

    /** 按长边上限降采样解码文件（先 inSampleSize 再精缩）；失败返回 null。 */
    private fun decodeScaledFile(path: String, maxEdge: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        var sample = 1
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / sample > maxEdge * 1.6) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val bmp = BitmapFactory.decodeFile(path, opts) ?: return@runCatching null
        val actual = maxOf(bmp.width, bmp.height)
        if (actual <= maxEdge) {
            bmp
        } else {
            val k = maxEdge.toFloat() / actual
            val scaled = Bitmap.createScaledBitmap(
                bmp,
                (bmp.width * k).toInt().coerceAtLeast(1),
                (bmp.height * k).toInt().coerceAtLeast(1),
                true
            )
            if (scaled !== bmp) bmp.recycle()
            scaled
        }
    }.getOrNull()


    /**
     * 拍完自动出片（**本次连接**内的会话开关、不落盘；是否真的写相册
     * 仍由设置里的「完成后自动导出」决定）。拨动它算一次新操作，清掉吸底区
     * 常驻的批量结果行（见 [batchResultText]）。
     */
    private var tetherOnState by mutableStateOf(true)
    var tetherOn: Boolean
        get() = tetherOnState
        set(value) {
            if (value != tetherOnState) {
                tetherOnState = value
                clearBatchResult()
            }
        }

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

    /**
     * 批量出片结果行（吸底区常驻）：如「批量完成：成功 3 · 失败 1（失败已保留选中，可重试）」。
     *
     * 不走 [notice] 的 NoticeToast：那是 2.8s 自动淡出的一次性提示，批量结果
     * 恰恰要留着对照「哪几张还选中着」。常驻到**下一次操作**为止——改选择 /
     * 换预设 / 拨自动出片开关 / 再出片 / 导入精修 / 按快门等都会清掉它
     * （各入口调 [clearBatchResult]），换机身/断开也清。
     */
    var batchResultText by mutableStateOf<String?>(null)
        private set

    /** 结果行是否要警示色（有失败/未处理/取消/异常）。与 [batchResultText] 同步设置。 */
    var batchResultWarn by mutableStateOf(false)
        private set

    /** 上一次批量出片落盘的账本（跨重连/进程死亡可恢复；null = 尚无批量记录）。 */
    var ledgerBatch by mutableStateOf<CameraBatchLedger.Batch?>(null)
        private set

    /** 「重试未完成」入口是否可用：当前已连机、空闲、且该机身有未成功项。 */
    val canRetryPendingBatch: Boolean
        get() {
            val b = ledgerBatch ?: return false
            return gateway != null && !busy && !batchRunning && b.sessionTag == gateway?.storeTag &&
                b.pendingHandles().isNotEmpty()
        }

    private fun setBatchResult(text: String, warn: Boolean) {
        batchResultText = text
        batchResultWarn = warn
    }

    private fun clearBatchResult() {
        batchResultText = null
        batchResultWarn = false
    }

    /** 诊断行（连接 / 轮询 / 出片的关键事件，可在界面展开）。 */
    var diagLines by mutableStateOf<List<String>>(emptyList())
        private set

    var allPresets by mutableStateOf<List<Preset>>(Presets.ALL)
        private set

    /** 缩略图缓存（句柄 → 位图）。 */
    val thumbs = mutableStateMapOf<Int, Bitmap>()

    /**
     * 已判定读不出的缩略图句柄（界面据此显示占位+文件名，不再无限转圈）。
     * 必须是可观察状态：此前是私有 HashSet，失败了界面无从知道，圈转不停。
     */
    var thumbFailed by mutableStateOf<Set<Int>>(emptySet())
        private set

    /** 每张缩略图的重试代次：[retryThumb] 自增，界面 LaunchedEffect 以此为 key 重新拉取。 */
    var thumbRetryEpoch by mutableStateOf<Map<Int, Int>>(emptyMap())
        private set

    private val thumbMutex = Mutex()

    /**
     * 自动出片的记账（已知 / 在途 / 双格式配对），**按网关保存、活过循环重启**。
     *
     * `runTetherLoop` 由界面的 `LaunchedEffect(gateway, tetherOn)` 驱动：拨一下开关、
     * 离开相机页都会取消并重启这条循环。每次重启都 new 一个状态机的话，上一轮交付了
     * 却没处理完的那张从此不会再被交付，开关关着时拍的也要靠重新播种才会被当成新片。
     * 换网关（[adopt]）时作废：另一台相机的句柄空间与它无关。
     */
    private var tetherProcessor: TetherProcessor? = null
    private var tetherOwner: CameraGateway? = null

    private fun processorFor(g: CameraGateway): TetherProcessor {
        val existing = tetherProcessor
        if (existing != null && tetherOwner === g) return existing
        return TetherProcessor(log = { line -> appendDiag(line) }).also {
            tetherProcessor = it
            tetherOwner = g
        }
    }

    /**
     * 出片互斥（审计 01 P1-4）：手动批量、系留自动出片、单张拉取共用同一条
     * USB 会话与缓存目录，必须串行 —— 此前三者可并发，同名临时文件互踩、
     * 同一张被重复导出。等待方不报错、排队执行（手动批量界面显示等待文案）。
     */
    private val outputMutex = Mutex()
    private val batchCancel = AtomicBoolean(false)
    private val tetherCancelRequested = java.util.concurrent.atomic.AtomicBoolean(false)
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

    /**
     * 设置里的 AI 精修总开关（只读暴露给自动出片行副标题拼装）。
     * AppSettings 内部是 mutableStateOf 背ing，组合里读它会订阅变化，
     * 设置页改了这边副标题跟着变，不另存一份状态免得漂移。
     */
    val autoRetouchEnabled: Boolean
        get() = settings.cameraAutoRetouch

    /** 设置里的「完成后自动导出」（关 = 系留只下载到缓存）。同上，只读暴露。 */
    val tetherAutoExportEnabled: Boolean
        get() = settings.tetherAutoExport

    val selectedPhotos: List<CameraPhoto>
        get() = photos.filter { it.handle in selectedHandles }

    fun currentPreset(): Preset =
        allPresets.firstOrNull { it.id == presetId } ?: Presets.byId("none") ?: Presets.ALL.first()

    // —— 批次 G 组级一致性：锚存会话状态（GroupBaseline 与编辑器共用），
    //    换预设/断开/换机身重置自动锚；显式基准保留到用户清除。——
    var anchorLabel by mutableStateOf(GroupBaseline.holder.describe())
        private set
    var baselineSyncOn by mutableStateOf(GroupBaseline.holder.syncEnabled)
        private set

    private fun refreshAnchorLabel() {
        anchorLabel = GroupBaseline.holder.describe()
        baselineSyncOn = GroupBaseline.holder.syncEnabled
    }

    /** 自动流水线选项（白平衡模式/自适应/组锚），每次出片现读设置。 */
    private fun pipelineOptions(): AutoPipelineOptions = AutoPipelineOptions(
        wbMode = if (settings.wbAmbience) {
            AutoParams.WhiteBalanceMode.Ambience
        } else {
            AutoParams.WhiteBalanceMode.Standard
        },
        adaptivePreset = settings.presetAdaptive,
        group = GroupBaseline.holder
    )

    /** 换出片预设 = 换组：自动锚重置（旧锚的肤色目标属于上一套调法）。 */
    fun setPreset(id: String) {
        clearBatchResult()
        if (id != presetId) {
            presetId = id
            GroupBaseline.holder.resetAnchor()
            refreshAnchorLabel()
            DebugLog.i(
                DebugLog.TAG_CAMERA, "group anchor reset (preset change)",
                mapOf("presetId" to id)
            )
        }
    }

    /** 把选中的第一张设为基准张：它被处理时成为组锚，之前的照片不回溯。 */
    fun designateBaselineFromSelected() {
        clearBatchResult()
        val photo = selectedPhotos.firstOrNull() ?: run {
            notice = "先选中一张照片再设为基准"
            return
        }
        GroupBaseline.holder.designateAnchorHandle(photo.handle, photo.filename)
        refreshAnchorLabel()
        appendDiag("已设基准张：${photo.filename}（处理到它时成为组锚，之前的照片不回溯对齐）")
        DebugLog.i(
            DebugLog.TAG_CAMERA, "baseline designated",
            mapOf("handle" to photo.handle, "file" to photo.filename)
        )
    }

    /** 同步到同组开关：开 = 后续出片以基准参数为基底并向基准肤色对齐。 */
    fun setBaselineSync(on: Boolean) {
        clearBatchResult()
        if (on && GroupBaseline.holder.baselineParams == null) {
            notice = "还没有基准：在编辑器「AI精修」页设为基准，或先选基准张"
            return
        }
        GroupBaseline.holder.syncEnabled = on
        refreshAnchorLabel()
        DebugLog.i(
            DebugLog.TAG_CAMERA, "baseline sync toggled",
            mapOf("on" to on, "anchor" to anchorLabel)
        )
    }

    fun clearBaseline() {
        clearBatchResult()
        GroupBaseline.holder.clearAll()
        refreshAnchorLabel()
        appendDiag("已清除基准与组锚（下一张精修重新成锚）")
    }

    fun consumeNotice() {
        notice = null
    }

    private fun appendDiag(line: String) {
        // 连续相同行只留一条：基线重试（P0-2）每 2.5s 一行同样的提示，
        // 不去重会把诊断区刷满、挤掉真正有用的行（次数记在 CAMERA 日志里）。
        if (diagLines.lastOrNull() == line) return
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
        val arrived = intent.usbDevice()
        DebugLog.i(
            DebugLog.TAG_CAMERA, "usb device attached",
            mapOf(
                "device" to (arrived?.deviceName ?: "-"),
                "vendorId" to (arrived?.let { CameraProbe.hex(it.vendorId) } ?: "-"),
                "isSessionDevice" to (arrived != null && arrived.deviceName == sessionDevice),
                "hasSession" to (gateway != null),
                "connecting" to connecting
            )
        )
        if (gateway != null || connecting) return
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
        val gone = intent.usbDevice()
        val mine = sessionDevice
        DebugLog.w(
            DebugLog.TAG_CAMERA, "usb device detached",
            mapOf(
                "device" to (gone?.deviceName ?: "-"),
                "sessionDevice" to (mine ?: "-"),
                "isSessionDevice" to (gone != null && gone.deviceName == mine),
                "sid" to (g?.diagId ?: "-"),
                "batchRunning" to batchRunning
            )
        )
        if (g == null) return
        if (gone != null && mine != null && gone.deviceName != mine) return
        linkLost = true
        appendDiag("系统报 USB 设备拔出")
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
        // 审计 01 P0-1：0x9205 主机优先默认不写，只在设置里显式打开才写。
        val writeHostPriority = settings.cameraHostPriority
        DebugLog.i(
            DebugLog.TAG_CAMERA, "ptp connect start",
            mapOf("device" to deviceName, "writeHostPriority" to writeHostPriority)
        )
        scope.launch {
            val startedMs = System.currentTimeMillis()
            try {
                val opened = CameraSession.open(
                    context, device,
                    writeHostPriority = writeHostPriority
                ) { step ->
                    // onStep 来自 IO 线程：转回主线程再写快照
                    scope.launch { steps = steps + step }
                }
                val elapsedMs = System.currentTimeMillis() - startedMs
                when (opened) {
                    is CameraSessionResult.Failed -> {
                        connectError = opened.reason
                        DebugLog.w(
                            DebugLog.TAG_CAMERA, "ptp connect failed",
                            mapOf(
                                "device" to deviceName,
                                "reason" to opened.reason,
                                "next" to "按连接页提示处理后重新检测/重连",
                                "ms" to elapsedMs
                            )
                        )
                    }
                    is CameraSessionResult.Ok -> {
                        sessionDevice = deviceName
                        val g = RealCameraGateway(context, opened.session)
                        DebugLog.i(
                            DebugLog.TAG_CAMERA, "ptp connect ok",
                            mapOf(
                                "sid" to g.diagId,
                                "label" to g.label,
                                "remoteReady" to g.remoteReady,
                                // 能力表三位（审计 01 P0-3）：Ready 不等于可取景/可快门
                                "stateCapable" to g.stateCapable,
                                "liveCapable" to g.liveCapable,
                                "shutterCapable" to g.shutterCapable,
                                "writeHostPriority" to writeHostPriority,
                                "ms" to elapsedMs
                            )
                        )
                        adopt(g)
                    }
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                connectError = "连接异常：${t.message ?: t.javaClass.simpleName}"
                DebugLog.e(
                    DebugLog.TAG_CAMERA, "ptp connect crashed",
                    mapOf(
                        "device" to deviceName,
                        "err" to (t.message ?: t.javaClass.simpleName),
                        "next" to "重新检测；仍失败则拔插 USB 后重试",
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
            } finally {
                connecting = false
            }
        }
    }

    /** 演示模式：不接相机，画面由程序生成（只在 debug 构建露出入口）。 */
    fun connectDemo() {
        sessionDevice = null
        val g = SimCameraGateway(context)
        DebugLog.i(
            DebugLog.TAG_CAMERA, "demo connect ok",
            mapOf(
                "sid" to g.diagId, "label" to g.label, "remoteReady" to g.remoteReady,
                "stateCapable" to g.stateCapable, "liveCapable" to g.liveCapable,
                "shutterCapable" to g.shutterCapable
            )
        )
        adopt(g)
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
        retouchedThumbs.clear()
        batchProgressPct = -1
        liveFrame = null
        liveState = null
        thumbs.clear()
        clearBatchResult()
        // 上一台机身留下的状态不带过来：判过「缩略图读不出」的句柄、ML 的单槽缓存
        // （缓存键里带句柄，换机身之后句柄会重用；顺带把「本次会话禁用」的 OOM 计数复位）、
        // 以及自动出片的记账（另一台相机的句柄空间与它无关）。
        thumbFailed = emptySet()
        thumbRetryEpoch = emptyMap()
        MlFaceProvider.invalidate()
        MlMaskProvider.invalidate()
        MlLandmarkProvider.invalidate()
        tetherProcessor = null
        tetherOwner = null
        // 批次 G：换机身/新会话 = 新组，自动锚重置
        GroupBaseline.holder.resetAnchor()
        refreshAnchorLabel()
        capturedSeen = false
        shotPending = false
        liveWanted = true
        // 机身新增对象的事件可能来自 USB 事件线程：转回主线程再唤醒自动出片
        g.onObjectAdded = { scope.launch { tetherWake.send(Unit) } }
        scope.launch { loadPresets() }
        scope.launch { restorePersistedPreviews(g) }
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
            DebugLog.w(
                DebugLog.TAG_CAMERA, "custom presets load failed -> built-in only",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
            emptyList()
        }
        allPresets = Presets.ALL + custom.map { it.asPreset() }
        if (allPresets.none { it.id == presetId }) {
            // 设置里记住的预设已经不在了（自定义预设被删 / 旧版本的 id）：出片退回「原片」。
            // 留一行 —— 否则风格悄悄变了，界面上还显示着旧名字。
            val fallback = currentPreset()
            appendDiag("默认修图参数「$presetId」已不存在，出片改用「${fallback.name}」")
            DebugLog.w(
                DebugLog.TAG_CAMERA, "camera default preset missing -> fallback",
                mapOf("want" to presetId, "use" to fallback.id)
            )
        }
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
        clearBatchResult()
        DebugLog.i(
            DebugLog.TAG_CAMERA, "disconnect start",
            mapOf("sid" to g.diagId, "label" to g.label, "sim" to g.simulated)
        )
        gateway = null
        sessionDevice = null
        liveFrame = null
        liveStatus = LiveStatus.Paused
        // 批次 G：断开 = 组结束，自动锚重置（显式基准保留）
        GroupBaseline.holder.resetAnchor()
        refreshAnchorLabel()
        scope.launch {
            val startedMs = System.currentTimeMillis()
            try {
                g.close()
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "disconnect done",
                    mapOf("sid" to g.diagId, "ms" to (System.currentTimeMillis() - startedMs))
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "disconnect close failed",
                    mapOf(
                        "sid" to g.diagId,
                        "err" to (t.message ?: t.javaClass.simpleName),
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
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
        DebugLog.i(
            DebugLog.TAG_CAMERA, "camera shutdown start",
            mapOf("sid" to g.diagId, "label" to g.label, "real" to (!g.simulated))
        )
        Thread {
            val startedMs = System.currentTimeMillis()
            try {
                runBlocking { g.close() }
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "camera shutdown done",
                    mapOf("sid" to g.diagId, "ms" to (System.currentTimeMillis() - startedMs))
                )
            } catch (t: Throwable) {
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "camera close on dispose failed",
                    mapOf(
                        "sid" to g.diagId,
                        "err" to (t.message ?: t.javaClass.simpleName),
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
            }
        }.apply { isDaemon = true; name = "pxcake-cam-close" }.start()
    }

    // ———————————————— 取景 ————————————————

    private fun isDead(g: CameraGateway): Boolean =
        g.isBroken || (linkLost && !g.simulated)

    /**
     * 轮询 D221（liveViewStatus）等机身进入取景状态，最多 [READY_POLLS]×[READY_POLL_MS]。
     *
     * 审计 01 P0-3：这里**只回答 D221 置位没有**，超时不直接判终局 ——
     * D221 语义/时序若与推测不同（需先拉一帧才置位、属性不在块里），
     * 调用方降级试拉帧 + 慢速重试，而不是一次超时就永久 Unavailable。
     *
     * @return true = D221 已置位；false = 超时未置位，或会话已断（已置 Failed）。
     */
    private suspend fun awaitLiveReady(g: CameraGateway): Boolean {
        var lastD221: Int? = null
        var stateNulls = 0
        repeat(READY_POLLS) {
            val state = g.state()
            if (state == null) {
                stateNulls += 1
            } else {
                lastD221 = state.liveViewStatus
                if (state.liveViewReady) {
                    liveState = state
                    DebugLog.i(
                        DebugLog.TAG_CAMERA, "live ready: D221 set",
                        mapOf("sid" to g.diagId, "d221" to (lastD221 ?: -1))
                    )
                    return true
                }
            }
            if (isDead(g)) {
                liveStatus = LiveStatus.Failed("相机连接已断开，请重新连接")
                return false
            }
            delay(READY_POLL_MS)
        }
        DebugLog.w(
            DebugLog.TAG_CAMERA, "live ready: D221 timeout, will trial-pull frames",
            mapOf(
                "sid" to g.diagId,
                "polls" to READY_POLLS,
                "lastD221" to (lastD221 ?: -1),
                "stateNulls" to stateNulls,
                "stateCapable" to g.stateCapable
            )
        )
        return false
    }

    /** 取景入口的判定结果（审计 01 P0-3）。 */
    private enum class LiveEntry { D221_READY, TRIAL_FRAME, DEAD }

    /**
     * 一轮取景入口判定：先等 D221，超时降级试拉帧（最多 [TRIAL_FRAME_TRIES] 次，
     * 拿到 JPEG 即算能取景 —— D221 没置位可能只是语义/时序与推测不同）。
     *
     * @return 入口结果；null = 本轮 D221 与试拉帧都失败，调用方慢速重试（不终局）。
     */
    private suspend fun tryEnterLive(g: CameraGateway, decoder: FrameDecoder): LiveEntry? {
        if (awaitLiveReady(g)) return LiveEntry.D221_READY
        if (isDead(g)) return LiveEntry.DEAD
        repeat(TRIAL_FRAME_TRIES) { trial ->
            val startedMs = System.currentTimeMillis()
            val jpeg = g.liveFrame()
            if (jpeg != null && jpeg.isNotEmpty()) {
                val bitmap = withContext(Dispatchers.Default) { decoder.decode(jpeg) }
                if (bitmap != null) liveFrame = bitmap
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "D221 未置位但试拉帧成功，进入取景",
                    mapOf(
                        "sid" to g.diagId,
                        "trial" to (trial + 1),
                        "bytes" to jpeg.size,
                        "decoded" to (bitmap != null),
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
                appendDiag("D221 未置位但试拉帧成功，已进入取景")
                return LiveEntry.TRIAL_FRAME
            }
            if (isDead(g)) return LiveEntry.DEAD
            delay(READY_POLL_MS)
        }
        DebugLog.w(
            DebugLog.TAG_CAMERA, "live trial frames failed",
            mapOf("sid" to g.diagId, "tries" to TRIAL_FRAME_TRIES)
        )
        return null
    }

    /** 取景循环：由界面的 `LaunchedEffect(gateway, liveWanted)` 驱动，离开组合 / 暂停即取消。 */
    suspend fun runLiveLoop(g: CameraGateway) {
        if (!liveWanted) {
            liveStatus = LiveStatus.Paused
            return
        }
        if (!g.remoteReady) {
            // 未开 PC Remote / 握手未通：本会话内不会自愈，文案给下一步即可。
            val reason = g.remoteUnavailableReason ?: "机身未开放远程取景"
            DebugLog.w(
                DebugLog.TAG_CAMERA, "live unavailable: remote not ready",
                mapOf("sid" to g.diagId, "reason" to reason)
            )
            liveStatus = LiveStatus.Unavailable(reason)
            return
        }
        if (!g.liveCapable) {
            // 审计 01 P0-3：握手通了但能力表没声明取景指令 —— 与「未开 PC Remote」
            // 是两回事，文案必须分开，否则用户会去反复开关一个已经开着的设置。
            DebugLog.w(
                DebugLog.TAG_CAMERA, "live unavailable: live view not declared in capability table",
                mapOf(
                    "sid" to g.diagId,
                    "stateCapable" to g.stateCapable,
                    "shutterCapable" to g.shutterCapable
                )
            )
            liveStatus = LiveStatus.Unavailable(
                "机身已进入 PC Remote，但能力表未声明取景指令，无法拉取景画面。" +
                    "机身快门与自动出片不受影响；如需取景请确认机身固件/模式后重新连接"
            )
            return
        }
        liveStatus = LiveStatus.Starting
        try {
            val decoder = FrameDecoder(LIVE_EDGE)
            // 入口判定 + 慢速重试（审计 01 P0-3）：D221 超时先试拉帧，
            // 仍失败置 Unavailable 后每 LIVE_RETRY_MS 重新判定，直到
            // 取消（LaunchedEffect）/ 断开 / 用户关取景 —— 不再一次超时终局。
            var entry: LiveEntry? = null
            var attempt = 0
            while (entry == null) {
                attempt += 1
                entry = tryEnterLive(g, decoder)
                if (entry == LiveEntry.DEAD) return
                if (entry == null) {
                    if (isDead(g)) {
                        liveStatus = LiveStatus.Failed("相机连接已断开，请重新连接")
                        return
                    }
                    if (!liveWanted) {
                        liveStatus = LiveStatus.Paused
                        return
                    }
                    liveStatus = LiveStatus.Unavailable(
                        "机身没有进入取景状态，正在自动重试。请确认机身停在拍摄画面" +
                            "（不是回放），且「USB 连接」为「PC Remote」"
                    )
                    DebugLog.w(
                        DebugLog.TAG_CAMERA, "live entry failed, slow retry",
                        mapOf("sid" to g.diagId, "attempt" to attempt, "retryMs" to LIVE_RETRY_MS)
                    )
                    delay(LIVE_RETRY_MS)
                    if (isDead(g)) {
                        liveStatus = LiveStatus.Failed("相机连接已断开，请重新连接")
                        return
                    }
                    if (!liveWanted) {
                        liveStatus = LiveStatus.Paused
                        return
                    }
                }
            }
            DebugLog.i(
                DebugLog.TAG_CAMERA, "live loop entered",
                mapOf("sid" to g.diagId, "entry" to (entry?.name ?: "?"), "attempts" to attempt)
            )
            var lastJpeg: ByteArray? = null
            var windowStart = System.currentTimeMillis()
            var windowFrames = 0
            // 帧周期汇总（每 LIVE_STATS_MS 一行，禁止逐帧打日志）：
            // 首帧单独一行（字节数 + 进入循环后耗时）；试拉帧已打过的不重复。
            val loopStartMs = System.currentTimeMillis()
            var firstFrameLogged = entry == LiveEntry.TRIAL_FRAME
            var statStart = loopStartMs
            var statDecoded = 0
            var statNulls = 0
            var statBytesSum = 0L
            var statBytesMin = Int.MAX_VALUE
            var statBytesMax = 0
            var statRx = 0
            var statDecodeFails = 0
            while (true) {
                val jpeg = g.liveFrame()
                if (isDead(g)) {
                    liveStatus = LiveStatus.Failed("相机连接已断开，请重新连接")
                    return
                }
                if (jpeg == null) {
                    statNulls += 1
                } else {
                    statRx += 1
                    statBytesSum += jpeg.size
                    if (jpeg.size < statBytesMin) statBytesMin = jpeg.size
                    if (jpeg.size > statBytesMax) statBytesMax = jpeg.size
                    // 机身没出新帧时会重发同一张 JPEG：不重复解码、不重绘
                    if (lastJpeg == null || !jpeg.contentEquals(lastJpeg)) {
                        lastJpeg = jpeg
                        val bitmap = withContext(Dispatchers.Default) { decoder.decode(jpeg) }
                        if (bitmap != null) {
                            liveFrame = bitmap
                            windowFrames += 1
                            statDecoded += 1
                            if (!firstFrameLogged) {
                                firstFrameLogged = true
                                DebugLog.i(
                                    DebugLog.TAG_CAMERA, "live first frame",
                                    mapOf(
                                        "sid" to g.diagId,
                                        "bytes" to jpeg.size,
                                        "ms" to (System.currentTimeMillis() - loopStartMs)
                                    )
                                )
                            }
                        } else {
                            statDecodeFails += 1
                        }
                    }
                }
                val now = System.currentTimeMillis()
                if (now - windowStart >= 1000) {
                    liveStatus = LiveStatus.Running(windowFrames * 1000f / (now - windowStart))
                    windowFrames = 0
                    windowStart = now
                }
                if (now - statStart >= LIVE_STATS_MS) {
                    val elapsed = now - statStart
                    DebugLog.i(
                        DebugLog.TAG_CAMERA, "live frame stats",
                        mapOf(
                            "sid" to g.diagId,
                            "fps" to (statDecoded * 1000f / elapsed),
                            "frames" to statDecoded,
                            "rx" to statRx,
                            "nullFrames" to statNulls,
                            "jpegAvg" to (if (statRx > 0) statBytesSum / statRx else 0L),
                            "jpegMin" to (if (statRx > 0) statBytesMin else 0),
                            "jpegMax" to statBytesMax,
                            "decodeFails" to statDecodeFails,
                            "windowMs" to elapsed
                        )
                    )
                    statStart = now
                    statDecoded = 0
                    statNulls = 0
                    statBytesSum = 0L
                    statBytesMin = Int.MAX_VALUE
                    statBytesMax = 0
                    statRx = 0
                    statDecodeFails = 0
                }
                delay(FRAME_GAP_MS)
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "live loop failed",
                mapOf("sid" to g.diagId, "err" to (t.message ?: t.javaClass.simpleName))
            )
            liveStatus = LiveStatus.Failed("取景中断：${t.message ?: t.javaClass.simpleName}")
        }
    }

    /** 状态循环：电量 / 曝光读数 + 「刚拍的片子」预览。取景暂停时它照常跑。 */
    suspend fun runStatusLoop(g: CameraGateway) {
        // 审计 01 P0-3：按能力表判，不按 remoteReady 判 —— 握手通了但
        // 属性块（0x9209）未声明时，轮询只会每 400ms 白发一条被拒的指令。
        if (!g.stateCapable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "status loop skipped: state not declared in capability table",
                mapOf("sid" to g.diagId, "remoteReady" to g.remoteReady)
            )
            return
        }
        try {
            // 只记变化：D221 / capturedImageReady 是真机时序判定的关键证据，
            // 400ms 一行全量状态只会把日志刷爆。
            var prevD221: Int? = null
            var prevCapturedReady: Boolean? = null
            var verboseTick = 0
            while (true) {
                val state = g.state()
                if (state != null) {
                    liveState = state
                    // v0.9.8 详细日志：每约 4 秒（10 次轮询）一行完整状态快照 ——
                    // 电量 / 曝光 / 对焦 / 对象计数；常规日志仍只记变化，不刷屏。
                    verboseTick += 1
                    if (verboseTick % 10 == 0) {
                        DebugLog.v(
                            DebugLog.TAG_CAMERA, "sony state tick",
                            mapOf(
                                "sid" to g.diagId,
                                "battery" to (state.batteryPercent ?: -1),
                                "exposure" to (state.exposureLabel() ?: "-"),
                                "d221" to (state.liveViewStatus ?: -1),
                                "focus" to (state.focusFound ?: -1),
                                "objectInMemory" to (state.objectInMemory ?: -1),
                                "records" to state.recordCount
                            )
                        )
                    }
                    if (state.liveViewStatus != prevD221) {
                        DebugLog.i(
                            DebugLog.TAG_CAMERA, "D221 changed",
                            mapOf(
                                "sid" to g.diagId,
                                "from" to (prevD221 ?: -1),
                                "to" to (state.liveViewStatus ?: -1)
                            )
                        )
                        prevD221 = state.liveViewStatus
                    }
                    val ready = state.capturedImageReady
                    if (ready != prevCapturedReady) {
                        DebugLog.i(
                            DebugLog.TAG_CAMERA, "capturedImageReady changed",
                            mapOf(
                                "sid" to g.diagId,
                                "from" to (prevCapturedReady?.toString() ?: "-"),
                                "to" to ready,
                                "objectInMemory" to (state.objectInMemory ?: -1)
                            )
                        )
                        prevCapturedReady = ready
                    }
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
                mapOf("sid" to g.diagId, "err" to (t.message ?: t.javaClass.simpleName))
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
        clearBatchResult()
        shutterBusy = true
        scope.launch {
            val startedMs = System.currentTimeMillis()
            try {
                lastShot = LastShot("刚拍的", "快门触发中…")
                val outcome = g.shutter()
                val elapsedMs = System.currentTimeMillis() - startedMs
                if (outcome.ok) {
                    shotPending = true
                    lastShot = lastShot?.copy(status = "已触发，等待新片…")
                    DebugLog.i(
                        DebugLog.TAG_CAMERA, "remote shutter ok",
                        mapOf(
                            "sid" to g.diagId, "sim" to g.simulated,
                            "shutterCapable" to g.shutterCapable, "ms" to elapsedMs
                        )
                    )
                } else {
                    lastShot = lastShot?.copy(status = outcome.message, ok = false)
                    notice = outcome.message
                    DebugLog.w(
                        DebugLog.TAG_CAMERA, "remote shutter failed",
                        mapOf(
                            "sid" to g.diagId, "msg" to outcome.message,
                            "shutterCapable" to g.shutterCapable, "ms" to elapsedMs
                        )
                    )
                }
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                lastShot = lastShot?.copy(status = "快门异常", ok = false)
                notice = "快门异常：${t.message ?: t.javaClass.simpleName}"
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "remote shutter crashed",
                    mapOf(
                        "sid" to g.diagId,
                        "err" to (t.message ?: t.javaClass.simpleName),
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
            } finally {
                shutterBusy = false
            }
        }
    }

    /** 自动出片循环：由界面的 `LaunchedEffect(gateway, tetherOn)` 驱动。 */
    suspend fun runTetherLoop(g: CameraGateway) {
        // 记账按网关保存、活过循环重启（见 [tetherProcessor]）：这条循环随时会被取消
        // （拨开关 / 离开相机页），每次重启都 new 一个状态机的话，上一轮交付了却没处理完的
        // 那张从此不会再被交付，开关关着时拍的也要靠重新播种才会被当成新片。
        val processor = processorFor(g)
        val resumedLoop = processor.baselineSeeded
        try {
            // 基线播种（审计 01 P0-2）：查询失败（null）绝不进轮询 ——
            // 无基线轮询会把全卡旧片当新片逐轮导出。每 TETHER_POLL_MS 重试
            // 播种，直到成功 / 断开 / 取消（LaunchedEffect 取消时 delay 抛 CE）。
            // 同一会话只播一次：重启时沿用记账，开关关着时拍的照常出片。
            var seedAttempt = 0
            while (true) {
                seedAttempt += 1
                if (processor.seedBaseline(g.objectHandles())) break
                // seedBaseline(null) 已通过 processor 的 log 打了 diag 行
                notice = "基线查询失败，自动出片暂停重试（不会把旧片当新片）"
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "tether baseline failed, retrying seed",
                    mapOf("sid" to g.diagId, "attempt" to seedAttempt, "retryMs" to TETHER_POLL_MS)
                )
                if (isDead(g)) {
                    notice = "相机连接已断开，自动出片已停止"
                    return
                }
                delay(TETHER_POLL_MS)
                if (isDead(g)) {
                    notice = "相机连接已断开，自动出片已停止"
                    return
                }
            }
            // 上一轮在途的（下载 / 渲染中途被取消）放回候选，重新出片。
            // 「已导出却没记账」的窗口不存在：记账与导出成功之间没有挂起点，不会重复导出。
            val resumed = processor.releaseInFlight()
            if (resumedLoop) {
                appendDiag(
                    if (resumed.isEmpty()) "自动出片已恢复"
                    else "自动出片已恢复：上次没处理完的 ${resumed.size} 张重新出片"
                )
            } else {
                appendDiag("自动出片已就绪：卡上已有 ${processor.knownCount} 个对象（不计入新片）")
            }
            DebugLog.i(
                DebugLog.TAG_CAMERA, if (resumedLoop) "tether loop resumed" else "tether baseline seeded",
                mapOf(
                    "sid" to g.diagId,
                    "objects" to processor.knownCount,
                    "attempts" to seedAttempt,
                    "resumed" to resumed.size
                )
            )
            var pollFails = 0
            var roundFails = 0
            while (true) {
                // 事件唤醒（ObjectAdded）或轮询节拍，二者谁先到算谁
                val wokeByEvent = withTimeoutOrNull(TETHER_POLL_MS) { tetherWake.receive() } != null
                if (isDead(g)) {
                    notice = "相机连接已断开，自动出片已停止"
                    return
                }
                try {
                    val handles = g.objectHandles()
                    if (handles == null) {
                        // 轮询查询失败（P0-2）：跳过本轮、不 collect —— 拿不到
                        // 全卡句柄时任何「新片」判定都不可信。连续失败只记
                        // 首次与每 10 次，避免日志被同一故障刷满。
                        pollFails += 1
                        if (pollFails == 1 || pollFails % 10 == 0) {
                            appendDiag("自动出片轮询查询失败（连续 $pollFails 次），跳过本轮")
                            DebugLog.w(
                                DebugLog.TAG_CAMERA, "tether poll handles failed, round skipped",
                                mapOf("sid" to g.diagId, "consecutive" to pollFails)
                            )
                        }
                        continue
                    }
                    if (pollFails > 0) {
                        DebugLog.i(
                            DebugLog.TAG_CAMERA, "tether poll handles recovered",
                            mapOf("sid" to g.diagId, "afterFails" to pollFails, "objects" to handles.size)
                        )
                        pollFails = 0
                    }
                    val fresh = processor.collectNewPhotos(handles) { h -> g.objectInfo(h) }
                    if (fresh.isNotEmpty()) {
                        DebugLog.i(
                            DebugLog.TAG_CAMERA, "tether new photos",
                            mapOf(
                                "sid" to g.diagId,
                                "trigger" to if (wokeByEvent) "event" else "poll",
                                "fresh" to fresh.size,
                                "objects" to handles.size
                            )
                        )
                    } else if (wokeByEvent) {
                        // 事件到了却没有新片：可能是重复事件或对象还没落卡，留一行可查
                        DebugLog.i(
                            DebugLog.TAG_CAMERA, "tether wake, no new photos",
                            mapOf("sid" to g.diagId, "objects" to handles.size)
                        )
                    }
                    for (photo in fresh) {
                        processNewPhoto(g, processor, photo)
                        if (isDead(g)) return
                    }
                    // v0.9.8 详细日志：每轮（事件或 2.5s 节拍）记一行「查了几个对象 / 有没有新片」，
                    // 真机上「拍了没反应」时能分清是没轮询、轮询失败、还是没新片。
                    DebugLog.v(
                        DebugLog.TAG_CAMERA, "tether round",
                        mapOf(
                            "sid" to g.diagId,
                            "trigger" to if (wokeByEvent) "event" else "poll",
                            "objects" to handles.size,
                            "fresh" to fresh.size,
                            "known" to processor.knownCount
                        )
                    )
                    roundFails = 0
                } catch (c: CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    // 单轮异常不再结束整条循环：旧口径一个 Throwable 就让自动出片悄悄停到
                    // 下次重连 —— 用户还在拍，这边再也不出片，只有一行被滚走的日志。
                    roundFails += 1
                    if (roundFails == 1 || roundFails % 10 == 0) {
                        appendDiag("自动出片本轮异常：${t.message ?: t.javaClass.simpleName}（下轮继续）")
                        DebugLog.w(
                            DebugLog.TAG_CAMERA, "tether round failed, continuing",
                            mapOf(
                                "sid" to g.diagId,
                                "consecutive" to roundFails,
                                "err" to (t.message ?: t.javaClass.simpleName)
                            )
                        )
                        notice = "自动出片遇到异常，已跳过本轮（继续监听新片）"
                    }
                    delay(TETHER_POLL_MS)
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "tether loop failed",
                mapOf("sid" to g.diagId, "err" to (t.message ?: t.javaClass.simpleName))
            )
            appendDiag("自动出片异常：${t.message ?: t.javaClass.simpleName}")
        }
    }

    private suspend fun processNewPhoto(
        g: CameraGateway,
        processor: TetherProcessor,
        photo: CameraPhoto
    ) = outputMutex.withLock {
        try {
            processNewPhotoLocked(g, processor, photo)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 这一张处理途中抛了异常：交还重试（次数有上界，由 TetherProcessor 记账）——
            // 留在「在途」里它从此不会再被交付，一个坏对象也不该让整条自动出片退出。
            val err = t.message ?: t.javaClass.simpleName
            processor.releaseForRetry(photo.handle)
            val suffix =
                if (processor.failCount(photo.handle) < TetherProcessor.MAX_RETRY_PER_PHOTO) "（将自动重试）" else ""
            lastShot = lastShot?.copy(status = "出片异常：$err$suffix", ok = false)
            appendDiag("${photo.filename} → 出片异常：$err$suffix")
            // 新片照样进列表：自动出片救不回来的，用户还能手动选中补出
            photos = listOf(photo) + photos.filter { it.handle != photo.handle }
            DebugLog.w(
                DebugLog.TAG_CAMERA, "tether process crashed",
                mapOf(
                    "sid" to g.diagId, "handle" to photo.handle, "file" to photo.filename,
                    "err" to err, "failCount" to processor.failCount(photo.handle)
                )
            )
        }
    }

    private suspend fun processNewPhotoLocked(
        g: CameraGateway,
        processor: TetherProcessor,
        photo: CameraPhoto
    ) {
        val preset = currentPreset()
        val startedMs = System.currentTimeMillis()
        DebugLog.i(
            DebugLog.TAG_CAMERA, "tether process start",
            mapOf(
                "sid" to g.diagId,
                "handle" to photo.handle,
                "file" to photo.filename,
                "raw" to photo.isRaw,
                "preset" to preset.name,
                "autoRetouch" to settings.cameraAutoRetouch,
                "mode" to if (settings.tetherAutoExport) "batch-export" else "pull-only"
            )
        )
        val base = lastShot?.takeIf { it.ok == null } ?: LastShot(photo.filename, "处理中…")
        lastShot = base.copy(title = base.title.ifBlank { photo.filename }, status = "套「${preset.name}」出片中…")
        if (settings.tetherAutoExport) {
            val summary = g.batch(
                photos = listOf(photo),
                preset = preset,
                longEdge = longEdge,
                autoRetouch = settings.cameraAutoRetouch,
                options = pipelineOptions(),
                jpegQuality = settings.jpegQuality.value,
                onProgress = { p ->
                    scope.launch {
                        lastShot = lastShot?.copy(status = "出片中：${p.stage} ${photo.filename}")
                    }
                },
                isCancelled = { tetherCancelRequested.get() }
            )
            tetherCancelRequested.set(false)
            refreshAnchorLabel()
            val item = summary.items.firstOrNull()
            if (item != null && item.ok) {
                processor.markDone(photo.handle)
                exportedHandles = exportedHandles + photo.handle
                val statusSuffix = if (item.status.isNotEmpty()) " · ${item.status}" else ""
                lastShot = lastShot?.copy(status = "已导出到相册 ✓$statusSuffix", ok = true, handle = photo.handle)
                applyItemPreview(item)
                appendDiag("${photo.filename} → 已导出$statusSuffix")
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "tether process done",
                    mapOf(
                        "sid" to g.diagId, "handle" to photo.handle, "file" to photo.filename,
                        "preset" to preset.name, "ok" to true,
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
            } else {
                val reason = item?.message ?: "无结果"
                // 审计 01 P1-2：可重试失败（拉取/导出）交还句柄下一轮重拉，
                // 上限与坏对象记账在 TetherProcessor 内；确定性失败保持记账，
                // 不反复下载整张（因配对被跳过的另一格式会放回来当备胎）。
                // releaseForRetry / markFailed 自带诊断行。
                val retryable = item?.retryable == true
                if (retryable) {
                    processor.releaseForRetry(photo.handle)
                } else {
                    processor.markFailed(photo.handle)
                }
                val retrySuffix = if (retryable) "（将自动重试）" else ""
                lastShot = lastShot?.copy(status = "出片失败：$reason$retrySuffix", ok = false)
                appendDiag("${photo.filename} → 出片失败：$reason$retrySuffix")
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "tether batch failed",
                    mapOf(
                        "sid" to g.diagId, "handle" to photo.handle, "file" to photo.filename,
                        "preset" to preset.name, "reason" to reason,
                        "retryable" to retryable,
                        "failCount" to processor.failCount(photo.handle),
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
            }
        } else {
            val file = g.pull(photo)
            if (file != null) {
                processor.markDone(photo.handle)
                lastShot = lastShot?.copy(status = "已下载到缓存（设置里关闭了自动导出）", ok = true)
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "tether process done",
                    mapOf(
                        "sid" to g.diagId, "handle" to photo.handle, "file" to photo.filename,
                        "preset" to preset.name, "ok" to true, "bytes" to file.length(),
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
            } else {
                // 只下载模式的拉取失败同样交还重试（审计 01 P1-2）
                processor.releaseForRetry(photo.handle)
                lastShot = lastShot?.copy(status = "下载失败（将自动重试）", ok = false)
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "tether pull failed",
                    mapOf(
                        "sid" to g.diagId, "handle" to photo.handle, "file" to photo.filename,
                        "preset" to preset.name,
                        "reason" to "pull 返回 null（细节见 single pull 日志行）",
                        "ms" to (System.currentTimeMillis() - startedMs)
                    )
                )
            }
        }
        // 新片插到列表最前（就地插入，不为一张新片重读整张卡）
        photos = listOf(photo) + photos.filter { it.handle != photo.handle }
    }

    // ———————————————— 相册 / 选择 / 出片 ————————————————

    fun toggleSelect(handle: Int) {
        clearBatchResult()
        selectedHandles = if (handle in selectedHandles) selectedHandles - handle else selectedHandles + handle
    }

    fun toggleStar(handle: Int) {
        clearBatchResult()
        starredHandles = if (handle in starredHandles) starredHandles - handle else starredHandles + handle
    }

    fun selectAllOrNone() {
        clearBatchResult()
        selectedHandles = PhotoSelection.toggle(selectedHandles, photos.map { it.handle }.toSet())
    }

    /** 只选星标的（正好已全选星标时再点是全不选）：拍完先挑片、再一键出片。 */
    fun selectStarredOrNone() {
        clearBatchResult()
        val handles = photos.map { it.handle }
        selectedHandles = PhotoSelection.toggle(
            selectedHandles,
            PhotoSelection.pick(handles, starredHandles, inMarked = true)
        )
    }

    /** 只选还没出片的：自动出片关过一阵、或个别失败之后，补出剩下的那几张。 */
    fun selectUnexportedOrNone() {
        clearBatchResult()
        val handles = photos.map { it.handle }
        selectedHandles = PhotoSelection.toggle(
            selectedHandles,
            PhotoSelection.pick(handles, exportedHandles, inMarked = false)
        )
    }

    /**
     * 加载一张缩略图（已加载 / 已判定失败则立即返回）。
     * 失败写入可观察的 [thumbFailed]，界面显示占位+文件名而不是无限转圈；
     * 用户点占位上的「重试」走 [retryThumb] 把句柄移出失败集再拉一次。
     */
    /**
     * 批次 J：冷启动/重连后把上次落盘的修后代理图索引读回内存，胶片条直接优先显示修后图；
     * 同时恢复「已导出」账本，让跨重连后的「只选还没出片的」仍然准确。
     */
    private suspend fun restorePersistedPreviews(g: CameraGateway) {
        val tag = g.storeTag
        val records = withContext(Dispatchers.IO) { CameraPreviewStore.loadIndex(context, tag) }
        val ledger = withContext(Dispatchers.IO) { CameraBatchLedgerStore.recoverable(context, tag) }
        if (gateway !== g) return
        ledgerBatch = ledger
        if (ledger != null) {
            appendDiag("上次出片未完：${ledger.pendingHandles().size} 张可重试（出片设置 → 重试未完成）")
        }
        val exported = records.values.filter { it.exported }.map { it.handle }.toSet()
        if (exported.isNotEmpty()) exportedHandles = exportedHandles + exported
        for ((handle, rec) in records.entries.sortedBy { it.value.updatedAtMs }.takeLast(60)) {
            if (retouchedThumbs.containsKey(handle)) continue
            val bmp = CameraPreviewStore.decodeProxy(context, tag, rec)
            if (bmp != null && gateway === g) retouchedThumbs[handle] = bmp
        }
    }

    /** 胶片条优先取修后代理图。 */
    fun thumbFor(handle: Int): Bitmap? = retouchedThumbs[handle] ?: thumbs[handle]

    suspend fun ensureThumb(g: CameraGateway, handle: Int) {
        if (thumbs.containsKey(handle) || handle in thumbFailed) return
        val bitmap = thumbMutex.withLock {
            if (thumbs.containsKey(handle)) return
            val bytes = g.thumb(handle)
            if (bytes == null) {
                thumbFailed = thumbFailed + handle
                // v0.9.8：缩略图读不出 —— 详细模式留一行；常规模式不刷屏
                DebugLog.v(DebugLog.TAG_CAMERA, "thumb failed", mapOf("handle" to handle, "sid" to g.diagId))
                return
            }
            // 缩略图与取景帧共用同一条 USB 会话：让出一拍，取景先走
            delay(THUMB_YIELD_MS)
            withContext(Dispatchers.Default) { decodeJpeg(bytes, THUMB_EDGE) }
        } ?: run {
            thumbFailed = thumbFailed + handle
            return
        }
        if (thumbs.size > THUMB_CACHE_MAX) thumbs.clear()
        thumbs[handle] = bitmap
    }

    /**
     * 重试一张失败的缩略图：移出 [thumbFailed] 并自增重试代次，
     * 界面 LaunchedEffect(gateway, handle, epoch) 随即重新调 [ensureThumb]。
     * 再次失败会重新进失败集、占位回来，不会转圈等死。
     */
    fun retryThumb(handle: Int) {
        if (handle !in thumbFailed) return
        thumbFailed = thumbFailed - handle
        thumbRetryEpoch = thumbRetryEpoch + (handle to ((thumbRetryEpoch[handle] ?: 0) + 1))
        DebugLog.v(DebugLog.TAG_CAMERA, "thumb retry", mapOf("handle" to handle))
    }

    /** 把一张照片拉到本地缓存并交给编辑器。 */
    fun importToEditor(photo: CameraPhoto, onOpen: (File) -> Unit) {
        val g = gateway ?: return
        if (busy || batchRunning) return
        clearBatchResult()
        busy = true
        progressText = "正在拉取 ${photo.filename}…"
        scope.launch {
            try {
                // 与批量/系留出片互斥（审计 01 P1-4）
                val file = outputMutex.withLock { g.pull(photo) }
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
                    mapOf("sid" to g.diagId, "file" to photo.filename, "err" to (t.message ?: t.javaClass.simpleName))
                )
            } finally {
                busy = false
                progressText = null
            }
        }
    }

    /**
     * 选中照片批量出片（拉取 → 套预设 → 导出到相册）。
     *
     * 收场后**成功句柄移出选中**（不用再手动取消、也不会误重出），
     * 失败与取消未处理的**保留选中**以便直接重试；结果常驻吸底区一行
     * （[batchResultText]），下一次操作消失。
     */
    fun exportSelected() {
        val g = gateway ?: return
        val chosen = selectedPhotos
        if (chosen.isEmpty() || busy || batchRunning) return
        clearBatchResult()
        busy = true
        batchRunning = true
        batchCancel.set(false)
        scope.launch {
            try {
                // 与系留自动出片互斥（审计 01 P1-4）：自动出片进行中时排队等待，
                // 界面明说在等什么，而不是两条链路抢同一条 USB 会话。
                if (outputMutex.isLocked) progressText = "等待自动出片完成…"
                val summary = outputMutex.withLock {
                    g.batch(
                        photos = chosen,
                        preset = currentPreset(),
                        longEdge = longEdge,
                        autoRetouch = settings.cameraAutoRetouch,
                        options = pipelineOptions(),
                        // 进度从后台线程回调：转回主线程再写快照
                        jpegQuality = settings.jpegQuality.value,
                        onProgress = { p ->
                            scope.launch {
                                progressText = p.text()
                                batchProgressPct = if (p.bytesTotal > 0L) {
                                    (((p.index - 1) + p.percent / 100.0) / p.total.coerceAtLeast(1) * 100.0).toInt()
                                } else (((p.index - 1) * 100) / p.total.coerceAtLeast(1))
                            }
                        },
                        isCancelled = { batchCancel.get() }
                    )
                }
                val byName = chosen.associateBy { CameraBatch.targetName(it) }
                val okHandles = HashSet<Int>()
                for (item in summary.items) {
                    // 优先按句柄对齐（同名照片不再串账），文件名只作兜底
                    val handle = if (item.handle != 0) item.handle else byName[item.filename]?.handle
                    if (item.ok && handle != null) okHandles += handle
                    applyItemPreview(item)
                }
                batchProgressPct = -1
                exportedHandles = exportedHandles + okHandles
                // 成功移出选中；失败/取消未处理（items 之外的 chosen）不在
                // okHandles 里，自然保留选中可重试。批量期间选择被界面锁住，
                // 这里的 selectedHandles 与 chosen 同源，不会误删用户新选的。
                selectedHandles = selectedHandles - okHandles
                refreshAnchorLabel()
                // 每张的精修状态（已精修/仅调色+原因）进诊断行，不静默降级
                summary.summaryLines().forEach { appendDiag(it) }
                val failedCount = summary.items.count { !it.ok }
                // 取消在文件边界生效：chosen 里没进 items 的就是未处理
                val unprocessedCount = (chosen.size - summary.items.size).coerceAtLeast(0)
                setBatchResult(
                    batchResultLine(
                        ok = summary.okCount,
                        failed = failedCount,
                        unprocessed = unprocessedCount,
                        cancelled = summary.cancelled
                    ),
                    warn = summary.cancelled || failedCount > 0 || unprocessedCount > 0
                )
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "batch done",
                    mapOf(
                        "sid" to g.diagId,
                        "ok" to summary.okCount, "total" to summary.items.size,
                        "failed" to failedCount, "unprocessed" to unprocessedCount,
                        "keptSelected" to selectedHandles.size,
                        "cancelled" to summary.cancelled, "ms" to summary.elapsedMs
                    )
                )
                val presetName = currentPreset().name
                val batchId = "b_${System.currentTimeMillis()}_${System.nanoTime()}"
                val record = CameraBatchLedger.buildBatch(
                    batchId = batchId,
                    sessionTag = g.storeTag,
                    presetName = presetName,
                    photos = chosen,
                    results = summary.items,
                    state = if (summary.cancelled) CameraBatchLedger.STATE_CANCELLED
                    else CameraBatchLedger.STATE_COMPLETED
                )
                withContext(Dispatchers.IO) { CameraBatchLedgerStore.append(context, record) }
                ledgerBatch = record
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "batch ledger saved",
                    mapOf(
                        "sid" to g.diagId, "batchId" to batchId,
                        "state" to record.state, "pending" to record.pendingHandles().size
                    )
                )
            } catch (c: CancellationException) {
                throw c
            } catch (t: Throwable) {
                // 异常中断时哪几张已成功无从对齐：选中全部保留，用户可整批重试
                setBatchResult(
                    "批量异常中断：${t.message ?: t.javaClass.simpleName}（已保留选中，可重试）",
                    warn = true
                )
                val record = CameraBatchLedger.buildBatch(
                    batchId = "b_${System.currentTimeMillis()}_${System.nanoTime()}",
                    sessionTag = g.storeTag,
                    presetName = currentPreset().name,
                    photos = chosen,
                    results = emptyList(),
                    state = CameraBatchLedger.STATE_INTERRUPTED
                )
                withContext(Dispatchers.IO) { CameraBatchLedgerStore.append(context, record) }
                ledgerBatch = record
                DebugLog.e(
                    DebugLog.TAG_CAMERA, "batch crashed",
                    mapOf("sid" to g.diagId, "err" to (t.message ?: t.javaClass.simpleName))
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

    /**
     * 恢复上次未完成的批量：按账本里的句柄从当前机身照片列表还原队列，再走同一条 [exportSelected]。
     * 机身不在列表里的句柄（已删除 / 换卡）不会凭空下载，记一行诊断说明。
     */
    fun retryPendingBatch() {
        val g = gateway ?: return
        val ledger = ledgerBatch ?: return
        if (busy || batchRunning || ledger.sessionTag != g.storeTag) return
        val pending = ledger.pendingHandles().toSet()
        val queue = photos.filter { it.handle in pending }
        val missing = pending - queue.map { it.handle }.toSet()
        if (queue.isEmpty()) {
            appendDiag("无未完成的机身照片可重试（${missing.size} 个句柄已不在机身上）")
            return
        }
        selectedHandles = queue.map { it.handle }.toSet()
        if (missing.isNotEmpty()) {
            appendDiag("重试未完成：${queue.size} 张在机上，${missing.size} 个句柄已不在机身")
        }
        clearBatchResult()
        exportSelected()
    }

    private companion object {
        /** 取景就绪等待：50 × 100ms = 5s（超时后试拉帧，仍失败慢速重试，审计 01 P0-3）。 */
        const val READY_POLLS = 50
        const val READY_POLL_MS = 100L

        /** D221 超时后的试拉帧次数（拿到 JPEG 即进取景）。 */
        const val TRIAL_FRAME_TRIES = 3

        /** 取景入口失败后的慢速重试间隔（不再终局 Unavailable）。 */
        const val LIVE_RETRY_MS = 5_000L

        /** 取景帧周期汇总日志的窗口（禁止逐帧打日志）。 */
        const val LIVE_STATS_MS = 5_000L

        /** 两帧之间的让步：机身决定出帧节奏，这里只保证循环可被及时取消。 */
        const val FRAME_GAP_MS = 12L
        const val STATUS_POLL_MS = 400L
        const val TETHER_POLL_MS = 2_500L
        const val THUMB_YIELD_MS = 30L

        /** 取景帧解码上限（屏宽 × 密度 ≈ 1100~1300px，1024 的帧不会被放大太多）。 */
        const val LIVE_EDGE = 1280
        const val SHOT_PREVIEW_EDGE = 1024
        const val THUMB_EDGE = 320
        /** LastShotCard 展示用代理图解码上限（单张，不进 60 张缩略图缓存）。 */
        const val LAST_SHOT_EDGE = 1080
        const val THUMB_CACHE_MAX = 300
        const val DIAG_KEEP = 60
    }
}

/**
 * 批量结果行文案（吸底区常驻，下一次操作消失）。
 * 成功句柄已移出选中、失败/未处理保留选中——文案把这件事说清，
 * 用户不用猜为什么还有几张选中着。纯函数，单测钉死各组合。
 */
internal fun batchResultLine(
    ok: Int,
    failed: Int,
    unprocessed: Int,
    cancelled: Boolean
): String = resultText(ok, failed, unprocessed, cancelled)

/**
 * 「拍完自动出片」行副标题：动态真实口径，不写死「导出到相册」。
 *
 * 状态来源（拼装前已核实，不编造）：
 * - [tetherOn]：[CameraController.tetherOn]，本次连接内的会话开关；
 * - [presetName]/[presetIsAutoScene]：[CameraController.currentPreset]，
 *   id="none"（原图）时分析层按场景自动选预设族，副标题如实说
 *   「按场景自动选预设」而不是套「原图」；
 * - [autoRetouch]：设置 cameraAutoRetouch（关 = 只套预设调色）；
 * - [autoExport]：设置 tetherAutoExport（关 = 系留只下载到缓存，
 *   预设与 AI 精修都不生效，文案明说暂不生效而不是假装会套）。
 */
internal fun autoExportSubtitleText(
    tetherOn: Boolean,
    presetName: String,
    presetIsAutoScene: Boolean,
    autoRetouch: Boolean,
    autoExport: Boolean
): String {
    val presetPart = if (presetIsAutoScene) "按场景自动选预设" else "套「$presetName」预设"
    val retouchPart = if (autoRetouch) "AI精修开" else "AI精修关（只调色）"
    val config = if (autoExport) {
        "$presetPart · $retouchPart · 导出到相册"
    } else {
        "只下载到缓存（设置里关了自动导出；当前$presetPart、$retouchPart，暂不生效）"
    }
    return if (tetherOn) {
        "本次连接：拍到新片$config"
    } else {
        "本次连接已关：只拍不自动出片，可在下方手动选择；打开后拍到新片$config"
    }
}
