package com.hifn.pixelcake.camera

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

/**
 * Sony 远程扩展协议的纯逻辑（v0.9.7 取景画面）：字节布局来自 Imaging Edge 抓包，
 * 三个独立来源（Sony 官方命令参考 / libgphoto2 / Android 实测实现）逐字一致。
 *
 * 这是整条取景链路里**唯一能被 CI 真实验证的部分** —— USB 上相机怎么回管不了，
 * 但「抓包里那串字节解出来是不是那个值」必须是确定的。
 */
class SonyRemoteTest {

    /** 小端字节拼装器。 */
    private class Buf {
        private val out = ByteArrayOutputStream()
        val bytes: ByteArray get() = out.toByteArray()

        fun u8(v: Int): Buf {
            out.write(v and 0xFF)
            return this
        }

        fun u16(v: Int): Buf {
            u8(v)
            u8(v ushr 8)
            return this
        }

        fun u32(v: Int): Buf {
            u16(v)
            u16(v ushr 16)
            return this
        }

        fun u64(v: Long): Buf {
            u32((v and 0xFFFFFFFFL).toInt())
            u32((v ushr 32).toInt())
            return this
        }
    }

    /** 一条属性记录：码 | 类型 | get/set | sony | 出厂默认 | 当前值 | form | form 数据。 */
    private fun record(
        code: Int,
        datatype: Int,
        size: Int,
        factory: Int,
        current: Int,
        form: Int,
        vararg formData: Int
    ): ByteArray {
        val b = Buf()
        b.u16(code).u16(datatype).u8(0x00).u8(0x02)
        when (size) {
            1 -> {
                b.u8(factory)
                b.u8(current)
            }
            2 -> {
                b.u16(factory)
                b.u16(current)
            }
            else -> {
                b.u32(factory)
                b.u32(current)
            }
        }
        b.u8(form)
        for (x in formData) b.u8(x)
        return b.bytes
    }

    /** 一个完整的 0x9209 属性块负载：u64 记录数 + 记录。 */
    private fun block(count: Int, vararg records: ByteArray): ByteArray {
        val b = Buf()
        b.u64(count.toLong())
        for (r in records) {
            for (x in r) b.u8(x.toInt())
        }
        return b.bytes
    }

    private fun bytes(vararg values: Int): ByteArray =
        ByteArray(values.size) { values[it].toByte() }

    @Test
    fun parsesExposureBatteryAndFlags() {
        val battery = record(0xD218, 0x0001, 1, 0xFF, 0x0E, 0x01, 0x00, 0x64, 0x01)
        // 快门：UINT32，范围 form（最小 1s、最大 1/500、步长）
        val shutter = record(
            0xD20D, 0x0006, 4, 0x00010005, 0x0001007D, 0x01,
            0x01, 0x00, 0x00, 0x00, 0xF4, 0x01, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00
        )
        // 光圈：UINT16，范围 form
        val fnumber = record(0x5007, 0x0004, 2, 0x0190, 0x00C8, 0x01, 0x58, 0x02, 0xE8, 0x03, 0x08, 0x00)
        // ISO：UINT32，枚举 form（u16 个数 + 2 × u32）
        val iso = record(
            0xD21E, 0x0006, 4, 100, 400, 0x02,
            0x02, 0x00, 100, 0, 0, 0, 0x90, 0x01, 0, 0
        )
        // 曝光补偿：INT16，-200（= -0.2 EV），检验符号扩展
        val comp = record(0x5010, 0x0003, 2, 0x0000, 0xFF38, 0xFF)
        val recording = record(0xD21D, 0x0002, 1, 0x00, 0x00, 0xFF)
        val live = record(0xD221, 0x0002, 1, 0x00, 0x01, 0x00)
        val focus = record(0xD213, 0x0002, 1, 0x00, 0x02, 0xFF)
        val inMemory = record(0xD215, 0x0004, 2, 0x0000, 0x8001, 0xFF)

        val state = SonyRemote.parseStateBlock(
            block(
                9,
                battery, shutter, fnumber, iso, comp, recording, live, focus, inMemory
            )
        )

        assertEquals(14, state.batteryPercent)
        assertEquals(0x0001007D, state.shutterSpeed)
        assertEquals(200, state.fNumber100)
        assertEquals(400, state.exposureIndex)
        assertEquals(-200, state.exposureCompMilliEv)
        assertEquals(false, state.movieRecording)
        assertEquals(2, state.focusFound)
        assertEquals(0x8001, state.objectInMemory)
        assertEquals(9, state.recordCount)

        assertTrue(state.liveViewReady)
        assertTrue(state.capturedImageReady)
        assertEquals("1/125s", state.shutterLabel())
        assertEquals("f/2.0", state.apertureLabel())
        assertEquals("ISO 400", state.isoLabel())
        // 曝光补偿 -200（= -0.2 EV）非 0，接在读数末尾
        assertEquals("1/125s · f/2.0 · ISO 400 · -0.2", state.exposureLabel())
    }

