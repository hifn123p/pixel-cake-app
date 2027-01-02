package com.hifn.pixelcake.camera

/**
 * Sony「Camera Remote Command」扩展协议（PTP2 over USB，SDIO 指令族）的**纯逻辑部分**。
 *
 * ## 这一层解决什么
 *
 * 标准 PTP 只能「列文件、拉文件」。要在手机上看到**取景画面**、用手机**按快门**，
 * 必须走 Sony 的扩展指令（`0x92xx`）：三段握手 → 轮询属性块 → 循环拉虚拟对象里的 JPEG 帧。
 * 操作码常量在 [PtpProtocol]，这里只放属性码、解析器与格式化 —— **零 Android 依赖**，
 * CI 的 JVM 单测能真实验证（字节布局来自 Imaging Edge 抓包，三个独立来源逐字一致：
 * Sony 官方命令参考、libgphoto2 `ptp.h`、两份 Android 实测实现）。
 *
 * ## 一次 0x9209 的属性块长什么样
 *
 * ```text
 * u64 记录条数
 * 每条记录：
 *   u16 属性码 | u16 数据类型 | u8 get/set | u8 sony | 出厂默认值 | 当前值 | u8 form | form 数据
 *   form 0x01 = 范围（3 × 类型宽度）| 0x02 = 枚举（u16 个数 + N × 宽度）| 0xFF / 0x00 = 无
 * ```
 * 例（抓包原字节）：电量 `18 D2 01 00 00 02 FF 0E 01 FF …` ⇒ 属性 0xD218、INT8、
 * 出厂默认 -1、当前值 0x0E = 14%、form = 范围（末字节 `FF` 是范围数据的第一字节）。
 *
 * ## ⚠️ 默认不要写 0x9205（SetExtDevicePropValue）（审计01 P0-1）
 *
 * 在 a6300 上，哪怕写的是文档里的属性，也可能把机身的 Bulk OUT 管道**卡死在 USB 层**
 * （`bulkTransfer` 返回 -1），之后任何事务都发不出去，只能给机身断电重启。
 * 所以本模块**只读**；唯一的例外（`0xD25A` 主机优先）**默认不写**，只有用户在设置里
 * 显式开启「连接时写主机优先」时会话层才写（且写前先落日志，卡死能定位到那一行）。
 * 先用只读链路完成真机验证，再单独打开开关验证写优先是否必需。
 */
object SonyRemote {

    // ————— DevicePropCode（Sony 扩展属性；与 libgphoto2 `PTP_DPC_SONY_*` 逐一对齐）—————
    /** UINT32：`(分子 << 16) | 分母`，单位秒。0x00010005 = 1/5 s，0x00020001 = 2 s。 */
    const val PROP_SHUTTER_SPEED = 0xD20D
    /** UINT8：2 / 3 = 合焦。手动对焦时不会变化，不能把它当硬门槛。 */
    const val PROP_FOCUS_FOUND = 0xD213
    /** 机身内存里的新对象：≥ 0x8000 表示刚拍的片子可取（0x8001 = JPEG）。 */
    const val PROP_OBJECT_IN_MEMORY = 0xD215
    /** INT8：电量百分比。 */
    const val PROP_BATTERY_LEVEL = 0xD218
    /** UINT8：非 0 = 正在录像。 */
    const val PROP_MOVIE_RECORDING = 0xD21D
    /** UINT32：ISO 字面值；0xFFFFFF = AUTO。 */
    const val PROP_EXPOSURE_INDEX = 0xD21E
    /** 取景状态：非 0 = 取景已就绪（可以开始拉 0xFFFFC002）。 */
    const val PROP_LIVE_VIEW_STATUS = 0xD221
    /** INT8：0 = 机身优先，1 = 主机（App）优先。 */
    const val PROP_PRIORITY_MODE = 0xD25A

    // 标准码（ISO 15740）
    /** UINT16：f 值 × 100。 */
    const val PROP_F_NUMBER = 0x5007
    /** INT16：EV × 1000。 */
    const val PROP_EXPOSURE_COMP = 0x5010
    /** Sony 自己的曝光补偿码（INT16，EV × 1000，与标准码同口径）；有的机身只报它。 */
    const val PROP_SONY_EXPOSURE_COMP = 0xD224

