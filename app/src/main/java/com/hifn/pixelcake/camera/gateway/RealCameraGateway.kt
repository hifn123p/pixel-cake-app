package com.hifn.pixelcake.camera.gateway

import android.content.Context
import com.hifn.pixelcake.camera.CameraBatch
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.CameraSession
import com.hifn.pixelcake.camera.PtpObjectInfo
import com.hifn.pixelcake.camera.PtpTransport
import com.hifn.pixelcake.camera.SonyRemote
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

    override val remoteReady: Boolean get() = session.remoteReady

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

    override suspend fun objectHandles(): List<Int> {
        val storageId = session.storageIds.firstOrNull() ?: return emptyList()
        return try {
            session.objectHandles(storageId).handles
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            DebugLog.w(
                DebugLog.TAG_CAMERA, "object handles failed",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
            emptyList()
        }
    }

    override suspend fun objectInfo(handle: Int): PtpObjectInfo? = try {
        session.objectInfo(handle)
    } catch (c: CancellationException) {
        throw c
    } catch (t: Throwable) {
        DebugLog.w(
            DebugLog.TAG_CAMERA, "object info failed",
            mapOf("handle" to handle, "err" to (t.message ?: t.javaClass.simpleName))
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
                mapOf("file" to photo.filename, "err" to (t.message ?: t.javaClass.simpleName))
            )
            null
        }
        if (outcome == null || !outcome.ok) {
            runCatching { target.delete() }
            DebugLog.w(
                DebugLog.TAG_CAMERA, "single pull failed",
                mapOf(
                    "file" to photo.filename,
                    "msg" to (outcome?.message ?: "下载异常"),
                    "broken" to session.isBroken
                )
            )
            return null
        }
        DebugLog.i(
            DebugLog.TAG_CAMERA, "single pull ok",
            mapOf("file" to target.name, "bytes" to outcome.bytes)
        )
        return target
    }

    override suspend fun batch(
        photos: List<CameraPhoto>,
        preset: Preset,
        longEdge: Int,
        onProgress: (CameraBatch.Progress) -> Unit,
        isCancelled: () -> Boolean
    ): CameraBatch.Summary =
        CameraBatch.run(context, session, photos, preset, longEdge, onProgress, isCancelled)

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
        }
        session.close()
    }
}
