package com.hifn.pixelcake.camera

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import com.hifn.pixelcake.core.camera.AutoRetouchPolicy
import com.hifn.pixelcake.core.decode.Decoder
import com.hifn.pixelcake.core.decode.ExportFormat
import com.hifn.pixelcake.core.decode.Exporter
import com.hifn.pixelcake.core.edit.AutoPipelineOptions
import com.hifn.pixelcake.core.edit.EditEngine
import com.hifn.pixelcake.core.edit.RetouchScale
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.diag.DebugLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * P2 PoC-5：相机批量流水线 —— 「拉图 → 分析 → 套预设+自动精修 → 导出到相册」。
 *
 * 批次B（审计 01 P1-1 / 02 P1-1）：下载后先经 [AutoRetouchAnalyzer] 生成代理图
 * 做人脸检测 + 皮肤分割，磨皮（保守强度）+ 预设追色真实执行，不再 `mask=null`
 * 只调色；无人脸/模型不可用/置信低时降级为仅调色并在状态行与日志标注原因。
 * 液化在自动流水线恒关（见 `AutoRetouchPolicy` 的取舍说明）。
 *
 * 每张照片的临时文件在**导出后立即删除**，所以无论拉多少张，峰值磁盘占用只有一张的量级。
 * 另有 [pruneOldFiles] 兜底清理超过 1 小时的残留（单张拉取进编辑器的那一份会留到编辑结束）。
 *
 * 复用 P1 管线，零算法改动：
 * - RAW：`EditEngine.renderLinearFile`（边解码边分带渲染，不把整幅线性图搬进堆）
 * - JPEG/HEIF：`Decoder.decodeFullRes` → `renderIntoSrgb`（人像精修与细节都已在该入口内部，
 *   阶段顺序与编辑器导出、RAW 路径完全同序）
 *
 * **取消语义**：只在**文件边界**判断取消。中途停止 `GetObject` 的数据阶段会让数据流与响应错位、
 * 会话必须废弃，因此不做「半张拉取就中断」。
 */
object CameraBatch {

    private const val CACHE_DIR = "camera"
    private const val STALE_FILE_MS = 60L * 60L * 1000L
    private const val JPEG_QUALITY = 92

    /** 进度快照（UI 直接渲染）。 */
    data class Progress(
        val index: Int,
        val total: Int,
        val filename: String,
        val stage: String,
        val bytesDone: Long = 0L,
        val bytesTotal: Long = 0L
    ) {
        val percent: Int
            get() = if (bytesTotal <= 0L) 0 else ((bytesDone * 100L) / bytesTotal).toInt()

        fun text(): String = when {
            stage == "拉取中" && bytesTotal > 0L ->
                "($index/$total) $filename · 拉取中 $percent%（${bytesDone / 1024 / 1024}MB / ${bytesTotal / 1024 / 1024}MB）"
            else -> "($index/$total) $filename · $stage"
        }
    }

    /**
     * 单张结果。
     *
     * @param handle 相机对象句柄（系留重试/已导出记账按句柄对齐，不再靠文件名猜）
     * @param status 精修状态文案，如「已精修（单人精修）」「仅调色（未检测到人脸）」；
     *   拉取阶段就失败时为空
     * @param retryable 失败是否值得系留下一轮重拉（审计 01 P1-2）：
     *   拉取/导出失败为 true；解码/渲染失败是确定性失败，重拉只会重复烧 USB 与电量
     */
    data class ItemResult(
        val filename: String,
        val ok: Boolean,
        val outUri: String?,
        val message: String,
        val elapsedMs: Long,
        val handle: Int = 0,
        val status: String = "",
        val retryable: Boolean = false,
        /** 批次 J：修后代理图落盘绝对路径（长边 ≤1440，供现场预览/胶片条/重启后恢复）。 */
        val proxyPath: String? = null,
        /** 机身原图代理图路径（用于现场修前/修后对比）。 */
        val originalPath: String? = null,
        /** 出片参数摘要（预设 + 关键参数），供参数记录展示。 */
        val paramSummary: String = ""
    )