    @Test
    fun sonyExposureCompCodeIsReadLikeTheStandardOne() {
        // libgphoto2：Sony 厂商码 0xD224 与标准码 0x5010 同为 INT16、EV × 1000
        val state = SonyRemote.parseStateBlock(
            block(1, record(SonyRemote.PROP_SONY_EXPOSURE_COMP, 0x0003, 2, 0x0000, 0x0190, 0xFF))
        )
        assertEquals(400, state.exposureCompMilliEv)
        assertEquals("+0.4", state.exposureCompLabel())
        assertEquals(1, state.recordCount)
    }

    @Test
    fun matchesBytesQuotedFromTheImagingEdgeCapture() {
        // 抓包原字节（110 次 0x9209 响应里逐字相同）：
        //   18 D2 | 01 00 | 00 | 02 | FF | 0E | 01 | FF …
        //   属性 0xD218 | INT8 | get/set | sony | 出厂默认 -1 | 当前 14% | form = 范围 | 范围首字节
        // 末尾两个字节抓包没引用到，按 INT8 范围宽度（3 字节）补足。
        val quoted = bytes(0x18, 0xD2, 0x01, 0x00, 0x00, 0x02, 0xFF, 0x0E, 0x01, 0xFF)
        val state = SonyRemote.parseStateBlock(block(1, quoted + bytes(0x64, 0x01)))
        assertEquals(14, state.batteryPercent)
        assertEquals(1, state.recordCount)
    }

    @Test
    fun recordHelperReproducesTheCapturedShutterAndBatteryBytes() {
        // 把拼装器钉在抓包上 —— 下面多记录的合成块才算真的在测「抓包里的布局」，
        // 而不是测一份和实现同源的错误假设。
        val battery = record(0xD218, 0x0001, 1, 0xFF, 0x0E, 0x01, 0xFF, 0x64, 0x01)
        assertArrayEquals(
            bytes(0x18, 0xD2, 0x01, 0x00, 0x00, 0x02, 0xFF, 0x0E, 0x01),
            battery.copyOf(9)
        )
        // 抓包原字节：`0D D2 06 00 00 02 05 00 01 00 …` ⇒ 默认值 0x00010005 = 1/5 s
        val shutter = record(0xD20D, 0x0006, 4, 0x00010005, 0x00010005, 0x01, 0, 0, 0, 0, 0xF4, 0x01, 0, 0, 1, 0, 0, 0)
        assertArrayEquals(
            bytes(0x0D, 0xD2, 0x06, 0x00, 0x00, 0x02, 0x05, 0x00, 0x01, 0x00),
            shutter.copyOf(10)
        )
        val state = SonyRemote.parseStateBlock(block(2, shutter, battery))
        assertEquals("1/5s", state.shutterLabel())
        assertEquals(14, state.batteryPercent)
        assertEquals(2, state.recordCount)
    }

    @Test
    fun readValueSignExtendsOnlyOddTypes() {
        val b = bytes(0x80, 0xFF, 0x7F)
        assertEquals(-128L, SonyRemote.readValue(b, 0, 1, 0x0001))
        assertEquals(128L, SonyRemote.readValue(b, 0, 1, 0x0002))
        assertEquals(-128L, SonyRemote.readValue(b, 0, 2, 0x0003))
        assertEquals(0xFF80L, SonyRemote.readValue(b, 0, 2, 0x0004))
        assertEquals(-1L, SonyRemote.readValue(bytes(0xFF, 0xFF, 0xFF, 0xFF), 0, 4, 0x0005))
        assertEquals(0xFFFFFFFFL, SonyRemote.readValue(bytes(0xFF, 0xFF, 0xFF, 0xFF), 0, 4, 0x0006))
        assertEquals(0x7FFFFFFFL, SonyRemote.readValue(bytes(0xFF, 0xFF, 0xFF, 0x7F), 0, 4, 0x0006))
    }

