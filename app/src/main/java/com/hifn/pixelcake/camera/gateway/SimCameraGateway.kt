package com.hifn.pixelcake.camera.gateway

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import com.hifn.pixelcake.camera.CameraBatch
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.CameraSession
import com.hifn.pixelcake.camera.CameraPreviewStore
import com.hifn.pixelcake.camera.PtpObjectInfo
import com.hifn.pixelcake.camera.PtpProtocol
import com.hifn.pixelcake.camera.SonyRemote
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.core.edit.EditEngine
import com.hifn.pixelcake.core.edit.RetouchScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sin

/**
 * 演示模式：不接相机，用**程序生成的画面**走与真机完全相同的管线。
 *
 * 存在的理由只有一个 —— **让「已连接」之后的界面在模拟器上可以被截图**。
 * USB 相机在 CI / 模拟器里不存在，没有它，「取景中 / 刚拍了一张 / 缩略图墙」这些状态
 * 在推 CI 之前永远是盲写（v0.9.6 的 UI 3.1 就是这么带着「未做视觉验收」发出去的）。
 *
 * 它只保证**界面行为**与真机一致（帧节奏 ≈ 10fps、快门后新片出现、缩略图逐张到位），
 * 不模拟任何 USB / PTP 细节。只在 debug 构建的连接页露出入口；批量出片**不写相册**。
 */
class SimCameraGateway(private val context: Context) : CameraGateway {

    private val clock = AtomicInteger(0)
    private val shotClock = AtomicInteger(0)

    @Volatile
    private var captured = false

    private val extraPhotos = ArrayList<CameraPhoto>()
    private val thumbCache = HashMap<Int, ByteArray>()

    override val label: String = "演示相机"

    override val diagId: String = "sim"

    override val remoteReady: Boolean = true

    // 演示机身三能力全开（审计 01 P0-3 的门控在演示模式下不挡任何入口）
    override val stateCapable: Boolean = true

    override val liveCapable: Boolean = true

    override val shutterCapable: Boolean = true

    override val remoteUnavailableReason: String? = null

    override val isBroken: Boolean = false

    override val simulated: Boolean = true

    @Volatile
    override var onObjectAdded: ((Int) -> Unit)? = null

    /** 卡内原有 24 张：RAW 与 JPEG 交替，新 → 旧。 */
    private val cardPhotos: List<CameraPhoto> = (1..24).map { n -> cardPhoto(n) }

    override suspend fun state(): SonyRemote.CameraState = SonyRemote.CameraState(
        batteryPercent = 78,
        shutterSpeed = (1 shl 16) or 125,
        fNumber100 = 200,
        exposureIndex = 400,
        exposureCompMilliEv = 0,
        movieRecording = false,
        liveViewStatus = 1,
        focusFound = 2,
        objectInMemory = if (captured) 0x8001 else 0,
        recordCount = 9
    )

    override suspend fun liveFrame(): ByteArray? {
        // 相机出帧有自己的节奏（真机 ≈ 100ms 一帧）；这里用延时模拟，否则循环会空转刷屏
        delay(FRAME_PERIOD_MS)
        val n = clock.incrementAndGet()
        return withContext(Dispatchers.Default) {
            SimScene.encodeJpeg(SimScene.draw(1024, 683, 0, n * 0.08f), 80)
        }
    }

    override suspend fun shutter(): CameraSession.ShutterOutcome {
        delay(350)
        captured = true
        return CameraSession.ShutterOutcome(true, "快门已触发（演示）")
    }

    override suspend fun capturedPreview(): ByteArray? {
        if (!captured) return null
        captured = false
        val n = shotClock.incrementAndGet()
        // 新片落卡：加进照片列表并通知（与真机的 ObjectAdded 事件同语义）
        val photo = shotPhoto(n)
        extraPhotos.add(0, photo)
        onObjectAdded?.invoke(photo.handle)
        return withContext(Dispatchers.Default) {
            SimScene.encodeJpeg(SimScene.draw(1200, 800, 20 + n, n * 0.4f), 84)
        }
    }

    override suspend fun photos(): List<CameraPhoto> = extraPhotos + cardPhotos

    /** 演示模式查询永不失败：返回正常列表（非 null，见接口 P0-2 约定）。 */
    override suspend fun objectHandles(): List<Int> = (extraPhotos + cardPhotos).map { it.handle }

    override suspend fun objectInfo(handle: Int): PtpObjectInfo? =
        (extraPhotos + cardPhotos).firstOrNull { it.handle == handle }?.info

