package com.hifn.pixelcake.camera

import android.content.Context
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hifn.pixelcake.diag.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

/** 会话打开结果：成功带会话，失败带**可读原因**（真机排查就靠这一句话）。 */
sealed class CameraSessionResult {
    class Ok(val session: CameraSession) : CameraSessionResult()
    class Failed(val reason: String) : CameraSessionResult()
}

/**
 * Sony 远程扩展（SDIO 指令族）的握手结果 —— 这台机身在**当前 USB 模式 / 固件**下认不认
 * 「取景画面 + 遥控快门」这套扩展。判据是**握手时相机实际回什么**，不是按机型猜：
 * 同一台机身在 MTP 与 PC Remote 两种 USB 模式下声明的能力并不相同。
 *
 * - [Ready]：三段握手走通，机身自报了扩展能力表（取景 / 快门是否声明见 `extInfo`）；
 * - [Unavailable]：机身没声明或不认。**标准 PTP 会话仍然可用**（列图 / 拉图 / 批量照常），
 *   只是这一条会话没有取景画面，[reason] 是给用户看的下一步（通常是切 USB 模式）。
 */
sealed class SonyLink {
    class Ready(val extInfo: SonyRemote.ExtInfo) : SonyLink()
    class Unavailable(val reason: String) : SonyLink()
}

/**
 * 一次**长生命周期**的 PTP 会话：`OpenSession` →（枚举/下载若干次）→ `CloseSession`。
 *
 * 为什么要长会话：每次操作都重开一次会话意味着「授权 + 打开设备 + claimInterface + OpenSession」
 * 全部重来一遍，既慢又容易在相机端留下半开状态。相机直连面板会持有一个会话，
 * 用户浏览列表、拉单张、批量拉取都在同一会话里完成，直到点「断开」或页面销毁。
 *
 * 线程约定：所有 USB I/O 都串行化在内部 [Mutex] 上——`PtpTransport` 的 `transactionId`
 * 是可变状态，并发发命令会错位；UI 层即使误并发调用也只会排队，不会坏协议。
 * 所有阻塞操作都在 [Dispatchers.IO] 上执行，主线程只负责刷新 UI。
 */
