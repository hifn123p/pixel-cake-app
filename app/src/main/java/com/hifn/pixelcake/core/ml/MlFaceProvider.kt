package com.hifn.pixelcake.core.ml

import android.content.Context
import android.graphics.Bitmap
import com.hifn.pixelcake.diag.DebugLog

/**
 * 人脸检测的进程级提供者（P1p-2b）。
 *
 * 职责与 [MlMaskProvider] 对齐：
 * 1. **懒加载**模型（首次真正需要时才建，避免拖慢冷启动）；GPU→CPU 级联在 [LiteRtFaceDetector] 内完成；
 * 2. **每图一次检测 + 缓存**：以调用方给的 [key] 标识源图，预览与导出复用同一结果；
 * 3. **降级**：模型缺失 / 推理失败 → 返回 `null`，调用方回退「按蒙版质心猜」（P1 行为）；
 *    发生 `OutOfMemoryError` 则**本会话直接关闭**人脸检测，避免反复触发；
 * 4. 全程打 [DebugLog.TAG_ML] 日志。
 *
 * **不持有 Bitmap**：只缓存几张脸的小对象；letterbox 用的临时 Bitmap 用完即回收。
 *
 * ⚠️ **与蒙版 provider 的关键差异 —— `null` 与「空列表」语义不同**：
 * - `null`：检测**不可用**（模型没起来 / 推理失败）⇒ 调用方应**降级**；
 * - `emptyList()`：检测**成功但图里没有人脸** ⇒ 调用方同样要降级，但这是「正常的无人脸」，
 *   两者对调用方的处理恰好一致（都回退质心），区分开只是为了日志与排障。
 */
object MlFaceProvider {

    private var model: FaceDetector? = null
    private var modelResolved = false

    /** OOM 等致命失败后置位：本会话不再尝试人脸检测。 */
    private var disabled = false

    private var cacheKey: String? = null
    private var cacheFaces: List<FaceDetection>? = null

    /** 已加载模型的加速器名（`GPU` / `CPU`）；未加载时为 `null`。 */
    val accelerator: String? get() = model?.acceleratorName

    // ———— 只读状态（UI 3.0 §N「端侧模型中心」，与 MlMaskProvider 同款）————

    /** 模型实例是否已解析出来。 */
    val isModelResolved: Boolean get() = modelResolved

    /** 本会话已放弃人脸检测（致命失败）。 */
    val isDisabled: Boolean get() = disabled

    /** 当前缓存 key 前 24 位（诊断展示用）；null = 本会话还没检测过。 */
    val cachedKeyForUi: String? get() = cacheKey?.take(24)

    /** 模型中心（UI 3.0 §N）的行数据：键 = 展示名，值 = 展示值。只读快照。 */
    fun diagnostics(): Map<String, String> = mapOf(
        "模型已加载" to (model != null).toString(),
        "加速器" to (accelerator ?: "未加载"),
        "本会话禁用" to disabled.toString(),
        "缓存键" to (cachedKeyForUi ?: "无")
    )

