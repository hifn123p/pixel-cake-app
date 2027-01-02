package com.hifn.pixelcake.camera

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
 * 联机修后代理图 + 参数记录存储（批次 J，用户拍板「保留代理图 + 参数记录」）。
 *
 * ## 为什么放 `filesDir/camera_previews` 而不是 `cacheDir/camera`
 *
 * `CameraBatch` 会把 `cacheDir/camera` 下超过 1 小时的文件自动清掉（下载 RAW 临时缓存的纪律）。
 * 修后代理图是给用户在拍摄现场回看效果的「结果记录」，不能因为 1 小时到了就凭空消失。
 * 放 `filesDir/camera_previews/<sessionTag>/` 下：按 handle 覆盖最新一次出片结果，上限 [MAX_ENTRIES]
 * 条，超限时淘汰最旧文件（有界，不无限涨）。
 *
 * ## 存什么
 *
 * 每张一条 [Record]：源对象 handle、修后代理图文件名（长边 ≤ [PROXY_LONG_EDGE]）、
 * 套用的预设名、出片参数摘要（EV/对比/色温/磨皮/美白等）与状态文案（含降级原因）、时间戳。
 * 同时记录机身原图预览路径（可选）：让现场「按住看原图 / 修前修后对比」不依赖重拉机身。
 */
object CameraPreviewStore {

    const val PROXY_LONG_EDGE = 1440
    private const val MAX_ENTRIES = 300
    private const val DIR_NAME = "camera_previews"
    private const val INDEX_NAME = "index.json"

    @Serializable
    data class Record(
        val handle: Int,
        val proxyFileName: String,
        val originalFileName: String = "",
        val presetName: String,
        val status: String,
        val paramSummary: String,
        val updatedAtMs: Long = System.currentTimeMillis(),
        /** 是否已成功导出到相册（跨重连的「已出片」账本；演示模式恒 false）。 */
        val exported: Boolean = false
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    private val mutex = Mutex()

    fun dir(context: Context, sessionTag: String): File {
        val safe = sessionTag.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('_', '.')
            .ifEmpty { "default" }
        return File(File(context.filesDir, DIR_NAME), safe).apply { if (!exists()) mkdirs() }
    }

    private fun indexFile(context: Context, sessionTag: String): File =
        File(dir(context, sessionTag), INDEX_NAME)

    /** 只允许目录内的普通文件名（index.json 来自磁盘，防路径逃逸）。 */
    private fun safeFile(dir: File, name: String): File? {
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) {
            return null
        }
        val f = File(dir, name)
        val dirPath = runCatching { dir.canonicalFile }.getOrElse { dir.absoluteFile }
        val fPath = runCatching { f.canonicalFile }.getOrElse { f.absoluteFile }
        return if (fPath.parentFile == dirPath) f else null
    }

    /** 原子写一张 JPEG：先写 .tmp 并检查 compress() 返回，再 rename；失败清理临时文件。 */
    private fun writeJpegAtomic(dir: File, name: String, bmp: Bitmap, quality: Int): Boolean {
        val target = safeFile(dir, name) ?: return false
        val tmp = File(dir, name + ".tmp")
        val ok = runCatching {
            var compressed = false
            tmp.outputStream().use { out ->
                compressed = bmp.compress(Bitmap.CompressFormat.JPEG, quality, out)
            }
            if (!compressed) return@runCatching false
            if (!tmp.renameTo(target)) {
                // 某些文件系统 rename 不覆盖已有目标：先删旧目标再试一次
                target.delete()
                if (!tmp.renameTo(target)) return@runCatching false
            }
            true
        }.getOrDefault(false)
        if (!ok) runCatching { tmp.delete() }
        return ok
    }

    fun loadIndex(context: Context, sessionTag: String): Map<Int, Record> {
        val f = indexFile(context, sessionTag)
        if (!f.exists()) return emptyMap()
        return try {
            val list = json.decodeFromString(ListSerializer(Record.serializer()), f.readText())
            list.associateBy { it.handle }
        } catch (t: Throwable) {
            DebugLog.w(DebugLog.TAG_CAMERA, "preview index read failed", mapOf("err" to (t.message ?: "x")))
            emptyMap()
        }
    }

    private fun writeIndex(context: Context, sessionTag: String, map: Map<Int, Record>) {
        val dir = dir(context, sessionTag)
        val target = indexFile(context, sessionTag)
        val tmp = File(dir, INDEX_NAME + ".tmp")
        val ok = runCatching {
            tmp.writeText(
                json.encodeToString(
                    ListSerializer(Record.serializer()),
                    map.values.sortedBy { it.updatedAtMs }
                )
            )
            if (!tmp.renameTo(target)) {
                target.delete()
                if (!tmp.renameTo(target)) return@runCatching false
            }
            true
        }.getOrDefault(false)
        if (!ok) runCatching { tmp.delete() }
    }

