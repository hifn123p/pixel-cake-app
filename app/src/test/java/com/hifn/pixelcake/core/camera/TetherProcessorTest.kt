package com.hifn.pixelcake.core.camera

import com.hifn.pixelcake.camera.PtpObjectInfo
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 系留轮询状态机的回归测试（批 5 可测化；hy4 阶段 2 判据 11 ——
 * K2 基线播种 / K3 坏对象记账 / K1 路由契约，各自一条**会红**的断言）。
 */
class TetherProcessorTest {

    private val logs = mutableListOf<String>()

    private fun processor(maxPerRound: Int = 3): TetherProcessor =
        TetherProcessor(log = { logs.add(it) }, maxPerRound = maxPerRound)

    private fun info(name: String): PtpObjectInfo = PtpObjectInfo(
        storageId = 1, format = 0x3000, protectionStatus = 0,
        compressedSizeBytes = 40_000_000L, imageWidth = 7008, imageHeight = 4672,
        imageBitDepth = 24, parentObject = 0, sequenceNumber = 0,
        filename = name, captureDate = "2026:11:07 12:00:00", modificationDate = "2026:11:07 12:00:00"
    )

    private fun fakeInfoOf(vararg map: Pair<Int, PtpObjectInfo?>): suspend (Int) -> PtpObjectInfo? {
        val m = map.toMap()
        return { h -> m[h] }
    }

    @Test
    fun k2_baselineSeed_keepsOldPhotosUnprocessed() = runTest {
        val p = processor()
        assertTrue(p.seedBaseline(listOf(1, 2, 3)))
        // 卡上还是那三个对象 ⇒ 没有任何「新片」
        val out = p.collectNewPhotos(listOf(1, 2, 3), fakeInfoOf())
        assertTrue("基线播种后旧片必须全部跳过（K2）", out.isEmpty())
        assertEquals(3, p.knownCount)
    }

    // ---- 审计 01 P0-2：基线查询失败 ≠ 空卡 ----

    @Test
    fun p02_baselineQueryFailure_booksNothingAndRetrySeedsWholeCard() = runTest {
        val p = processor()
        // 基线那一轮查询失败（DeviceBusy / 超时 / 无存储）：null 必须与空卡区分，
        // 不记账、返回 false —— 调用方据此不进轮询、重试播种。
        assertFalse("基线查询失败必须返回 false（P0-2）", p.seedBaseline(null))
        assertEquals("失败时不得记任何账", 0, p.knownCount)
        assertTrue("失败必须留日志", logs.any { it.contains("基线查询失败") })

        // 下一轮查询恢复，拿到全卡句柄：重试播种成功。
        val wholeCard = listOf(1, 2, 3, 4, 5)
        assertTrue("重试播种全卡句柄必须成功", p.seedBaseline(wholeCard))
        assertEquals(wholeCard.size, p.knownCount)

        // P0-2 回归断言：随后轮询看到同一张卡，旧片零导出。
        // （旧口径下基线失败被吞成空列表，这里会把 1..5 逐轮当新片导出。）
        val info = fakeInfoOf(
            1 to info("DSC00001.JPG"), 2 to info("DSC00002.JPG"),
            3 to info("DSC00003.JPG"), 4 to info("DSC00004.JPG"),
            5 to info("DSC00005.JPG")
        )
        val out = p.collectNewPhotos(wholeCard, info)
        assertTrue("基线重试成功后全卡旧片必须零导出（P0-2）", out.isEmpty())
    }

    @Test
    fun p02_emptyCardBaseline_isValidAndNewPhotoStillDelivered() = runTest {
        val p = processor()
        // 空列表 = 卡上确实无对象，是合法基线（与 null 失败严格区分）。
        assertTrue("空卡基线必须播种成功", p.seedBaseline(emptyList()))
        assertEquals(0, p.knownCount)
        // 之后拍的新片正常交付，不被空基线误挡。
        val out = p.collectNewPhotos(listOf(7), fakeInfoOf(7 to info("DSC00007.JPG")))
        assertEquals(listOf(7), out.map { it.handle })
    }