class CameraSession private constructor(
    private val transport: PtpTransport,
    val deviceLabel: String,
    val deviceInfo: PtpDeviceInfo?,
    val openSessionCode: Int,
    // E2：OpenSession 响应里的 SessionID（旧实现解析后被丢弃）。相机自报的会话号
    // 可能与请求的 SESSION_ID_DEFAULT 不同 —— 保存它供日志诊断与将来的会话级操作。
    val sessionId: Int,
    val storageIds: List<Int>,
    val storages: List<PtpStorageInfo>,
    /** Sony 远程扩展握手结果（见 [SonyLink]）。 */
    val sony: SonyLink
) : AutoCloseable {

    private val io = Mutex()
    private val handleModes = LinkedHashMap<Int, String>()

    @Volatile
    private var closed = false

    /** 每个存储实际使用的句柄查询方式（回退信息对真机排查很重要）。 */
    val handleQueryMode: Map<Int, String> get() = handleModes.toMap()

    /** 远程扩展（取景画面 / 遥控快门）在这条会话上是否可用。 */
    val remoteReady: Boolean get() = sony is SonyLink.Ready

    /** 机身自报「支持取景」（握手能力表里同时有读属性块与遥控开关量两条指令）。 */
    val liveViewDeclared: Boolean get() = (sony as? SonyLink.Ready)?.extInfo?.liveViewCapable == true

    /** 远程扩展不可用的原因（给用户看的下一步）；可用时为 null。 */
    fun remoteUnavailableReason(): String? = (sony as? SonyLink.Unavailable)?.reason

    /**
     * 会话是否已不可用（已关闭，或 USB 流已失步）。
     * 取景循环、系留轮询据此**停手并提示重连**，而不是对着一条死会话反复失败。
     */
    val isBroken: Boolean get() = closed || transport.isDesynced

    /**
     * 订阅 USB 事件端点的事件（**在事件线程上回调**，实现方自己转线程；抛出的异常被吞掉）。
     * `code` = PTP 事件码（0x4002 / 0xC201 = 新增对象，`param` = 对象句柄）。传 null 取消订阅。
     */
    fun setEventListener(listener: ((code: Int, param: Int) -> Unit)?) {
        transport.onEvent = listener
    }

    /** 句柄查询结果 + 走的是哪条路。 */
    data class HandleQuery(val handles: List<Int>, val mode: String)

    /** 单张下载结果。 */
    data class DownloadOutcome(val ok: Boolean, val bytes: Long, val message: String)

    /** 存储摘要（报告/UI 共用）。 */
    fun storagesSummary(): String =
        storages.joinToString(" / ") { "${it.label()} · ${PtpProtocol.hex8(it.storageId)}" }

    suspend fun objectHandles(storageId: Int): HandleQuery = io.withLock { queryHandles(storageId) }

    /**
     * 设备属性读取结果（E3(b)：失败原因要能上屏，不能只落日志返回 null）。
     */
    sealed class PropValue {
        data class Ok(val value: Int) : PropValue()
        class Failed(val reason: String) : PropValue()

        val asDisplay: String
            get() = when (this) {
                is Ok -> value.toString()
                is Failed -> "不可用（$reason）"
            }
    }

    /**
     * 查询设备属性（电量 / ISO / 光圈 / 快门等）。
     *
     * E1 修复：调用方必须声明 [type]（PTP DataTypeCode），按类型解析 —— 旧实现一律把
     * 负载当 u16 读，对 UINT8 的电量和 UINT32 的快门都是错的；且旧码表 0x500D 撞码。
     * 失败（响应非 OK / 负载缺失 / 长度不足）返回 [PropValue.Failed]，原因取自响应码。
     */
    suspend fun getDeviceProp(propCode: Int, type: PtpProtocol.PtpPropDatatype): PropValue = io.withLock {
        withContext(Dispatchers.IO) {
            val r = transport.execute(PtpProtocol.OP_GET_DEVICE_PROP_VALUE, propCode)
            if (!r.ok) {
                return@withContext PropValue.Failed(r.responseName())
            }
            val data = r.data
                ?: return@withContext PropValue.Failed("无数据负载")
            type.parse(data)
                ?.let { PropValue.Ok(it) }
                ?: PropValue.Failed("负载 ${data.size}B 不足 ${type.byteSize}B（${type.name}）")
        }
    }

    /**
     * 系留仪表盘的快照：电量 / ISO / 光圈 / 快门（一次调用，不逐个查询）。
     *
     * E1：属性码与数据类型按 PTP 标准成对给出；E3(b)：每个属性失败时把原因直接
     * 放进返回的 Map（界面显示「ISO: 不可用（OperationNotSupported）」而不是悄悄缺一块）。
     */
    suspend fun tetherSnapshot(): Map<String, String> {
        val props = listOf(
            "电量" to (PtpProtocol.DP_BATTERY_LEVEL to PtpProtocol.PtpPropDatatype.U8),
            "ISO" to (PtpProtocol.DP_EXPOSURE_INDEX to PtpProtocol.PtpPropDatatype.U16),
            "光圈" to (PtpProtocol.DP_F_NUMBER to PtpProtocol.PtpPropDatatype.U16),
            "快门" to (PtpProtocol.DP_EXPOSURE_TIME to PtpProtocol.PtpPropDatatype.U32)
        )
        val out = mutableMapOf<String, String>()
        for ((name, spec) in props) {
            val (code, type) = spec
            try {
                out[name] = getDeviceProp(code, type).asDisplay
            } catch (c: kotlinx.coroutines.CancellationException) {
                throw c
            } catch (t: Throwable) {
                // 清理之外的业务异常：写日志 + 界面可见（吞 CE 是静态闸门红线）
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "tether snapshot prop failed",
                    mapOf("prop" to name, "err" to (t.message ?: t.javaClass.simpleName))
                )
                out[name] = "查询异常(${t.javaClass.simpleName})"
            }
        }
        return out
    }

    suspend fun objectInfo(handle: Int): PtpObjectInfo? = io.withLock { readObjectInfo(handle) }

    /** v0.9.1 遥控快门结果（错误码上抛给 UI 层做友好文案）。 */
    data class CaptureOutcome(val ok: Boolean, val code: Int, val name: String)

    /**
     * 标准 PTP 遥控快门：InitiateCapture（0x100E，无数据阶段）。
     * 相机需处于「PC 遥控/联机」模式；否则典型回 RC_ACCESS_DENIED / RC_DEVICE_BUSY，
     * 错误码原样返回给 UI 层（不在此翻译 —— 语境在界面）。
     *
     * USB 往返是阻塞调用，必须在 [Dispatchers.IO] 上跑（旧版直接在调用方的调度器上阻塞，
     * 从主线程调用时会卡住 UI 直到相机回应）。
     */
    suspend fun initiateCapture(): CaptureOutcome = io.withLock {
        withContext(Dispatchers.IO) { initiateCaptureUnlocked() }
    }

    private fun initiateCaptureUnlocked(): CaptureOutcome {
        val t = transport.execute(PtpProtocol.OP_INITIATE_CAPTURE, 0, 0, 0)
        return CaptureOutcome(t.ok, t.responseCode, t.responseName())
    }

    // ———————————————————————————————————————————————————————————————
    // Sony 远程扩展：取景画面 / 遥控快门 / 刚拍预览（逻辑见 [SonyRemote]）
    // ———————————————————————————————————————————————————————————————

    /**
     * 读一次 Sony 属性块（电量 / 曝光 / 取景状态 / 新片就绪）。
     * 扩展不可用、相机拒绝或传输失败 → null（**不是错误**，调用方按缺数据处理）。
     */
    suspend fun sonyState(): SonyRemote.CameraState? = io.withLock {
        withContext(Dispatchers.IO) { sonyStateUnlocked() }
    }

    private fun sonyStateUnlocked(): SonyRemote.CameraState? {
        if (sony !is SonyLink.Ready) return null
        val r = transport.transact(PtpProtocol.OP_SONY_GET_ALL_EXT_DEVICE_PROP)
        if (!r.ok || r.data == null) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "sony state failed",
                mapOf("resp" to (r.failure ?: r.responseName()), "bytes" to (r.data?.size ?: 0))
            )
            return null
        }
        return SonyRemote.parseStateBlock(r.data)
    }

    /**
     * 拉一帧取景（JPEG 字节）。
     *
     * 「这一帧没拿到」是常态而不是错误：相机还没出下一帧时回 `AccessDenied` / `DeviceBusy`，
     * 此时返回 null，调用方直接进下一轮。只有 [isBroken] 为 true 才代表会话真的坏了。
     *
     * ⚠️ 每帧前必须先 `GetObjectInfo` 刷新一次 —— Sony 的虚拟对象句柄要求如此，
     * 在 `AccessDenied` 之后只重复 `GetObject` 可能把整机 USB 传输卡死。
     */
    suspend fun liveViewFrame(): ByteArray? = io.withLock {
        withContext(Dispatchers.IO) {
            if (sony !is SonyLink.Ready) return@withContext null
            val info = transport.transact(
                PtpProtocol.OP_GET_OBJECT_INFO, intArrayOf(SonyRemote.HANDLE_LIVE_VIEW)
            )
            if (!info.ok) return@withContext null
            val frame = transport.transact(
                PtpProtocol.OP_GET_OBJECT, intArrayOf(SonyRemote.HANDLE_LIVE_VIEW)
            )
            val bytes = frame.data
            if (!frame.ok || bytes == null) return@withContext null
            val jpeg = SonyRemote.extractJpeg(bytes)
            if (jpeg == null) {
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "liveview frame has no jpeg",
                    mapOf("bytes" to bytes.size, "head" to bytes.take(8).joinToString(" ") {
                        "%02X".format(it.toInt() and 0xFF)
                    })
                )
            }
            jpeg
        }
    }

    /** 遥控快门结果（[message] 是给用户看的一句话）。 */
    data class ShutterOutcome(val ok: Boolean, val message: String)

    /**
     * 遥控快门。扩展可用时走 Sony 开关量（半按对焦 → 全按 → 等合焦 ≤1s → 松开），
     * 否则退回标准 [initiateCapture]。
     */
    suspend fun remoteCapture(): ShutterOutcome = io.withLock {
        withContext(Dispatchers.IO) {
            if (sony !is SonyLink.Ready) {
                val outcome = initiateCaptureUnlocked()
                return@withContext if (outcome.ok) {
                    ShutterOutcome(true, "快门已触发")
                } else {
                    ShutterOutcome(false, outcome.describe())
                }
            }
            sonyShutterUnlocked()
        }
    }

    private suspend fun sonyShutterUnlocked(): ShutterOutcome {
        fun press(control: Int, pressed: Boolean): PtpTransport.Transaction =
            transport.transact(
                PtpProtocol.OP_SONY_CONTROL_DEVICE,
                intArrayOf(control),
                SonyRemote.buttonPayload(pressed)
            )
        val half = press(SonyRemote.CONTROL_HALF_RELEASE, true)
        if (!half.ok) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "sony shutter half-press failed",
                mapOf("resp" to (half.failure ?: half.responseName()))
            )
            return ShutterOutcome(false, half.failureText("半按快门"))
        }
        var result = ShutterOutcome(true, "快门已触发")
        try {
            delay(SHUTTER_HALF_PRESS_MS)
            val full = press(SonyRemote.CONTROL_SHUTTER_RELEASE, true)
            if (!full.ok) {
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "sony shutter full-press failed",
                    mapOf("resp" to (full.failure ?: full.responseName()))
                )
                result = ShutterOutcome(false, full.failureText("快门"))
            } else {
                // 等合焦（≤1s）：手动对焦 / 后键对焦时 D213 不会变，所以不能当硬门槛
                val deadline = System.currentTimeMillis() + FOCUS_WAIT_MS
                while (System.currentTimeMillis() < deadline) {
                    val focus = sonyStateUnlocked()?.focusFound
                    if (focus == 2 || focus == 3) break
                    delay(FOCUS_POLL_MS)
                }
            }
        } finally {
            // 无论成败都松开：卡在「按下」状态的机身不会再响应下一次快门
            press(SonyRemote.CONTROL_SHUTTER_RELEASE, false)
            press(SonyRemote.CONTROL_HALF_RELEASE, false)
        }
        return result
    }

    /**
     * 刚拍的那张的 JPEG（机身内存里的片子，用来在手机上**立刻**看到构图与表情）。
     * 没就绪 / 不支持 / 传输失败 → null。⚠️ 必须等 `D215 ≥ 0x8000` 才能读这个句柄，
     * 提前读在部分固件上会让机身崩溃 —— 这里先读属性块确认，不赌时序。
     */
    suspend fun capturedPreview(): ByteArray? = io.withLock {
        withContext(Dispatchers.IO) {
            if (sony !is SonyLink.Ready) return@withContext null
            val state = sonyStateUnlocked() ?: return@withContext null
            if (!state.capturedImageReady) return@withContext null
            val info = transport.transact(
                PtpProtocol.OP_GET_OBJECT_INFO, intArrayOf(SonyRemote.HANDLE_CAPTURED_IMAGE)
            )
            if (!info.ok) return@withContext null
            val obj = transport.transact(
                PtpProtocol.OP_GET_OBJECT, intArrayOf(SonyRemote.HANDLE_CAPTURED_IMAGE)
            )
            val bytes = obj.data ?: return@withContext null
            if (!obj.ok) return@withContext null
            val jpeg = SonyRemote.extractJpeg(bytes)
            DebugLog.i(
                DebugLog.TAG_CAMERA, "captured preview",
                mapOf("payload" to bytes.size, "jpeg" to (jpeg?.size ?: 0))
            )
            jpeg
        }
    }

    /** 卡内对象的缩略图（`GetThumb`，通常是 JPEG）。相机没给 / 不支持 → null。 */
    suspend fun thumb(handle: Int): ByteArray? = io.withLock {
        withContext(Dispatchers.IO) {
            val r = transport.transact(
                PtpProtocol.OP_GET_THUMB, intArrayOf(handle), maxDataBytes = THUMB_MAX_BYTES
            )
            val bytes = r.data
            if (!r.ok || bytes == null || bytes.isEmpty()) null else bytes
        }
    }

    /**
     * 列出相机里的照片（新 → 旧）。
     *
     * 只查**最新的** [maxItems] 个句柄：每次 `GetObjectInfo` 是一条 USB 事务，
     * 上万条对象全量遍历会慢到不可接受，而用户真正要的是「刚拍的那几张」。
     * 被截断这件事会如实写进 [CameraPhotoList.truncated]。
     */
    suspend fun listPhotos(maxItems: Int = DEFAULT_LIST_ITEMS): CameraPhotoList =
        io.withLock { listPhotosUnlocked(maxItems) }

    /** 流式下载一个对象到 [target]（不整段进堆）。失败时删除半成品文件。 */
    suspend fun download(
        handle: Int,
        target: File,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): DownloadOutcome = io.withLock { downloadUnlocked(handle, target, onProgress) }

    /**
     * 关闭会话：先礼貌地 `CloseSession`，再释放 USB 接口。
     * 需在协程里调用（会做一次 USB 往返）。
     */
    suspend fun closeGracefully() {
        if (closed) return
        io.withLock {
            withContext(Dispatchers.IO) {
                runCatching { transport.execute(PtpProtocol.OP_CLOSE_SESSION) }
            }
        }
        close()
    }

    /**
     * 直接释放底层 USB 连接（不发 `CloseSession`）。
     * 供 `DisposableEffect` 等非协程场景兜底：管道一断，相机侧会话自然结束。
     */
    override fun close() {
        if (closed) return
        closed = true
        transport.close()
        DebugLog.i(DebugLog.TAG_CAMERA, "camera session closed", mapOf("device" to deviceLabel))
    }

    // ---------------- 内部实现（调用方必须已持有 io 锁） ----------------

    private suspend fun queryHandles(storageId: Int): HandleQuery = withContext(Dispatchers.IO) {
        val all = transport.execute(
            PtpProtocol.OP_GET_OBJECT_HANDLES,
            storageId,
            0,
            PtpProtocol.HANDLE_ALL
        )
        val allHandles = if (all.ok) all.data?.let { parseObjectHandles(it) }.orEmpty() else emptyList()

        val query = if (allHandles.isNotEmpty()) {
            HandleQuery(allHandles, "associationHandle=0xFFFFFFFF（全部对象）")
        } else {
            // 空结果有两种可能：卡里确实没东西，或相机不认 0xFFFFFFFF。用根层查询区分开。
            val root = transport.execute(
                PtpProtocol.OP_GET_OBJECT_HANDLES,
                storageId,
                0,
                PtpProtocol.ASSOCIATION_ROOT
            )
            val rootHandles = if (root.ok) root.data?.let { parseObjectHandles(it) }.orEmpty() else emptyList()
            val reason = if (all.ok) "0xFFFFFFFF 返回空，已回退" else "0xFFFFFFFF → ${all.responseName()}"
            HandleQuery(rootHandles, "associationHandle=0（仅根层 / $reason）")
        }
        handleModes[storageId] = query.mode
        DebugLog.i(
            DebugLog.TAG_CAMERA, "object handles",
            mapOf(
                "storage" to PtpProtocol.hex8(storageId),
                "count" to query.handles.size,
                "mode" to query.mode
            )
        )
        query
    }

    private suspend fun readObjectInfo(handle: Int): PtpObjectInfo? = withContext(Dispatchers.IO) {
        transport.execute(PtpProtocol.OP_GET_OBJECT_INFO, handle).data?.let { parseObjectInfo(it) }
    }

    private suspend fun listPhotosUnlocked(maxItems: Int): CameraPhotoList =
        withContext(Dispatchers.IO) {
            val started = System.currentTimeMillis()
            val notices = ArrayList<String>()
            val photos = ArrayList<CameraPhoto>()
            var total = 0
            var inspected = 0
            val perStorage = maxOf(MIN_PER_STORAGE_ITEMS, maxItems / storageIds.size.coerceAtLeast(1))

            for (storageId in storageIds) {
                val query = queryHandles(storageId)
                total += query.handles.size
                if (query.handles.isEmpty()) continue

                var failed = 0
                // 句柄通常按时间递增 → 取尾部（最新）后倒序，UI 第 0 个即最新一张
                for (handle in query.handles.takeLast(perStorage).asReversed()) {
                    inspected += 1
                    val info = readObjectInfo(handle)
                    if (info == null) {
                        failed += 1
                        continue
                    }
                    if (CameraPhotoFilter.isPhoto(info)) photos.add(CameraPhoto(handle, info))
                }
                if (failed > 0) {
                    notices.add("存储 ${PtpProtocol.hex8(storageId)} 有 $failed 条对象信息读取失败（已跳过）")
                }
            }

            val elapsed = System.currentTimeMillis() - started
            DebugLog.i(
                DebugLog.TAG_CAMERA, "photo list",
                mapOf(
                    "total" to total, "inspected" to inspected,
                    "photos" to photos.size, "ms" to elapsed
                )
            )
            CameraPhotoList(
                totalHandles = total,
                inspected = inspected,
                photos = photos,
                elapsedMs = elapsed,
                notices = notices
            )
        }

    private suspend fun downloadUnlocked(
        handle: Int,
        target: File,
        onProgress: (Long, Long) -> Unit
    ): DownloadOutcome = withContext(Dispatchers.IO) {
        val dir = target.parentFile
        if (dir != null && !dir.exists() && !dir.mkdirs()) {
            return@withContext DownloadOutcome(false, 0, "无法创建缓存目录：${dir.absolutePath}")
        }

        val started = System.currentTimeMillis()
        // ⚠️ 失步的会话**不能继续用**：IN 端点上还留着未读的负载字节，下一次事务会把它们
        // 当成容器头解析。PTP 没有恢复机制，唯一正确处置是「失步即作废会话」，
        // 让用户重新连接，而不是继续一张张失败。
        if (transport.isDesynced) {
            runCatching { target.delete() }
            return@withContext DownloadOutcome(
                false, 0,
                "会话已失步（上次传输中断），请重新连接相机"
            )
        }
        val download = try {
            FileOutputStream(target).use { fos ->
                BufferedOutputStream(fos, 64 * 1024).use { out ->
                    transport.downloadObject(handle, out, onProgress)
                }
            }
        } catch (e: Exception) {
            runCatching { target.delete() }
            return@withContext DownloadOutcome(
                false, 0,
                "写入缓存失败：${e.javaClass.simpleName} ${e.message.orEmpty()}".trim()
            )
        }

        DebugLog.i(
            DebugLog.TAG_CAMERA, "get object",
            mapOf(
                "handle" to handle, "ok" to download.ok, "bytes" to download.bytes,
                "of" to download.totalBytes, "ms" to (System.currentTimeMillis() - started),
                "file" to target.name, "failure" to (download.failure ?: "-")
            )
        )

        if (!download.ok) {
            runCatching { target.delete() }
            val msg = download.failure ?: "GetObject 响应 ${download.responseName()}"
            DownloadOutcome(
                false, download.bytes,
                // 失步要给出明确指令，而不是让用户以为「再试一次就好」
                if (transport.isDesynced) "$msg —— 请重新连接相机" else msg
            )
        } else {
            DownloadOutcome(true, download.bytes, "已下载 ${download.bytes} 字节")
        }
    }

    companion object {

        /** 默认检查多少个最新句柄（每个一次 `GetObjectInfo`）。 */
        const val DEFAULT_LIST_ITEMS = 40

        private const val MIN_PER_STORAGE_ITEMS = 8

        /** 半按之后、全按之前的间隔（对焦起动需要一点时间）。 */
        private const val SHUTTER_HALF_PRESS_MS = 90L

        /** 等合焦的上限。 */
        private const val FOCUS_WAIT_MS = 1_000L
        private const val FOCUS_POLL_MS = 50L
        private const val THUMB_MAX_BYTES = 16 shl 20

        /** `GetExtDeviceInfo` 的重试次数：相机刚握手时可能先回 `DeviceBusy` 或空负载。 */
        private const val EXT_INFO_ATTEMPTS = 6

        /**
         * Sony 远程扩展的三段握手。**只在机身自己声明了 `GetExtDeviceInfo` 时才发**
         * （libgphoto2 同一判据）—— 没声明的机身对这套指令的反应不可预测，
         * 贸然发出去可能把本来能用的标准会话也拖失步。
         *
         * 每一步被拒都只是「扩展不可用」，返回 [SonyLink.Unavailable] 并带回可读原因；
         * 传输层面的失败（[PtpTransport.isDesynced]）由调用方在握手后检查。
         */
        private suspend fun sonyHandshake(
            transport: PtpTransport,
            deviceInfo: PtpDeviceInfo?,
            step: (String) -> Unit
        ): SonyLink {
            val advertised = deviceInfo?.hasOperation(PtpProtocol.OP_SONY_GET_EXT_DEVICE_INFO) == true
            if (!advertised) {
                step("Sony 扩展：机身未声明 SDIO 指令（USB 连接可能不在 PC Remote 模式）")
                return SonyLink.Unavailable(
                    "机身没有开放远程扩展。请把机身的「USB 连接」设为「PC Remote（遥控拍摄）」后重新连接"
                )
            }
            for (phase in intArrayOf(1, 2)) {
                val connect = transport.transact(PtpProtocol.OP_SONY_CONNECT, intArrayOf(phase, 0, 0))
                if (!connect.ok) return refused(step, "SDIO_Connect 阶段 $phase", connect)
            }
            var extInfo: SonyRemote.ExtInfo? = null
            var last: PtpTransport.Transaction? = null
            for (attempt in 1..EXT_INFO_ATTEMPTS) {
                val info = transport.transact(
                    PtpProtocol.OP_SONY_GET_EXT_DEVICE_INFO, intArrayOf(SonyRemote.EXT_INFO_VERSION)
                )
                last = info
                if (info.failure != null) break
                if (info.ok) {
                    extInfo = info.data?.let { SonyRemote.parseExtInfo(it) }
                    if (extInfo != null) break
                }
                delay(150)
            }
            val parsed = extInfo ?: return refused(step, "SDIO_GetExtDeviceInfo", last)
            if (parsed.version < SonyRemote.EXT_INFO_VERSION) {
                step("Sony 扩展：协议版本 ${PtpProtocol.hex4(parsed.version)} 低于要求的 ${PtpProtocol.hex4(SonyRemote.EXT_INFO_VERSION)}")
                return SonyLink.Unavailable(
                    "机身的远程扩展协议版本过低（${PtpProtocol.hex4(parsed.version)}），暂不支持取景"
                )
            }
            val third = transport.transact(PtpProtocol.OP_SONY_CONNECT, intArrayOf(3, 0, 0))
            if (!third.ok) return refused(step, "SDIO_Connect 阶段 3", third)
            step(
                "Sony 扩展握手成功：协议 ${PtpProtocol.hex4(parsed.version)}，" +
                    "指令 ${parsed.operations.size} / 事件 ${parsed.events.size} / 属性 ${parsed.properties.size}，" +
                    "取景能力 ${if (parsed.liveViewCapable) "已声明" else "未声明"}"
            )
            // 主机优先：让机身把控制权交给手机。⚠️ 0x9205 在个别机型上会把 USB OUT 管道卡死，
            // 所以**只在机身自己同时声明了这条属性与这条写指令时**才发，且被拒不影响取景。
            val canSetPriority = parsed.liveViewCapable &&
                parsed.properties.contains(SonyRemote.PROP_PRIORITY_MODE) &&
                parsed.operations.contains(PtpProtocol.OP_SONY_SET_EXT_DEVICE_PROP_VALUE)
            if (canSetPriority) {
                val priority = transport.transact(
                    PtpProtocol.OP_SONY_SET_EXT_DEVICE_PROP_VALUE,
                    intArrayOf(SonyRemote.PROP_PRIORITY_MODE),
                    SonyRemote.priorityHostPayload()
                )
                step(
                    if (priority.ok) {
                        "主机优先（0xD25A = 1）：已设置"
                    } else {
                        "主机优先（0xD25A）：机身未接受（${priority.failure ?: priority.responseName()}），不影响取景"
                    }
                )
            }
            return SonyLink.Ready(parsed)
        }

        private fun refused(
            step: (String) -> Unit,
            what: String,
            response: PtpTransport.Transaction?
        ): SonyLink {
            val detail = response?.failure?.let { "传输失败：$it" }
                ?: response?.responseName()
                ?: "无响应"
            step("Sony 扩展：$what 被拒（$detail）")
            return SonyLink.Unavailable("$what 被拒（$detail）")
        }

        /**
         * 打开会话：USB 授权 → 打开设备并声明 PTP 接口 → `OpenSession` →
         * `GetDeviceInfo` → `GetStorageIDs` / `GetStorageInfo` → Sony 远程扩展握手。
         *
         * [onStep] 会带上每一步的中文描述（含失败点），既用于 UI，也用于调试报告。
         * 每一步都同步进 CAMERA 日志；本函数只保证「会话可用」，列图 / 体检由调用方按需做。
         *
         * Sony 扩展握手排在**最后**：它只在机身声明了对应指令时才发，被拒不影响标准会话
         * （列图 / 拉图照常）；只有它把 USB 流搞失步才让整次打开失败。
         */
        suspend fun open(
            context: Context,
            device: UsbDevice,
            onStep: (String) -> Unit = {}
        ): CameraSessionResult = withContext(Dispatchers.IO) {
            fun step(message: String) {
                onStep(message)
                DebugLog.i(DebugLog.TAG_CAMERA, message)
            }

            val manager = context.getSystemService(Context.USB_SERVICE) as? UsbManager
                ?: return@withContext CameraSessionResult.Failed("UsbManager 不可用")

            if (manager.hasPermission(device)) {
                step("USB 授权：已具备（无需弹窗）")
            } else {
                step("USB 授权：已请求，请在系统弹窗点「允许」")
                if (!UsbPermission.request(context, manager, device)) {
                    return@withContext CameraSessionResult.Failed(
                        "USB 授权失败：25s 内未获授权（用户拒绝，或弹窗未出现）"
                    )
                }
                step("USB 授权：已获取")
            }

            val transport = PtpTransport.open(manager, device)
                ?: return@withContext CameraSessionResult.Failed(
                    "打开设备或声明 PTP 接口失败。常见原因：系统的 MTP / 文件管理已经占用了这台相机。" +
                        "可试试把机身「USB 连接」切到「PC Remote」后重新连接（详见 CAMERA 日志的 claim interface）"
                )
            // ⚠️ 从这里到 `Ok(...)` 之间的任何异常或协程取消，都必须释放这个已 claim 的接口 ——
            // 否则会留下一个「半开」的 UsbDeviceConnection 无人关闭（类注释里抱怨的
            // 「相机端半开状态」的另一种形态），此后相机连不上，只能拔插。
            var handedOff = false
            try {
                step("已打开设备并声明 PTP 接口")

                val open = transport.execute(PtpProtocol.OP_OPEN_SESSION, PtpProtocol.SESSION_ID_DEFAULT)
                if (!open.ok) {
                    transport.close()
                    return@withContext CameraSessionResult.Failed("OpenSession 未成功：${open.describe()}")
                }
                // E2：相机自报的 SessionID（响应参数 0）；与请求值不同也如实记录。
                val sessionId = open.responseParams.firstOrNull() ?: PtpProtocol.SESSION_ID_DEFAULT
                step("OpenSession → ${open.responseName()}，SessionID=$sessionId")

                val deviceInfo = transport.execute(PtpProtocol.OP_GET_DEVICE_INFO).data
                    ?.let { parseDeviceInfo(it) }
                if (deviceInfo != null) {
                    step("GetDeviceInfo → ${deviceInfo.headline()}")
                } else {
                    step("GetDeviceInfo 数据集解析失败（继续，不影响拉图）")
                }

                val storageIds = transport.execute(PtpProtocol.OP_GET_STORAGE_IDS).data
                    ?.let { parseStorageIds(it) }
                    .orEmpty()
                step("GetStorageIDs → ${storageIds.size} 个存储")

                val storages = ArrayList<PtpStorageInfo>()
                for (storageId in storageIds) {
                    // 存储信息拿不到不致命：跳过即可，别让整轮连接失败
                    transport.execute(PtpProtocol.OP_GET_STORAGE_INFO, storageId).data
                        ?.let { parseStorageInfo(it) }
                        ?.let { storages.add(it) }
                }
                if (storages.isNotEmpty()) {
                    step("GetStorageInfo → ${storages.joinToString(" / ") { it.label() }}")
                }

                // ⚠️ 局部函数当值传必须写 `::step`：裸名会被当成一次调用，编译不过
                val sony = sonyHandshake(transport, deviceInfo, ::step)
                if (transport.isDesynced) {
                    return@withContext CameraSessionResult.Failed(
                        "Sony 扩展握手时 USB 会话失步——请拔插相机后重试" +
                            "（${(sony as? SonyLink.Unavailable)?.reason ?: "详见 CAMERA 日志"}）"
                    )
                }

                val session = CameraSession(
                    transport = transport,
                    deviceLabel = describeDevice(device),
                    deviceInfo = deviceInfo,
                    openSessionCode = open.responseCode,
                    sessionId = sessionId,
                    storageIds = storageIds,
                    storages = storages,
                    sony = sony
                )
                handedOff = true
                CameraSessionResult.Ok(session)
            } finally {
                // 只在「所有权还没交出去」时关闭：CancellationException 也覆盖到了。
                if (!handedOff) transport.close()
            }
        }

        /** 设备描述：「厂商 型号 [VID:PID] 节点路径」，用于报告与 `CAMERA` 日志。 */
        fun describeDevice(device: UsbDevice): String =
            "${device.manufacturerName ?: "?"} ${device.productName ?: "?"} " +
                "[${CameraProbe.hex(device.vendorId)}:${CameraProbe.hex(device.productId)}] " +
                device.deviceName.orEmpty()
    }
}