    // ————— 遥控开关量（ControlDevice 的参数；Data = u16，2 = 按下，1 = 松开）—————
    const val CONTROL_HALF_RELEASE = 0xD2C1
    const val CONTROL_SHUTTER_RELEASE = 0xD2C2

    // ————— 虚拟对象句柄（不在卡上，由机身即时生成）—————
    /** 0xFFFFC001：刚拍的那张（JPEG）。⚠️ 必须等 [PROP_OBJECT_IN_MEMORY] ≥ 0x8000 才能读。 */
    const val HANDLE_CAPTURED_IMAGE = -0x3FFF
    /** 0xFFFFC002：当前取景帧（JPEG）。每帧前都要先 `GetObjectInfo` 刷新一次。 */
    const val HANDLE_LIVE_VIEW = -0x3FFE

    /** 握手时要求的扩展协议版本（`GetExtDeviceInfo` 返回值不得低于它）。 */
    const val EXT_INFO_VERSION = 0x00C8

    const val OBJECT_IN_MEMORY_READY = 0x8000

    /**
     * 相机状态快照（一次 `0x9209` 的解析结果）。
     *
     * 所有字段都可空：取景开始前曝光三项都是 0，不同机型 / 固件报告的属性集也不一样。
     * 界面只显示**已经拿到真实值**的项，缺的留空而不是显示 0。
     */
    data class CameraState(
        val batteryPercent: Int? = null,
        val shutterSpeed: Int? = null,
        val fNumber100: Int? = null,
        val exposureIndex: Int? = null,
        val exposureCompMilliEv: Int? = null,
        val movieRecording: Boolean? = null,
        val liveViewStatus: Int? = null,
        val focusFound: Int? = null,
        val objectInMemory: Int? = null,
        /** 实际走完的记录条数（诊断用：为 0 说明属性块布局与预期不符）。 */
        val recordCount: Int = 0
    ) {
        val liveViewReady: Boolean get() = (liveViewStatus ?: 0) != 0

        val capturedImageReady: Boolean get() = (objectInMemory ?: 0) >= OBJECT_IN_MEMORY_READY

        fun shutterLabel(): String? {
            val raw = shutterSpeed ?: return null
            if (raw == 0) return null
            val numerator = (raw ushr 16) and 0xFFFF
            val denominator = raw and 0xFFFF
            if (numerator <= 0 || denominator <= 0) return null
            return when {
                denominator == 1 -> "${numerator}s"
                numerator == 1 -> "1/${denominator}s"
                else -> "$numerator/${denominator}s"
            }
        }

        fun apertureLabel(): String? {
            val v = fNumber100 ?: return null
            if (v <= 0) return null
            return "f/" + String.format(java.util.Locale.US, "%.1f", v / 100.0)
        }

        fun isoLabel(): String? {
            val v = exposureIndex ?: return null
            if (v == 0) return null
            return if ((v and 0xFFFFFF) == 0xFFFFFF) "ISO AUTO" else "ISO ${v and 0xFFFFFF}"
        }

        /**
         * 曝光补偿读数：`+0.3` / `-0.7`。0 与没读到都返回 null ——
         * 补偿大多数时候就是 0，恒显示「0.0」只是噪声。
         */
        fun exposureCompLabel(): String? {
            val v = exposureCompMilliEv ?: return null
            if (v == 0) return null
            return String.format(java.util.Locale.US, "%+.1f", v / 1000.0)
        }

        /** `1/125s · f/2.0 · ISO 400`，补偿非 0 时追加（`· -0.2`）；全空时返回 null（取景还没起来）。 */
        fun exposureLabel(): String? {
            val parts = listOfNotNull(shutterLabel(), apertureLabel(), isoLabel(), exposureCompLabel())
            return if (parts.isEmpty()) null else parts.joinToString(" · ")
        }
    }

