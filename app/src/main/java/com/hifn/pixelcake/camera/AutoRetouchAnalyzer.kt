package com.hifn.pixelcake.camera

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import com.hifn.pixelcake.arw.ArwPreviewDecoder
import com.hifn.pixelcake.core.camera.AutoRetouchPolicy
import com.hifn.pixelcake.core.decode.Decoder
import com.hifn.pixelcake.core.edit.AutoParams
import com.hifn.pixelcake.core.edit.EditParams
import com.hifn.pixelcake.core.edit.RetouchMask
import com.hifn.pixelcake.core.edit.RetouchState
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.core.ml.MlFaceProvider
import com.hifn.pixelcake.core.ml.MlMaskProvider
import com.hifn.pixelcake.diag.DebugLog
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException

/**
 * 自动出片的单张分析（批次B，审计 01 P1-1 / 02 P1-1）：
 * 下载文件 → 代理图 → 人脸检测 + 皮肤分割 → [AutoRetouchPolicy] 决策 →
 * [AutoParams] 小幅修正。渲染/导出仍归 [CameraBatch]。
 *
 * ## 两条代理路径
 *
 * - **JPEG/HEIF**：调用方已解码全幅（方向已烘焙），这里只把全幅缩到
 *   [PROXY_LONG_EDGE] 做分析 —— 不二次解码，宽高比与渲染目标恒一致；
 * - **RAW**：取 ARW 内嵌预览（[ArwPreviewDecoder]，不走 LibRaw 线性母版，
 *   避免为分析再付一次全幅解码的内存/时间），再按文件 EXIF 方向烘焙旋转，
 *   使代理坐标与 LibRaw flip 后的渲染坐标同向。方向对不上时宽高比检查
 *   会把这张降级为仅调色（见 [AutoRetouchPolicy.Inputs.proxyAspectOk]），
 *   宁可不磨也不把蒙版贴错位置。真机验收点：竖拍 RAW 的日志里
 *   `proxy` 应为竖幅、`status=已精修`。
 *
 * ## 内存
 *
 * 代理 ≤1024 长边（≈3MB），统计采样只读代理像素；蒙版是 256² 低分网格
 * 按需采样，**不物化全幅蒙版**（33MP 全幅 FloatArray ≈131MB，见 FloatGrid）。
 * 分析在渲染之前完成并回收代理，峰值不与全幅渲染叠加（JPEG 路径全幅已在
 * 手时代理只有 3MB，可忽略）。
 *
 * ## 降级
 *
 * 任何一步失败都收敛为「仅调色 + 原因」，绝不抛异常毁掉整批
 * （[CancellationException] 除外）；状态与原因进 CAMERA 日志与诊断行，
 * 不静默降级。
 */
object AutoRetouchAnalyzer {

    /** 分析代理图长边。256 分割 / 192 人脸的输入都远小于它，1024 足够且快。 */
    const val PROXY_LONG_EDGE = 1024

    /**
     * 分析结果：渲染三件套（参数/精修状态/蒙版）+ 状态与日志字段。
     *
     * [mask] 仅在已精修时非 null；仅调色时为 null —— 沿用全仓约定
     * 「null = 皮肤算子不执行」，追色不依赖蒙版、照常执行。
     */
    data class Outcome(
        val params: EditParams,
        val retouch: RetouchState,
        val mask: RetouchMask?,
        val plan: AutoRetouchPolicy.Plan,
        val faceCount: Int?,
        val topScore: Float,
        val coverage: Float,
        val exposureDeltaEv: Float,
        val temperatureDelta: Float,
        val analyzeMs: Long,
        /** 代理图尺寸：渲染成片后据此严格核对方向（允许 90° 差异的宽松版见 AutoRetouchPolicy.aspectMatches）。 */
        val proxyW: Int = 0,
        val proxyH: Int = 0
    ) {
        /** 诊断行用的一句话状态，如「已精修（多人：磨皮降档、液化禁用）」。 */
        val statusText: String get() = "${plan.status.label}（${plan.reason}）"
    }

