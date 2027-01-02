package com.hifn.pixelcake.core.ml

import android.content.Context
import com.google.ai.edge.litert.Accelerator
import com.google.ai.edge.litert.CompiledModel
import com.google.ai.edge.litert.Environment
import com.hifn.pixelcake.diag.DebugLog

/**
 * [FaceLandmarkModel] 的 LiteRT 实现（批次 F）。
 *
 * ## 模型来源与选型（为什么不用 .task / MediaPipe Tasks 库）
 *
 * 官方 Face Landmarker 以 `.task` 包分发（需 MediaPipe Tasks 运行时，新增依赖 +
 * native 库体积）；但 `.task` 本质是 zip，内含三个 tflite 子模型。本项目已有
 * BlazeFace 检测（给 ROI）与 LiteRT 运行时，只缺关键点子模型，故从官方
 * `face_landmarker.task`（float16/1）中**原样提取** `face_landmarks_detector.tflite`
 * 随包，零新依赖、包体增量 = 模型本身 2.55MB。blendshapes/包内检测器不取
 * （表情本批不做；检测已有全幅版）。来源 URL / 体积 / SHA-256 / Apache-2.0
 * 见根 `NOTICE` 第 5 条与 `ENGINEERING_NOTES.md` §31.16。
 *
 * ## 张量契约（批次 F 本地以 LiteRT Python 实测核对，非凭记忆）
 *
 * - 输入 `float32 [1,256,256,3]` RGB，归一化 [0,1]（metadata mean=0/std=255；
 *   实测 [0,1] 的 presence 显著高于 [-1,1]）；
 * - 输出 landmarks `[1,1,1,1434]`（478×xyz，x/y 为裁剪图像素坐标）、
 *   presence `[1,1,1,1]` logit、tongue_out `[1,1]`（忽略）。
 *   输出顺序不假设：**按元素个数认领**（1434 = 点位；其余两个单值中
 *   presence 是 logit 可为负、tongue_out 在 [0,1] —— 但单靠数值区分不可靠，
 *   故 presence 取「元素数 1 且不是 landmarks」的**第一个**，与官方导出顺序
 *   landmarks/presence/tongue_out 一致；实测正脸 presence≈10.8、tongue≈0，
 *   空白图 presence≈-14 —— 顺序若反，空白图会被误判有脸，真机日志可核对）。
 */
class LiteRtFaceLandmarkModel private constructor(
    private val env: Environment?,
    private val model: CompiledModel,
    override val acceleratorName: String
) : FaceLandmarkModel {

    override val side: Int = FaceLandmarkDecode.MODEL_SIDE

    private val inputs = model.createInputBuffers()
    private val outputs = model.createOutputBuffers()

    /** 复用的输入缓冲（256²×3 float ≈ 786KB），避免逐脸重新分配。 */
    private val rgb = FloatArray(side * side * 3)

    override fun detect(argb: IntArray): FaceLandmarkModel.Raw? {
        if (argb.size < side * side) return null
        var k = 0
        for (i in 0 until side * side) {
            val p = argb[i]
            // [0,1]：对齐模型 metadata 的 mean=0/std=255
            rgb[k++] = ((p shr 16) and 0xff) / 255f
            rgb[k++] = ((p shr 8) and 0xff) / 255f
            rgb[k++] = (p and 0xff) / 255f
        }
        return try {
            inputs[0].writeFloat(rgb)
            model.run(inputs, outputs)
            val floats = outputs.map { it.readFloat() }
            val landmarks = floats.firstOrNull { it.size >= FaceLandmarkDecode.RAW_SIZE }
            val singles = floats.filter { it.size == 1 }
            if (landmarks == null || singles.isEmpty()) {
                DebugLog.e(
                    DebugLog.TAG_ML,
                    "face landmark output shape unexpected",
                    mapOf("sizes" to floats.joinToString(",") { it.size.toString() })
                )
                null
            } else {
                FaceLandmarkModel.Raw(landmarks, singles[0][0])
            }
        } catch (t: Throwable) {
            // OOM 必须原样上抛，交给 MlLandmarkProvider 的 OOM 熔断（禁用 + 释放模型）。
            if (t is OutOfMemoryError) throw t
            DebugLog.e(
                DebugLog.TAG_ML, "face landmark inference failed",
                mapOf("err" to (t.message ?: t.javaClass.simpleName))
            )
            null
        }
    }

    override fun close() {
        runCatching { model.close() }
        runCatching { env?.close() }
    }

    companion object {

        /** 随包模型路径（相对 `assets/`）。 */
        const val MODEL_ASSET = "models/face_landmarks_detector.tflite"

        /**
         * 依次尝试 GPU → CPU 创建模型；全部失败返回 `null`（调用方降级标注）。
         * 与 [LiteRtFaceDetector.createOrNull] 同构（含 env 泄漏兜底）。
         */
        fun createOrNull(context: Context): FaceLandmarkModel? {
            val appCtx = context.applicationContext
            val env = runCatching { Environment.create(appCtx) }.getOrElse { t ->
                DebugLog.w(
                    DebugLog.TAG_ML, "Environment.create failed (landmark)",
                    mapOf("err" to (t.message ?: t.javaClass.simpleName))
                )
                null
            }
            var lastErr: Throwable? = null
            for (accel in listOf(Accelerator.GPU, Accelerator.CPU)) {
                val built = runCatching {
                    CompiledModel.create(
                        appCtx.assets,
                        MODEL_ASSET,
                        CompiledModel.Options(accel),
                        env
                    )
                }.getOrElse { t ->
                    lastErr = t
                    DebugLog.w(
                        DebugLog.TAG_ML,
                        "CompiledModel.create failed (landmark)",
                        mapOf(
                            "accel" to accel.name,
                            "err" to (t.message ?: t.javaClass.simpleName)
                        )
                    )
                    null
                }
                if (built != null) {
                    val instance = runCatching {
                        LiteRtFaceLandmarkModel(env, built, accel.name)
                    }.getOrElse { t ->
                        lastErr = t
                        runCatching { built.close() }
                        DebugLog.w(
                            DebugLog.TAG_ML,
                            "face landmark model init failed",
                            mapOf(
                                "accel" to accel.name,
                                "err" to (t.message ?: t.javaClass.simpleName)
                            )
                        )
                        null
                    }
                    if (instance != null) return instance
                }
            }
            DebugLog.e(
                DebugLog.TAG_ML,
                "face landmark model unavailable",
                mapOf(
                    "lastErr" to (lastErr?.message ?: lastErr?.javaClass?.simpleName ?: "unknown")
                )
            )
            runCatching { env?.close() }
            return null
        }
    }
}
