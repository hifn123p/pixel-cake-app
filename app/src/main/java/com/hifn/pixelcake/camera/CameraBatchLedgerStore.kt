package com.hifn.pixelcake.camera

import android.content.Context
import com.hifn.pixelcake.diag.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * 批量出片任务账本的落盘（按 [CameraGateway.storeTag] 隔离，跨进程死亡可恢复）。
 *
 * 放在 `filesDir/camera_batches/<safeTag>/batches.json`，与 `CameraPreviewStore` 同级：
 * 不进 `cacheDir`，不受 1 小时临时 RAW 清理影响；不写相册也能记住「哪几张还没出完」。
 * 每次写盘用 `.tmp + renameTo` 原子替换；读失败按空账本处理（诚实降级，不伪造历史）。
 * 最多保留 [MAX_BATCHES] 条，按 [CameraBatchLedger.Batch.startedAtMs] 淘汰最旧，防止无限涨。
 */
object CameraBatchLedgerStore {

    private const val DIR_NAME = "camera_batches"
    private const val INDEX_NAME = "batches.json"
    private const val MAX_BATCHES = 20

    @Serializable
    private data class LedgerFile(
        val version: Int = CameraBatchLedger.CURRENT_VERSION,
        val batches: List<CameraBatchLedger.Batch> = emptyList()
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    private val mutex = Mutex()

    fun dir(context: Context, sessionTag: String): File {
        val safe = sessionTag.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.')
            .ifEmpty { "default" }
        return File(File(context.filesDir, DIR_NAME), safe).apply { if (!exists()) mkdirs() }
    }

    private fun indexFile(context: Context, sessionTag: String): File =
        File(dir(context, sessionTag), INDEX_NAME)

    /** 读取该机身的全部批次（按开始时间升序）。损坏 / 半截写入返回空列表。 */
    fun load(context: Context, sessionTag: String): List<CameraBatchLedger.Batch> {
        val f = indexFile(context, sessionTag)
        if (!f.exists()) return emptyList()
        return try {
            val file = json.decodeFromString(LedgerFile.serializer(), f.readText())
            if (file.version != CameraBatchLedger.CURRENT_VERSION) return emptyList()
            file.batches.filter { it.version == CameraBatchLedger.CURRENT_VERSION && it.items.isNotEmpty() }
                .sortedBy { it.startedAtMs }
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "batch ledger read failed",
                mapOf("tag" to sessionTag, "err" to (t.message ?: "x"))
            )
            emptyList()
        }
    }

    /** 追加一条已收场的批次；写盘失败只记日志，不影响 UI 主流程。 */
    suspend fun append(context: Context, batch: CameraBatchLedger.Batch) = withContext(Dispatchers.IO) {
        mutex.withLock {
            val current = load(context, batch.sessionTag)
            val next = (current + batch)
                .sortedBy { it.startedAtMs }
                .takeLast(MAX_BATCHES)
            val dir = dir(context, batch.sessionTag)
            val target = indexFile(context, batch.sessionTag)
            val tmp = File(dir, INDEX_NAME + ".tmp")
            val ok = runCatching {
                tmp.writeText(json.encodeToString(LedgerFile.serializer(), LedgerFile(batches = next)))
                if (!tmp.renameTo(target)) {
                    target.delete()
                    if (!tmp.renameTo(target)) return@runCatching false
                }
                true
            }.getOrDefault(false)
            if (!ok) {
                runCatching { tmp.delete() }
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "batch ledger write failed",
                    mapOf("tag" to batch.sessionTag, "batchId" to batch.batchId)
                )
            }
        }
    }

    /** 最近一条仍有未成功项的批次（重连后一键「重试未完成」的数据源）。 */
    fun recoverable(context: Context, sessionTag: String): CameraBatchLedger.Batch? =
        CameraBatchLedger.recoverable(load(context, sessionTag))
}