    /** 一批的结果。 */
    data class Summary(
        val items: List<ItemResult>,
        val cancelled: Boolean,
        val elapsedMs: Long
    ) {
        val okCount: Int get() = items.count { it.ok }

        fun summaryLines(): List<String> {
            val out = ArrayList<String>()
            out.add(
                "批量完成：成功 $okCount / 共 ${items.size} 张，耗时 ${elapsedMs} ms" +
                    if (cancelled) "（已取消，剩余未处理）" else ""
            )
            for (item in items) {
                out.add(
                    if (item.ok) {
                        val status = if (item.status.isNotEmpty()) " · ${item.status}" else ""
                        "  · ${item.filename} → 已导出$status（${item.elapsedMs} ms）"
                    } else {
                        "  · ${item.filename} → 失败：${item.message}"
                    }
                )
            }
            return out
        }
    }

    /**
     * 跑一批。
     *
     * @param longEdge 输出长边上限（与编辑器导出同口径，例如 `profile.fullResLongEdge`）
     * @param autoRetouch 自动 AI 精修总开关（设置项，默认开；关 = 只套预设调色+追色）
     * @param isCancelled 在每张**开始前**判断一次
     */
    suspend fun run(
        context: Context,
        session: CameraSession,
        photos: List<CameraPhoto>,
        preset: Preset,
        longEdge: Int,
        autoRetouch: Boolean = true,
        options: AutoPipelineOptions = AutoPipelineOptions(),
        jpegQuality: Int = JPEG_QUALITY,
        onProgress: (Progress) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Summary = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, CACHE_DIR)
        if (!dir.exists() && !dir.mkdirs()) {
            DebugLog.e(
                DebugLog.TAG_CAMERA, "batch item failed",
                mapOf(
                    "stage" to "准备", "err" to "无法创建缓存目录",
                    "hint" to "检查存储空间后重试"
                )
            )
            return@withContext Summary(
                items = listOf(ItemResult("（缓存目录）", false, null, "无法创建缓存目录", 0L)),
                cancelled = false,
                elapsedMs = 0L
            )
        }
        pruneOldFiles(dir)

        val startedAll = System.currentTimeMillis()
        val items = ArrayList<ItemResult>()
        var cancelled = false
        // 同一句柄只处理一次（重复选择/重复轮询不应重复下载导出）
        val queue = photos.distinctBy { it.handle }
        // 阶段0批次A 真机诊断：整批入口一行，验收时先确认「跑的是哪批、套的什么预设」。
        DebugLog.i(
            DebugLog.TAG_CAMERA, "batch start",
            mapOf(
                "total" to queue.size, "preset" to preset.name,
                "presetId" to preset.id, "longEdge" to longEdge,
                "autoRetouch" to autoRetouch,
                "wbMode" to options.wbMode.name,
                "adaptivePreset" to options.adaptivePreset,
                "anchor" to options.group.describe()
            )
        )

        // 整批兜底：任何未在单张层面处理的异常都不许穿出 run()——否则调用方 `scope.launch` 会
        // 在异常处中断、`busy` 永不复位，界面永久停在「批量处理中…」。取消信号（CancellationException）
        // 必须原样抛出，不能被兜底吞掉，否则破坏结构化并发。
        try {
            for ((index, photo) in queue.withIndex()) {
                if (isCancelled()) {
                    if (!cancelled) {
                        DebugLog.w(
                            DebugLog.TAG_CAMERA, "batch cancelled at file boundary",
                            mapOf(
                                "nextIndex" to (index + 1), "total" to queue.size,
                                "remaining" to (queue.size - index)
                            )
                        )
                    }
                    cancelled = true
                    continue
                }
                // 会话已失步/断开：继续跑只会每张立刻失败，直接收场。
                if (session.isBroken) {
                    DebugLog.w(
                        DebugLog.TAG_CAMERA, "batch stopped: session broken",
                        mapOf("sid" to session.diagId, "processed" to items.size, "total" to queue.size)
                    )
                    break
                }
                val name = targetName(photo)
                // 审计 01 P1-4：临时文件带句柄+唯一后缀，手动批量与系留自动出片
                // 即使同名照片也不会写同一文件（互斥在 Controller 层，文件层再兜底）。
                val target = File(dir, uniqueTempName(photo, System.nanoTime()))
                val itemStarted = System.currentTimeMillis()
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "batch item start",
                    mapOf(
                        "index" to (index + 1), "total" to queue.size,
                        "file" to name, "handle" to photo.handle,
                        "type" to photo.typeName(), "sizeBytes" to photo.sizeBytes,
                        "preset" to preset.name
                    )
                )

                onProgress(Progress(index + 1, queue.size, name, "拉取中"))
                val downloadStarted = System.currentTimeMillis()
                val outcome = session.download(photo.handle, target) { done, total ->
                    onProgress(Progress(index + 1, queue.size, name, "拉取中", done, total))
                }
                val downloadMs = System.currentTimeMillis() - downloadStarted

                if (!outcome.ok) {
                    DebugLog.e(
                        DebugLog.TAG_CAMERA, "batch item failed",
                        mapOf(
                            "file" to name, "handle" to photo.handle, "stage" to "拉取",
                            "err" to outcome.message, "downloadMs" to downloadMs,
                            "hint" to "检查 USB 连接与机身是否忙（写卡中），重连后重试该张"
                        )
                    )
                    runCatching { target.delete() }
                    items.add(
                        ItemResult(
                            name, false, null,
                            "拉取失败：${outcome.message}",
                            System.currentTimeMillis() - itemStarted,
                            handle = photo.handle,
                            retryable = true
                        )
                    )
                    continue
                }
                // session 层已有传输细节日志；这里记阶段耗时与落盘字节，供整批对账。
                val downloadedBytes = if (outcome.bytes > 0L) outcome.bytes else target.length()
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "batch download ok",
                    mapOf(
                        "file" to name, "handle" to photo.handle,
                        "bytes" to downloadedBytes, "downloadMs" to downloadMs,
                        "mbPerSec" to if (downloadMs > 0L) {
                            downloadedBytes * 1000L / downloadMs / 1024L / 1024L
                        } else {
                            -1L
                        }
                    )
                )

