package com.hifn.pixelcake.core.edit

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 编辑会话的**可持久化记录**（v0.7.2：进程死亡恢复，§19.4 遗留项的全量落地）。
 *
 * ## 解决什么
 *
 * AppRoot 的全部状态都是 `remember`（无 ViewModel），进程在后台被杀后用户回来，
 * 只剩一张空首页 —— RAW 重导 + 整段重修。本记录把「还原图」所需的最小集合持久化：
 * 源 uri + 旋转圈数 + **整条编辑时间线**（含撤销/重做位置）。恢复时重新解码源图、
 * 从 pristine 重推旋转、重建历史 —— 会话无缝续上。
 *
 * ## 与 [EditDocument] 的关系
 *
 * 时间线的每一步复用 [EditDocument]（params/retouch/layers 的既有 JSON 文档，
 * T1 的唯一入口），本类只补「uri + 旋转 + 时间线位置」三个外壳字段 ——
 * JSON 兼容性纪律（新增字段带默认值）原样继承。
 *
 * ## 持久化时机与清除（调用方契约，见 MainActivity）
 *
 * - **写**：编辑器打开期间，可观察状态（params/retouch/layers/旋转/uri）每次变化
 *   防抖落盘（编辑是低频写、SharedPreferences 单键覆盖，无放大风险）；
 * - **清**：`editorOnBack`（用户主动退出）与换图瞬间 —— 前者是「会话结束」的语义，
 *   后者由新会话的首笔写入覆盖；App 冷启动恢复成功后同样清除（一次性凭据）。
 * - **权限**：SAF（OpenDocument）授权可 `takePersistableUriPermission` 持久化；Photo Picker
 *   的授权多数机型**不可** take（take 会抛 SecurityException，调用方 runCatching 兜住）——
 *   但 picker 授权本身能**跨进程死亡**存活（不能跨重启）。因此：进程死亡恢复对两类来源都成立；
 *   设备重启后的恢复只有 SAF 来源可用，其余走「解码失败 ⇒ 清档」的既有降级路径。
 */
@Serializable
data class SessionRecord(
    val version: Int = SessionJson.CURRENT_VERSION,
    /** 源图 uri（字符串形式；恢复时 parse 回 Uri） */
    val srcUri: String,
    /** 旋转圈数（0..3）。恢复时从 pristine 重推，零累积损失 —— 与会话内旋转同一条路径 */
    val rotationQuarterTurns: Int = 0,
    /** 时间线中「当前态」的下标（= EditHistory.step） */
    val position: Int = 0,
    /** 整条编辑时间线（undo 栈 + 当前 + redo 栈，时间序） */
    val timeline: List<EditDocument> = emptyList(),
    /** 最近一次保存时间戳（ms，UI 优化第三批：多项目按时间排序与展示，旧存档默认 0） */
    val updatedAtMs: Long = 0L,
    // ———— v0.9.x：把「存档口径」补齐到「编辑口径」 ————
    //
    // 画笔蒙版 / 祛瑕描迹 / 预设选中态此前**不入存档** ⇒ 恢复出来的画面与存档前不一致
    //（蒙版没了、预设高亮没了）。它们是**会话级工具态**，不是「一步编辑」——
    // 所以它们进本记录（存档），**刻意不进 [EditSnapshot] / [EditDocument]**（撤销栈）：
    // 项目早已决定画笔描迹不回退（见 `EditModel.EditSnapshot` 的 KDoc），
    // 把它们塞进快照等于顺手改了撤销语义。
    //
    // 全部带默认值 ⇒ 旧存档（无这些键）解码后自然回落到「无蒙版 / 无预设选中」，不会炸。
    /** 皮肤画笔描迹（归一化坐标，与 MainActivity 的 `brushStrokes` 同型）。 */
    val brushStrokes: List<Pair<Float, Float>> = emptyList(),
    /** 画笔半径（占短边比例）。描迹不带半径 ⇒ 蒙版形状会与存档前不同，故一并存档。 */
    val brushRadius: Float = 0.04f,
    /** 祛瑕描迹（归一化坐标，与 MainActivity 的 `inpaintStrokes` 同型）。 */
    val inpaintStrokes: List<Pair<Float, Float>> = emptyList(),
    /** 祛瑕半径（占短边比例）。 */
    val inpaintRadius: Float = 0.01f,
    // 批次 I：「祛痘擦回」的排除区半径此前与「祛瑕」共用 inpaintRadius ——
    // 两个**不同工具**共用一个状态，调一个会静默改掉另一个。拆成独立字段。
    // 带默认值 ⇒ 旧存档（无此键）解码后回落到与祛瑕同值，不会炸。
    /** 祛痘擦回（排除区）半径（占短边比例）。 */
    val eraseRadius: Float = 0.02f,
    /**
     * 祛瑕点（每点独立半径 rNorm 占短边比例，R1 新增）。
     * 旧存档只有 [inpaintStrokes]（纯坐标）⇒ decode 后若本字段为空由调用方按旧坐标 + [inpaintRadius] 迁移。
     */
    val inpaintSpots: List<InpaintSpot> = emptyList(),
    /** 当前生效的预设 id（UI 高亮用；`"none"` = 未选中）。 */
    val activePresetId: String = "none"
)

/**
 * [SessionRecord] ⇄ JSON 的唯一入口（与 [EditSnapshotJson] 同一套兼容性纪律）。
 */
object SessionJson {

    const val CURRENT_VERSION = 1

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    /** 编码。永不失败（全部字段是基本类型与 List）。 */
    fun encode(record: SessionRecord): String = json.encodeToString(SessionRecord.serializer(), record)

    /**
     * 解码。null = 不是本格式的 JSON（旧版本残留 / 手改坏）—— 调用方按「无会话」处理。
     * 时间线为空或 position 越界的记录同样视为无效（半截写入的保护）。
     */
    fun decode(text: String): SessionRecord? {
        val record = try {
            json.decodeFromString(SessionRecord.serializer(), text)
        } catch (t: Throwable) {
            return null
        }
        if (record.srcUri.isBlank() || record.timeline.isEmpty() ||
            record.position < 0 || record.position >= record.timeline.size
        ) return null
        return record
    }
}

/** 一个手动祛瑕点：坐标相对画面宽高（0..1），[rNorm] 相对画面短边，每点自带半径。 */
@Serializable
data class InpaintSpot(val nx: Float, val ny: Float, val rNorm: Float)