    @Test
    fun k3_badObjectIsBookedAndNeverBlocksNewOnes() = runTest {
        val p = processor()
        // 句柄 1 读不到 Info（坏对象）；2/3/4 是照片。
        // 名额上限（maxPerRound=3）在**原始 fresh 列表**上截断（与旧口径一致：take(3) 先行），
        // 所以本轮 = 1(坏，记账跳过) / 2 / 3；关键性质在第二轮：
        val info = fakeInfoOf(
            2 to info("DSC00002.JPG"), 3 to info("DSC00003.JPG"),
            4 to info("DSC00004.ARW"), 5 to info("DSC00005.ARW")
        )
        val round1 = p.collectNewPhotos(listOf(1, 2, 3, 4), info)
        assertEquals(listOf(2, 3), round1.map { it.handle })
        assertTrue("坏对象必须记账并打日志（K3）", logs.any { it.contains("#1") })
        // 第二轮：1 已记账不再进 fresh，4/5 正常进入 —— 坏对象**永久占位**被证伪。
        val round2 = p.collectNewPhotos(listOf(1, 2, 3, 4, 5), info)
        assertEquals("坏对象记账后不再占名额（K3 的本质）", listOf(4, 5), round2.map { it.handle })
    }

    @Test
    fun nonPhotoObjectIsBookedSilently() = runTest {
        val p = processor()
        val dir = info("100MSDCF")            // 目录：无照片后缀
        val info = fakeInfoOf(9 to dir, 10 to info("DSC00010.JPG"))
        val out = p.collectNewPhotos(listOf(9, 10), info)
        assertEquals(listOf(10), out.map { it.handle })
        // 目录是正常对象：不打日志（只有「读不到信息」才打）
        assertTrue(logs.none { it.contains("#9") })
    }

    @Test
    fun maxPerRoundCapsEachRound() = runTest {
        val p = processor(maxPerRound = 2)
        val info = fakeInfoOf(
            1 to info("A.JPG"), 2 to info("B.JPG"), 3 to info("C.JPG"), 4 to info("D.JPG")
        )
        val out = p.collectNewPhotos(listOf(1, 2, 3, 4), info)
        assertEquals(2, out.size)
        // 未处理的 3/4 下轮仍在 fresh 集合里（记账只在交付时发生）
        val out2 = p.collectNewPhotos(listOf(1, 2, 3, 4), info)
        assertEquals(listOf(3, 4), out2.map { it.handle })
    }

    @Test
    fun k1_arwObjectIsDeliveredWithIsRawTrue() = runTest {
        val p = processor()
        val info = fakeInfoOf(7 to info("DSC00007.ARW"))
        val out = p.collectNewPhotos(listOf(7), info)
        assertEquals(1, out.size)
        // K1 路由契约：处理回调拿到的 photo.isRaw == true ⇒ 上层据此走 LibRaw 线性管线
        //（decodeFullRes 对 .arw 设计上返回 null —— 路由错就是 P0-1 复发）。
        assertTrue("RAW 对象必须以 isRaw=true 交付（K1）", out[0].isRaw)
    }

    // ---- v0.7.2（审计 C-F3）：下载失败的交还重试 ----

    @Test
    fun releaseForRetry_requeuesPhotoNextRound() = runTest {
        val p = processor()
        val info = fakeInfoOf(5 to info("DSC00005.JPG"))
        val first = p.collectNewPhotos(listOf(5), info)
        assertEquals(listOf(5), first.map { it.handle })
        // 模拟一次 USB 抖动：交还重试 ⇒ 下轮它必须再次成为新片（而不是永久漏导）
        p.releaseForRetry(5)
        val second = p.collectNewPhotos(listOf(5), info)
        assertEquals("交还后的句柄必须重新进入候选（C-F3）", listOf(5), second.map { it.handle })
    }

    @Test
    fun releaseForRetry_stopsAfterMaxRetries() = runTest {
        val p = processor()
        val info = fakeInfoOf(6 to info("DSC00006.JPG"))
        p.collectNewPhotos(listOf(6), info)
        // 连续失败到上限：此后保持记账，不再占每轮名额（K3 同源的饿星防护）
        repeat(TetherProcessor.MAX_RETRY_PER_PHOTO) { p.releaseForRetry(6) }
        val out = p.collectNewPhotos(listOf(6), info)
        assertTrue("记满重试上限后必须停止重试", out.isEmpty())
        assertEquals(1, p.knownCount)
        assertTrue(logs.any { it.contains("停止自动重试") })
    }

