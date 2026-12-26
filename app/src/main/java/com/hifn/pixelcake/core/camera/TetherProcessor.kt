package com.hifn.pixelcake.core.camera

import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.CameraPhotoFilter
import com.hifn.pixelcake.camera.PtpObjectInfo

/**
 * 系留轮询的**纯逻辑状态机**（批 5 可测化，hy4 阶段 2 判据 11；v2 2026-12-26）。
 *
 * 从相机页的自动出片循环（`CameraController.runTetherLoop`）里抽出
 * 「哪些对象是新的、哪些该记账跳过」的决策，让每条判据各自有一条**会红的 JVM 回归测试**
 * （假设备：句柄与对象信息全用假数据）：
 * - **K2 基线播种**：本次会话第一次开自动出片时，卡上已有的对象全部记为已知，
 *   绝不把旧片当新片处理；基线查询失败（null）与空卡严格区分（审计 01 P0-2），
 *   失败不记账、调用方不进轮询。**只播一次**：之后开关自动出片沿用记账，
 *   开关关着时拍的、循环被取消时还没处理完的，重新打开后照常出片；
 * - **K3 坏对象记账**：读不到 Info / 非照片的对象**先记账再跳过** —— 否则它会永远
 *   占住每轮 [maxPerRound] 的名额，新片排在后面永远进不来。读不到 Info 先按瞬时失败
 *   重试（事件刚到时机身常忙），连续 [MAX_INFO_FAILS] 次才当坏对象；
 * - **K1 路由契约**：交给处理回调的 [CameraPhoto] 携带 `isRaw` 标记（ARW → LibRaw
 *   线性管线的路由依据），由单测钉住「RAW 对象必须以 `isRaw == true` 交付」。
 *
 * ## v2：处理完才记账
 *
 * v1 在**交付时**就把句柄记为已知。可循环随时会被取消（开关拨动 / 拔线重插 / 离开相机页），
 * 交付了却没处理完的那张从此再也不会被交付 —— 唯一的痕迹是一行会被滚出显示区的日志。
 * v2 把「在途」与「已终结」分开：[collectNewPhotos] 只登记在途，成功 [markDone] /
 * 确定性失败 [markFailed] / 重试到头才终结；循环重启时调用 [releaseInFlight]，
 * 在途的全部重新进入候选。
 *
 * ## v2：RAW + JPEG 双格式配对
 *
 * 机身设成 RAW+JPEG 时，一次快门在卡上是两个对象（`DSC04836.ARW` / `DSC04836.JPG`）。
 * v1 两张各走一遍：每张快门导出两张、处理时间翻倍。v2 按文件名主干配对，
 * 只让优选的那个格式（[pairPreference]）出片，另一个记账跳过：
 * - 同一轮里两个都到：直接配对；
 * - 先到的已交付 / 已出片，后到的另一个格式：跳过；
 * - 已经观察到这张卡在拍双格式之后，非优选的成员单独到达时**暂缓一轮**
 *   （[MAX_DEFER_ROUNDS]），等优选搭档落卡；等不到再自己出片 ——
 *   没观察到之前不暂缓，只拍 JPEG 的机身不会被无故拖慢；
 * - 优选的那个最终出片失败：被跳过的搭档放回候选当备胎，这张照片不至于没有产出。
 *
 * 下载 / 渲染 / 导出留在 UI 层（要 Android 上下文），本类只回答「这一轮该处理谁」。
 */
