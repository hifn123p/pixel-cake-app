package com.hifn.pixelcake.core.edit

import kotlin.math.abs
import kotlin.math.log2

/**
 * 组级肤色统一 + 基准张同步（批次 G，审计 §5.4/§6）。
 *
 * ## 口径
 *
 * 联机一组照片以**基准锚**（首张成功精修的肤色统计，或用户选定的基准张）
 * 为目标，后续每张在逐张修正（[AutoParams.correct]）之上再向锚对齐一小步：
 * 曝光按皮肤线性亮度比、色温按皮肤 R/B 比，都有**漂移死区**（小漂移不动，
 * 防逐张抖动）与**单张上限钳制**（漂移过大只纠一部分，防一张被拉坏、
 * 也防基准选错时整组跟着错到底）。基准可换、可清、可关同步。
 *
 * 纯计算在 [align]（JVM 单测钉死死区/钳位）；会话状态在 [GroupAnchor]
 * （线程安全小持有器）；进程级单例 [GroupBaseline] 让编辑器「设为基准」
 * 与相机联机组共用同一份基准（编辑器当前会话内同步的范围见 UI 文案）。
 */
object GroupConsistency {

    /** 对齐曝光单张上限（EV）：比逐张修正上限更小，对齐只是收漂移。 */
    const val MAX_ALIGN_EXPOSURE_EV = 0.25f

    /** 对齐色温单张上限。 */
    const val MAX_ALIGN_TEMPERATURE = 0.05f

    /** 曝光漂移死区（EV）：与锚差小于它视为同组正常波动，不动。 */
    const val DRIFT_DEADBAND_EV = 0.06f

    /** 色温漂移死区（R/B 比的对数差）。 */
    const val DRIFT_DEADBAND_RB = 0.05f

    /** 对齐步长比例：向锚走 60%，保留本张现场光感、不一步拉平。 */
    const val ALIGN_STEP = 0.6f

    /**
     * 一次对齐的结果：修正后参数 + 对齐量 + 对齐前漂移（进日志 kv
     * `anchor/driftEv/driftTemp`，真机可核对「这张偏了多少、纠了多少」）。
     */
    data class Alignment(
        val params: EditParams,
        val exposureDeltaEv: Float,
        val temperatureDelta: Float,
        /** 对齐前相对锚的曝光漂移（EV，正 = 本张肤色比锚亮）。 */
        val driftEv: Float,
        /** 对齐前相对锚的色温漂移（log2(R/B 比之比)，正 = 本张更暖）。 */
        val driftTemp: Float
    )

    /**
     * 把 [base]（已做逐张修正的参数）向锚对齐。任一统计不可靠时原样返回、
     * 对齐量 0（漂移也报 0 —— 不可靠统计算出的漂移是假数，不进日志误导）。
     * 氛围白平衡档同样缩放对齐的去暖分量（与逐张修正同口径）。
     */
    fun align(
        base: EditParams,
        current: AutoParams.SkinStats?,
        anchor: AutoParams.SkinStats?,
        wbMode: AutoParams.WhiteBalanceMode = AutoParams.WhiteBalanceMode.Standard
    ): Alignment {
        if (current == null || anchor == null ||
            !current.reliable || !anchor.reliable
        ) {
            return Alignment(base, 0f, 0f, 0f, 0f)
        }
        val driftEv = log2(current.lumaLinear / anchor.lumaLinear)
        var exposureDelta = if (abs(driftEv) < DRIFT_DEADBAND_EV) {
            0f
        } else {
            (-driftEv * ALIGN_STEP).coerceIn(
                -MAX_ALIGN_EXPOSURE_EV, MAX_ALIGN_EXPOSURE_EV
            )
        }
        var driftTemp = 0f
        var temperatureDelta = 0f
        if (current.meanB > 0.02f && anchor.meanB > 0.02f) {
            val rbCurrent = current.meanR / current.meanB
            val rbAnchor = anchor.meanR / anchor.meanB
            driftTemp = log2(rbCurrent / rbAnchor)
            if (abs(driftTemp) >= DRIFT_DEADBAND_RB) {
                // 本张更暖（driftTemp>0）→ temperature 往负修（压 R 抬 B）
                temperatureDelta = (-driftTemp * 0.12f).coerceIn(
                    -MAX_ALIGN_TEMPERATURE, MAX_ALIGN_TEMPERATURE
                )
                temperatureDelta = AutoParams.scaleTemperatureDelta(
                    temperatureDelta, wbMode
                )
            }
        }
        if (exposureDelta == 0f && temperatureDelta == 0f) {
            return Alignment(base, 0f, 0f, driftEv, driftTemp)
        }
        return Alignment(
            params = base.copy(
                exposureEv = base.exposureEv + exposureDelta,
                temperature = base.temperature + temperatureDelta
            ),
            exposureDeltaEv = exposureDelta,
            temperatureDelta = temperatureDelta,
            driftEv = driftEv,
            driftTemp = driftTemp
        )
    }
}

