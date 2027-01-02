package com.hifn.pixelcake.camera.gateway

import android.content.Context
import com.hifn.pixelcake.camera.CameraBatch
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.CameraSession
import com.hifn.pixelcake.camera.PtpObjectInfo
import com.hifn.pixelcake.camera.PtpTransport
import com.hifn.pixelcake.camera.SonyRemote
import com.hifn.pixelcake.core.camera.HandleQueryMerge
import com.hifn.pixelcake.core.edit.preset.Preset
import com.hifn.pixelcake.diag.DebugLog
import kotlinx.coroutines.CancellationException
import java.io.File

/**
 * 真机实现：把一条 [CameraSession]（USB 上的 PTP 会话）包成界面用的 [CameraGateway]。
 *
 * 这一层不做事务、不做解析，只做三件事：**转调**、**把异常收敛成返回值**、**打日志**。
 * 真机上出了问题，`CAMERA` 日志里从握手到最后一次事务必须能一页看完。
 */
class RealCameraGateway(
    private val context: Context,
    private val session: CameraSession
) : CameraGateway {

    override val label: String
        get() = session.deviceInfo?.model?.takeIf { it.isNotBlank() } ?: session.deviceLabel

    override val diagId: String get() = session.diagId

    override val storeTag: String get() = session.storeTag

    override val remoteReady: Boolean get() = session.remoteReady

    // 能力表门控（审计 01 P0-3）：透传会话层按能力表拆出的三位，不在这里再猜。
    override val stateCapable: Boolean get() = session.stateCapable

    override val liveCapable: Boolean get() = session.liveCapable

    override val shutterCapable: Boolean get() = session.shutterCapable

    override val remoteUnavailableReason: String? get() = session.remoteUnavailableReason()

    override val isBroken: Boolean get() = session.isBroken

    override val simulated: Boolean = false

    @Volatile
    override var onObjectAdded: ((Int) -> Unit)? = null

    init {
        // 事件端点上的「新增对象」直接转给界面：自动出片不必等下一个轮询节拍
        session.setEventListener { code, param ->
            if (code == PtpTransport.EVENT_OBJECT_ADDED || code == PtpTransport.EVENT_OBJECT_ADDED_SONY) {
                onObjectAdded?.invoke(param)
            }
        }
    }

    override suspend fun state(): SonyRemote.CameraState? = session.sonyState()

    override suspend fun liveFrame(): ByteArray? = session.liveViewFrame()

    override suspend fun shutter(): CameraSession.ShutterOutcome = session.remoteCapture()

    override suspend fun capturedPreview(): ByteArray? = session.capturedPreview()

    override suspend fun photos(): List<CameraPhoto> = session.listPhotos().photos

    /**
     * 审计 01 P0-2：失败一律返回 null，与「卡上确实无对象」（空列表）严格区分。
     * 无存储 / 查询被拒 / 异常都打 WARN 带原因 —— 旧口径把三者都吞成空列表，
     * 基线失败时全卡旧片会被当新片导出。
     *
     * 双卡机身逐张卡查询后合并（[HandleQueryMerge]）：只查第一张卡时，写到第二张卡的
     * 新片会出现在相册列表里，却永远不会自动出片。任一张卡查询失败整体算失败。
     */
    override suspend fun objectHandles(): List<Int>? {
        val storages = session.storageIds
        if (storages.isEmpty()) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "object handles failed: no storage",
                mapOf("sid" to diagId, "label" to label)
            )
            return null
        }
        return try {
            val queries = storages.map { session.objectHandles(it) }
            val failed = queries.firstOrNull { !it.ok }
            val merged = HandleQueryMerge.merge(queries.map { if (it.ok) it.handles else null })
            if (merged == null) {
                DebugLog.w(
                    DebugLog.TAG_CAMERA, "object handles query rejected",
                    mapOf(
                        "sid" to diagId,
                        "storages" to storages.size,
                        "mode" to (failed?.mode ?: "-"),
                        "failure" to (failed?.failure ?: "-")
                    )
                )
                null
            } else {
                merged
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "object handles failed",
                mapOf("sid" to diagId, "err" to (t.message ?: t.javaClass.simpleName))
            )
            null
        }
    }

    override suspend fun objectInfo(handle: Int): PtpObjectInfo? = try {
        session.objectInfo(handle)
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        DebugLog.w(
            DebugLog.TAG_CAMERA, "object info failed",
            mapOf("sid" to diagId, "handle" to handle, "err" to (t.message ?: t.javaClass.simpleName))
        )
        null
    }

    override suspend fun thumb(handle: Int): ByteArray? = session.thumb(handle)

    override suspend fun pull(photo: CameraPhoto): File? {
        val target = CameraBatch.newSingleTarget(context, photo)
        val outcome = try {
            session.download(photo.handle, target)
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "single pull error",
                mapOf("sid" to diagId, "file" to photo.filename, "err" to (t.message ?: t.javaClass.simpleName))
            )
            null
        }
        if (outcome == null || !outcome.ok) {
            runCatching { target.delete() }
            DebugLog.w(
                DebugLog.TAG_CAMERA, "single pull failed",
                mapOf(
                    "sid" to diagId,
                    "file" to photo.filename,
                    "msg" to (outcome?.message ?: "下载异常"),
                    "broken" to session.isBroken
                )
            )
            return null
        }
        DebugLog.i(
            DebugLog.TAG_CAMERA, "single pull ok",
            mapOf("sid" to diagId, "file" to target.name, "bytes" to outcome.bytes)
        )
        return target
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
    ): CameraBatch.Summary = CameraBatch.run(
        context = context,
        session = session,
        photos = photos,
        preset = preset,
        longEdge = longEdge,
        autoRetouch = autoRetouch,
        options = options,
        jpegQuality = jpegQuality ?: 92,
        onProgress = onProgress,
        isCancelled = isCancelled
    )

    override suspend fun close() {
        session.setEventListener(null)
        try {
            session.closeGracefully()
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 释放路径上残余的 CE 已在上一臂重抛；这里只剩「礼貌关闭失败」，继续硬关。
            DebugLog.w(
                DebugLog.TAG_CAMERA, "close session failed",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
        } finally {
            // 取消/异常也必须在 finally 硬关底层 USB 连接（幂等）：旧版 CE 重抛后
            // session.close() 不执行 ⇒ UsbDeviceConnection 永久泄漏。
            session.close()
        }
    }
}