    override suspend fun thumb(handle: Int): ByteArray? {
        synchronized(thumbCache) { thumbCache[handle] }?.let { return it }
        val bytes = withContext(Dispatchers.Default) {
            SimScene.encodeJpeg(SimScene.draw(360, 240, handle, 0f), 76)
        }
        synchronized(thumbCache) {
            if (thumbCache.size > 200) thumbCache.clear()
            thumbCache[handle] = bytes
        }
        return bytes
    }

    override suspend fun pull(photo: CameraPhoto): File? {
        val dir = File(context.cacheDir, "camera")
        if (!dir.exists()) dir.mkdirs()
        val target = File(dir, "sim_${photo.handle}.JPG")
        val ok = withContext(Dispatchers.Default) {
            val bitmap = SimScene.draw(1600, 1067, photo.handle, 0f)
            target.outputStream().use { out -> bitmap.compress(Bitmap.CompressFormat.JPEG, 90, out) }
            bitmap.recycle()
            target.length() > 0L
        }
        return if (ok) target else null
    }

    override suspend fun batch(
        photos: List<CameraPhoto>,
        preset: Preset,
        longEdge: Int,
        autoRetouch: Boolean,
        options: com.hifn.pixelcake.core.edit.AutoPipelineOptions,
        jpegQuality: Int? ,
        onProgress: (CameraBatch.Progress) -> Unit,
        isCancelled: () -> Boolean
    ): CameraBatch.Summary {
        val started = System.currentTimeMillis()
        val items = ArrayList<CameraBatch.ItemResult>()
        var cancelled = false
        for ((index, photo) in photos.withIndex()) {
            if (isCancelled()) {
                cancelled = true
                break
            }
            val name = CameraBatch.targetName(photo)
            val t0 = System.currentTimeMillis()
            onProgress(CameraBatch.Progress(index + 1, photos.size, name, "拉取并渲染「${preset.name}」（演示）", 0L, 100L))
            // 批次 J：演示网关跑**真实 sRGB 渲染管线**（调色 + 预设精修），落盘修后代理图到
            // CameraPreviewStore（不写相册）。这样模拟器走查可以真实验证「修后代理图与机身图不同」、
            // 参数快照记录与前后对比，而不是只看一行假文案。
            val result = withContext(Dispatchers.Default) {
                try {
                    val base = SimScene.draw(1200, 800, photo.handle, 0f)
                    val target = Bitmap.createBitmap(base.width, base.height, Bitmap.Config.ARGB_8888)
                    val rt = RetouchScale.toRenderState(preset.retouch, base.width, base.height)
                    val ok = EditEngine.renderIntoSrgb(target, base, preset.params, rt, null)
                    val summary = CameraBatch.summaryOfParams(preset.name, preset.params, preset.retouch)
                    val rec = if (ok) CameraPreviewStore.save(
                        context, diagId, photo.handle, target, base, preset.name,
                        if (autoRetouch) "演示出片（真渲染）" else "仅调色预览（演示）",
                        summary,
                        exported = false
                    ) else null
                    val pxProxy = rec?.let {
                        java.io.File(CameraPreviewStore.dir(context, diagId), it.proxyFileName).absolutePath
                    }
                    val pxOrig = rec?.takeIf { it.originalFileName.isNotBlank() }?.let {
                        java.io.File(CameraPreviewStore.dir(context, diagId), it.originalFileName).absolutePath
                    }
                    base.recycle()
                    target.recycle()
                    CameraBatch.ItemResult(
                        filename = name,
                        ok = rec != null,
                        outUri = null,
                        message = if (rec != null) "演示模式：已生成修后预览（未写入相册）" else "演示渲染失败",
                        elapsedMs = System.currentTimeMillis() - t0,
                        handle = photo.handle,
                        status = if (autoRetouch) "已精修（演示管线）" else "仅调色（演示管线）",
                        proxyPath = pxProxy,
                        originalPath = pxOrig,
                        paramSummary = if (rec != null) summary else ""
                    )
                } catch (c: kotlinx.coroutines.CancellationException) {
                    throw c
                } catch (t: Throwable) {
                    CameraBatch.ItemResult(name, false, null, "演示渲染异常：${t.javaClass.simpleName}", System.currentTimeMillis() - t0, handle = photo.handle)
                }
            }
            items.add(result)
            delay(120)
        }
        return CameraBatch.Summary(items, cancelled, System.currentTimeMillis() - started)
    }

    override suspend fun close() {
        captured = false
    }