class TetherProcessor(
    /** 到达流日志（界面可见）；实现方负责上界。 */
    private val log: (String) -> Unit,
    /** 每轮最多处理多少张（保持旧口径：单轮 3 张，避免长卡拖住轮询节奏）。 */
    private val maxPerRound: Int = 3,
    /** RAW + JPEG 同名双格式时自动出片取哪一个。 */
    private val pairPreference: PairPreference = PairPreference.PREFER_RAW
) {
    /** RAW + JPEG 双格式同时存在时的取舍。 */
    enum class PairPreference(val label: String) {
        /** 保留 RAW（走 16-bit 线性管线，本 App 的卖点）。 */
        PREFER_RAW("RAW"),

        /** 保留 JPEG / HEIF（更快，机身已出片）。 */
        PREFER_NON_RAW("JPEG"),

        /** 不配对，两个格式各出一张。 */
        OFF("不配对")
    }

    /** 已终结的对象：已出片 / 确定性失败 / 非照片 / 配对跳过 / 读不到信息。 */
    private val known = LinkedHashSet<Int>()

    /** 已交付、还没终结的对象（循环被取消时由 [releaseInFlight] 放回候选）。 */
    private val inFlight = LinkedHashSet<Int>()

    /** 下载失败计数（句柄 → 已失败次数）；只对「传输失败」的交还重试有意义。 */
    private val failCounts = HashMap<Int, Int>()

    /** `GetObjectInfo` 连续读不到的次数（句柄 → 次数）。 */
    private val infoFails = HashMap<Int, Int>()

    /** 文件名主干 → 已交付的那个格式的句柄（后到的另一格式据此跳过）。 */
    private val deliveredStem = HashMap<String, Int>()

    /** 优选成员句柄 → 因配对被跳过的搭档（优选成员失败时放回候选当备胎）。 */
    private val siblingOf = HashMap<Int, Int>()

    /** 非优选成员已被暂缓的轮数（句柄 → 轮数）。 */
    private val deferRounds = HashMap<Int, Int>()

    /** 被放回候选当备胎的句柄：不再暂缓，直接出片。 */
    private val fallback = HashSet<Int>()

    /** 本次会话里是否观察到过同主干的双格式（观察到才启用暂缓）。 */
    private var pairingSeen = false

    /** 本次会话是否已播过基线（只播一次）。 */
    var baselineSeeded = false
        private set

    /** 已终结的对象数（诊断用）。 */
    val knownCount: Int get() = known.size

    /**
     * K2：开系留先播种基线 —— 卡上已有的对象全部记为已知。
     *
     * [handles] 为 **null = 基线查询失败**（审计 01 P0-2）：不记账、返回 false，
     * 调用方**不得进入轮询**，应提示并重试播种 —— 无基线的轮询会把全卡旧片
     * 当新片逐轮导出。空列表是合法基线（卡上确实无对象），记账后返回 true，
     * 之后出现的新片正常交付。
     *
     * 同一会话只播一次：循环重启再调用时原样返回 true、不改账 ——
     * 否则开关关着时拍的照片会被当成旧片永远不出片。
     *
     * @return true = 基线已播种，可以进入轮询；false = 查询失败，未记任何账。
     */
    fun seedBaseline(handles: List<Int>?): Boolean {
        if (handles == null) {
            log("基线查询失败，未播种：自动出片暂停重试（不会把旧片当新片）")
            return false
        }
        if (baselineSeeded) return true
        known.addAll(handles)
        baselineSeeded = true
        return true
    }

    /**
     * 下载失败后**交还**句柄（v0.7.2，审计 C-F3）：下一轮重新进入候选 ——
     * 「先记账后下载」的原口径会把一次 USB 抖动变成这张照片**永久漏导**，而唯一的
     * 痕迹是一行会被滚出显示区的日志。
     *
     * 重试有上界（[MAX_RETRY_PER_PHOTO]）：持续坏对象在记满次数后保持记账、不再
     * 占每轮名额 —— 否则它会永远挤在 [maxPerRound] 的前排，新片反而进不来（K3 同源）。
     * **只对传输失败调用**：RAW 渲染失败是确定性错误，重试只会反复白白下载整张卡。
     */
    fun releaseForRetry(handle: Int) {
        inFlight.remove(handle)
        val n = (failCounts[handle] ?: 0) + 1
        failCounts[handle] = n
        if (n >= MAX_RETRY_PER_PHOTO) {
            known.add(handle) // 记满：保持记账，停止重试
            log("对象 #$handle 连续传输失败 $n 次，停止自动重试")
            releasePairFallback(handle)
        } else {
            known.remove(handle)
            log("对象 #$handle 传输失败，将在下轮重试（$n/$MAX_RETRY_PER_PHOTO）")
        }
    }

    /**
     * 处理成功后清掉失败计数（批次B，审计 01 P1-2 接线）：
     * 句柄保持记账（不会重复交付），但此前抖动攒下的失败次数归零 ——
     * 否则同一句柄在后续会话/重连里会带着旧账，一次失败就触顶停止重试。
     */
    fun markDone(handle: Int) {
        inFlight.remove(handle)
        known.add(handle)
        failCounts.remove(handle)
        deferRounds.remove(handle)
        fallback.remove(handle)
    }

    /**
     * 确定性失败（解码 / 渲染出错，重试只会重复白跑）：记账、不再交付。
     * 它因配对被跳过的另一格式搭档放回候选当备胎 —— 那张照片不至于没有产出。
     */
    fun markFailed(handle: Int) {
        inFlight.remove(handle)
        known.add(handle)
        failCounts.remove(handle)
        releasePairFallback(handle)
    }

    /**
     * 循环被取消后重新启动时调用：在途（交付了却没处理完）的对象全部重新进入候选。
     *
     * @return 这次被放回候选的句柄（诊断行用；没有在途对象时为空）
     */
    fun releaseInFlight(): List<Int> {
        if (inFlight.isEmpty()) return emptyList()
        val released = inFlight.toList()
        for (h in released) log("对象 #$h 上次没处理完，重新进入自动出片")
        inFlight.clear()
        return released
    }

    /** 某句柄当前已失败次数（诊断/单测用）。 */
    fun failCount(handle: Int): Int = failCounts[handle] ?: 0

    /**
     * 一轮轮询：返回本轮要处理的**新照片**（已按 [CameraPhotoFilter.isPhoto] 过滤）。
     * 返回的照片登记为在途，由调用方用 [markDone] / [markFailed] / [releaseForRetry] 终结。
     *
     * @param handles 当前卡上的全部对象句柄
     * @param objectInfo 句柄 → 对象信息；null = 这一次读不到（K3：先重试，连续失败才记账）
     */
    suspend fun collectNewPhotos(
        handles: List<Int>,
        objectInfo: suspend (Int) -> PtpObjectInfo?
    ): List<CameraPhoto> {
        // 名额上限在**原始 fresh 列表**上截断（与旧口径一致：take(maxPerRound) 先行）
        val window = handles.filter { it !in known && it !in inFlight }.take(maxPerRound)

        // —— 1) 读信息：读不到 ≠ 坏对象 ——
        val candidates = ArrayList<Pair<Int, CameraPhoto>>(window.size)
        for (h in window) {
            val info = objectInfo(h)
            if (info == null) {
                val n = (infoFails[h] ?: 0) + 1
                infoFails[h] = n
                if (n >= MAX_INFO_FAILS) {
                    // K3：坏对象也要记账 —— 否则它每轮都出现在 fresh 里，永久占位。
                    known.add(h)
                    log("跳过连续 $n 次读不到信息的对象 #$h")
                } else {
                    log("对象 #$h 信息读取失败（$n/$MAX_INFO_FAILS），下轮重试")
                }
                continue
            }
            infoFails.remove(h)
            if (!CameraPhotoFilter.isPhoto(info)) {
                // 非照片（目录 / 主题包等）：记账后静默跳过 —— 这是正常对象，不是错误。
                known.add(h)
                continue
            }
            candidates.add(h to CameraPhoto(h, info))
        }

        // —— 2) 同一张照片的另一个格式：已经有交付过的，直接记账跳过 ——
        val pairing = pairPreference != PairPreference.OFF
        val groups = LinkedHashMap<String, ArrayList<Pair<Int, CameraPhoto>>>()
        for (c in candidates) {
            val stem = stemOf(c.second.filename)
            val owner = if (pairing) deliveredStem[stem] else null
            if (owner != null && owner != c.first) {
                known.add(c.first)
                deferRounds.remove(c.first)
                siblingOf.putIfAbsent(owner, c.first)
                pairingSeen = true
                log("对象 #${c.first}（${c.second.filename}）与 #$owner 是同一张照片的另一个格式，已跳过")
                continue
            }
            groups.getOrPut(stem) { ArrayList(2) }.add(c)
        }

        // —— 3) 本轮配对 + 暂缓 + 交付 ——
        val out = ArrayList<CameraPhoto>(candidates.size)
        for ((stem, group) in groups) {
            var pick = group[0]
            if (pairing && group.size > 1) {
                pairingSeen = true
                pick = group.minByOrNull { if (isPreferred(it.second)) 0 else 1 } ?: group[0]
                for (c in group) {
                    if (c.first == pick.first) continue
                    known.add(c.first)
                    siblingOf[pick.first] = c.first
                    log("双格式配对：#${pick.first}（${pick.second.filename}）出片，" +
                        "#${c.first}（${c.second.filename}）跳过")
                }
            }
            for (c in group) {
                if (pairing && c.first != pick.first) continue
                if (pairing && c.first !in fallback && pairingSeen && !isPreferred(c.second)) {
                    // 这张卡在拍双格式：非优选成员单独到达时先暂缓，等优选搭档落卡
                    val waited = deferRounds[c.first] ?: 0
                    if (waited < MAX_DEFER_ROUNDS) {
                        deferRounds[c.first] = waited + 1
                        log("对象 #${c.first}（${c.second.filename}）暂缓一轮，等 ${pairPreference.label} 搭档")
                        continue
                    }
                }
                deferRounds.remove(c.first)
                fallback.remove(c.first)
                if (pairing) deliveredStem[stem] = c.first
                inFlight.add(c.first)
                out.add(c.second)
            }
        }
        return out
    }

    /** 优选成员最终失败：被跳过的搭档放回候选当备胎（不再暂缓，直接出片）。 */
    private fun releasePairFallback(handle: Int) {
        val stem = deliveredStem.entries.firstOrNull { it.value == handle }?.key ?: return
        deliveredStem.remove(stem)
        val sib = siblingOf.remove(handle) ?: return
        known.remove(sib)
        fallback.add(sib)
        log("对象 #$handle 出片失败，改用它的另一格式 #$sib 重试")
    }

    private fun isPreferred(photo: CameraPhoto): Boolean = when (pairPreference) {
        PairPreference.PREFER_RAW -> photo.isRaw
        PairPreference.PREFER_NON_RAW -> !photo.isRaw
        PairPreference.OFF -> true
    }

    companion object {
        /** 单张照片的最大自动重试次数（含首次失败）。 */
        const val MAX_RETRY_PER_PHOTO = 3

        /** `GetObjectInfo` 连续读不到多少次才当坏对象记账。 */
        const val MAX_INFO_FAILS = 2

        /** 非优选成员最多暂缓几轮（每轮 = 一次事件或一个轮询节拍）。 */
        const val MAX_DEFER_ROUNDS = 1

        /** 文件名主干（去扩展名、忽略大小写）：`DSC04836.ARW` 与 `DSC04836.JPG` 同为 `DSC04836`。 */
        fun stemOf(filename: String): String {
            val dot = filename.lastIndexOf('.')
            return (if (dot > 0) filename.substring(0, dot) else filename).uppercase()
        }
    }
}