    /** `GetExtDeviceInfo`（0x9202）的扩展能力表：握手后机身自报的厂商指令 / 事件 / 属性。 */
    data class ExtInfo(
        val version: Int,
        val operations: List<Int>,
        val events: List<Int>,
        val properties: List<Int>
    ) {
        // ——— 能力拆分（审计01 P0-3）：Ready ≠ 可取景 ≠ 可遥控快门，各入口按各自能力门控。
        // 只看声明、不看机型 —— 同一台机身在不同 USB 模式 / 固件下声明的能力都不同。

        /** 状态能力：声明了读属性块（0x9209）。电量/曝光/D221/D215 都从这里来。 */
        val stateCapable: Boolean
            get() = operations.contains(PtpProtocol.OP_SONY_GET_ALL_EXT_DEVICE_PROP)

        /**
         * 取景能力：以 [stateCapable] 为准。
         *
         * 本可再要求能力表声明 D221 属性，但「GetExtDeviceInfo 的属性表是否含 D221」
         * 未经真机验证 —— 若声明口径与推测不同，以它作硬门槛会把本来能取景的机身
         * 误判为不可用（与审计01 P0-3 的 D221 硬门槛同类风险）。D221 的**实际值**
         * 由属性块读出并落诊断日志；真机确认声明可靠后再收紧这里。
         * 注意与 [shutterCapable] 分开：没声明遥控开关量不该连累取景。
         */
        val liveCapable: Boolean
            get() = stateCapable

        /** 遥控快门能力：声明了遥控开关量（0x9207）。未声明时退回标准 InitiateCapture。 */
        val shutterCapable: Boolean
            get() = operations.contains(PtpProtocol.OP_SONY_CONTROL_DEVICE)

        /**
         * [liveCapable] 的别名（旧名保留给既有调用方）。
         * 旧口径要求「读属性块 + 遥控开关量」同时声明；新口径（审计01 P0-3）
         * 只要求读属性块 —— 快门能力单独看 [shutterCapable]。
         */
        val liveViewCapable: Boolean
            get() = liveCapable
    }

    /**
     * PTP 标量数据类型宽度（字节）：1/2 = 1，3/4 = 2，5/6 = 4，7/8 = 8，9/10 = 16；其余 = 0。
     * ⚠️ 字符串（0xFFFF）与数组类型（bit 0x4000 置位，0x4001..0x400A）**不是标量**：
     * 旧实现用 `datatype and 0x0F` 把数组当成一个元素读，导致后续属性全部错位 —— 这里返回 0，
     * 由 [parseStateBlock] 按各自长度前缀单独跳过。
     */
    fun dataSize(datatype: Int): Int {
        if (datatype == 0xFFFF || (datatype and 0x4000) != 0) return 0
        return when (datatype and 0x0F) {
            1, 2 -> 1
            3, 4 -> 2
            5, 6 -> 4
            7, 8 -> 8
            9, 10 -> 16
            else -> 0
        }
    }

    /** 读一个小端数值；PTP 的奇数类型是有符号的，按位宽做符号扩展。 */
    fun readValue(bytes: ByteArray, offset: Int, size: Int, datatype: Int): Long {
        var value = 0L
        for (k in size - 1 downTo 0) {
            value = (value shl 8) or (bytes[offset + k].toLong() and 0xFFL)
        }
        if ((datatype and 1) == 1) {
            val bits = size * 8
            if (bits < 64 && (value and (1L shl (bits - 1))) != 0L) {
                value = value or (-1L shl bits)
            }
        }
        return value
    }

    /** 跳过一个 PTP 字符串（u8 字符数 + UTF-16LE）；越界返回 null。 */
    private fun skipPtpString(payload: ByteArray, start: Int): Int? {
        if (start < 0 || start >= payload.size) return null
        val chars = payload[start].toInt() and 0xFF
        val next = start + 1 + chars * 2
        return if (next <= payload.size) next else null
    }

    /** 跳过一个 PTP 数组值（u32 元素个数 + count × elemSize）；越界/数量离谱返回 null。 */
    private fun skipPtpArray(payload: ByteArray, start: Int, elemSize: Int): Int? {
        if (start < 0 || start + 4 > payload.size) return null
        val count = PtpProtocol.readU32(payload, start).toLong() and 0xFFFFFFFFL
        val bytes = count * elemSize
        val remain = (payload.size - (start + 4)).toLong()
        if (bytes > remain) return null
        return start + 4 + bytes.toInt()
    }

