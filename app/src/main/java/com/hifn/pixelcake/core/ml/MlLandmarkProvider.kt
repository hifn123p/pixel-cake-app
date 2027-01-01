package com.hifn.pixelcake.core.ml

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import com.hifn.pixelcake.diag.DebugLog

/**
 * 人脸关键点的进程级提供者（批次 F），与 [MlFaceProvider] / [MlMaskProvider] 对齐：
 * 懒加载、每图一次 + 单槽缓存、失败降级不抛异常、OOM 本会话关闭、全程 ML 日志。
 *
 * ## 输入与逐脸
 *
 * 关键点模型不自己找脸：调用方先经 [MlFaceProvider] 拿到检测框，本 provider
 * 对**每张脸**按 [LandmarkRoi]（框放大 1.5× 方裁剪）各跑一次推理 —— 多人逐脸
 * 天然成立，上限 [MAX_FACES]（超出按面积序截断并日志标注，不静默）。
 * presence 低于门槛的脸整张丢弃（点位不可信时宁可不修，见 [FaceLandmarkDecode]）。
 *
 * ## 降级语义（与 MlFaceProvider 同口径）
 *
 * - `null`：模型不可用 / 推理失败 ⇒ 调用方标注「关键点不可用」，对应算子不执行；
 * - `emptyList()`：模型跑通但无脸通过 presence 门槛（或调用方没给检测框）；
 * - 非空：逐脸关键点（归一化坐标，顺序与传入检测框的面积序一致，丢弃的脸不占位）。
 */
object MlLandmarkProvider {

    /** 单图最多处理的人脸数（逐脸一次推理；联机合影 8 张足够，超出截断并标注）。 */
    const val MAX_FACES = 8

    private var model: FaceLandmarkModel? = null
    private var modelResolved = false
    private var disabled = false

    private var cacheKey: String? = null
    private var cacheLandmarks: List<FaceLandmarks>? = null

    /** 已加载模型的加速器名；未加载时为 `null`。 */
    val accelerator: String? get() = model?.acceleratorName

    val isModelResolved: Boolean get() = modelResolved
    val isDisabled: Boolean get() = disabled
    val cachedKeyForUi: String? get() = cacheKey?.take(24)

    /** 模型中心（UI 3.0 §N）的行数据：只读快照，与另两个 provider 同款。 */
    fun diagnostics(): Map<String, String> = mapOf(
        "模型已加载" to (model != null).toString(),
        "加速器" to (accelerator ?: "未加载"),
        "本会话禁用" to disabled.toString(),
        "缓存键" to (cachedKeyForUi ?: "无"),
        "缓存脸数" to (cacheLandmarks?.size?.toString() ?: "无")
    )

