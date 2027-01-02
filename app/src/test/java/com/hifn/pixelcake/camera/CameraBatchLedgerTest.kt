package com.hifn.pixelcake.camera

import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批量出片任务账本的纯逻辑与 JSON 往返（JVM 单测，不依赖 Android Context）。 */
class CameraBatchLedgerTest {

    private fun photo(handle: Int, name: String = "DSC0$handle.ARW"): CameraPhoto = CameraPhoto(
        handle = handle,
        info = PtpObjectInfo(
            storageId = 0x00010001,
            format = PtpProtocol.FORMAT_ARW,
            protectionStatus = 0,
            compressedSizeBytes = 1024L,
            imageWidth = 7008,
            imageHeight = 4672,
            imageBitDepth = 14,
            parentObject = PtpProtocol.HANDLE_ALL,
            sequenceNumber = handle,
            filename = name,
            captureDate = "20260910T181500",
            modificationDate = "20260910T181500"
        )
    )

    @Test
    fun buildBatchAlignsResultsByHandleAndMarksUnprocessed() {
        val photos = listOf(photo(1, "A.ARW"), photo(2, "B.ARW"), photo(3, "C.ARW"))
        val results = listOf(
            CameraBatch.ItemResult("A.ARW", true, "content://a", "已导出", 1L, handle = 1),
            CameraBatch.ItemResult("B.ARW", false, null, "拉取出错", 2L, handle = 2, retryable = true)
        )
        val batch = CameraBatchLedger.buildBatch(
            batchId = "b1", sessionTag = "real_x", presetName = "Portra",
            photos = photos, results = results, state = CameraBatchLedger.STATE_CANCELLED, nowMs = 1000L
        )
        assertEquals(3, batch.items.size)
        assertEquals(CameraBatchLedger.STATUS_DONE, batch.items[0].status)
        assertEquals(CameraBatchLedger.STATUS_FAILED, batch.items[1].status)
        assertEquals(CameraBatchLedger.STATUS_UNPROCESSED, batch.items[2].status)
        assertEquals(listOf(2, 3), batch.pendingHandles())
        assertEquals(setOf(1), batch.doneHandles())
        assertEquals(1, batch.okCount)
        assertEquals(1, batch.failedCount)
        assertEquals(1, batch.unprocessedCount)
        assertEquals(
            "批量已取消：成功 1 · 失败 1 · 未处理 1（失败与未处理已保留选中，可重试）",
            batch.resultLine()
        )
    }

    @Test
    fun buildBatchFallsBackToFilenameWhenHandleMissing() {
        val photos = listOf(photo(7, "DSC00007.ARW"))
        val results = listOf(
            CameraBatch.ItemResult("DSC00007.ARW", true, "content://x", "已导出", 1L, handle = 0)
        )
        val batch = CameraBatchLedger.buildBatch(
            batchId = "b2", sessionTag = "sim", presetName = "原图",
            photos = photos, results = results, state = CameraBatchLedger.STATE_COMPLETED
        )
        assertEquals(setOf(7), batch.doneHandles())
        assertTrue(batch.pendingHandles().isEmpty())
    }

    @Test
    fun buildBatchDeduplicatesQueueAndResultsByHandle() {
        val photos = listOf(photo(5, "A.ARW"), photo(5, "A.ARW"))
        val results = listOf(
            CameraBatch.ItemResult("A.ARW", false, null, "导出失败", 1L, handle = 5, retryable = true),
            CameraBatch.ItemResult("A.ARW", true, "content://a", "已导出", 1L, handle = 5)
        )
        val batch = CameraBatchLedger.buildBatch(
            batchId = "b3", sessionTag = "sim", presetName = "Portra",
            photos = photos, results = results, state = CameraBatchLedger.STATE_COMPLETED
        )
        assertEquals(1, batch.items.size)
        assertEquals(CameraBatchLedger.STATUS_FAILED, batch.items[0].status)
        assertEquals(listOf(5), batch.pendingHandles())
    }

    @Test
    fun jsonRoundTripAndCorruptTolerance() {
        val batch = CameraBatchLedger.buildBatch(
            batchId = "b4", sessionTag = "real_abc", presetName = "Portra",
            photos = listOf(photo(1, "A.ARW"), photo(2, "B.ARW")),
            results = listOf(CameraBatch.ItemResult("A.ARW", true, "content://a", "已导出", 1L, handle = 1)),
            state = CameraBatchLedger.STATE_CANCELLED, nowMs = 42L
        )
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; isLenient = false }
        val text = json.encodeToString(ListSerializer(CameraBatchLedger.Batch.serializer()), listOf(batch))
        val decoded = json.decodeFromString(ListSerializer(CameraBatchLedger.Batch.serializer()), text)
        assertEquals(1, decoded.size)
        assertEquals(batch.batchId, decoded[0].batchId)
        assertEquals(batch.pendingHandles(), decoded[0].pendingHandles())
        assertEquals(batch.resultLine(), decoded[0].resultLine())
        // 新增未知字段的旧账本仍可读（ignoreUnknownKeys）
        val future = text.replace("\"batchId\"", "\"futureField\":1,\"batchId\"")
        assertEquals(batch.batchId, json.decodeFromString(ListSerializer(CameraBatchLedger.Batch.serializer()), future)[0].batchId)
    }

    @Test
    fun recoverablePicksLatestBatchWithPendingItems() {
        val done = CameraBatchLedger.Batch(batchId = "done", sessionTag = "sim", presetName = "Portra",
            startedAtMs = 1L, state = CameraBatchLedger.STATE_COMPLETED,
            items = listOf(CameraBatchLedger.Item(1, "A.ARW", CameraBatchLedger.STATUS_DONE)))
        val pending = CameraBatchLedger.Batch(batchId = "pending", sessionTag = "sim", presetName = "Portra",
            startedAtMs = 2L, state = CameraBatchLedger.STATE_CANCELLED,
            items = listOf(CameraBatchLedger.Item(2, "B.ARW", CameraBatchLedger.STATUS_UNPROCESSED)))
        val allDone = CameraBatchLedger.Batch(batchId = "ok", sessionTag = "sim", presetName = "Portra",
            startedAtMs = 3L, state = CameraBatchLedger.STATE_COMPLETED,
            items = listOf(CameraBatchLedger.Item(3, "C.ARW", CameraBatchLedger.STATUS_DONE)))
        assertNotNull(CameraBatchLedger.recoverable(listOf(done, pending)))
        assertEquals("pending", CameraBatchLedger.recoverable(listOf(done, pending, allDone))?.batchId)
        assertNull(CameraBatchLedger.recoverable(listOf(done, allDone)))
        assertNull(CameraBatchLedger.recoverable(emptyList()))
    }
}
