package com.hifn.pixelcake.camera.gateway

import com.hifn.pixelcake.camera.CameraBatch
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.CameraSession
import com.hifn.pixelcake.camera.PtpObjectInfo
import com.hifn.pixelcake.camera.SonyRemote
import com.hifn.pixelcake.core.edit.AutoPipelineOptions
import com.hifn.pixelcake.core.edit.preset.Preset
import java.io.File

/**
 * 相机会话对界面的**唯一入口**。
 *
 * 界面不直接碰 `CameraSession` / USB / PTP，只面对这一组语义：
 * 「取一帧画面」「读一次状态」「按快门」「列照片」「拉一张」「批量出片」。
 *
 * 这样分层的直接收益是**可验证性**：USB 链路在 CI 与模拟器上都不存在，
 * 但只要界面只依赖本接口，一份[演示实现][SimCameraGateway]就能让「已连接 / 取景中 /
 * 刚拍了一张 / 缩略图墙」这些状态在模拟器里真实渲染出来，走查脚本可以逐屏截图。
 *
 * ## 约定
 *
 * - 所有挂起函数都**不抛业务异常**：「这一帧没有」「这张不支持」用 null 表达；
 * - 只有 [isBroken] 为 true 才代表会话真的坏了（拔线 / USB 流失步），界面据此停手并提示重连；
 * - 回调 [onObjectAdded] 可能来自任意线程，实现方不保证线程。
 */
interface CameraGateway {

    /** 机身名（型号；演示模式写明「演示」）。 */
    val label: String

    /**
     * 本次会话的诊断 id：所有 CAMERA 日志带 `sid=<diagId>`，真机日志里
     * 一次连接的全部行可按它筛出来（演示模式固定为 `"sim"`）。
     */
    val diagId: String

    /**
     * 修后预览/参数记录的持久化目录键。
     * 同一台机身跨重连必须稳定（真机按型号+序列号哈希，演示模式固定 `sim`），
     * 这样「已导出」账本与代理图能跨连接恢复，且演示/真机/不同机身互不覆盖。
     */
    val storeTag: String get() = diagId

    /** 远程扩展（取景画面 / 遥控快门）在这条会话上是否可用。 */
    val remoteReady: Boolean

    /**
     * 能力表门控（审计 01 P0-3）：[remoteReady] 只说明 Sony 握手走通，
     * 不等于机身声明了对应指令。三位分别对应属性块（0x9209）/ 取景帧 /
     * 遥控快门（0x9207）在能力表里是否声明；入口据此门控，
     * 而不是对未声明的指令照发、被拒后再猜。
     */
    val stateCapable: Boolean
    val liveCapable: Boolean
    val shutterCapable: Boolean

    /** 远程扩展不可用的原因（给用户看的下一步）；可用时为 null。 */
    val remoteUnavailableReason: String?

    /** 会话是否已不可用（拔线 / USB 流失步 / 已关闭）。 */
    val isBroken: Boolean

    /** 是否演示模式（不接相机，画面由程序生成）。 */
    val simulated: Boolean

    /** 机身新增对象时的通知回调（参数 = 对象句柄），可能来自后台线程。 */
    var onObjectAdded: ((Int) -> Unit)?

    /** 读一次机身状态（电量 / 曝光 / 取景状态 / 新片就绪）；扩展不可用时返回 null。 */
    suspend fun state(): SonyRemote.CameraState?

    /**
     * 取一帧取景画面（JPEG 字节）。**没拿到返回 null 是常态**（机身还没出下一帧），
     * 不是错误；只有 [isBroken] 才表示会话坏了。
     */
    suspend fun liveFrame(): ByteArray?

    /** 遥控快门。 */
    suspend fun shutter(): CameraSession.ShutterOutcome

    /** 刚拍的那张的 JPEG（机身内存里的片子）；没就绪 / 不支持时返回 null。 */
    suspend fun capturedPreview(): ByteArray?

    /** 卡内最新的若干张照片（新 → 旧）。 */
    suspend fun photos(): List<CameraPhoto>

    /**
     * 卡上当前全部对象句柄（自动出片的基线播种与轮询用）。
     *
     * **null = 查询失败**（无存储 / PTP 被拒 / 超时 / 异常），**空列表 = 卡上确实
     * 没有对象** —— 两者绝不能混为一谈（审计 01 P0-2）：旧口径失败也返回空列表，
     * 基线那一轮恰好失败、下一轮恢复时，全卡旧片会被当成新片逐轮套预设导出。
     * 调用方拿到 null 时：基线不得播种、不得进入轮询（重试播种）；轮询中跳过本轮。
     */
    suspend fun objectHandles(): List<Int>?

    /** 读一个对象的信息；读不到返回 null。 */
    suspend fun objectInfo(handle: Int): PtpObjectInfo?

    /** 对象的缩略图（JPEG 字节）；机身没给时返回 null。 */
    suspend fun thumb(handle: Int): ByteArray?

    /** 把一张照片完整拉到本地缓存；失败返回 null（原因见 CAMERA 日志）。 */
    suspend fun pull(photo: CameraPhoto): File?

    /**
     * 一批照片「拉取 → 分析 → 套预设+自动精修 → 导出到相册」。
     * [autoRetouch] 为自动 AI 精修总开关（默认开，保守强度）。
     * [onProgress] 可能从后台线程回调（实现方不转线程）。
     */
    suspend fun batch(
        photos: List<CameraPhoto>,
        preset: Preset,
        longEdge: Int,
        autoRetouch: Boolean = true,
        options: AutoPipelineOptions = AutoPipelineOptions(),
        jpegQuality: Int? = null,
        onProgress: (CameraBatch.Progress) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): CameraBatch.Summary

    /** 关闭会话、释放 USB（幂等）。 */
    suspend fun close()
}