    /**
     * 保存一张已渲染完成的修后位图（[rendered] 的所有权归调用方，本函数只压缩不落回收）与对应机身原图（可选）。
     * 返回写入的 [Record]；落盘失败返回 null（不影响相册导出主流程）。
     */
    suspend fun save(
        context: Context,
        sessionTag: String,
        handle: Int,
        rendered: Bitmap,
        original: Bitmap?,
        presetName: String,
        status: String,
        paramSummary: String,
        exported: Boolean = false
    ): Record? = withContext(Dispatchers.IO) {
        mutex.withLock {
            try {
                val dir = dir(context, sessionTag)
                val proxyName = "shot_${handle}_proxy.jpg"
                val proxyScaled = scaleToLongEdge(rendered, PROXY_LONG_EDGE)
                val proxyOk = try {
                    writeJpegAtomic(dir, proxyName, proxyScaled, 88)
                } finally {
                    if (proxyScaled !== rendered) proxyScaled.recycle()
                }
                if (!proxyOk) {
                    DebugLog.w(
                        DebugLog.TAG_CAMERA, "preview proxy write failed",
                        mapOf("handle" to handle)
                    )
                    return@withLock null
                }
                val map = HashMap(loadIndex(context, sessionTag))
                val prev = map[handle]
                var origName = ""
                if (original != null && !original.isRecycled) {
                    origName = "shot_${handle}_orig.jpg"
                    val origScaled = scaleToLongEdge(original, 1280)
                    val origOk = try {
                        writeJpegAtomic(dir, origName, origScaled, 85)
                    } finally {
                        if (origScaled !== original) origScaled.recycle()
                    }
                    if (!origOk) {
                        DebugLog.w(
                            DebugLog.TAG_CAMERA, "preview original write failed",
                            mapOf("handle" to handle)
                        )
                        origName = ""
                    }
                }
                // 新记录不再带原图代理时清掉旧的 _orig.jpg，避免孤儿文件
                if (origName.isBlank() && prev != null && prev.originalFileName.isNotBlank()) {
                    safeFile(dir, prev.originalFileName)?.let { runCatching { it.delete() } }
                }
                val rec = Record(
                    handle = handle,
                    proxyFileName = proxyName,
                    originalFileName = origName,
                    presetName = presetName,
                    status = status,
                    paramSummary = paramSummary,
                    exported = exported
                )
                map[handle] = rec
                // 淘汰最旧记录并删文件，保持条数有界
                val overflow = map.size - MAX_ENTRIES
                if (overflow > 0) {
                    val victims = map.values.sortedBy { it.updatedAtMs }.take(overflow)
                    for (v in victims) {
                        safeFile(dir, v.proxyFileName)?.let { runCatching { it.delete() } }
                        if (v.originalFileName.isNotBlank()) {
                            safeFile(dir, v.originalFileName)?.let { runCatching { it.delete() } }
                        }
                        map.remove(v.handle)
                    }
                }
                writeIndex(context, sessionTag, map)
                rec
            } catch (t: Throwable) {
                DebugLog.w(DebugLog.TAG_CAMERA, "preview save failed", mapOf("handle" to handle, "err" to (t.message ?: "x")))
                null
            }
        }
    }

    suspend fun decodeOriginal(context: Context, sessionTag: String, rec: Record): Bitmap? =
        withContext(Dispatchers.IO) {
            if (rec.originalFileName.isBlank()) return@withContext null
            val f = safeFile(dir(context, sessionTag), rec.originalFileName)
                ?: return@withContext null
            decodeScaled(f)
        }

    suspend fun decodeProxy(
        context: Context,
        sessionTag: String,
        rec: Record,
        maxEdge: Int = THUMB_LONG_EDGE
    ): Bitmap? = withContext(Dispatchers.IO) {
        val f = safeFile(dir(context, sessionTag), rec.proxyFileName) ?: return@withContext null
        decodeScaled(f, maxEdge)
    }

    private const val THUMB_LONG_EDGE = 360

    private fun decodeScaled(f: File, maxEdge: Int = Int.MAX_VALUE): Bitmap? {
        if (!f.exists() || f.length() <= 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        val longEdge = maxOf(bounds.outWidth, bounds.outHeight)
        while (longEdge / sample > maxEdge * 1.6) sample *= 2
        return try {
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val bmp = BitmapFactory.decodeFile(f.absolutePath, opts) ?: return null
            if (maxEdge < Int.MAX_VALUE) {
                val scaled = scaleToLongEdge(bmp, maxEdge)
                if (scaled !== bmp) bmp.recycle()
                scaled
            } else bmp
        } catch (t: Throwable) {
            null
        }
    }

    private fun scaleToLongEdge(src: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = maxOf(src.width, src.height)
        if (longEdge <= maxEdge || longEdge <= 0) return src
        val k = maxEdge.toFloat() / longEdge
        val w = (src.width * k).toInt().coerceAtLeast(1)
        val h = (src.height * k).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(src, w, h, true)
    }

    /** 纯函数：从编辑参数生成可读的参数快照摘要（现场一眼看懂「这张套了什么」）。 */
    fun summarizeParams(
        presetName: String,
        exposureEv: Float,
        contrast: Float,
        temperature: Float,
        smoothing: Float,
        brighten: Float,
        blemish: Float
    ): String {
        fun pct(v: Float) = (v * 100).toInt().toString() + "%"
        val ev = String.format(java.util.Locale.US, "%+.2fEV", exposureEv)
        val temp = pct(temperature).let { if (temperature >= 0f) "+$it" else it }
        return "$presetName · 曝光 $ev · 对比 ${pct(contrast)} · 色温 $temp · 磨皮 ${pct(smoothing)} · 美白 ${pct(brighten)} · 祛痘 ${pct(blemish)}"
    }
}
