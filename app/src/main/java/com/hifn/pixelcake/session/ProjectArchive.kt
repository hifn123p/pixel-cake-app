package com.hifn.pixelcake.session

import android.content.Context
import com.hifn.pixelcake.core.edit.SessionJson
import com.hifn.pixelcake.core.edit.SessionRecord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * 多项目会话档案（v0.12 UI 优化第三批）。
 *
 * 背景：旧 [SessionStore] 只有单键 `record`，每次新导入都 `clear` ⇒ 用户前一天的修图进度
 * 被下一次导入永久覆盖，首页「最近」也永远只有一条。
 *
 * 本档案把「当前活动会话」与「最近项目列表」分开：
 * - [active] 仍是**一次性凭据**（冷启动自动恢复 / 误触返回后恢复；恢复成功即清）；
 * - [projects] 是按 [SessionRecord.srcUri] 归并的**持久快照**，每次进入编辑器（导入 /
 *   恢复）与每次退出、定时防抖保存时同步更新，不会因换图而丢失。
 *
 * 兼容：已有 `session_store.xml` 里的旧版单键 JSON 原样可读，首次保存时自动升格进
 * [projects]。[SessionJson] 保留 `ignoreUnknownKeys + defaults`，版本校验只针对档案壳。
 */
object ProjectArchive {

    private const val PREFS = "session_store"
    private const val ACTIVE_KEY = "record"
    private const val PROJECTS_KEY = "projects"
    const val MAX_PROJECTS = 6

    @Serializable
    data class File(
        val version: Int = 1,
        val projects: List<SessionRecord> = emptyList()
    )

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        isLenient = false
    }

    /** 当前活动的一次性凭据（保留旧 [SessionStore] 语义）。 */
    fun loadActive(context: Context): SessionRecord? = SessionStore.load(context)

    fun saveActive(context: Context, record: SessionRecord) = SessionStore.save(context, record)

    fun clearActive(context: Context) = SessionStore.clear(context)

    /** 读取最近项目列表，按最近更新倒序；损坏 / 非本格式返回空列表。 */
    fun loadProjects(context: Context): List<SessionRecord> {
        val text = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(PROJECTS_KEY, null) ?: return emptyList()
        return runCatching {
            val file = json.decodeFromString(File.serializer(), text)
            if (file.version != 1) return emptyList()
            file.projects
                .mapNotNull { SessionJson.decode(SessionJson.encode(it)) }
                .distinctBy { it.srcUri }
                .sortedByDescending { it.updatedAtMs }
                .take(MAX_PROJECTS)
        }.getOrDefault(emptyList())
    }

    /**
     * 写入/更新一个项目的快照（按 [SessionRecord.srcUri] 覆盖，保持最多 [MAX_PROJECTS] 条）。
     * 使用 `commit()` 同步落盘：退出编辑器后立刻冷启动也能读到刚保存的项目，
     * 不依赖 `apply()` 的异步落盘时序。
     */
    fun upsert(context: Context, record: SessionRecord, nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val stamped = record.copy(updatedAtMs = nowMs.coerceAtLeast(0L))
            val legacy = prefs.getString(ACTIVE_KEY, null)
                ?.let { SessionJson.decode(it) }
            val current = loadProjects(context).toMutableList()
            // 首次从旧单键升级：把还没归并过的活动会话补进列表
            if (legacy != null && current.none { it.srcUri == legacy.srcUri }) {
                current.add(legacy.copy(updatedAtMs = minOf(legacy.updatedAtMs, nowMs)))
            }
            current.removeAll { it.srcUri == stamped.srcUri }
            current.add(stamped)
            val next = current.sortedByDescending { it.updatedAtMs }.take(MAX_PROJECTS)
            prefs.edit()
                .putString(PROJECTS_KEY, json.encodeToString(File.serializer(), File(projects = next)))
                .commit()
        }
    }

    /** 删除一个项目（不碰 [active]，活动会话有自己的清除点）。 */
    fun remove(context: Context, srcUri: String) {
        runCatching {
            val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val next = loadProjects(context).filter { it.srcUri != srcUri }
            prefs.edit()
                .putString(PROJECTS_KEY, json.encodeToString(File.serializer(), File(projects = next)))
                .commit()
        }
    }

    /**
     * 项目列表纯函数归并（JVM 可测）：按 srcUri 去重、按各自 [SessionRecord.updatedAtMs] 倒序、
     * 有界截断。`nowMs` 只在记录本身没有时间戳（旧存档）时兜底，绝不覆盖已有时间戳 ——
     * 否则用更早的快照归并时会把旧项目错误地顶到最近。
     */
    fun merge(
        existing: List<SessionRecord>,
        incoming: SessionRecord,
        nowMs: Long = System.currentTimeMillis(),
        max: Int = MAX_PROJECTS
    ): List<SessionRecord> {
        val stamped = if (incoming.updatedAtMs > 0L) incoming
        else incoming.copy(updatedAtMs = nowMs.coerceAtLeast(0L))
        val map = LinkedHashMap<String, SessionRecord>()
        for (r in existing) {
            if (r.srcUri.isBlank()) continue
            val prev = map[r.srcUri]
            if (prev == null || prev.updatedAtMs <= r.updatedAtMs) map[r.srcUri] = r
        }
        // 只有不早于已有快照才覆盖：旧快照归档不能把项目进度与时间倒退
        val prev = map[stamped.srcUri]
        if (prev == null || prev.updatedAtMs <= stamped.updatedAtMs) {
            map[stamped.srcUri] = stamped
        }
        return map.values.sortedByDescending { it.updatedAtMs }.take(max.coerceAtLeast(1))
    }
}
