package com.hifn.pixelcake.camera

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import com.hifn.pixelcake.diag.DebugLog
import java.io.OutputStream

/**
 * PTP over USB 的最小传输层：把「命令 →（可选数据）→ 响应」封装成一次 [transact]。
 *
 * 这一层是 P2 里唯一必须真机验证的部分（USB 端点/Bulk 传输无法在 CI 覆盖），
 * 因此设计原则是：**任何失败都返回带原因的结果，绝不抛异常、绝不无限等待**，
 * 并把每一步都写进 `CAMERA` 日志——真机上出了问题，日志就是唯一线索。
 *
 * ## ⚠️ 整包对齐缓冲读（v0.9.7 传输层加固）
 *
 * Android 上一次 Bulk IN 读如果**比设备发来的 USB 包短**，这个包剩余的字节会被丢掉，
 * PTP 流从此失步。旧实现的 `readContainer` 先读 12 字节包头、再读包体 —— 头读正好撞上
 * 相机发来的 512 字节整包，后面的字节全丢。两份 Sony 机型的 Android 实测实现
 * （Imaging Edge 抓包复现）都把这列为「第一个 0x9209 读失败」的根因。
 *
 * 现在的读法：**缓冲里不够就发一次「整包对齐」的读**（请求数恒为端点最大包长的整数倍，
 * 且不小于一个整包），多读的字节留在缓冲里给下一个容器用。容器从缓冲里解析，
 * 而不是「先要 12 字节再要 N 字节」。
 *
 * ## ⚠️ 读到 Response 为止（不再按操作码查表猜数据阶段）
 *
 * 旧实现靠 [PtpProtocol.hasDataPhase] 这张表决定「读不读数据容器」。标准操作尚可，
 * Sony 扩展指令（取景 / 遥控快门 / 属性块）的 Data 阶段并无定表，猜错就是把 Response
 * 当 Data 读然后卡死。现在一律**读到 Response 容器为止**，路上遇到 Data 容器就留下负载。
 *
 * ## 事务号
 *
 * ISO 15740 规定 `OpenSession` 的事务号必须是 0，其后从 1 起递增（Sony 参考实现与
 * Imaging Edge 抓包同此）。旧实现第一条事务从 1 起 —— 对严格的机身这是握手被拒的诱因之一。
 *
 * ## 事件端点
 *
 * Sony 机身在 PTP 接口上另有一个中断 IN 端点，主动上报事件（新增对象 / 属性变更）。
 * Imaging Edge 从 OpenSession 起就一直挂着读；**长期不排空可能让机身停摆**，
 * 所以这里起一个守护线程持续排空并记录。
 */