    // ---- 批次B（审计 01 P1-2 接线）：成功清账 ----

    @Test
    fun markDone_clearsFailCountButKeepsKnown() = runTest {
        val p = processor()
        val info = fakeInfoOf(7 to info("DSC00007.JPG"))
        p.collectNewPhotos(listOf(7), info)
        p.releaseForRetry(7)
        assertEquals(1, p.failCount(7))
        // 下轮重新交付并处理成功：失败计数归零、句柄保持记账不重复交付
        val again = p.collectNewPhotos(listOf(7), info)
        assertEquals(listOf(7), again.map { it.handle })
        p.markDone(7)
        assertEquals(0, p.failCount(7))
        assertTrue(p.collectNewPhotos(listOf(7), info).isEmpty())
    }

    // ---- v2：记账活过循环重启 ----

    @Test
    fun v2_baselineIsSeededOncePerSession_andRestartsKeepBookkeeping() = runTest {
        val p = processor()
        assertTrue(p.seedBaseline(listOf(1, 2)))
        assertEquals(
            listOf(3),
            p.collectNewPhotos(listOf(1, 2, 3), fakeInfoOf(3 to info("C.JPG"))).map { it.handle }
        )
        p.markDone(3)
        // 循环重启又来播种：不改账 —— 开关关着时拍的 #4 仍然算新片
        assertTrue(p.seedBaseline(listOf(1, 2, 3, 4)))
        assertEquals(
            "重新播种不得把本会话的新片并进基线",
            listOf(4),
            p.collectNewPhotos(listOf(1, 2, 3, 4), fakeInfoOf(4 to info("D.JPG"))).map { it.handle }
        )
    }

    @Test
    fun v2_unfinishedPhotoIsRedeliveredAfterLoopRestart() = runTest {
        val p = processor()
        val info = fakeInfoOf(5 to info("DSC00005.JPG"))
        assertEquals(listOf(5), p.collectNewPhotos(listOf(5), info).map { it.handle })
        // 在途期间不会被重复交付
        assertTrue(p.collectNewPhotos(listOf(5), info).isEmpty())
        // 循环被取消（没走到 markDone）后重启：必须重新交付，而不是从此漏掉
        assertEquals(listOf(5), p.releaseInFlight())
        assertEquals(listOf(5), p.collectNewPhotos(listOf(5), info).map { it.handle })
        // 处理完之后重启：不再交付，也没有可放回的在途对象
        p.markDone(5)
        assertTrue(p.releaseInFlight().isEmpty())
        assertTrue(p.collectNewPhotos(listOf(5), info).isEmpty())
    }

    @Test
    fun v2_transientInfoFailureIsRetriedBeforeBooking() = runTest {
        val p = processor()
        var reads = 0
        val lookup: suspend (Int) -> PtpObjectInfo? = { h ->
            reads += 1
            if (reads == 1) null else info("DSC00008.JPG")
        }
        // 事件刚到、机身正忙：第一次读不到 —— 不能当成坏对象永久跳过
        assertTrue(p.collectNewPhotos(listOf(8), lookup).isEmpty())
        assertEquals(listOf(8), p.collectNewPhotos(listOf(8), lookup).map { it.handle })
    }

    // ---- v2：RAW + JPEG 双格式配对 ----

    @Test
    fun v2_rawJpegInSameRound_keepsRawAndSkipsJpeg() = runTest {
        val p = processor()
        val info = fakeInfoOf(10 to info("DSC04836.ARW"), 11 to info("DSC04836.JPG"))
        val out = p.collectNewPhotos(listOf(10, 11), info)
        assertEquals(listOf(10), out.map { it.handle })
        assertTrue(out[0].isRaw)
        // 被跳过的 JPEG 已记账（在途的 RAW 还没进 known）
        assertEquals(1, p.knownCount)
        p.markDone(10)
        assertEquals(2, p.knownCount)
        // 之后两个都不会再单独出片
        assertTrue(p.collectNewPhotos(listOf(10, 11), info).isEmpty())
    }