    /**
     * 对 [src] 做一次人脸检测，结果按**面积降序**（最大脸在前）。
     *
     * `@Synchronized`：预览重渲与导出可能并发进入（都在 `Dispatchers.Default`），
     * 串行化避免同一 key 被重复推理、缓存字段被交错写坏。
     *
     * @param key 源图标识（应区分 URI、尺寸及位图实例/内容代次）；相同 key 命中缓存
     * @return 见类 KDoc 对 `null` / 空列表的区分；**不抛异常**
     */
    @Synchronized
    fun facesFor(context: Context, src: Bitmap, key: String): List<FaceDetection>? {
        if (disabled) return null
        if (cacheFaces != null && cacheKey == key) return cacheFaces

        val detector = ensureModel(context) ?: return null
        return try {
            val side = detector.side
            if (src.width <= 0 || src.height <= 0) return null
            val t = LetterboxTransform(src.width, src.height, side, side)

            // 边框预置为 letterbox 规定的补齐色（黑），与 [-1,1] 归一化口径一致
            val argb = IntArray(side * side) { LetterboxTransform.BORDER_ARGB }
            // ⚠️ getPixels 签名是 (pixels, offset, stride, x, y, w, h)：offset 是
            // **数组**偏移、x/y 是源图原点。批次B 审计发现旧写法把 letterbox 的
            // offsetX/offsetY 传进了 x/y —— 非方形图会越界抛异常被 catch 成
            // 「检测不可用」，人脸检测在横/竖幅图上实际从未跑通。正确写法：
            // 数组偏移 = offsetY*side+offsetX，源图原点恒 (0,0)。
            val arrayOffset = t.offsetY * side + t.offsetX
            if (t.scaledW == src.width && t.scaledH == src.height) {
                src.getPixels(argb, arrayOffset, side, 0, 0, src.width, src.height)
            } else {
                val scaled = Bitmap.createScaledBitmap(src, t.scaledW, t.scaledH, true)
                scaled.getPixels(argb, arrayOffset, side, 0, 0, t.scaledW, t.scaledH)
                if (scaled !== src) scaled.recycle()
            }

            val norms = detector.detect(argb) ?: return null
            val faces = norms.map { t.toSource(it) }.sortedByDescending { it.area }
            cacheKey = key
            cacheFaces = faces
            DebugLog.i(
                DebugLog.TAG_ML,
                "face detect ready",
                mapOf(
                    "key" to key,
                    "count" to faces.size,
                    "accel" to detector.acceleratorName,
                    // 最大脸的像素尺寸与分数 —— 真机核对「框住的是不是脸」的关键线索。
                    // maxScore = 全部脸里的最高分：自动精修的置信门槛用的是它，
                    // 列表按面积降序，topScore（最大的脸）可能比它低。
                    "topW" to (faces.firstOrNull()?.width ?: -1f),
                    "topH" to (faces.firstOrNull()?.height ?: -1f),
                    "topScore" to (faces.firstOrNull()?.score ?: -1f),
                    "maxScore" to (faces.maxOfOrNull { it.score } ?: -1f),
                ),
            )
            // v0.9.8 详细日志：每张脸的框与分数（真机核对「框住的是不是脸、分数够不够门槛」）
            if (faces.isNotEmpty()) {
                DebugLog.v(
                    DebugLog.TAG_ML, "face boxes",
                    mapOf(
                        "key" to key,
                        "boxes" to faces.joinToString("; ") {
                            "%.0f,%.0f-%.0f,%.0f@%.2f".format(it.xmin, it.ymin, it.xmax, it.ymax, it.score)
                        }
                    )
                )
            }
            faces
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) {
                disabled = true
                DebugLog.e(DebugLog.TAG_ML, "OOM -> face detect disabled for this session", mapOf("key" to key))
            } else {
                DebugLog.e(
                    DebugLog.TAG_ML,
                    "face detect failed",
                    mapOf("key" to key, "err" to (t.message ?: t.javaClass.simpleName)),
                )
            }
            null
        }
    }

    /** 同步懒加载（重复调用只解析一次）。 */
    private fun ensureModel(context: Context): FaceDetector? {
        model?.let { return it }
        synchronized(this) {
            model?.let { return it }
            if (modelResolved) return null
            modelResolved = true
            val m = LiteRtFaceDetector.createOrNull(context.applicationContext)
            model = m
            if (m == null) {
                DebugLog.w(
                    DebugLog.TAG_ML,
                    "face detector unavailable -> callers fall back to mask centroid",
                )
            } else {
                DebugLog.i(
                    DebugLog.TAG_ML,
                    "face detector loaded",
                    mapOf("accel" to m.acceleratorName, "side" to m.side, "asset" to LiteRtFaceDetector.MODEL_ASSET),
                )
            }
            return m
        }
    }

    /** 源图变了（重新打开/换图）时调用，丢掉上一次的缓存。 */
    @Synchronized
    fun invalidate() {
        cacheKey = null
        cacheFaces = null
        // R2：与分割模型对齐——换图时允许重试，不再「一次 OOM 后整局永久停用」。
        disabled = false
    }
}