/** 标准快门（InitiateCapture）被拒时的文案（v0.9.1 口径，界面原样显示）。 */
private fun CameraSession.CaptureOutcome.describe(): String = when (code) {
    PtpProtocol.RC_DEVICE_BUSY -> "相机正忙（可能在写卡），稍候再按"
    PtpProtocol.RC_ACCESS_DENIED -> "相机拒绝：请在机身上开启「PC 遥控/联机」模式后重试"
    PtpProtocol.RC_OPERATION_NOT_SUPPORTED -> "机身不支持遥控快门——请把「USB 连接」设为「PC Remote」后重连"
    PtpProtocol.RC_SESSION_NOT_OPEN -> "会话未打开：请重新连接相机"
    else -> "快门失败：$name"
}

/** Sony 开关量（ControlDevice）被拒时的文案。传输失败优先于响应码（那时会话多半已失步）。 */
private fun PtpTransport.Transaction.failureText(what: String): String =
    failure?.let { "$what：传输失败（$it）" } ?: when (responseCode) {
        PtpProtocol.RC_DEVICE_BUSY -> "$what：相机正忙（可能在写卡），稍候再按"
        PtpProtocol.RC_ACCESS_DENIED -> "$what：相机拒绝——请把机身的「USB 连接」设为「PC Remote」后重连"
        PtpProtocol.RC_OPERATION_NOT_SUPPORTED -> "$what：机身不支持遥控快门"
        PtpProtocol.RC_SESSION_NOT_OPEN -> "$what：会话未打开，请重新连接相机"
        else -> "$what 失败：${responseName()}"
    }