    @Test
    fun v2_jpegArrivingAfterRaw_isSkipped() = runTest {
        val p = processor()
        // 第一轮：只有 RAW 落卡（它的事件先到）
        assertEquals(
            listOf(10),
            p.collectNewPhotos(listOf(10), fakeInfoOf(10 to info("DSC04836.ARW"))).map { it.handle }
        )
        // 下一轮：同名 JPEG 才落卡 —— 同一张照片，不出片
        val info = fakeInfoOf(10 to info("DSC04836.ARW"), 11 to info("DSC04836.JPG"))
        assertTrue(p.collectNewPhotos(listOf(10, 11), info).isEmpty())
    }

    @Test
    fun v2_jpegFirstOnDualFormatCamera_waitsOneRoundForRaw() = runTest {
        val p = processor()
        // 先见到一对 ⇒ 知道这张卡在拍双格式
        p.collectNewPhotos(listOf(1, 2), fakeInfoOf(1 to info("DSC04835.ARW"), 2 to info("DSC04835.JPG")))
        p.markDone(1)
        // 下一张：JPEG 先落卡 ⇒ 暂缓一轮，不急着出片
        assertTrue(p.collectNewPhotos(listOf(1, 2, 3), fakeInfoOf(3 to info("DSC04836.JPG"))).isEmpty())
        // RAW 落卡 ⇒ 配对后出 RAW、跳过 JPEG
        val out = p.collectNewPhotos(
            listOf(1, 2, 3, 4),
            fakeInfoOf(3 to info("DSC04836.JPG"), 4 to info("DSC04836.ARW"))
        )
        assertEquals(listOf(4), out.map { it.handle })
    }

    @Test
    fun v2_deferredJpegWithoutRaw_isExportedAfterGrace() = runTest {
        val p = processor()
        p.collectNewPhotos(listOf(1, 2), fakeInfoOf(1 to info("DSC04835.ARW"), 2 to info("DSC04835.JPG")))
        p.markDone(1)
        val info = fakeInfoOf(3 to info("DSC04836.JPG"))
        assertTrue("先暂缓一轮", p.collectNewPhotos(listOf(1, 2, 3), info).isEmpty())
        assertEquals(
            "等不到 RAW 就自己出片，不能一直卡着",
            listOf(3),
            p.collectNewPhotos(listOf(1, 2, 3), info).map { it.handle }
        )
    }

    @Test
    fun v2_jpegOnlyCamera_isNeverDelayed() = runTest {
        val p = processor()
        val info = fakeInfoOf(7 to info("DSC00007.JPG"), 8 to info("DSC00008.JPG"))
        // 没观察到双格式：单张 JPEG 立即交付
        assertEquals(listOf(7), p.collectNewPhotos(listOf(7), info).map { it.handle })
        p.markDone(7)
        assertEquals(listOf(8), p.collectNewPhotos(listOf(7, 8), info).map { it.handle })
    }

    @Test
    fun v2_failedRawReleasesJpegSiblingAsFallback() = runTest {
        val p = processor()
        val info = fakeInfoOf(10 to info("DSC04836.ARW"), 11 to info("DSC04836.JPG"))
        assertEquals(listOf(10), p.collectNewPhotos(listOf(10, 11), info).map { it.handle })
        // RAW 解码 / 渲染确定性失败 ⇒ 被跳过的 JPEG 放回候选当备胎，且不再暂缓
        p.markFailed(10)
        assertEquals(listOf(11), p.collectNewPhotos(listOf(10, 11), info).map { it.handle })
    }

    @Test
    fun v2_pairPreferenceOff_exportsBothFormats() = runTest {
        val p = TetherProcessor(log = { logs.add(it) }, pairPreference = TetherProcessor.PairPreference.OFF)
        val out = p.collectNewPhotos(
            listOf(10, 11),
            fakeInfoOf(10 to info("DSC04836.ARW"), 11 to info("DSC04836.JPG"))
        )
        assertEquals(listOf(10, 11), out.map { it.handle })
    }

    @Test
    fun v2_stemIgnoresExtensionAndCase() {
        assertEquals("DSC04836", TetherProcessor.stemOf("DSC04836.ARW"))
        assertEquals("DSC04836", TetherProcessor.stemOf("dsc04836.jpg"))
        assertEquals("NOEXT", TetherProcessor.stemOf("NOEXT"))
        // 开头的点不是扩展名分隔符
        assertEquals(".HIDDEN", TetherProcessor.stemOf(".hidden"))
    }
}