    @Test
    fun labelsHandleWholeSecondsAutoIsoAndUnsetFields() {
        val twoSeconds = SonyRemote.CameraState(shutterSpeed = 0x00020001)
        assertEquals("2s", twoSeconds.shutterLabel())

        val autoIso = SonyRemote.CameraState(exposureIndex = 0xFFFFFF)
        assertEquals("ISO AUTO", autoIso.isoLabel())

        // 取景还没起来：三项都是 0，读数一律为空而不是显示 0
        val unset = SonyRemote.CameraState(shutterSpeed = 0, exposureIndex = 0, fNumber100 = 0)
        assertNull(unset.shutterLabel())
        assertNull(unset.apertureLabel())
        assertNull(unset.isoLabel())
        assertNull(unset.exposureLabel())
        assertFalse(unset.liveViewReady)
        assertFalse(unset.capturedImageReady)

        // 分子分母都不为 1：原样显示
        assertEquals("5/400s", SonyRemote.CameraState(shutterSpeed = 0x00050190).shutterLabel())
        // 分子或分母为 0（取景未起时的 0 值也落在这里）：留空，不显示「0/0s」
        assertNull(SonyRemote.CameraState(shutterSpeed = 0x00010000).shutterLabel())
        // 曝光补偿：0 与没读到都不显示（恒挂一个「0.0」只是噪声）
        assertNull(SonyRemote.CameraState(exposureCompMilliEv = 0).exposureCompLabel())
        assertNull(SonyRemote.CameraState(exposureCompMilliEv = null).exposureCompLabel())
        assertEquals("-0.2", SonyRemote.CameraState(exposureCompMilliEv = -200).exposureCompLabel())
        assertEquals("+0.3", SonyRemote.CameraState(exposureCompMilliEv = 333).exposureCompLabel())
        assertEquals("+0.7", SonyRemote.CameraState(exposureCompMilliEv = 667).exposureCompLabel())
        assertEquals("ISO 400", SonyRemote.CameraState(exposureIndex = 400, exposureCompMilliEv = 0).exposureLabel())
        assertEquals("ISO 400 · +0.3", SonyRemote.CameraState(exposureIndex = 400, exposureCompMilliEv = 333).exposureLabel())
    }

    @Test
    fun truncatedBlockYieldsWhatWasParsedWithoutThrowing() {
        val battery = record(0xD218, 0x0001, 1, 0xFF, 0x0E, 0x01, 0x00, 0x64, 0x01)
        val cutShutter = bytes(0x0D, 0xD2, 0x06, 0x00, 0x00, 0x02)
        val state = SonyRemote.parseStateBlock(block(3, battery, cutShutter))
        assertEquals(14, state.batteryPercent)
        // 停在第二条：走完的记录只有 1 条
        assertEquals(1, state.recordCount)
    }

    @Test
    fun fillerRecordsAreSkipped() {
        // code = 0 且 datatype = 0 的填充记录占 8 字节，按记录计数
        val filler = bytes(0, 0, 0, 0, 0, 0, 0, 0)
        val battery = record(0xD218, 0x0001, 1, 0xFF, 0x50, 0x01, 0x00, 0x64, 0x01)
        val state = SonyRemote.parseStateBlock(block(2, filler, battery))
        assertEquals(80, state.batteryPercent)
        assertEquals(2, state.recordCount)
    }

    @Test
    fun emptyOrTinyBlockIsEmptyState() {
        assertEquals(0, SonyRemote.parseStateBlock(ByteArray(0)).recordCount)
        assertEquals(0, SonyRemote.parseStateBlock(ByteArray(11)).recordCount)
    }

    @Test
    fun dataSizeFollowsPtpTypeCodes() {
        assertEquals(1, SonyRemote.dataSize(0x0001))
        assertEquals(1, SonyRemote.dataSize(0x0002))
        assertEquals(2, SonyRemote.dataSize(0x0003))
        assertEquals(4, SonyRemote.dataSize(0x0006))
        assertEquals(8, SonyRemote.dataSize(0x0007))
        assertEquals(16, SonyRemote.dataSize(0x000A))
        assertEquals(0, SonyRemote.dataSize(0x000B))
        assertEquals(0, SonyRemote.dataSize(0xFFFF))
    }