    /**
     * 分析一张已下载的照片。
     *
     * @param file 下载落盘的临时文件（RAW 代理与 EXIF 方向从这里读）
     * @param decoded JPEG/HEIF 路径已解码的全幅（方向已烘焙）；RAW 传 null
     * @param targetW 渲染目标宽（RAW 传相机自报尺寸，未知传 0）；只用于宽高比核对
     * @param targetH 渲染目标高（同上）
     */
    suspend fun analyze(
        context: Context,
        file: File,
        photo: CameraPhoto,
        preset: Preset,
        autoEnabled: Boolean,
        targetW: Int,
        targetH: Int,
        decoded: Bitmap?
    ): Outcome {
        val t0 = System.currentTimeMillis()
        fun done(
            plan: AutoRetouchPolicy.Plan,
            params: EditParams = preset.params,
            mask: RetouchMask? = null,
            faceCount: Int? = null,
            topScore: Float = 0f,
            coverage: Float = 0f,
            exposureDeltaEv: Float = 0f,
            temperatureDelta: Float = 0f,
            proxySize: String = "-",
            proxyW: Int = 0,
            proxyH: Int = 0
        ): Outcome {
            val ms = System.currentTimeMillis() - t0
            // 每张一条分析日志（禁止逐像素/逐帧）：真机回传后靠这一行核对
            // 人脸数/置信/覆盖率/修正量/降级原因是否与画面相符。
            DebugLog.i(
                DebugLog.TAG_CAMERA, "auto retouch analyze",
                mapOf(
                    "file" to photo.filename, "handle" to photo.handle,
                    "auto" to autoEnabled, "proxy" to proxySize,
                    "faces" to (faceCount?.toString() ?: "unavailable"),
                    "topScore" to fmt(topScore),
                    "coveragePct" to fmt(coverage * 100f),
                    "status" to plan.status.label, "reason" to plan.reason,
                    "smoothing" to fmt(plan.smoothing), "liquify" to "off",
                    "colorRef" to plan.colorTransfer.refId,
                    "colorIntensity" to fmt(plan.colorTransfer.intensity),
                    "expDeltaEv" to fmt(exposureDeltaEv),
                    "tempDelta" to fmt(temperatureDelta),
                    "analyzeMs" to ms
                )
            )
            return Outcome(
                params = params,
                retouch = plan.toRetouchState(preset.retouch),
                mask = mask,
                plan = plan,
                faceCount = faceCount,
                topScore = topScore,
                coverage = coverage,
                exposureDeltaEv = exposureDeltaEv,
                temperatureDelta = temperatureDelta,
                analyzeMs = ms,
                proxyW = proxyW,
                proxyH = proxyH
            )
        }

        fun toningOnly(reason: String): Outcome = done(
            plan = AutoRetouchPolicy.plan(
                AutoRetouchPolicy.Inputs(
                    autoEnabled = autoEnabled,
                    faceCount = null,
                    topScore = 0f,
                    maskAvailable = false,
                    coverage = 0f,
                    proxyAspectOk = true,
                    presetRetouch = preset.retouch
                )
            ).copy(reason = reason)
        )

        if (!autoEnabled) return toningOnly("自动精修已关闭")

        var proxy: Bitmap? = null
        var ownProxy = false
        try {
            // —— 代理图 ——
            if (decoded != null) {
                val longEdge = maxOf(decoded.width, decoded.height)
                if (longEdge <= PROXY_LONG_EDGE) {
                    proxy = decoded
                } else {
                    val scale = PROXY_LONG_EDGE.toFloat() / longEdge
                    proxy = Bitmap.createScaledBitmap(
                        decoded,
                        (decoded.width * scale).toInt().coerceAtLeast(1),
                        (decoded.height * scale).toInt().coerceAtLeast(1),
                        true
                    )
                    ownProxy = proxy !== decoded
                }
            } else {
                val preview = ArwPreviewDecoder.decodePreview(
                    context, Uri.fromFile(file), PROXY_LONG_EDGE
                ) ?: return toningOnly("RAW 内嵌预览不可用")
                val orientation = readOrientation(file)
                val oriented = Decoder.applyExifOrientation(preview, orientation)
                if (oriented !== preview) preview.recycle()
                proxy = oriented
                ownProxy = true
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "auto retouch raw proxy",
                    mapOf(
                        "file" to photo.filename, "orientation" to orientation,
                        "proxy" to "${oriented.width}x${oriented.height}",
                        "target" to "${targetW}x${targetH}"
                    )
                )
            }
            val bmp = proxy ?: return toningOnly("代理图不可用")
            val proxySize = "${bmp.width}x${bmp.height}"

            // 宽高比核对：代理与渲染目标的画幅对不上 ⇒ 蒙版坐标不可信。允许 90° 的差异 ——
            // 相机在 ObjectInfo 里上报的可能是未旋转的传感器尺寸，竖拍 RAW 不能因此被误降级；
            // 真正同向与否在渲染成片之后再严格核一次（CameraBatch）。
            // 目标尺寸未知（相机没报）时不拦，靠真机日志核对。
            val aspectOk = AutoRetouchPolicy.aspectMatches(bmp.width, bmp.height, targetW, targetH)

            // ML 缓存 key 必须区分内容：句柄+文件名+体积，同一张重处理可命中，
            // 不同照片绝不串图（Provider 是单槽缓存，key 撞了会拿别人的蒙版）。
            val key = "batch:h${photo.handle}:${photo.filename}:${photo.sizeBytes}:${file.length()}"
            val faces = MlFaceProvider.facesFor(context, bmp, key)
            val mask = MlMaskProvider.skinMaskFor(context, bmp, key)
            val coverage = if (mask != null) maskCoverage(mask, bmp.width, bmp.height) else 0f
            val stats = if (mask != null) skinStats(bmp, mask, coverage) else null

            // 置信门槛看「最可信的脸」而不是第一张（列表按面积降序，见 AutoRetouchPolicy.topScore）
            val top = AutoRetouchPolicy.topScore(faces?.map { it.score }.orEmpty())
            val plan = AutoRetouchPolicy.plan(
                AutoRetouchPolicy.Inputs(
                    autoEnabled = true,
                    faceCount = faces?.size,
                    topScore = top,
                    maskAvailable = mask != null,
                    coverage = coverage,
                    proxyAspectOk = aspectOk,
                    presetRetouch = preset.retouch
                )
            )

            // 自动参数修正只在已精修时叠加：仅调色就老老实实只用预设，
            // 降级矩阵保持一条线，状态行也好解释。
            val corrected = if (plan.status == AutoRetouchPolicy.Status.REFINED) {
                AutoParams.correct(preset.params, stats)
            } else {
                AutoParams.Result(preset.params, 0f, 0f)
            }

            // v0.9.8 详细日志：皮肤统计与修正量 —— 真机核对「为什么曝光没动 / 白平衡修了多少」
            // 时先看这一行（sRGB 均值、线性亮度、覆盖率、是否可信、最终 EV / 温度修正）。
            if (stats != null) {
                DebugLog.v(
                    DebugLog.TAG_CAMERA, "auto retouch skin stats",
                    mapOf(
                        "file" to photo.filename,
                        "meanR" to fmt(stats.meanR), "meanG" to fmt(stats.meanG), "meanB" to fmt(stats.meanB),
                        "luma" to fmt(stats.luma), "lumaLinear" to fmt(stats.lumaLinear),
                        "coverage" to fmt(stats.coverage), "reliable" to stats.reliable,
                        "expDeltaEv" to fmt(corrected.exposureDeltaEv),
                        "tempDelta" to fmt(corrected.temperatureDelta)
                    )
                )
            } else {
                DebugLog.v(
                    DebugLog.TAG_CAMERA, "auto retouch skin stats",
                    mapOf("file" to photo.filename, "stats" to "unavailable")
                )
            }

            return done(
                plan = plan,
                params = corrected.params,
                mask = if (plan.status == AutoRetouchPolicy.Status.REFINED) mask else null,
                faceCount = faces?.size,
                topScore = top,
                coverage = coverage,
                exposureDeltaEv = corrected.exposureDeltaEv,
                temperatureDelta = corrected.temperatureDelta,
                proxySize = proxySize,
                proxyW = bmp.width,
                proxyH = bmp.height
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "auto retouch analyze failed -> toning only",
                mapOf(
                    "file" to photo.filename, "handle" to photo.handle,
                    "err" to (t.message ?: t.javaClass.simpleName)
                )
            )
            return toningOnly("分析失败：${t.javaClass.simpleName}")
        } finally {
            if (ownProxy) proxy?.recycle()
        }
    }

    /** 读下载文件的 EXIF 方向；失败按无需旋转（宽高比检查兜底）。 */
    private fun readOrientation(file: File): Int = try {
        ExifInterface(file.absolutePath).getAttributeInt(
            ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL
        )
    } catch (t: Throwable) {
        DebugLog.w(
            DebugLog.TAG_CAMERA, "auto retouch exif orientation read failed",
            mapOf("file" to file.name, "err" to (t.message ?: t.javaClass.simpleName))
        )
        ExifInterface.ORIENTATION_NORMAL
    }

    /** 蒙版覆盖率近似：在代理坐标上均匀采样 96×N 个点取均值。 */
    private fun maskCoverage(mask: RetouchMask, w: Int, h: Int): Float {
        if (w <= 0 || h <= 0) return 0f
        val nx = 96
        val ny = (96f * h / w).toInt().coerceIn(16, 192)
        var sum = 0f
        for (iy in 0 until ny) {
            val y = ((iy + 0.5f) / ny * h).toInt().coerceIn(0, h - 1)
            for (ix in 0 until nx) {
                val x = ((ix + 0.5f) / nx * w).toInt().coerceIn(0, w - 1)
                sum += mask.sample(x, y)
            }
        }
        return sum / (nx * ny)
    }

    /**
     * 皮肤加权颜色统计（原图代理，未编辑）：步长采样 + 蒙版权重。
     * 只读代理像素（≤1024 长边），不碰全幅。
     */
    private fun skinStats(proxy: Bitmap, mask: RetouchMask, coverage: Float): AutoParams.SkinStats? {
        val w = proxy.width
        val h = proxy.height
        if (w <= 0 || h <= 0) return null
        val pixels = IntArray(w * h)
        proxy.getPixels(pixels, 0, w, 0, 0, w, h)
        var weightSum = 0.0
        var rSum = 0.0
        var gSum = 0.0
        var bSum = 0.0
        val step = 4
        var y = 0
        while (y < h) {
            var x = 0
            while (x < w) {
                val weight = mask.sample(x, y)
                if (weight > 0.05f) {
                    val p = pixels[y * w + x]
                    weightSum += weight
                    rSum += weight * ((p shr 16) and 0xff) / 255.0
                    gSum += weight * ((p shr 8) and 0xff) / 255.0
                    bSum += weight * (p and 0xff) / 255.0
                }
                x += step
            }
            y += step
        }
        if (weightSum <= 0.0) return null
        return AutoParams.SkinStats(
            meanR = (rSum / weightSum).toFloat(),
            meanG = (gSum / weightSum).toFloat(),
            meanB = (bSum / weightSum).toFloat(),
            coverage = coverage
        )
    }

    private fun fmt(v: Float): String = String.format(Locale.US, "%.3f", v)
}