                onProgress(Progress(index + 1, queue.size, name, "分析 + 精修 + 导出"))
                // 单张兜底：渲染/解码可能抛 OOM（`Error` 也算），一律转成失败项记入 items，
                // 绝不让一张毁掉整批（PHASE_DESIGN_HISTORY.md（P2 部分） §D6「任何一步失败都返回带原因的报告」）。
                val result = try {
                    processOne(
                        context, target, photo, preset, longEdge, autoRetouch, session.storeTag,
                        options, jpegQuality
                    )
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    // processOne 内部已按阶段（渲染/导出）打过失败日志并转成失败项；
                    // 能漏到这里的是其外围异常（如进度回调），阶段只能标「处理」兜底。
                    val reason = t.javaClass.simpleName +
                        (t.message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
                    DebugLog.e(
                        DebugLog.TAG_CAMERA, "batch item failed",
                        mapOf(
                            "file" to name, "stage" to "处理", "err" to reason,
                            "hint" to "看上一条 CAMERA 失败日志的 stage 定位；整批未中断，可单独重试该张"
                        )
                    )
                    ItemResult(name, false, null, "处理失败：$reason", 0L, handle = photo.handle)
                } finally {
                    // 导完即删：批量场景峰值磁盘占用 = 一张
                    runCatching { target.delete() }
                }
                val itemMs = System.currentTimeMillis() - itemStarted
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "batch item done",
                    mapOf(
                        "index" to (index + 1), "total" to queue.size, "file" to name,
                        "ok" to result.ok, "status" to result.status,
                        "retryable" to result.retryable,
                        "downloadMs" to downloadMs,
                        "processMs" to (itemMs - downloadMs), "itemMs" to itemMs
                    )
                )
                items.add(result.copy(elapsedMs = itemMs))
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.e(
                DebugLog.TAG_CAMERA, "batch aborted",
                mapOf(
                    "stage" to "整批",
                    "err" to (t.message ?: t.javaClass.simpleName),
                    "hint" to "已完成张数见 batch summary；重连相机后对未处理张重新跑批"
                )
            )
            items.add(
                ItemResult("（批量中断）", false, null, "批量中断：${t.javaClass.simpleName}", 0L)
            )
        }

        val summary = Summary(
            items = items, cancelled = cancelled,
            elapsedMs = System.currentTimeMillis() - startedAll
        )
        DebugLog.i(
            DebugLog.TAG_CAMERA, "batch summary",
            mapOf(
                "total" to queue.size, "processed" to items.size,
                "ok" to summary.okCount, "failed" to (items.size - summary.okCount),
                "cancelled" to cancelled, "elapsedMs" to summary.elapsedMs,
                "avgItemMs" to if (items.isEmpty()) 0L else summary.elapsedMs / items.size
            )
        )
        summary
    }

    /**
     * 单张：解码/渲染 → 导出到相册。
     *
     * 阶段0批次A 诊断：渲染/导出分别计时打日志；失败（返回 null 或抛异常，含 OOM 的
     * `Error`）一律在这里按**阶段名**（渲染/导出）打 `batch item failed` 并转成失败项，
     * 不再靠 run() 的兜底猜阶段。取消（CancellationException）原样抛出，语义不变。
     * 批次B：渲染前先 [AutoRetouchAnalyzer.analyze]（代理分析→决策→参数修正），
     * 渲染吃分析给出的参数/精修状态/蒙版；仅调色时蒙版为 null（皮肤算子不执行、
     * 追色照常），状态文案随结果返回界面。单张失败不毁整批的语义不变。
     */
    private suspend fun processOne(
        context: Context,
        file: File,
        photo: CameraPhoto,
        preset: Preset,
        longEdge: Int,
        autoRetouch: Boolean,
        sessionTag: String,
        options: AutoPipelineOptions = AutoPipelineOptions(),
        jpegQuality: Int = JPEG_QUALITY
    ): ItemResult {
        val name = targetName(photo)
        var stage = "渲染"
        var status = ""
        return try {
            if (photo.isRaw) {
                // 尺寸用相机自报的原始像素算（相机没报则退化为 longEdge×longEdge，只会让半径偏小）
                val (w, h) = RetouchScale.fitLongEdge(
                    photo.info.imageWidth,
                    photo.info.imageHeight,
                    longEdge
                )
                // RAW：代理（内嵌预览）分析，全幅分带渲染；蒙版是低分网格按
                // 归一化坐标采样到渲染尺寸，不物化全幅蒙版（内存纪律）。
                stage = "分析"
                val outcome = AutoRetouchAnalyzer.analyze(
                    context, file, photo, preset, autoRetouch,
                    targetW = photo.info.imageWidth,
                    targetH = photo.info.imageHeight,
                    decoded = null,
                    options = options
                )
                status = outcome.statusText
                stage = "渲染"
                val renderStarted = System.currentTimeMillis()
                val rendered = EditEngine.renderLinearFile(
                    path = file.absolutePath,
                    maxLongSide = longEdge,
                    p = outcome.params,
                    retouch = RetouchScale.toRenderState(outcome.retouch, w, h),
                    mask = outcome.mask,
                    landmarks = outcome.landmarks
                ) { true }
                val renderMs = System.currentTimeMillis() - renderStarted
                // 渲染后的严格核对：蒙版是按代理图的最终朝向算的，成片必须与它同向。
                // 渲染前那一步为了不误伤竖拍 RAW 允许了 90° 的差异（见 AutoRetouchPolicy.aspectMatches）；
                // 到成片这里方向还是对不上，说明解码没有按 EXIF 翻转 —— 蒙版贴上去必错位，
                // 宁可多渲染一次只调色，也不出一张磨皮磨错地方的照片。
                var bitmap = rendered
                if (
                    rendered != null &&
                    outcome.mask != null &&
                    !AutoRetouchPolicy.aspectMatches(
                        outcome.proxyW, outcome.proxyH, rendered.width, rendered.height, allowRotated = false
                    )
                ) {
                    DebugLog.w(
                        DebugLog.TAG_CAMERA, "raw render orientation differs from proxy -> toning only",
                        mapOf(
                            "file" to name,
                            "proxy" to "${outcome.proxyW}x${outcome.proxyH}",
                            "render" to "${rendered.width}x${rendered.height}"
                        )
                    )
                    rendered.recycle()
                    status = "仅调色（成片方向与代理图不一致）"
                    // 方向不一致重渲：蒙版与关键点一并撤下（坐标都不可信）
                    bitmap = EditEngine.renderLinearFile(
                        path = file.absolutePath,
                        maxLongSide = longEdge,
                        p = outcome.params,
                        retouch = RetouchScale.toRenderState(outcome.retouch, w, h),
                        mask = null,
                        landmarks = emptyList()
                    ) { true }
                }
                if (bitmap == null) {
                    logItemFailed(name, stage, "RAW 渲染返回 null", renderMs)
                    ItemResult(name, false, null, "RAW 渲染失败", 0L, handle = photo.handle, status = status)
                } else {
                    // v0.9.8 详细日志：这一张到底带了什么参数进渲染（真机对照成片用）
                    logRenderParams(name, outcome, bitmap.width, bitmap.height)
                    DebugLog.i(
                        DebugLog.TAG_CAMERA, "batch render ok",
                        mapOf(
                            "file" to name, "type" to "RAW",
                            "w" to bitmap.width, "h" to bitmap.height,
                            "renderMs" to renderMs
                        )
                    )
                    try {
                        stage = "导出"
                        export(
                            context, bitmap, name, photo.handle, status, file, sessionTag,
                            presetLabel = preset.name,
                            paramSummary = summaryOfParams(preset.name, outcome.params, outcome.retouch),
                            jpegQuality = jpegQuality
                        )
                    } finally {
                        bitmap.recycle()
                    }
                }
            } else {
                val decodeStarted = System.currentTimeMillis()
                val decoded = Decoder.decodeFullRes(context, Uri.fromFile(file), longEdge)
                val decodeMs = System.currentTimeMillis() - decodeStarted
                if (decoded == null) {
                    logItemFailed(name, stage, "解码返回 null", decodeMs)
                    ItemResult(name, false, null, "解码失败", 0L, handle = photo.handle)
                } else {
                    var target: Bitmap? = null
                    try {
                        val w = decoded.bitmap.width
                        val h = decoded.bitmap.height
                        // JPEG/HEIF：全幅已解码（方向已烘焙），分析只缩代理，
                        // 不二次解码；统计看未编辑原图（审计 02 P1-3 口径）。
                        // target 全幅在分析之后才分配，峰值不与代理叠加。
                        stage = "分析"
                        val outcome = AutoRetouchAnalyzer.analyze(
                            context, file, photo, preset, autoRetouch,
                            targetW = w, targetH = h,
                            decoded = decoded.bitmap,
                            options = options
                        )
                        status = outcome.statusText
                        stage = "渲染"
                        target = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        // ⚠️ 人像精修已收进 renderIntoSrgb：阶段顺序 `调色 → 精修 → 细节`
                        // 与编辑器导出、RAW 路径完全同序（以前这里是「调色 → 细节」再补精修，
                        // 等于「先锐化再磨皮」，锐化量程被吃掉一半）。
                        // 仅调色时 outcome.mask 为 null = 皮肤算子不执行（全仓约定）。
                        val renderStarted = System.currentTimeMillis()
                        val ok = EditEngine.renderIntoSrgb(
                            target, decoded.bitmap, outcome.params,
                            RetouchScale.toRenderState(outcome.retouch, w, h), outcome.mask,
                            landmarks = outcome.landmarks
                        )
                        val renderMs = System.currentTimeMillis() - renderStarted
                        if (!ok) throw IllegalStateException("srgb render size mismatch ${w}x$h")
                        logRenderParams(name, outcome, w, h)
                        DebugLog.i(
                            DebugLog.TAG_CAMERA, "batch render ok",
                            mapOf(
                                "file" to name, "type" to photo.typeName(),
                                "w" to w, "h" to h,
                                "decodeMs" to decodeMs, "renderMs" to renderMs
                            )
                        )
                        stage = "导出"
                        export(
                            context, target, name, photo.handle, status, file, sessionTag,
                            presetLabel = preset.name,
                            paramSummary = summaryOfParams(preset.name, outcome.params, outcome.retouch),
                            jpegQuality = jpegQuality,
                            originalBitmap = decoded.bitmap
                        )
                    } finally {
                        target?.recycle()
                        decoded.bitmap.recycle()
                    }
                }
            }
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            val reason = t.javaClass.simpleName +
                (t.message?.takeIf { it.isNotBlank() }?.let { ": $it" } ?: "")
            logItemFailed(name, stage, reason, -1L)
            ItemResult(
                name, false, null, "处理失败：$reason", 0L,
                handle = photo.handle, status = status,
                // 导出阶段异常（权限/存储）值得下一轮重试；渲染/分析异常是确定性的。
                retryable = stage == "导出"
            )
        }
    }

    /**
     * v0.9.8 详细日志：一张成片进渲染时的实际参数（只在「详细调试日志」开启时落盘）。
     * 真机对照「状态行说已精修，成片看起来没变化」时，先看这一行：磨皮强度 / 半径 /
     * 曝光与白平衡修正量 / 调色基值到底是多少。
     */
    private fun logRenderParams(name: String, outcome: AutoRetouchAnalyzer.Outcome, w: Int, h: Int) {
        val p = outcome.params
        DebugLog.v(
            DebugLog.TAG_CAMERA, "batch render params",
            mapOf(
                "file" to name, "out" to "${w}x${h}",
                "status" to outcome.plan.status.label, "reason" to outcome.plan.reason,
                "smoothing" to outcome.retouch.neutralGray.strength,
                "radiusNorm" to outcome.retouch.neutralGray.radiusNorm,
                "brighten" to outcome.retouch.skinBrighten,
                "blemish" to outcome.retouch.autoBlemish,
                "landmarks" to outcome.landmarks.size,
                "underEye" to outcome.plan.underEye,
                "eyeSparkle" to outcome.plan.eyeSparkle,
                "teeth" to outcome.plan.teeth,
                "landmarkNote" to outcome.plan.landmarkNote.ifEmpty { "-" },
                "personAttr" to outcome.retouch.personAttribute.name,
                "hasMask" to (outcome.mask != null),
                "expEv" to p.exposureEv, "contrast" to p.contrast,
                "temperature" to p.temperature, "tint" to p.tint,
                "vibrance" to p.vibrance, "saturation" to p.saturation,
                "colorRef" to outcome.retouch.colorTransfer.refId,
                "colorIntensity" to outcome.retouch.colorTransfer.intensity,
                "scene" to outcome.sceneLabel,
                "presetUsed" to outcome.presetUsedId,
                "adaptFactor" to outcome.adaptiveFactor,
                "anchor" to outcome.anchorNote,
                "driftEv" to outcome.driftEv,
                "driftTemp" to outcome.driftTemp
            )
        )
    }

    /** 单张失败统一日志：阶段名 + 原因 + 下一步提示（真机验收按 stage 分流排查）。 */
    private fun logItemFailed(name: String, stage: String, reason: String, stageMs: Long) {
        DebugLog.e(
            DebugLog.TAG_CAMERA, "batch item failed",
            mapOf(
                "file" to name, "stage" to stage, "err" to reason,
                "stageMs" to stageMs,
                "hint" to when (stage) {
                    "导出" -> "检查相册权限与存储空间后单独重试该张"
                    else -> "检查文件是否完整、内存是否吃紧；RAW 可降长边后单独重试该张"
                }
            )
        )
    }

    internal fun summaryOfParams(
        presetLabel: String,
        p: com.hifn.pixelcake.core.edit.EditParams,
        rt: com.hifn.pixelcake.core.edit.RetouchState
    ): String = CameraPreviewStore.summarizeParams(
        presetLabel, p.exposureEv, p.contrast, p.temperature,
        rt.neutralGray.strength, rt.skinBrighten, rt.autoBlemish
    )

    private suspend fun export(
        context: Context,
        bitmap: Bitmap,
        name: String,
        handle: Int,
        status: String,
        source: File,
        sessionTag: String,
        presetLabel: String = "",
        paramSummary: String = "",
        jpegQuality: Int = JPEG_QUALITY,
        originalBitmap: Bitmap? = null
    ): ItemResult {
        val exportStarted = System.currentTimeMillis()
        // 回写拍摄 EXIF（机身 / 拍摄参数 / 拍摄时间）：成片进相册后还认得出是哪台相机、
        // 什么时候、用什么参数拍的。EXIF 读写失败只打 WARN、绝不让导出失败（见 Exporter）。
        val uri: Uri? = try {
            Exporter.export(
                context, bitmap, ExportFormat.JPEG, jpegQuality, exifFrom = Uri.fromFile(source)
            )
        } catch (c: kotlinx.coroutines.CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.e(
                DebugLog.TAG_CAMERA, "batch item failed",
                mapOf(
                    "file" to name, "stage" to "导出",
                    "err" to (t.javaClass.simpleName + (t.message?.let { ": $it" } ?: "")),
                    "hint" to "导出抛异常按可重试失败落账，不毁整批"
                )
            )
            null
        }
        // 批次 J：修后代理图与参数记录落盘到 filesDir/camera_previews/<机身键>（不受 cache 1 小时清理影响）；
        // 先导出再落盘，记录里带上是否导出成功，跨重连可恢复「已出片」账本。
        // 注：RAW 分支此处只有成片，无原图代理（现场对比用最近一张机身 JPEG 做参照）。
        val rec = CameraPreviewStore.save(
            context, sessionTag, handle, bitmap, originalBitmap, presetLabel, status, paramSummary,
            exported = uri != null
        )
        val exportMs = System.currentTimeMillis() - exportStarted
        return if (uri != null) {
            DebugLog.i(
                DebugLog.TAG_CAMERA, "batch export ok",
                mapOf(
                    "file" to name, "uri" to DebugLog.shortUri(uri),
                    "exportMs" to exportMs
                )
            )
            ItemResult(
                name, true, uri.toString(), "已导出", 0L, handle = handle, status = status,
                proxyPath = rec?.let {
                    java.io.File(CameraPreviewStore.dir(context, sessionTag), it.proxyFileName).absolutePath
                },
                originalPath = rec?.takeIf { it.originalFileName.isNotBlank() }
                    ?.let {
                        java.io.File(CameraPreviewStore.dir(context, sessionTag), it.originalFileName).absolutePath
                    },
                paramSummary = rec?.paramSummary ?: ""
            )
        } else {
            DebugLog.e(
                DebugLog.TAG_CAMERA, "batch item failed",
                mapOf(
                    "file" to name, "stage" to "导出", "err" to "Exporter 返回 null",
                    "stageMs" to exportMs,
                    "hint" to "检查相册权限与存储空间后单独重试该张"
                )
            )
            ItemResult(
                name, false, null, "导出失败", 0L,
                handle = handle, status = status, retryable = true
            )
        }
    }

    /**
     * 单张拉取的落盘路径（与批量同目录，统一清理）。
     * 顺手清掉超过 1 小时的残留，避免反复拉单张把缓存撑大。
     */
    fun newSingleTarget(context: Context, photo: CameraPhoto): File {
        val dir = File(context.cacheDir, CACHE_DIR)
        if (!dir.exists()) dir.mkdirs()
        pruneOldFiles(dir)
        // 与批量同口径唯一命名（审计 01 P1-4）：单张拉取与批量同名不互踩。
        return File(dir, uniqueTempName(photo, System.nanoTime()))
    }

    /**
     * 临时文件名：在 [targetName] 的扩展名前插入句柄与唯一后缀。
     * 扩展名必须保留在末尾 —— 下游靠后缀判定 RAW/JPEG 管线。
     */
    fun uniqueTempName(photo: CameraPhoto, unique: Long): String {
        val name = targetName(photo)
        val dot = name.lastIndexOf('.')
        val suffix = "_h${photo.handle}_$unique"
        return if (dot > 0) {
            name.substring(0, dot) + suffix + name.substring(dot)
        } else {
            name + suffix
        }
    }

    /**
     * 目标文件名 = [safeName] + **按类型补后缀**。
     *
     * 为什么必须补后缀：下游 `Decoder` 判定 RAW **只看后缀**（`.arw`），
     * 相机偶尔不给文件名（句柄命中却无 name），此时 `safeName` 只能给出 `cam_<handle>`，
     * 没有后缀会被当成 JPEG 走 `BitmapFactory` → 直接解码失败。按相机自报类型补一个即可。
     */
    fun targetName(photo: CameraPhoto): String {
        val base = safeName(photo.filename, photo.handle)
        if (base.contains('.')) return base
        return base + if (photo.isRaw) ".ARW" else ".JPG"
    }

    /** 清理超过 1 小时的残留（单张拉取进编辑器的文件会留到编辑结束，别误删近期文件）。 */
    private fun pruneOldFiles(dir: File) {
        val deadline = System.currentTimeMillis() - STALE_FILE_MS
        val files = dir.listFiles() ?: return
        var removed = 0
        for (file in files) {
            if (file.isFile && file.lastModified() < deadline && file.delete()) removed += 1
        }
        if (removed > 0) {
            DebugLog.i(DebugLog.TAG_CAMERA, "camera cache pruned", mapOf("removed" to removed))
        }
    }

    /**
     * 文件名清洗：**必须保留扩展名**——`.ARW` 决定走 LibRaw 线性管线，`.jpg` 决定走 sRGB 管线。
     * 相机给的文件名一般合法，这里只是防住 `:`、`/` 之类的意外字符。
     */
    fun safeName(filename: String, handle: Int): String {
        val cleaned = filename.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.')
        return if (cleaned.isEmpty()) "cam_$handle" else cleaned
    }
}