    @Test
    fun extInfoSplitsVendorCodesByFamily() {
        val b = Buf()
        b.u16(0x00C8)
        b.u32(3)
        b.u16(0x9207).u16(0xC201).u16(0xD221)
        val info = SonyRemote.parseExtInfo(b.bytes)
        assertNotNull(info)
        assertEquals(0x00C8, info!!.version)
        assertEquals(listOf(0x9207), info.operations)
        assertEquals(listOf(0xC201), info.events)
        assertEquals(listOf(0xD221), info.properties)
        // 只有遥控开关量、没有读属性块：可快门，但不算状态/取景能力（审计01 P0-3 拆分）
        assertTrue(info.shutterCapable)
        assertFalse(info.stateCapable)
        assertFalse(info.liveCapable)
        assertFalse(info.liveViewCapable)
    }

    @Test
    fun extInfoLiveViewNeedsPollNotShutter() {
        // 新口径（审计01 P0-3）：取景只要求读属性块（0x9209），与遥控开关量（0x9207）分开；
        // D221 属性声明未经真机验证，不作硬门槛。旧口径要求两者同时声明，已废弃。
        val pollOnly = Buf()
        pollOnly.u16(0x00C8)
        pollOnly.u32(1)
        pollOnly.u16(PtpProtocol.OP_SONY_GET_ALL_EXT_DEVICE_PROP)
        val info = SonyRemote.parseExtInfo(pollOnly.bytes)!!
        assertTrue(info.stateCapable)
        assertTrue(info.liveCapable)
        assertTrue(info.liveViewCapable)
        assertFalse(info.shutterCapable)

        val both = Buf()
        both.u16(0x00C8)
        both.u32(2)
        both.u16(PtpProtocol.OP_SONY_GET_ALL_EXT_DEVICE_PROP).u16(PtpProtocol.OP_SONY_CONTROL_DEVICE)
        val bothInfo = SonyRemote.parseExtInfo(both.bytes)!!
        assertTrue(bothInfo.liveCapable)
        assertTrue(bothInfo.shutterCapable)
    }

    @Test
    fun headlineMasksSerialNumber() {
        // 审计01 P2-5：headline 进 UI 与可导出日志，SN 只留后 2 位
        fun infoWithSn(sn: String) = PtpDeviceInfo(
            standardVersion = 0, vendorExtensionId = 0, vendorExtensionVersion = 0,
            vendorExtensionDesc = "", functionalMode = 0,
            operationsSupported = emptyList(), eventsSupported = emptyList(),
            devicePropertiesSupported = emptyList(), captureFormats = emptyList(),
            imageFormats = emptyList(), manufacturer = "SONY", model = "ILCE-7CM2",
            deviceVersion = "x", serialNumber = sn
        )
        val headline = infoWithSn("1234567").headline()
        assertTrue(headline.contains("SN ***67"))
        assertFalse(headline.contains("1234567"))
        // 空串与短串：不能把全文露出来
        assertTrue(infoWithSn("").headline().contains("SN （无）"))
        assertFalse(infoWithSn("42").headline().contains("42"))
        assertTrue(infoWithSn("7").headline().contains("SN ***"))
    }

    @Test
    fun extInfoRejectsImplausiblePayloads() {
        assertNull(SonyRemote.parseExtInfo(ByteArray(5)))
        val huge = Buf().u16(0x00C8).u32(9999).bytes
        assertNull(SonyRemote.parseExtInfo(huge))
        // 声称 3 条却只给了 1 条
        val short = Buf().u16(0x00C8).u32(3).u16(0x9207).bytes
        assertNull(SonyRemote.parseExtInfo(short))
    }

    @Test
    fun extractsJpegUsingSuggestedOffsetAndTrimsTrailingBytes() {
        val jpeg = bytes(0xFF, 0xD8, 0xFF, 0xE0, 0x00, 0x10, 0x11, 0x22, 0xFF, 0xD9)
        val head = bytes(0x08, 0x00, 0x00, 0x00, 0x00, 0x00, 0x01, 0x02)
        val tail = bytes(0x33, 0x44, 0x55)
        val data = head + jpeg + tail
        assertArrayEquals(jpeg, SonyRemote.extractJpeg(data))
    }

    @Test
    fun extractsJpegWhenSuggestedOffsetIsWrong() {
        val jpeg = bytes(0xFF, 0xD8, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0xFF, 0xD9)
        val data = bytes(0xFF, 0xFF, 0xFF, 0xFF, 0x00, 0x00) + jpeg
        assertArrayEquals(jpeg, SonyRemote.extractJpeg(data))
    }

