package com.hifn.pixelcake.camera


import kotlinx.serialization.Serializable

/**
 * 批量出片任务账本的纯数据模型（JVM 可测，不依赖 Android）。
 *
 * 背景：`CameraController` 的 `batchRunning / selectedHandles / batchResultText` 全是内存态，
 * 进程死亡或页面退出后「哪几张没出完、哪几张失败、当时套的什么预设」全部丢失；
 * `CameraPreviewStore` 只记成功产出的代理图，记不了失败与未处理项。
 *
 * 本模型把一次批量的**输入队列、逐张终态、完成标记**落成可恢复的记录：
 * - [status] 逐张与 `CameraBatch.ItemResult` 一一对应，未进入 items 的队列项标 [UNPROCESSED]；
 * - [batchId] 同一批内唯一，重连后凭 `pendingHandles()` 找回未成功的句柄；
 * - 失败重跑走「新建一批」，旧批保留作为历史对账（不覆写成功记录）。
 */
object CameraBatchLedger {

    const val CURRENT_VERSION = 1

    /** 单张终态（字符串常量而非枚举：JSON 加新态时旧版本可忽略未知值）。 */
    const val STATUS_DONE = "done"
    const val STATUS_FAILED = "failed"
    const val STATUS_UNPROCESSED = "unprocessed"

    /** 批次终态。 */
    const val STATE_RUNNING = "running"
    const val STATE_COMPLETED = "completed"
    const val STATE_CANCELLED = "cancelled"
    const val STATE_INTERRUPTED = "interrupted"

    @Serializable
    data class Item(
        val handle: Int,
        val filename: String,
        val status: String,
        val message: String = "",
        val retryable: Boolean = false,
        val outUri: String? = null,
        val updatedAtMs: Long = 0L
    )

    @Serializable
    data class Batch(
        val version: Int = CURRENT_VERSION,
        val batchId: String,
        val sessionTag: String,
        val presetName: String,
        val startedAtMs: Long,
        val endedAtMs: Long = 0L,
        val state: String = STATE_RUNNING,
        val items: List<Item> = emptyList()
    ) {
        /** 成功张数（只按 STATUS_DONE 算，与 CameraBatch.Summary.okCount 同口径）。 */
        val okCount: Int get() = items.count { it.status == STATUS_DONE }

        val failedCount: Int get() = items.count { it.status == STATUS_FAILED }

        val unprocessedCount: Int get() = items.count { it.status == STATUS_UNPROCESSED }

        /** 需要重试的句柄：失败或取消未处理（按队列顺序去重）。 */
        fun pendingHandles(): List<Int> = items
            .filter { it.status != STATUS_DONE }
            .map { it.handle }
            .distinct()

        /** 成功句柄（恢复「已出片」账本用；演示模式 uri 为 null，仍按 STATUS_DONE 认）。 */
        fun doneHandles(): Set<Int> = items
            .filter { it.status == STATUS_DONE }
            .map { it.handle }
            .toSet()

        /**
         * 汇总行，与 `CameraController.batchResultLine` 的「成功 / 失败 / 未处理可重试」同口径。
         * 放在本对象内是为了让账本模型与 UI 层零依赖、可直接 JVM 单测；
         * 两处文案均由 [resultText] 生成，避免漂移。
         */
        fun resultLine(): String = resultText(
            ok = okCount,
            failed = failedCount,
            unprocessed = unprocessedCount,
            cancelled = state == STATE_CANCELLED
        )
    }

    /**
     * 由批量输入队列与结果构造一条终态账本。
     *
     * 对齐规则与 `CameraController.exportSelected` 一致：优先按 `ItemResult.handle`，
     * 句柄缺失时按 `CameraBatch.targetName(photo)` 回退文件名；`isCancelled` 时未进入
     * [results] 的队列项补 [STATUS_UNPROCESSED]，便于重连后一键「重试未完成」。
     *
     * 纯函数（无 Context / 时钟），可直接 JVM 单测。
     */
    fun buildBatch(
        batchId: String,
        sessionTag: String,
        presetName: String,
        photos: List<CameraPhoto>,
        results: List<CameraBatch.ItemResult>,
        state: String,
        nowMs: Long = System.currentTimeMillis()
    ): Batch {
        val queue = photos.distinctBy { it.handle }
        val byName = queue.associateBy { CameraBatch.targetName(it) }
        val now = nowMs.coerceAtLeast(0L)
        val items = ArrayList<Item>(queue.size)
        val seen = HashSet<Int>()
        for (r in results) {
            val photo = queue.firstOrNull { it.handle == r.handle }
                ?: byName[r.filename]
            val handle = r.handle.takeIf { it != 0 } ?: photo?.handle ?: continue
            if (!seen.add(handle)) continue
            items.add(
                Item(
                    handle = handle,
                    filename = r.filename.ifBlank { photo?.let { CameraBatch.targetName(it) } ?: "cam_$handle" },
                    status = if (r.ok) STATUS_DONE else STATUS_FAILED,
                    message = r.message,
                    retryable = r.retryable,
                    outUri = r.outUri,
                    updatedAtMs = now
                )
            )
        }
        for (photo in queue) {
            if (photo.handle in seen) continue
            items.add(
                Item(
                    handle = photo.handle,
                    filename = CameraBatch.targetName(photo),
                    status = STATUS_UNPROCESSED,
                    message = if (state == STATE_CANCELLED) "已取消，未处理" else "批量中断，未处理",
                    retryable = true,
                    updatedAtMs = now
                )
            )
        }
        return Batch(
            batchId = batchId,
            sessionTag = sessionTag,
            presetName = presetName,
            startedAtMs = now,
            endedAtMs = now,
            state = state,
            items = items
        )
    }

    /** 未成功且值得重跑的批次（最近的一条 state != completed 或含 pending 的批）。 */
    fun recoverable(batches: List<Batch>): Batch? =
        batches.lastOrNull { it.pendingHandles().isNotEmpty() }
}

/** 批量结果行文案（成功 / 失败 / 未处理的分段与可重试口径）。 */
internal fun resultText(
    ok: Int,
    failed: Int,
    unprocessed: Int,
    cancelled: Boolean
): String {
    val head = if (cancelled) "批量已取消" else "批量完成"
    val parts = ArrayList<String>()
    parts.add("成功 $ok")
    if (failed > 0) parts.add("失败 $failed")
    if (unprocessed > 0) parts.add("未处理 $unprocessed")
    val suffix = when {
        failed > 0 && unprocessed > 0 -> "（失败与未处理已保留选中，可重试）"
        failed > 0 -> "（失败已保留选中，可重试）"
        unprocessed > 0 -> "（未处理已保留选中，可重试）"
        else -> ""
    }
    return head + "：" + parts.joinToString(" · ") + suffix
}