/**
 * 基准锚的会话状态（批次 G）。
 *
 * - [anchorStats]：自动锚（首张成功精修）或用户基准张的肤色统计；
 * - [anchorHandle]：用户在相机页选定的基准张句柄 —— 该张被处理时成为锚
 *   （在此之前的照片不回溯对齐，UI 文案如实标注）；
 * - [baselineParams]/[baselineRetouch]：用户显式「设为基准」的参数快照
 *   （编辑器当前调法），[syncEnabled] 打开时自动流水线以它为参数基底、
 *   编辑器「同步到同组」把他应用到当前照片；
 * - 换组/断开/换预设由调用方 [resetAnchor]（显式基准不清，用户手动清）。
 */
class GroupAnchor {

    @Volatile
    var anchorStats: AutoParams.SkinStats? = null
        private set

    @Volatile
    var anchorSource: String = ""
        private set

    @Volatile
    var anchorHandle: Int? = null
        private set

    @Volatile
    var anchorPresetId: String = ""
        private set

    @Volatile
    var baselineParams: EditParams? = null
        private set

    @Volatile
    var baselineRetouch: RetouchState? = null
        private set

    @Volatile
    var baselineStats: AutoParams.SkinStats? = null
        private set

    @Volatile
    var baselineSource: String = ""
        private set

    /** 同步开关：开 = 自动流水线用基准参数作基底 + 向基准肤色对齐。 */
    @Volatile
    var syncEnabled: Boolean = false

    /** 状态版本号：UI 靠它感知锚变化（持有器本身不是 Compose 状态）。 */
    @Volatile
    var version: Int = 0
        private set

    @Synchronized
    fun setAnchor(
        stats: AutoParams.SkinStats,
        source: String,
        presetId: String,
        handle: Int? = null
    ) {
        anchorStats = stats
        anchorSource = source
        anchorPresetId = presetId
        if (handle != null) anchorHandle = handle
        version++
    }

    /** 用户选定基准张（句柄）：清掉旧锚，等该张处理时成为新锚。 */
    @Synchronized
    fun designateAnchorHandle(handle: Int, source: String) {
        anchorHandle = handle
        anchorStats = null
        anchorSource = source
        version++
    }

    @Synchronized
    fun setBaseline(
        params: EditParams,
        retouch: RetouchState,
        stats: AutoParams.SkinStats?,
        source: String
    ) {
        baselineParams = params
        baselineRetouch = retouch
        baselineStats = stats
        baselineSource = source
        version++
    }

    /** 换组/断开/换预设：只清自动锚，显式基准保留（用户手动清）。 */
    @Synchronized
    fun resetAnchor() {
        anchorStats = null
        anchorSource = ""
        anchorHandle = null
        anchorPresetId = ""
        version++
    }

    @Synchronized
    fun clearAll() {
        resetAnchor()
        baselineParams = null
        baselineRetouch = null
        baselineStats = null
        baselineSource = ""
        syncEnabled = false
        version++
    }

    /** 当前对齐目标：同步开且有基准肤色时用基准，否则用自动锚。 */
    fun alignmentTarget(): AutoParams.SkinStats? =
        if (syncEnabled && baselineStats != null) baselineStats else anchorStats

    fun describe(): String = when {
        syncEnabled && baselineParams != null ->
            "基准同步开（$baselineSource）"
        anchorStats != null -> "组锚：$anchorSource"
        anchorHandle != null -> "基准张待处理：$anchorSource"
        baselineParams != null -> "已设基准（$baselineSource），同步未开"
        else -> "无基准（首张精修自动成锚）"
    }
}

/** 进程级基准持有器：编辑器与相机页共用同一份（同组定义 = 本次会话）。 */
object GroupBaseline {
    val holder = GroupAnchor()
}

/**
 * 自动流水线选项（批次 G）：白平衡模式 / 预设强度自适应 / 组级基准。
 * 经 Controller → Gateway → CameraBatch → Analyzer 逐层透传（带默认值，
 * 旧调用点不改）。
 */
data class AutoPipelineOptions(
    val wbMode: AutoParams.WhiteBalanceMode = AutoParams.WhiteBalanceMode.Standard,
    val adaptivePreset: Boolean = true,
    val group: GroupAnchor = GroupBaseline.holder
)