    @Test
    fun extractJpegTakesTheLastEoiAndToleratesMissingOne() {
        val inner = bytes(0xFF, 0xD8, 0x0A, 0x0B, 0xFF, 0xD9)
        val data = bytes(0x04, 0x00, 0x00, 0x00) + inner + inner
        // 两个 SOI：从第一个 SOI 起、到最后一个 EOI 止（4 字节偏移 + 两段共 12 字节）
        val cut = SonyRemote.extractJpeg(data)!!
        assertEquals(12, cut.size)
        assertArrayEquals(inner + inner, cut)

        val noEoi = bytes(0x04, 0x00, 0x00, 0x00) + bytes(0xFF, 0xD8, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06)
        assertEquals(8, SonyRemote.extractJpeg(noEoi)!!.size)
    }

    @Test
    fun extractJpegReturnsNullWithoutSoi() {
        assertNull(SonyRemote.extractJpeg(ByteArray(4)))
        assertNull(SonyRemote.extractJpeg(bytes(0x00, 0x00, 0x00, 0x00, 0x01, 0x02, 0x03, 0x04, 0x05, 0x06)))
    }

    @Test
    fun buttonPayloadIsPressTwoReleaseOne() {
        assertArrayEquals(bytes(2, 0), SonyRemote.buttonPayload(true))
        assertArrayEquals(bytes(1, 0), SonyRemote.buttonPayload(false))
        assertArrayEquals(bytes(1), SonyRemote.priorityHostPayload())
    }

    @Test
    fun controlDeviceDataContainerCarriesTheButtonValue() {
        val container = PtpProtocol.encodeData(
            PtpProtocol.OP_SONY_CONTROL_DEVICE, SonyRemote.buttonPayload(true), transactionId = 7
        )
        // 长度 14 | Data | 0x9207 | 事务号 7 | u16(2)
        assertArrayEquals(
            bytes(14, 0, 0, 0, PtpProtocol.CONTAINER_DATA, 0, 0x07, 0x92, 7, 0, 0, 0, 2, 0),
            container
        )
        val header = PtpProtocol.parseHeader(container)!!
        assertEquals(14, header.length)
        assertEquals(PtpProtocol.CONTAINER_DATA, header.type)
        assertEquals(PtpProtocol.OP_SONY_CONTROL_DEVICE, header.code)
        assertEquals(7, header.transactionId)
        assertEquals(2, header.payloadLength)
    }

    @Test
    fun sonyOperationsAreNamedForTheLog() {
        // 走查日志里的指令名要一眼能对上 Sony 官方命令参考
        assertEquals("Sony SDIO_Connect", PtpProtocol.operationName(PtpProtocol.OP_SONY_CONNECT))
        assertEquals("Sony SDIO_GetExtDeviceInfo", PtpProtocol.operationName(PtpProtocol.OP_SONY_GET_EXT_DEVICE_INFO))
        assertEquals("Sony SDIO_ControlDevice", PtpProtocol.operationName(PtpProtocol.OP_SONY_CONTROL_DEVICE))
        assertEquals(
            "Sony SDIO_GetAllExtDeviceProp",
            PtpProtocol.operationName(PtpProtocol.OP_SONY_GET_ALL_EXT_DEVICE_PROP)
        )
        assertEquals("GetThumb", PtpProtocol.operationName(PtpProtocol.OP_GET_THUMB))
        // 扩展指令有无疑 Data 阶段并无定表：一律不进 DATA_PHASE_OPS
        assertFalse(PtpProtocol.hasDataPhase(PtpProtocol.OP_SONY_GET_ALL_EXT_DEVICE_PROP))
        assertFalse(PtpProtocol.hasDataPhase(PtpProtocol.OP_SONY_CONTROL_DEVICE))
    }

    @Test
    fun virtualHandlesMatchSonyConstants() {
        assertEquals("0xFFFFC001", PtpProtocol.hex8(SonyRemote.HANDLE_CAPTURED_IMAGE))
        assertEquals("0xFFFFC002", PtpProtocol.hex8(SonyRemote.HANDLE_LIVE_VIEW))
        assertEquals(0x8000, SonyRemote.OBJECT_IN_MEMORY_READY)
    }
}