    private fun cardPhoto(n: Int): CameraPhoto {
        val raw = n % 3 != 0
        val index = 4835 - n
        val name = if (raw) "DSC0$index.ARW" else "DSC0$index.JPG"
        val size = if (raw) (61L - n / 4) shl 20 else (24L - n / 6) shl 20
        return CameraPhoto(
            handle = n,
            info = PtpObjectInfo(
                storageId = 0x00010001,
                format = if (raw) PtpProtocol.FORMAT_ARW else PtpProtocol.FORMAT_EXIF_JPEG,
                protectionStatus = 0,
                compressedSizeBytes = size,
                imageWidth = 7008,
                imageHeight = 4672,
                imageBitDepth = 14,
                parentObject = 0,
                sequenceNumber = n,
                filename = name,
                captureDate = "20261210T1015" + "%02d".format(n),
                modificationDate = ""
            )
        )
    }

    private fun shotPhoto(n: Int): CameraPhoto {
        val index = 4835 + n
        return CameraPhoto(
            handle = 1000 + n,
            info = PtpObjectInfo(
                storageId = 0x00010001,
                format = PtpProtocol.FORMAT_ARW,
                protectionStatus = 0,
                compressedSizeBytes = 61L shl 20,
                imageWidth = 7008,
                imageHeight = 4672,
                imageBitDepth = 14,
                parentObject = 0,
                sequenceNumber = 24 + n,
                filename = "DSC0$index.ARW",
                captureDate = "20261211T1200" + "%02d".format(n),
                modificationDate = ""
            )
        )
    }

    private companion object {
        const val FRAME_PERIOD_MS = 70L
    }
}

/**
 * 程序化画面：影棚背景 + 背光光斑 + 人物剪影（头 / 颈 / 肩）。
 * 画得不像照片没关系 —— 它的职责是让版式评审时「取景框里有个主体」「缩略图彼此可辨」。
 */
internal object SimScene {

    fun draw(width: Int, height: Int, seed: Int, phase: Float): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val w = width.toFloat()
        val h = height.toFloat()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 背景：按 seed 在暖色域里取一组「影棚背景」色，缩略图彼此可辨
        val hue = 16f + (seed % 6) * 11f
        val top = Color.HSVToColor(floatArrayOf(hue, 0.34f, 0.44f))
        val bottom = Color.HSVToColor(floatArrayOf(hue + 12f, 0.40f, 0.15f))
        paint.shader = LinearGradient(0f, 0f, 0f, h, top, bottom, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, w, h, paint)

        // 背光光斑：随 phase 缓慢左右移动，取景画面因此有可辨的「动」
        val cx = w * (0.66f + 0.05f * sin(phase))
        val cy = h * 0.34f
        val radius = w * 0.36f
        paint.shader = RadialGradient(
            cx, cy, radius,
            Color.argb(170, 255, 201, 128),
            Color.TRANSPARENT,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, paint)
        paint.shader = null

        // 人物：肩 → 颈 → 头发 → 脸。整体随 phase 轻微摇摆
        val sway = w * 0.012f * sin(phase * 0.7f)
        val headCx = w * 0.5f + sway
        val headCy = h * 0.42f
        val headR = w * 0.115f

        paint.color = Color.HSVToColor(floatArrayOf(205f, 0.30f, 0.26f))
        canvas.drawOval(RectF(w * 0.16f + sway, h * 0.68f, w * 0.84f + sway, h * 1.32f), paint)

        paint.color = Color.HSVToColor(floatArrayOf(24f, 0.42f, 0.62f))
        canvas.drawRect(
            RectF(headCx - headR * 0.34f, headCy + headR * 0.6f, headCx + headR * 0.34f, h * 0.76f),
            paint
        )

        paint.color = Color.HSVToColor(floatArrayOf(22f, 0.55f, 0.20f))
        canvas.drawOval(
            RectF(headCx - headR, headCy - headR * 1.2f, headCx + headR, headCy + headR * 0.92f),
            paint
        )

        paint.color = Color.HSVToColor(floatArrayOf(24f, 0.38f, 0.84f))
        canvas.drawOval(
            RectF(headCx - headR * 0.82f, headCy - headR * 0.2f, headCx + headR * 0.82f, headCy + headR * 1.0f),
            paint
        )
        return bitmap
    }

    /** 编码成 JPEG 后回收位图（[draw] 的产物只在这里用一次）。 */
    fun encodeJpeg(bitmap: Bitmap, quality: Int): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, out)
        bitmap.recycle()
        return out.toByteArray()
    }
}