    /**
     * 解析一次 `0x9209` 的 Data 负载（**不含** 12 字节容器头）。
     *
     * 逐条记录走，任何一步越界 / 类型不认识就**停在该处**，把已经读到的值带回去 ——
     * 真机上的字节不可控，宁可给出一份残缺但可读的状态（并记下走过了几条），
     * 也不要因为一条畸形记录崩掉整个取景循环。
     */
    fun parseStateBlock(payload: ByteArray): CameraState {
        if (payload.size < 12) return CameraState()
        val count = readU64(payload, 0)
        var i = 8
        var record = 0
        var battery: Int? = null
        var shutter: Int? = null
        var fnumber: Int? = null
        var iso: Int? = null
        var comp: Int? = null
        var recording: Boolean? = null
        var liveView: Int? = null
        var focus: Int? = null
        var inMemory: Int? = null

        while (record < count && i + 10 <= payload.size) {
            val code = PtpProtocol.readU16(payload, i)
            val datatype = PtpProtocol.readU16(payload, i + 2)
            i += 4
            if (datatype == 0x0000 || code == 0x0000) {
                // 填充记录：跳过后续 4 字节（get/set + sony + form 位）
                i += 4
                record += 1
                continue
            }
            i += 2 // get/set 可见性 + sony 字节
            val isString = datatype == 0xFFFF
            val isArray = (datatype and 0x4000) != 0
            var scalarValue: Long? = null
            if (isString) {
                // 字符串记录同样是「出厂默认 + 当前值」两段，每段 u8 字符数 + UTF-16LE，
                // 两段都要跳过，否则后续所有属性全部错位。
                val afterDefault = skipPtpString(payload, i) ?: break
                i = skipPtpString(payload, afterDefault) ?: break
            } else if (isArray) {
                // 数组类型 0x4001..0x400A：u32 元素个数 + 元素 × 元素宽度（默认/当前两段）。
                val elemSize = dataSize(datatype and 0x3FFF)
                if (elemSize <= 0) break
                val afterDefault = skipPtpArray(payload, i, elemSize) ?: break
                i = skipPtpArray(payload, afterDefault, elemSize) ?: break
            } else {
                val size = dataSize(datatype)
                if (size <= 0) break // 不认识的数据类型：无法安全地继续往后走
                if (i + size * 2 > payload.size) break
                i += size // 出厂默认值
                scalarValue = readValue(payload, i, size, datatype)
                i += size // 当前值
            }
            scalarValue?.let { value ->
                when (code) {
                    PROP_BATTERY_LEVEL -> if (value >= 0 && value <= 100) battery = value.toInt()
                    PROP_SHUTTER_SPEED -> shutter = value.toInt()
                    PROP_F_NUMBER -> fnumber = value.toInt()
                    PROP_EXPOSURE_INDEX -> iso = value.toInt()
                    // 标准码与 Sony 厂商码同口径；块里两个都有时以后出现的为准
                    PROP_EXPOSURE_COMP, PROP_SONY_EXPOSURE_COMP -> comp = value.toInt()
                    PROP_MOVIE_RECORDING -> recording = value != 0L
                    PROP_LIVE_VIEW_STATUS -> liveView = value.toInt()
                    PROP_FOCUS_FOUND -> focus = value.toInt()
                    PROP_OBJECT_IN_MEMORY -> inMemory = value.toInt()
                    else -> Unit
                }
            }
            if (i >= payload.size) {
                record += 1
                break
            }
            val form = payload[i].toInt() and 0xFF
            i += 1
            if (form == 0x01) {
                if (isString || isArray) break // 范围只对标量有意义，无法安全跳过
                val size = dataSize(datatype)
                if (size <= 0 || i + 3 * size > payload.size) break
                i += 3 * size // 范围：最小值、最大值、步长
            } else if (form == 0x02) {
                if (i + 2 > payload.size) break
                val elements = PtpProtocol.readU16(payload, i)
                val elemSize = when {
                    isString -> -1
                    isArray -> dataSize(datatype and 0x3FFF)
                    else -> dataSize(datatype)
                }
                if (elemSize <= 0) break
                val dataBytes = elements.toLong() * elemSize
                if (dataBytes > (payload.size - (i + 2)).toLong()) break
                i += 2 + dataBytes.toInt() // 枚举
            } else if (form != 0xFF && form != 0x00) {
                record += 1
                break
            }
            record += 1
        }
        return CameraState(
            batteryPercent = battery,
            shutterSpeed = shutter,
            fNumber100 = fnumber,
            exposureIndex = iso,
            exposureCompMilliEv = comp,
            movieRecording = recording,
            liveViewStatus = liveView,
            focusFound = focus,
            objectInMemory = inMemory,
            recordCount = record
        )
    }