class PtpTransport private constructor(
    private val connection: UsbDeviceConnection,
    private val usbInterface: UsbInterface,
    private val endpointIn: UsbEndpoint,
    private val endpointOut: UsbEndpoint,
    private val endpointEvent: UsbEndpoint?,
    /** Bulk IN 端点的最大包长（读请求按它对齐）。 */
    val inMaxPacketSize: Int
) {

    private var transactionId = 0

    /**
     * **传输与关闭必须共用同一把锁**（`onDispose` 不能用协程 Mutex）。
     *
     * ⚠️ 以前 `close()` 直接 `connection.close()`，与在途的 `bulkTransfer` **没有任何同步**：
     * 面板离开组合时，批量下载协程可能正停在 `bulkTransfer(...)` 里 —— 而**取消协程不会
     * 中断阻塞中的 bulkTransfer**。于是内核传输继续用一个已释放的 fd ⇒ native 崩溃，
     * 或更糟：把数据传到别的设备。Java 层的 try/catch 兜不住这个。
     *
     * 整笔事务持有本锁：事务要么完整做完，要么在 `close()` 之前结束，不会被拦腰截断。
     */
    private val ioLock = Any()

    /**
     * 事件端点的读与 `close()` 共用这把锁（与 [ioLock] **分开**）：事件读不能被普通事务挡住，
     * 但关连接前必须等它这一轮读返回 —— 否则就是上面同一种「已释放 fd 上完成传输」的竞态。
     */
    private val eventLock = Any()

    @Volatile
    private var closed = false

    /**
     * 数据流是否已**失步**（stream desync）。
     *
     * PTP 没有事务层恢复机制：在数据阶段中途失败（超时/断线）时，IN 端点上还留着未读的
     * 负载字节。若继续用同一个 transport 发下一条事务，下一次读到的「容器头」其实是上一次的
     * 残留 —— `length` 随机，可能恰好凑成一个合法 Data 头，把垃圾字节当响应，
     * 甚至把上一张的残片写进下一张的文件里并**报告成功**。
     * 唯一正确的处置是「失步即作废会话」。
     */
    @Volatile
    private var desynced = false

    /** 上一次传输是否已失步（true ⇒ 这个会话必须作废并重新连接）。 */
    val isDesynced: Boolean get() = desynced

    /**
     * 事件端点最近一次上报的「新增对象」句柄（[EVENT_OBJECT_ADDED_SONY] / 标准 0x4002），
     * 取走即清；-1 = 没有。系留轮询用它即时发现新片，不必等下一个节拍。
     */
    @Volatile
    private var lastAddedHandle = -1

    fun takeLastAddedHandle(): Int {
        val h = lastAddedHandle
        lastAddedHandle = -1
        return h
    }

    /** 事件回调（在事件线程上调用，实现必须自己转线程；抛出的异常被吞掉）。 */
    @Volatile
    var onEvent: ((code: Int, param: Int) -> Unit)? = null

    @Volatile
    private var eventCount = 0

    // ——— 整包缓冲（只在 [ioLock] 内访问）———
    private var readBuf = ByteArray(READ_CHUNK_BYTES)
    private var readLen = 0
    private var readPos = 0

    private fun bulkOut(buf: ByteArray, timeoutMs: Int): Int = synchronized(ioLock) {
        if (closed) -1 else runCatching {
            connection.bulkTransfer(endpointOut, buf, 0, buf.size, timeoutMs)
        }.getOrDefault(-1)
    }

    private fun bulkIn(buf: ByteArray, offset: Int, len: Int, timeoutMs: Int): Int = synchronized(ioLock) {
        if (closed) -1 else runCatching {
            connection.bulkTransfer(endpointIn, buf, offset, len, timeoutMs)
        }.getOrDefault(-1)
    }

    /** 一次事务的结果。 */
    class Transaction(
        val operationCode: Int,
        val transactionId: Int,
        val responseCode: Int,
        val data: ByteArray?,
        val responseHeader: PtpProtocol.Header?,
        val failure: String?,
        val elapsedMs: Long,
        // E2：Response 负载里的 u32 参数（如 OpenSession 的 SessionID）。
        // 旧实现解析后丢弃，调用方拿不到 —— 对诊断与会话语义都有用。
        val responseParams: List<Int> = emptyList()
    ) {
        val ok: Boolean
            get() = failure == null && responseCode == PtpProtocol.RC_OK

        fun responseName(): String = PtpProtocol.responseName(responseCode)

        /** 人类可读的一行（报告与日志共用）。 */
        fun describe(): String {
            if (failure != null) {
                return "${PtpProtocol.operationName(operationCode)} → 传输失败：$failure"
            }
            val dataNote = data?.let { "，data=${it.size}B" } ?: "，无数据"
            val paramNote = if (responseParams.isEmpty()) "" else "，params=$responseParams"
            return "${PtpProtocol.operationName(operationCode)} → ${responseName()}$dataNote$paramNote，${elapsedMs}ms"
        }

        companion object {
            fun failure(
                operationCode: Int,
                transactionId: Int,
                message: String,
                elapsedMs: Long
            ): Transaction = Transaction(
                operationCode = operationCode,
                transactionId = transactionId,
                responseCode = -1,
                data = null,
                responseHeader = null,
                failure = message,
                elapsedMs = elapsedMs
            )
        }
    }

    /**
     * 兼容入口：标准事务（无主机→相机数据阶段）。见 [transact]。
     * @param params 命令参数（PTP 最多 5 个）
     */
    fun execute(operationCode: Int, vararg params: Int): Transaction =
        transact(operationCode, params)

    /**
     * 执行一次 PTP 事务：Command →（可选 [outData] 数据阶段）→ **读到 Response 为止**。
     *
     * 路上遇到的 Data 容器只保留**最后一个**的负载（标准操作至多一个；Sony 的属性块、
     * 取景帧各是一整个 Data 容器）。
     *
     * 失败分两类，调用方的处置不同：
     * - **传输失败**（[Transaction.failure] 非空）：USB 层面出了问题，会话多半已失步，
     *   后续任何事务都会立刻返回「会话已失步」，只能重连；
     * - **相机拒绝**（`failure == null` 且 `responseCode != OK`）：会话完好，只是这条命令
     *   没被接受（`OperationNotSupported` / `DeviceBusy` / `AccessDenied` …），
     *   调用方按码给文案，**不要**当作会话失效。
     *
     * @param maxDataBytes 内联数据集的体积上限。默认覆盖 DeviceInfo / 属性块 / 取景帧 /
     *   刚拍的 JPEG；卡内整文件的流式下载走 [downloadObject]，不受此限。
     */
    fun transact(
        operationCode: Int,
        params: IntArray = IntArray(0),
        outData: ByteArray? = null,
        maxDataBytes: Int = MAX_INLINE_BYTES
    ): Transaction {
        if (closed) return Transaction.failure(operationCode, 0, "会话已关闭", 0)
        if (desynced) return Transaction.failure(operationCode, 0, DESYNC_MESSAGE, 0)
        return synchronized(ioLock) { transactLocked(operationCode, params, outData, maxDataBytes) }
    }

    /** [transact] 的锁内实现（调用方必须已持有 [ioLock]）。 */
    private fun transactLocked(
        operationCode: Int,
        params: IntArray,
        outData: ByteArray?,
        maxDataBytes: Int
    ): Transaction {
        if (closed) return Transaction.failure(operationCode, 0, "会话已关闭", 0)
        if (desynced) return Transaction.failure(operationCode, 0, DESYNC_MESSAGE, 0)
        val started = System.currentTimeMillis()
        // ISO 15740：OpenSession 的事务号必须是 0，其后从 1 起递增。
        val txId = if (operationCode == PtpProtocol.OP_OPEN_SESSION) 0 else ++transactionId
        val command = PtpProtocol.encodeCommand(operationCode, params.toList(), txId)

        val sent = bulkOut(command, BULK_TIMEOUT_MS)
        if (sent != command.size) {
            // 命令可能只发出一部分：流已不可信，必须置失步（不能当普通失败继续用）。
            markDesync("命令发送失败（$sent/${command.size} 字节）")
            return Transaction.failure(
                operationCode, txId, "命令发送失败（$sent/${command.size} 字节）",
                System.currentTimeMillis() - started
            )
        }
        if (outData != null) {
            val packet = PtpProtocol.encodeData(operationCode, outData, txId)
            val wrote = bulkOut(packet, DATA_TIMEOUT_MS)
            if (wrote != packet.size) {
                // 命令已发出、数据阶段只到了一半：相机在等剩余字节，流已错位。
                markDesync("数据阶段发送失败（$wrote/${packet.size} 字节）")
                return Transaction.failure(
                    operationCode, txId,
                    "数据阶段发送失败（$wrote/${packet.size} 字节）——会话已失步",
                    System.currentTimeMillis() - started
                )
            }
        }

        val headerBuf = ByteArray(PtpProtocol.HEADER_SIZE)
        var data: ByteArray? = null
        var oversized: Long = -1L
        while (true) {
            if (!readExact(headerBuf, 0, headerBuf.size, BULK_TIMEOUT_MS)) {
                return Transaction.failure(
                    operationCode, txId, "响应读取失败（见上一条 CAMERA 日志）",
                    System.currentTimeMillis() - started
                )
            }
            val header = PtpProtocol.parseHeader(headerBuf)
            if (header == null) {
                markDesync("容器头非法 ${hexOf(headerBuf)}")
                return Transaction.failure(
                    operationCode, txId, "容器头非法（${hexOf(headerBuf)}）——会话已失步",
                    System.currentTimeMillis() - started
                )
            }
            val len = header.payloadLength
            if (len < 0) {
                markDesync("容器长度未知 length=${PtpProtocol.hex8(header.length)}")
                return Transaction.failure(
                    operationCode, txId,
                    "容器长度未知（length=${PtpProtocol.hex8(header.length)}）——会话已失步",
                    System.currentTimeMillis() - started
                )
            }
            if (len > maxDataBytes) {
                // 超大 Data 容器（例如比上限大的内联对象）：不能直接判失步就撒手 ——
                // IN 端点上还留着整段负载。把它读完丢弃保持流对齐，再照常读 Response，
                // 最后以「数据过大」失败返回；会话仍可用，不会因为一次超限整个报废。
                if (!drainExact(len)) {
                    return Transaction.failure(
                        operationCode, txId,
                        "数据过大（$len B）且丢弃负载失败——会话已失步",
                        System.currentTimeMillis() - started
                    )
                }
                oversized = len.toLong()
                continue
            }
            val payload = if (len == 0) ByteArray(0) else ByteArray(len)
            if (len > 0 && !readExact(payload, 0, len, DATA_TIMEOUT_MS)) {
                return Transaction.failure(
                    operationCode, txId, "数据阶段读取失败（见上一条 CAMERA 日志）",
                    System.currentTimeMillis() - started
                )
            }
            when (header.type) {
                PtpProtocol.CONTAINER_EVENT -> {
                    // 标准 PTP Event 容器的事务号是 0xFFFFFFFF / 0（不是本次 txId）：
                    // 必须在事务号校验之前分流，否则事件穿插会把正常事务误判成失步。
                    DebugLog.d(
                        DebugLog.TAG_CAMERA, "ptp event on bulk",
                        mapOf("code" to PtpProtocol.hex4(header.code))
                    )
                    continue
                }
                PtpProtocol.CONTAINER_RESPONSE -> {
                    if (header.transactionId != txId) {
                        markDesync("事务号不匹配（期望 $txId，实际 ${header.transactionId}）")
                        return Transaction.failure(
                            operationCode, txId,
                            "事务号不匹配（期望 $txId，实际 ${header.transactionId}）——会话已失步",
                            System.currentTimeMillis() - started
                        )
                    }
                    val respParams = (0 until payload.size / 4)
                        .map { PtpProtocol.readU32(payload, it * 4) }
                    logTransaction(operationCode, txId, header.code, data, started)
                    if (oversized >= 0L) {
                        return Transaction(
                            operationCode, txId, header.code, null, header,
                            "数据过大（$oversized B，上限 ${maxDataBytes}B）",
                            System.currentTimeMillis() - started, respParams
                        )
                    }
                    return Transaction(
                        operationCode, txId, header.code, data, header, null,
                        System.currentTimeMillis() - started, respParams
                    )
                }
                PtpProtocol.CONTAINER_DATA -> {
                    if (header.transactionId != txId) {
                        markDesync("事务号不匹配（期望 $txId，实际 ${header.transactionId}）")
                        return Transaction.failure(
                            operationCode, txId,
                            "事务号不匹配（期望 $txId，实际 ${header.transactionId}）——会话已失步",
                            System.currentTimeMillis() - started
                        )
                    }
                    data = payload
                }
                else -> {
                    markDesync("容器类型异常 ${PtpProtocol.containerTypeName(header.type)}")
                    return Transaction.failure(
                        operationCode, txId,
                        "容器类型异常：${PtpProtocol.containerTypeName(header.type)}——会话已失步",
                        System.currentTimeMillis() - started
                    )
                }
            }
        }
    }

    /** 读满 [length] 字节后丢弃（超大 Data 容器保流对齐用；缓冲分块复用，不整段分配）。 */
    private fun drainExact(length: Int): Boolean {
        val scratch = ByteArray(minOf(READ_CHUNK_BYTES, length.coerceAtLeast(1)))
        var remaining = length
        while (remaining > 0) {
            val n = minOf(scratch.size, remaining)
            if (!readExact(scratch, 0, n, DATA_TIMEOUT_MS)) return false
            remaining -= n
        }
        return true
    }

    /** `GetObject` 的流式下载结果。 */
    class Download(
        val ok: Boolean,
        val bytes: Long,
        val totalBytes: Long,
        val responseCode: Int,
        val failure: String?,
        val elapsedMs: Long
    ) {
        fun responseName(): String = PtpProtocol.responseName(responseCode)
    }

    /**
     * 流式下载一个对象（`GetObject`）：数据分块从 Bulk IN 读出后**直接写入** [sink]。
     *
     * 绝不能整段读进 `ByteArray`——单张 ARW 有 35–57MB，批量场景下会立刻把堆打满。
     *
     * 数据阶段的容器长度必须已知（相机已在 `ObjectInfo` 报过对象大小，USB 上总能给出）；
     * 若长度未知（0xFFFFFFFF）则直接失败——不做不可靠的猜测，让报告说清楚。
     *
     * 中断处理：写了一半就失败时返回 `ok = false`，调用方负责删除半成品文件。
     * 注意**不支持中途取消**：半途停止读取会让数据流与响应错位，该会话必须废弃。
     * 批量任务因此把「取消」放在**文件边界**上判断（见 `CameraBatch`）。
     */
    fun downloadObject(
        handle: Int,
        sink: OutputStream,
        onProgress: (Long, Long) -> Unit = { _, _ -> }
    ): Download {
        // 与 transact() 同一套入口判据：会话已关闭/失步时绝不再碰 USB。
        if (closed) return Download(false, 0L, 0L, -1, "会话已关闭", 0L)
        if (desynced) return Download(false, 0L, 0L, -1, DESYNC_MESSAGE, 0L)
        return synchronized(ioLock) { downloadLocked(handle, sink, onProgress) }
    }

    /** [downloadObject] 的锁内实现（调用方必须已持有 [ioLock]）。 */
    private fun downloadLocked(
        handle: Int,
        sink: OutputStream,
        onProgress: (Long, Long) -> Unit
    ): Download {
        if (closed) return Download(false, 0L, 0L, -1, "会话已关闭", 0L)
        if (desynced) return Download(false, 0L, 0L, -1, DESYNC_MESSAGE, 0L)
        val started = System.currentTimeMillis()
        // ⚠️ 必须走 bulkOut（ioLock 内）：这里的 bulkTransfer 若直接调 connection，
        // 就绕过了「传输与 close 串行化」——onDispose 的 close() 恰好插进这次发送时，
        // 内核会用已释放的 fd 完成传输（v0.4.7 修的正是这类竞态，这里不能留缺口）。
        val txId = ++transactionId
        val command = PtpProtocol.encodeCommand(PtpProtocol.OP_GET_OBJECT, listOf(handle), txId)
        val sent = bulkOut(command, BULK_TIMEOUT_MS)
        if (sent != command.size) {
            markDesync("GetObject 命令发送失败（$sent/${command.size} 字节）")
            return Download(
                false, 0L, 0L, -1,
                "命令发送失败（$sent/${command.size} 字节）",
                System.currentTimeMillis() - started
            )
        }

        val headerBuf = ByteArray(PtpProtocol.HEADER_SIZE)
        if (!readExact(headerBuf, 0, headerBuf.size, BULK_TIMEOUT_MS)) {
            return Download(false, 0L, 0L, -1, "读取数据头失败（见上一条 CAMERA 日志）", System.currentTimeMillis() - started)
        }
        val header = PtpProtocol.parseHeader(headerBuf)
        if (header == null) {
            markDesync("GetObject 数据头非法")
            return Download(false, 0L, 0L, -1, "数据头非法", System.currentTimeMillis() - started)
        }

        // 设备可能不发 Data、直接回错误响应（例如对象已被相机端删除）
        if (header.type == PtpProtocol.CONTAINER_RESPONSE) {
            if (header.transactionId != txId) {
                markDesync("GetObject 响应事务号不匹配（期望 $txId，实际 ${header.transactionId}）")
                return Download(
                    false, 0L, 0L, header.code, "响应事务号不匹配——会话已失步",
                    System.currentTimeMillis() - started
                )
            }
            DebugLog.d(
                DebugLog.TAG_CAMERA, "ptp get object returned response",
                mapOf("handle" to handle, "response" to PtpProtocol.responseName(header.code))
            )
            return Download(
                false, 0L, 0L, header.code,
                "GetObject 直接返回响应：${PtpProtocol.responseName(header.code)}",
                System.currentTimeMillis() - started
            )
        }
        if (header.type != PtpProtocol.CONTAINER_DATA) {
            markDesync("期望 Data，实际 ${PtpProtocol.containerTypeName(header.type)}")
            return Download(
                false, 0L, 0L, -1,
                "期望 Data，实际 ${PtpProtocol.containerTypeName(header.type)}——会话已失步",
                System.currentTimeMillis() - started
            )
        }
        if (header.transactionId != txId) {
            markDesync("GetObject 数据事务号不匹配（期望 $txId，实际 ${header.transactionId}）")
            return Download(
                false, 0L, 0L, -1, "数据事务号不匹配——会话已失步",
                System.currentTimeMillis() - started
            )
        }

        val total = header.payloadLength.toLong()
        if (total < 0L) {
            // 长度未知（0xFFFFFFFF）：不读负载，会话里留着整个 Data 容器没消费 ⇒ 只能作废。
            markDesync("对象长度未知 length=${PtpProtocol.hex8(header.length)}")
            return Download(
                false, 0L, 0L, -1,
                "对象长度未知（length=${PtpProtocol.hex8(header.length)}）——会话已失步",
                System.currentTimeMillis() - started
            )
        }
        // total == 0 是合法的空 Data 容器：跳过数据循环，直接读后面的 Response。

        // 256KiB 一段交给整包缓冲读（readExact 内部按 64KiB / 整包对齐发请求）
        val chunk = ByteArray(DOWNLOAD_CHUNK_BYTES)
        var done = 0L
        while (done < total) {
            val want = minOf(chunk.size.toLong(), total - done).toInt()
            if (!readExact(chunk, 0, want, DATA_TIMEOUT_MS)) {
                // ⚠️ 数据阶段中途失败 = **会话失步**：IN 端点上还留着未读的负载字节。
                // 不置位的话，下一次事务会把这些残留当成容器头解析（长度随机，可能恰好
                // 凑成合法头），甚至把上一张的残片写进下一张的文件并报告成功。
                markDesync("下载中断 $done/$total 字节")
                return Download(
                    false, done, total, -1,
                    "下载中断：$done/$total 字节（Bulk 读超时或设备已断开）——会话已失步，请重新连接",
                    System.currentTimeMillis() - started
                )
            }
            // ⚠️ 本层的契约是「任何失败都返回带原因的结果，绝不抛异常」：`sink.write` 在
            // 缓存目录满 / /data 满时会抛 IOException，穿出去会让上层在**失步之后**才兜住。
            if (!writeChunk(sink, chunk, want)) {
                markDesync("写入缓存失败")
                return Download(
                    false, done, total, -1,
                    "写入缓存失败（存储空间不足？）", System.currentTimeMillis() - started
                )
            }
            done += want
            onProgress(done, total)
        }
        if (!runCatching { sink.flush() }.isSuccess) {
            markDesync("写入缓存失败 flush")
            return Download(false, done, total, -1, "写入缓存失败（flush）", System.currentTimeMillis() - started)
        }

        val response = readContainer(PtpProtocol.OP_GET_OBJECT, txId)
        if (response == null) {
            // 响应阶段拿不到合法 Response = 流已不可信（readContainer 内部多数分支已 markDesync，
            // 这里补上读超时等漏标路径），调用方必须丢弃该会话。
            if (!desynced) markDesync("GetObject 响应读取失败")
            return Download(false, done, total, -1, "响应阶段读取失败", System.currentTimeMillis() - started)
        }
        val responseCode = response.code
        logTransaction(PtpProtocol.OP_GET_OBJECT, txId, responseCode, null, started)
        if (responseCode != PtpProtocol.RC_OK) {
            return Download(
                false, done, total, responseCode,
                "GetObject 响应 ${PtpProtocol.responseName(responseCode)}",
                System.currentTimeMillis() - started
            )
        }
        return Download(true, done, total, responseCode, null, System.currentTimeMillis() - started)
    }

    /** 读一个完整容器（头 + 负载），并校验事务号；只接受 Response 容器。 */
    private fun readContainer(operationCode: Int, txId: Int): PtpProtocol.Header? {
        val headerBuf = ByteArray(PtpProtocol.HEADER_SIZE)
        if (!readExact(headerBuf, 0, headerBuf.size, BULK_TIMEOUT_MS)) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "ptp read header failed",
                mapOf("op" to PtpProtocol.operationName(operationCode), "txId" to txId)
            )
            return null
        }
        val header = PtpProtocol.parseHeader(headerBuf)
        if (header == null) {
            markDesync("ptp header illegal")
            DebugLog.w(
                DebugLog.TAG_CAMERA, "ptp header illegal",
                mapOf("op" to PtpProtocol.operationName(operationCode), "raw" to hexOf(headerBuf))
            )
            return null
        }
        val payloadLength = header.payloadLength
        if (payloadLength < 0 || payloadLength > MAX_INLINE_BYTES) {
            markDesync("ptp payload length out of range")
            DebugLog.w(
                DebugLog.TAG_CAMERA, "ptp payload length out of range",
                mapOf("op" to PtpProtocol.operationName(operationCode), "length" to PtpProtocol.hex8(header.length))
            )
            return null
        }
        val payload = if (payloadLength == 0) ByteArray(0) else ByteArray(payloadLength)
        if (payloadLength > 0 && !readExact(payload, 0, payloadLength, DATA_TIMEOUT_MS)) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "ptp read payload failed",
                mapOf("op" to PtpProtocol.operationName(operationCode), "bytes" to payloadLength)
            )
            return null
        }
        if (header.type != PtpProtocol.CONTAINER_RESPONSE) {
            markDesync("期望 Response，实际 ${PtpProtocol.containerTypeName(header.type)}")
            return null
        }
        if (header.transactionId != txId) {
            markDesync("响应事务号不匹配（期望 $txId，实际 ${header.transactionId}）")
            return null
        }
        return header
    }

    /**
     * 从整包缓冲里读满 [length] 字节。
     *
     * 缓冲里有剩余就先消费；不够就发一次读请求，请求数 = `ceil(还差多少 / 最大包长) × 最大包长`
     * （且不超过 [READ_CHUNK_BYTES]）—— **永远是整包的整数倍、且不小于一个整包**，
     * 所以绝不会出现「请求比设备发来的包短」的截断。多读的字节留在缓冲里给下一个容器。
     *
     * 三种返回值：
     * - `> 0`：读到了数据，进缓冲；
     * - `== 0`：零长度包（ZLP）。容器长度恰为包长整数倍时设备用它标记传输结束，
     *   **不是错误**，继续读即可 —— 清端点 halt 反而会把紧随其后的响应丢掉；
     * - `< 0`：超时或端点错误。**同一条事务内重试读是安全的**（命令已发出，相机可能还在
     *   准备数据），前提是不发新命令；连续失败到上限才判定失步。
     */
    private fun readExact(dst: ByteArray, offset: Int, length: Int, timeoutMs: Int): Boolean {
        var done = 0
        var failures = 0
        while (done < length) {
            val available = readLen - readPos
            if (available > 0) {
                val n = minOf(available, length - done)
                System.arraycopy(readBuf, readPos, dst, offset + done, n)
                readPos += n
                done += n
                if (readPos >= readLen) {
                    readLen = 0
                    readPos = 0
                }
                continue
            }
            val request = alignUp(minOf(READ_CHUNK_BYTES, length - done))
            if (readBuf.size < request) readBuf = ByteArray(request)
            val read = bulkIn(readBuf, 0, request, timeoutMs)
            if (read > 0) {
                readLen = read
                readPos = 0
                failures = 0
                continue
            }
            failures += 1
            if (read == 0) {
                // ZLP：事务边界上的空包不是错误，允许若干次；只有**连续**超过上限才放弃。
                if (failures > MAX_EMPTY_READS) {
                    markDesync("连续 $failures 次空包")
                    return false
                }
                continue
            }
            DebugLog.w(
                DebugLog.TAG_CAMERA, "ptp bulk in failed",
                mapOf(
                    "attempt" to failures, "remaining" to (length - done),
                    "timeoutMs" to timeoutMs, "maxPacket" to inMaxPacketSize
                )
            )
            if (failures >= MAX_READ_RETRIES) {
                markDesync("Bulk 读超时或出错（$failures 次，还差 ${length - done} 字节）")
                return false
            }
        }
        return true
    }

    private fun alignUp(bytes: Int): Int {
        val packet = inMaxPacketSize
        return ((bytes + packet - 1) / packet) * packet
    }

    /** 标记会话失步：缓冲里的残留字节一并丢弃（它们已不可信）。 */
    private fun markDesync(reason: String) {
        desynced = true
        readLen = 0
        readPos = 0
        DebugLog.e(DebugLog.TAG_CAMERA, "ptp desync", mapOf("reason" to reason))
    }

    /** 写一块数据到 [sink]，失败返回 false（本层契约：绝不抛异常）。 */
    private fun writeChunk(sink: OutputStream, buf: ByteArray, len: Int): Boolean =
        runCatching { sink.write(buf, 0, len) }.isSuccess

    // ——— 事务日志的节流状态（只在 [txnLogLock] 内访问）———

    private val txnLogLock = Any()

    /** 每种操作还剩几条逐条 DEBUG 的事务。 */
    private val txnVerboseLeft = HashMap<String, Int>()

    /** 自上一行汇总以来每种操作的条数 / 最长耗时 / 失败数。 */
    private val txnStats = HashMap<String, TxnStat>()

    /** 自上一行汇总以来的事务数。 */
    private var txnSinceSummary = 0

    private class TxnStat {
        var count = 0
        var maxMs = 0L
        var fails = 0
    }

    /**
     * 事务日志。取景每秒十几帧、每帧一次事务：逐条 DEBUG 会在十几分钟里写满 2 MB 的
     * 日志环，把真正的故障行挤出去。口径：
     * - 每种操作只留前 [VERBOSE_TXN_PER_OP] 条逐条 DEBUG（握手 / 首帧的细节仍看得见）；
     * - 之后只记**失败**与**慢事务**（下载 GetObject 几十 MB 本来就要几秒，不算慢）；
     * - 每 [TXN_SUMMARY_EVERY] 条事务出一行汇总：各操作的条数 / 失败数 / 最长耗时。
     */
    private fun logTransaction(
        operationCode: Int,
        txId: Int,
        responseCode: Int,
        data: ByteArray?,
        startedAt: Long
    ) {
        val ms = System.currentTimeMillis() - startedAt
        val op = PtpProtocol.operationName(operationCode)
        val resp = PtpProtocol.responseName(responseCode)
        val ok = PtpProtocol.isOk(responseCode)
        synchronized(txnLogLock) {
            txnSinceSummary += 1
            val stat = txnStats.getOrPut(op) { TxnStat() }
            stat.count += 1
            if (ms > stat.maxMs) stat.maxMs = ms
            if (!ok) stat.fails += 1
            val left = txnVerboseLeft.getOrDefault(op, VERBOSE_TXN_PER_OP)
            txnVerboseLeft[op] = left - 1
            // 详细调试日志开启时，每种操作前几条之后的常规事务也逐条落盘
            // （取景帧的 GetObject 除外 —— 每秒十几帧，只靠汇总）；失败 / 慢事务照常 WARN。
            val verboseTxn = DebugLog.verbose && operationCode != PtpProtocol.OP_GET_OBJECT
            when {
                left > 0 -> DebugLog.d(
                    DebugLog.TAG_CAMERA, "ptp txn",
                    mapOf(
                        "op" to op,
                        "txId" to txId,
                        "resp" to resp,
                        "data" to (data?.size ?: 0),
                        "ms" to ms
                    )
                )
                !ok -> DebugLog.w(
                    DebugLog.TAG_CAMERA, "ptp txn failed",
                    mapOf("op" to op, "txId" to txId, "resp" to resp, "ms" to ms)
                )
                ms >= SLOW_TXN_MS && operationCode != PtpProtocol.OP_GET_OBJECT -> DebugLog.w(
                    DebugLog.TAG_CAMERA, "ptp txn slow",
                    mapOf("op" to op, "txId" to txId, "resp" to resp, "ms" to ms)
                )
                verboseTxn -> DebugLog.v(
                    DebugLog.TAG_CAMERA, "ptp txn",
                    mapOf(
                        "op" to op,
                        "txId" to txId,
                        "resp" to resp,
                        "data" to (data?.size ?: 0),
                        "ms" to ms
                    )
                )
            }
            if (txnSinceSummary >= TXN_SUMMARY_EVERY) {
                val slowest = txnStats.maxByOrNull { it.value.maxMs }
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "ptp txn summary",
                    mapOf(
                        "txns" to txnSinceSummary,
                        "ops" to txnStats.entries.joinToString(" ") { (name, s) ->
                            "$name=${s.count}" + if (s.fails > 0) "/fail${s.fails}" else ""
                        },
                        "slowest" to (slowest?.let { "${it.key}=${it.value.maxMs}ms" } ?: "-")
                    )
                )
                txnStats.clear()
                txnSinceSummary = 0
            }
        }
    }

    /** 事件端点排空循环（守护线程；[close] 经 [eventLock] 与它互斥）。 */
    private fun eventLoop() {
        val endpoint = endpointEvent ?: return
        // 按端点自报的最大包长分配，不能固定 64B（包长更大时会被截断或报错）。
        val buf = ByteArray(maxOf(EVENT_BUFFER_BYTES, endpoint.maxPacketSize.coerceIn(8, 4096)))
        var errorStreak = 0
        while (!closed) {
            val startedMs = System.currentTimeMillis()
            val n = synchronized(eventLock) {
                if (closed) return
                runCatching { connection.bulkTransfer(endpoint, buf, buf.size, EVENT_TIMEOUT_MS) }
                    .getOrDefault(-1)
            }
            if (n < 0) {
                val elapsed = System.currentTimeMillis() - startedMs
                // 正常超时（没事件时约等满 EVENT_TIMEOUT_MS）直接下一轮；
                // 立刻返回 -1 是端点错误（如 interrupt 端点与 bulkTransfer 不匹配的 EINVAL），
                // 旧版 `continue` 会 100% 空转烧 CPU，这里分类并退避。
                if (elapsed >= EVENT_TIMEOUT_MS / 2) {
                    errorStreak = 0
                    continue
                }
                errorStreak += 1
                if (errorStreak == 1 || errorStreak % 50 == 0) {
                    DebugLog.w(
                        DebugLog.TAG_CAMERA, "ptp event read failed",
                        mapOf(
                            "streak" to errorStreak,
                            "ms" to elapsed,
                            "ep" to endpoint.address,
                            "type" to endpoint.type,
                            "mtu" to endpoint.maxPacketSize
                        )
                    )
                }
                runCatching { Thread.sleep(if (errorStreak < 10) 20L else 100L) }
                continue
            }
            errorStreak = 0
            if (n < PtpProtocol.HEADER_SIZE) continue
            val code = PtpProtocol.readU16(buf, 6)
            val param = if (n >= PtpProtocol.HEADER_SIZE + 4) PtpProtocol.readU32(buf, 12) else 0
            eventCount += 1
            if (code == EVENT_OBJECT_ADDED || code == EVENT_OBJECT_ADDED_SONY) {
                lastAddedHandle = param
            }
            DebugLog.d(
                DebugLog.TAG_CAMERA, "ptp event",
                mapOf("code" to PtpProtocol.hex4(code), "param" to PtpProtocol.hex8(param))
            )
            onEvent?.let { callback -> runCatching { callback(code, param) } }
        }
    }

    fun close() = synchronized(ioLock) {
        if (closed) return
        closed = true
        // 等事件线程这一轮读返回再关连接：内核不能在一个已释放的 fd 上完成传输。
        synchronized(eventLock) {
            runCatching { connection.releaseInterface(usbInterface) }
            runCatching { connection.close() }
        }
        DebugLog.i(
            DebugLog.TAG_CAMERA, "ptp transport closed",
            mapOf("events" to eventCount, "desynced" to desynced)
        )
    }

    private fun hexOf(bytes: ByteArray, max: Int = 16): String =
        bytes.take(max).joinToString(" ") { "%02X".format(it.toInt() and 0xFF) }

    companion object {

        private const val BULK_TIMEOUT_MS = 5_000
        private const val DATA_TIMEOUT_MS = 10_000
        private const val EVENT_TIMEOUT_MS = 500
        private const val MAX_EMPTY_READS = 3
        /** 单次 Bulk 读的失败重试次数（超时也计入）：5s × 3 才判失步。 */
        private const val MAX_READ_RETRIES = 3
        /** 内联数据集上限：覆盖 DeviceInfo / 属性块 / 取景帧 / 刚拍的 JPEG（≤ 约 25MB）。 */
        internal const val MAX_INLINE_BYTES = 32 shl 20
        /** 每次 Bulk 读请求的上限（64KiB 是所有合法 Bulk 包长 64 / 512 / 1024 的整数倍）。 */
        private const val READ_CHUNK_BYTES = 64 * 1024
        private const val DOWNLOAD_CHUNK_BYTES = 256 * 1024
        private const val EVENT_BUFFER_BYTES = 64
        private const val DEFAULT_PACKET_SIZE = 512
        private const val DESYNC_MESSAGE = "会话已失步（上次传输中断），请重新连接相机"

        /** 每种操作保留逐条 DEBUG 的事务数（见 [logTransaction]）。 */
        private const val VERBOSE_TXN_PER_OP = 3

        /** 事务耗时超过它算「慢」；GetObject 下载不计。 */
        private const val SLOW_TXN_MS = 3_000L

        /** 每多少条事务出一行汇总日志（取景约 15 fps 时 ≈ 每 40 秒一行）。 */
        private const val TXN_SUMMARY_EVERY = 600

        /** 标准 PTP 事件：新增对象（参数 = 对象句柄）。 */
        const val EVENT_OBJECT_ADDED = 0x4002
        /** Sony 事件：新增对象（参数 = 对象句柄）。 */
        const val EVENT_OBJECT_ADDED_SONY = 0xC201

        /**
         * 打开设备并声明 PTP 接口。
         *
         * 选接口的判据从「看接口类」升级为「**同时有 Bulk IN 与 Bulk OUT 端点**」：
         * Sony 在 PC Remote 模式下接口类可能是静像（6）也可能是厂商特定（0xFF），
         * 一个机身还可能带多个接口。先在静像类里找带端点的，再退到任意类。
         *
         * @return 失败（openDevice 返回 null / 找不到批量端点 / 接口被占用）时返回 null，原因写入日志。
         */
        fun open(manager: UsbManager, device: UsbDevice): PtpTransport? {
            // 先把接口全貌写进日志：真机上机身到底暴露了什么，全靠这几行
            for (i in 0 until device.interfaceCount) {
                val itf = device.getInterface(i)
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "usb interface",
                    mapOf(
                        "id" to itf.id,
                        "class" to itf.interfaceClass,
                        "sub" to itf.interfaceSubclass,
                        "proto" to itf.interfaceProtocol,
                        "eps" to itf.endpointCount
                    )
                )
            }

            val interfaces = (0 until device.interfaceCount).map { device.getInterface(it) }
            val still = interfaces.filter { it.interfaceClass == CameraProbe.USB_CLASS_STILL_IMAGE }
            val usbInterface = still.firstOrNull { hasBulkPair(it) }
                ?: interfaces.firstOrNull { hasBulkPair(it) }
                ?: still.firstOrNull()
            if (usbInterface == null) {
                DebugLog.e(
                    DebugLog.TAG_CAMERA, "no ptp interface",
                    mapOf("ifs" to device.interfaceCount)
                )
                return null
            }

            var candidateIn: UsbEndpoint? = null
            var candidateOut: UsbEndpoint? = null
            var candidateEvent: UsbEndpoint? = null
            for (i in 0 until usbInterface.endpointCount) {
                val ep = usbInterface.getEndpoint(i)
                val isIn = ep.direction == UsbConstants.USB_DIR_IN
                if (ep.type == UsbConstants.USB_ENDPOINT_XFER_BULK) {
                    if (isIn && candidateIn == null) candidateIn = ep
                    if (!isIn && candidateOut == null) candidateOut = ep
                } else if (ep.type == UsbConstants.USB_ENDPOINT_XFER_INT && isIn && candidateEvent == null) {
                    candidateEvent = ep
                }
            }
            if (candidateIn == null && candidateOut == null) {
                DebugLog.e(
                    DebugLog.TAG_CAMERA, "no bulk endpoints at all",
                    mapOf("ifId" to usbInterface.id, "eps" to usbInterface.endpointCount)
                )
            }
            // 用 elvis 取成非空 val：不依赖对可变局部量的智能转换，语义也更直白
            val endpointIn: UsbEndpoint = candidateIn ?: run {
                DebugLog.e(DebugLog.TAG_CAMERA, "no bulk IN endpoint", mapOf("ifId" to usbInterface.id))
                return null
            }
            val endpointOut: UsbEndpoint = candidateOut ?: run {
                DebugLog.e(DebugLog.TAG_CAMERA, "no bulk OUT endpoint", mapOf("ifId" to usbInterface.id))
                return null
            }

            val connection = manager.openDevice(device)
            if (connection == null) {
                DebugLog.e(DebugLog.TAG_CAMERA, "openDevice returned null", mapOf("device" to device.deviceName))
                return null
            }

            // force=true：允许内核驱动让位（Android 上多为 no-op，但能覆盖部分 ROM）
            val claimed = runCatching { connection.claimInterface(usbInterface, true) }.getOrDefault(false)
            val packetSize = endpointIn.maxPacketSize.takeIf { it > 0 } ?: DEFAULT_PACKET_SIZE
            DebugLog.i(
                DebugLog.TAG_CAMERA, "ptp claim interface",
                mapOf(
                    "id" to usbInterface.id,
                    "class" to usbInterface.interfaceClass,
                    "ok" to claimed,
                    "epIn" to endpointIn.address,
                    "epOut" to endpointOut.address,
                    "epEvent" to (candidateEvent?.address ?: -1),
                    "mtu" to packetSize
                )
            )
            if (!claimed) {
                // 真机上最可能踩到：系统的 MTP 服务（MediaProvider / 文件管理的「USB 设备」）已占用该接口
                DebugLog.e(
                    DebugLog.TAG_CAMERA, "claim interface failed（可能被系统 MTP 服务占用）",
                    mapOf("id" to usbInterface.id)
                )
                runCatching { connection.close() }
                return null
            }

            // 清一次端点 halt（幂等）：上一轮会话异常退出可能留下 halt 状态，
            // 表现为每次 Bulk 读都立刻返回 -1，只能重插相机 —— 这里把它兜掉。
            clearHalt(connection, endpointIn)
            clearHalt(connection, endpointOut)

            val transport = PtpTransport(
                connection, usbInterface, endpointIn, endpointOut, candidateEvent, packetSize
            )
            if (candidateEvent != null) {
                Thread { transport.eventLoop() }
                    .apply { isDaemon = true; name = "pxcake-ptp-events" }.start()
            }
            return transport
        }

        private fun hasBulkPair(itf: UsbInterface): Boolean {
            var hasIn = false
            var hasOut = false
            for (i in 0 until itf.endpointCount) {
                val ep = itf.getEndpoint(i)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                if (ep.direction == UsbConstants.USB_DIR_IN) hasIn = true else hasOut = true
            }
            return hasIn && hasOut
        }

        /** `CLEAR_FEATURE(ENDPOINT_HALT)`：对未 halt 的端点是 no-op。失败只记日志。 */
        private fun clearHalt(connection: UsbDeviceConnection, endpoint: UsbEndpoint) {
            val result = runCatching {
                connection.controlTransfer(
                    /* requestType = OUT | STANDARD | RECIPIENT_ENDPOINT */ 0x02,
                    /* REQUEST_CLEAR_FEATURE */ 0x01,
                    /* FEATURE_ENDPOINT_HALT */ 0x00,
                    endpoint.address,
                    null,
                    0,
                    1_000
                )
            }.getOrDefault(-1)
            DebugLog.i(
                DebugLog.TAG_CAMERA, "ptp clear halt",
                mapOf("endpoint" to endpoint.address, "result" to result)
            )
        }
    }
}