    /**
     * 对 [src] 上已检测到的 [faces] 逐脸求关键点。
     *
     * @param key 源图标识（与 MlFaceProvider 同一 key 体系）；相同 key 命中缓存
     * @param faces 检测框（源图像素坐标，[MlFaceProvider.facesFor] 的产物）
     * @return 见类 KDoc 的 null / 空列表区分；**不抛异常**
     */
    @Synchronized
    fun landmarksFor(
        context: Context,
        src: Bitmap,
        key: String,
        faces: List<FaceDetection>
    ): List<FaceLandmarks>? {
        if (disabled) return null
        if (cacheLandmarks != null && cacheKey == key) return cacheLandmarks
        if (faces.isEmpty() || src.width <= 0 || src.height <= 0) return emptyList()

        val landmarkModel = ensureModel(context) ?: return null
        return try {
            val side = landmarkModel.side
            val crop = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(crop)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val argb = IntArray(side * side)
            val result = ArrayList<FaceLandmarks>()
            val capped = faces.take(MAX_FACES)
            var droppedLowPresence = 0
            for (face in capped) {
                val roi = LandmarkRoi.fromFaceBox(face.xmin, face.ymin, face.xmax, face.ymax)
                drawRoi(canvas, src, roi, side, paint)
                crop.getPixels(argb, 0, side, 0, 0, side, side)
                val raw = landmarkModel.detect(argb) ?: run {
                    crop.recycle()
                    return null
                }
                val decoded = FaceLandmarkDecode.decode(
                    raw.landmarks, raw.presenceLogit, roi, src.width, src.height
                )
                if (decoded == null) droppedLowPresence++ else result.add(decoded)
            }
            crop.recycle()
            cacheKey = key
            cacheLandmarks = result
            DebugLog.i(
                DebugLog.TAG_ML,
                "face landmarks ready",
                mapOf(
                    "key" to key,
                    "facesIn" to faces.size,
                    "facesOut" to result.size,
                    "droppedLowPresence" to droppedLowPresence,
                    "truncated" to (faces.size > MAX_FACES),
                    "accel" to landmarkModel.acceleratorName,
                    "presence" to result.joinToString(",") { "%.3f".format(it.presence) }
                )
            )
            result
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) {
                disabled = true
                DebugLog.e(
                    DebugLog.TAG_ML,
                    "OOM -> face landmarks disabled for this session",
                    mapOf("key" to key)
                )
            } else {
                DebugLog.e(
                    DebugLog.TAG_ML,
                    "face landmarks failed",
                    mapOf("key" to key, "err" to (t.message ?: t.javaClass.simpleName))
                )
            }
            null
        }
    }

    /**
     * 把 ROI 方裁剪画进 256×256 画布：ROI 越出图界的部分补黑（与 letterbox 同口径），
     * 图内部分按比例落到画布对应子矩形 —— 解码的坐标换算因此恒成立，不因贴边而漂移。
     */
    private fun drawRoi(canvas: Canvas, src: Bitmap, roi: LandmarkRoi, side: Int, paint: Paint) {
        canvas.drawColor(0xff000000.toInt())
        val srcLeft = roi.left.coerceAtLeast(0f)
        val srcTop = roi.top.coerceAtLeast(0f)
        val srcRight = (roi.left + roi.side).coerceAtMost(src.width.toFloat())
        val srcBottom = (roi.top + roi.side).coerceAtMost(src.height.toFloat())
        if (srcRight <= srcLeft || srcBottom <= srcTop) return
        val scale = side / roi.side
        val dst = RectF(
            (srcLeft - roi.left) * scale,
            (srcTop - roi.top) * scale,
            (srcRight - roi.left) * scale,
            (srcBottom - roi.top) * scale
        )
        val srcRect = Rect(
            srcLeft.toInt(), srcTop.toInt(),
            srcRight.toInt().coerceAtLeast(srcLeft.toInt() + 1),
            srcBottom.toInt().coerceAtLeast(srcTop.toInt() + 1)
        )
        canvas.drawBitmap(src, srcRect, dst, paint)
    }

    private fun ensureModel(context: Context): FaceLandmarkModel? {
        model?.let { return it }
        synchronized(this) {
            model?.let { return it }
            if (modelResolved) return null
            modelResolved = true
            val m = LiteRtFaceLandmarkModel.createOrNull(context.applicationContext)
            model = m
            if (m == null) {
                DebugLog.w(
                    DebugLog.TAG_ML,
                    "face landmark model unavailable -> eye/teeth/shaping degraded"
                )
            } else {
                DebugLog.i(
                    DebugLog.TAG_ML,
                    "face landmark model loaded",
                    mapOf("accel" to m.acceleratorName, "asset" to LiteRtFaceLandmarkModel.MODEL_ASSET)
                )
            }
            return m
        }
    }

    /** 源图变了（重新打开/换图）时调用，丢掉上一次的缓存。 */
    @Synchronized
    fun invalidate() {
        cacheKey = null
        cacheLandmarks = null
        // R2：与分割模型对齐——换图时允许重试，不再「一次 OOM 后整局永久停用」。
        disabled = false
    }
}