    /**
     * 解析 `GetExtDeviceInfo`（0x9202）的 Data 负载：`u16 版本 + u32 数量 + N × u16 厂商码`。
     * 厂商码按高 3 位分类：`0x1xxx` 指令、`0x4xxx` 事件、`0x5xxx` 属性。
     * 负载太短或数量字段离谱时返回 null（调用方据此判定「不支持扩展协议」）。
     */
    fun parseExtInfo(payload: ByteArray): ExtInfo? {
        if (payload.size < 6) return null
        val version = PtpProtocol.readU16(payload, 0)
        val count = PtpProtocol.readU32(payload, 2)
        if (count <= 0 || count > 4096) return null
        if (payload.size < 6 + count * 2) return null
        val ops = ArrayList<Int>()
        val events = ArrayList<Int>()
        val props = ArrayList<Int>()
        for (k in 0 until count) {
            val code = PtpProtocol.readU16(payload, 6 + k * 2)
            when (code and 0x7000) {
                0x1000 -> ops.add(code)
                0x4000 -> events.add(code)
                0x5000 -> props.add(code)
                else -> Unit
            }
        }
        return ExtInfo(version, ops, events, props)
    }

    /**
     * 从 Sony 对象负载里切出 JPEG。
     *
     * 负载开头是一个 u32「建议的 JPEG 起始偏移」，其后的字节里才是 `FF D8 … FF D9`。
     * 偏移可能不准：先在建议位置之后找 SOI，找不到再从头找。结尾取**最后一个** EOI
     * （尾部可能挂着下一帧的残片）。切不出完整的 JPEG 返回 null。
     */
    fun extractJpeg(data: ByteArray): ByteArray? {
        if (data.size < 8) return null
        val suggested = PtpProtocol.readU32(data, 0)
        val inRange = suggested > 0 && suggested < data.size - 1
        // ⚠️ 不能写成一条 `a ?: if … else null ?: return null` 链：`else` 分支会把后一个
        // `?:` 吞进去，读起来是「两段回落」，实际语义不是。拆成显式的三步。
        var found = findJpegStart(data, if (inRange) suggested else 0)
        if (found == null && inRange) found = findJpegStart(data, 0)
        val start = found ?: return null
        var end = data.size
        var index = data.size - 2
        while (index >= start + 2) {
            if (data[index] == 0xFF.toByte() && data[index + 1] == 0xD9.toByte()) {
                end = index + 2
                break
            }
            index -= 1
        }
        if (end - start < 8) return null
        return data.copyOfRange(start, end)
    }

    private fun findJpegStart(data: ByteArray, from: Int): Int? {
        var i = from
        while (i < data.size - 1) {
            if (data[i] == 0xFF.toByte() && data[i + 1] == 0xD8.toByte()) return i
            i += 1
        }
        return null
    }

    /** ControlDevice 的 Data 负载：u16 小端，2 = 按下，1 = 松开。 */
    fun buttonPayload(pressed: Boolean): ByteArray = byteArrayOf(if (pressed) 2 else 1, 0)

    /** 主机优先（0xD25A = 1）的 Data 负载：INT8。 */
    fun priorityHostPayload(): ByteArray = byteArrayOf(1)

    private fun readU64(bytes: ByteArray, offset: Int): Long {
        val lo = PtpProtocol.readU32(bytes, offset).toLong() and 0xFFFFFFFFL
        val hi = PtpProtocol.readU32(bytes, offset + 4).toLong() and 0xFFFFFFFFL
        return (hi shl 32) or lo
    }
}
