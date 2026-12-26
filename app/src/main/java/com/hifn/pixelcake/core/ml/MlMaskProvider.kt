package com.hifn.pixelcake.core.ml

import android.content.Context
import android.os.SystemClock
import android.graphics.Bitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import com.hifn.pixelcake.diag.DebugLog

/**
 * ML 蒙版的进程级提供者（P1p-1，批次 5 起扩出对象作用域）。
 *
 * 职责（`docs/PHASE_DESIGN_HISTORY.md`（P1+ 部分） §6/§9、`docs/OBJECT_TONE_DESIGN.md` §8）：
 * 1. **懒加载**模型（首次真正需要时才建，避免拖慢冷启动）；GPU→CPU 级联在 [LiteRtSkinMaskModel] 内完成；
 * 2. **每图一次推理 + 缓存**：以调用方给的 [key] 标识源图；
 * 3. **一次推理、两种产物**：缓存的是**原始 6 类概率**，皮肤蒙版（[skinMaskFor]）与
 *    各对象作用域蒙版（[objectMasksFor]）都从这一份构造。若不这样做，同时开自动蒙版与
 *    对象作用域会**对同一张图跑两遍模型**（Pixel 6 基准 GPU ≈71ms / CPU ≈218ms）；
 * 4. **降级**：模型缺失 / 推理失败 → 返回 `null`，由调用方回退「画笔蒙版 → `FullMask`」
 *    （对象作用域则回退「只支持整图」）；发生 `OutOfMemoryError` 则**本会话直接关闭**，
 *    避免反复触发；
 * 5. 全程打 [DebugLog.TAG_ML] 日志，便于真机回传日志核对「是否真的走了 GPU / 模型是否加载成功」。
 *
 * 注意：本对象**不持有 Bitmap**，只缓存 256×256 的概率（≈1.5MB）与由它派生的网格（每个 ≈256KB，
 * 懒构建）。**绝不物化整幅蒙版** —— 33MP 下 `FloatArray(7008×4672)` 是 131MB。
 */
object MlMaskProvider {

    @Volatile
    private var model: SkinMaskModel? = null

    @Volatile
    private var modelResolved = false

    /** OOM 等致命失败后置位：本会话不再尝试自动蒙版。 */
    @Volatile
    private var disabled = false

    /**
     * 连续 OOM 次数；达到 [MAX_OOM_BEFORE_PERMANENT] 后**永久**关闭（进程内）。
     *
     * 为什么不一次就永久：`disabled` 只挡住本会话，换图（[invalidate]）后还会再试；
     * 但如果这台设备是真的内存不够，第二次 OOM 就不该再让用户等一次几十毫秒~数秒的
     * 推理再失败。两次是「偶发」与「必然」之间的分界线。
     */
    @Volatile
    private var oomCount = 0

    @Volatile
    private var permanentlyDisabled = false

    /**
     * 释放已加载的模型（把 native 内存还给系统）。
     *
     * 只在 OOM 之后调用 —— 那时模型**永远不会被用到**，留着就是纯浪费。
     * 平时不主动释放：模型是进程级复用的，每次换图重建一次反而更慢。
     */
    private fun releaseModel() {
        synchronized(this) {
            runCatching { model?.close() }
            model = null
            modelResolved = false
        }
    }

    /** 概率缓存的 key（含源图标识与尺寸）。只有它匹配才认为缓存有效。 */
    @Volatile
    private var cacheKey: String? = null

    @Volatile
    private var cacheProbs: FloatArray? = null

    @Volatile
    private var cacheSide: Int = 0

    /** 与 [cacheProbs] 同批的 letterbox 几何（审计 02 P1-2）；换图时与概率一起作废。 */
    @Volatile
    private var cacheLetterbox: LetterboxTransform? = null

    /** 由 [cacheProbs] 派生的两种产物，各自懒构建。key 变化时一起作废。 */
    private var cacheSkin: MlSkinMask? = null
    private var cacheObjects: ObjectMasks? = null

    /** 已加载模型的加速器名（`GPU` / `CPU`）；模型未加载时为 `null`。供 UI 展示与真机验收核对。 */
    val accelerator: String? get() = model?.acceleratorName

    // ———— 只读状态（UI 3.0 §N「端侧模型中心」）————
    //
    // 一律暴露成**只读 val**，不把字段改 public：这些量由内部推理路径维护，
    // 外部只该「看」。改错一个 `disabled` 就能让自动蒙版在这个会话里永久停摆，
    // 而界面上没有任何东西会解释为什么 —— 那正是这个页面存在的理由（让状态可见）。

    /** 模型实例是否已解析出来（`false` + [accelerator] 为 null = 本进程还没加载过）。 */
    val isModelResolved: Boolean get() = modelResolved

    /** 本会话已放弃自动蒙版（加载失败 / 首次 OOM）。换图后可能恢复。 */
    val isDisabled: Boolean get() = disabled

    /** 连续 OOM 次数。达到 [oomThreshold] 即永久关闭。 */
    val oomCountForUi: Int get() = oomCount

    /** 进程内永久关闭（连续 OOM 达到阈值）—— 只有重启 App 才能恢复。 */
    val isPermanentlyDisabled: Boolean get() = permanentlyDisabled

    /** 已缓存概率的边长；0 = 当前这张图还没推理过。 */
    val cachedSideForUi: Int get() = cacheSide

    /**
     * 模型**创建失败**的原因（v0.7.2，审计 C-F5）：`LiteRtSkinMaskModel.createOrNull`
     * 返回 null 时留下的最近一次异常摘要。null = 尚未尝试加载或加载成功 ——
     * 它与「未加载」的区别是诊断页的核心价值：用户与开发者必须能区分
     * 「还没预热」与「预热过了但坏了」。
     */
    var lastLoadErrorForUi: String? = null
        private set

    // ---- 推理统计（v0.7.2，UI3.0 §N「推理概况」的进程内落地）----
    // 非持久化：进程重启归零（§09 已豁免跨进程聚合）；写点都在推理线程，
    // 读点在模型中心的快照刷新 —— 单写多读的 Long/Int，JVM 下可见性足够诊断用。
    // v0.7.3（审计 P3-1）：@Volatile —— 写点在推理线程、读点在 UI 快照刷新
    @Volatile
    var inferenceCountForUi: Int = 0
        private set
    @Volatile
    var totalInferenceMsForUi: Long = 0
        private set
    @Volatile
    var lastInferenceMsForUi: Long = 0
        private set
    /** GPU delegate 尝试失败 → CPU 接管的次数（降级链的现场证据）。 */
    @Volatile
    var gpuDowngradeCountForUi: Int = 0
        private set
    /** 模型资产的 SHA-256（前 16 位用于展示；后台一次性计算）。 */
    @Volatile
    var modelSha256ForUi: String? = null
        private set
    @Volatile
    private var shaJobStarted = false

    // v0.7.7（安全审计 LOW-3）：随包模型预期指纹 —— 资产被意外替换/损坏时可被发现
    //（构建缓存污染、传输截断、恶意替换都逃不过这一步）。
    const val EXPECTED_MODEL_SHA256 =
        "c6748b1253a99067ef71f7e26ca71096cd449baefa8f101900ea23016507e0e0"

    /** null = 尚未算完；true/false = 与预期指纹比对结果（诊断页展示）。 */
    @Volatile
    var modelHashVerifiedForUi: Boolean? = null
        private set

    /** 模型中心（UI 3.0 §N）的行数据：键 = 展示名，值 = 展示值。只读快照。 */
    fun diagnostics(): Map<String, String> = mapOf(
        "模型已加载" to (model != null).toString(),
        "加速器" to (accelerator ?: "未加载"),
        "加载失败" to (lastLoadErrorForUi ?: "—"),
        "本会话禁用" to disabled.toString(),
        "永久关闭" to permanentlyDisabled.toString(),
        "OOM 计数" to oomCount.toString(),
        "推理次数" to inferenceCountForUi.toString(),
        "平均 / 最近耗时" to
            (if (inferenceCountForUi > 0)
                "${totalInferenceMsForUi / inferenceCountForUi} / ${lastInferenceMsForUi} ms"
            else "—"),
        "加速器降级(GPU→CPU)" to gpuDowngradeCountForUi.toString(),
        "模型 SHA-256" to ((modelSha256ForUi?.take(16))?.plus("…") ?: "—"),
        "模型指纹校验" to when (modelHashVerifiedForUi) {
            true -> "符合预期"
            false -> "⚠ 与预期不符"
            null -> "—"
        },
        "概率缓存边长" to (if (cacheSide > 0) cacheSide.toString() else "未推理"),
        "缓存键" to (cacheKey?.take(24) ?: "无")
    )

    /** 永久关闭的 OOM 阈值（UI 要显示「1 / 2」这类进度）。 */
    val oomThreshold: Int get() = MAX_OOM_BEFORE_PERMANENT

    /**
     * 为 [src] 生成皮肤蒙版；返回对象的 [MlSkinMask.resampleTo] 可安全用于任意目标尺寸。
     *
     * `@Synchronized`：编辑器的预览重渲与导出可能并发进入（两者都在 `Dispatchers.Default`），
     * 串行化可避免同一 key 被重复推理、以及缓存字段被交错写坏。
     *
     * @param key 源图标识（应区分 URI、尺寸及位图实例/内容代次）；相同 key 命中缓存
     * @return 失败返回 `null`（**不抛异常**）
     */
    @Synchronized
    fun skinMaskFor(context: Context, src: Bitmap, key: String): MlSkinMask? {
        if (!ensureProbs(context, src, key)) return null
        cacheSkin?.let { return it }
        val probs = cacheProbs ?: return null
        val mask = MlSkinMask.fromProbs(probs, cacheSide, src.width, src.height, letterbox = cacheLetterbox)
        cacheSkin = mask
        DebugLog.i(
            DebugLog.TAG_ML,
            "skin mask ready",
            mapOf<String, Any>("key" to key, "grid" to mask.gridSide, "accel" to (accelerator ?: "none")),
        )
        // v0.9.8 详细日志：网格几何与平均皮肤概率（核对蒙版坐标 / 是否整体偏弱）
        DebugLog.v(
            DebugLog.TAG_ML, "skin mask detail",
            mapOf<String, Any>(
                "key" to key, "src" to "${src.width}x${src.height}", "side" to cacheSide,
                "letterbox" to (cacheLetterbox != null)
            )
        )
        return mask
    }

    /**
     * 为 [src] 生成**全部对象作用域**的蒙版（批次 5）。
     *
     * 与 [skinMaskFor] 共用同一份概率缓存 ⇒ 两者同时使用时**只推理一次**。
     * 各作用域的网格按需构建（用户建了几层就算几路，见 [ObjectMasks.builtGridCount]）。
     *
     * @return 失败返回 `null`（**不抛异常**）；调用方据此把对象作用域降级为「只支持整图」
     */
    @Synchronized
    fun objectMasksFor(context: Context, src: Bitmap, key: String): ObjectMasks? {
        if (!ensureProbs(context, src, key)) return null
        cacheObjects?.let { return it }
        val probs = cacheProbs ?: return null
        val masks = ObjectMasks.fromProbs(probs, cacheSide, src.width, src.height, cacheLetterbox)
        cacheObjects = masks
        DebugLog.i(
            DebugLog.TAG_ML,
            "object masks ready",
            mapOf<String, Any>("key" to key, "side" to masks.gridSide, "accel" to (accelerator ?: "none")),
        )
        return masks
    }

    /**
     * 保证 [key] 对应的**原始 6 类概率**已在缓存里（必要时跑一次推理）。
     *
     * ⚠️ **先成功、后写缓存**：`inferProbs` 失败时绝不写入 —— 若先把 `cacheKey` 改成新 key
     * 再赋值 probs，一次失败的推理就会把**上一张图**的概率留在「新 key」名下，
     * 之后所有调用都会命中一个属于别人的缓存。这类错误不会崩，只会让蒙版安静地套错图。
     */
    private fun ensureProbs(context: Context, src: Bitmap, key: String): Boolean {
        if (disabled) return false
        if (cacheProbs != null && cacheKey == key) return true
        if (src.width <= 0 || src.height <= 0) return false

        val m = ensureModel(context) ?: return false
        return try {
            val side = m.side
            // 审计 02 P1-2：分割输入改 letterbox（与人脸检测同口径），不再把
            // 3:2/竖幅图拉伸成正方形。补边黑（ARGB 0 → 归一化 0，与
            // LiteRtSkinMaskModel 的 /255 口径一致）；概率网格的有效内容只占
            // 居中矩形，蒙版采样经 LetterboxTransform 换算回原图坐标。
            val lb = LetterboxTransform(src.width, src.height, side, side)
            val argb = IntArray(side * side) { LetterboxTransform.BORDER_ARGB }
            // getPixels 的 offset 是数组偏移（见 MlFaceProvider 同处注释），
            // 源图原点恒 (0,0)，letterbox 偏移只进数组下标。
            val arrayOffset = lb.offsetY * side + lb.offsetX
            if (lb.scaledW == src.width && lb.scaledH == src.height) {
                src.getPixels(argb, arrayOffset, side, 0, 0, src.width, src.height)
            } else {
                val scaled = Bitmap.createScaledBitmap(src, lb.scaledW, lb.scaledH, true)
                scaled.getPixels(argb, arrayOffset, side, 0, 0, lb.scaledW, lb.scaledH)
                if (scaled !== src) scaled.recycle()
            }

            val t0 = SystemClock.elapsedRealtime()
            val probs = m.inferProbs(argb) ?: return false
            // 推理统计（模型中心展示用）：单点计时，无锁 —— 写点唯一（推理串行于 @Synchronized）
            lastInferenceMsForUi = SystemClock.elapsedRealtime() - t0
            totalInferenceMsForUi += lastInferenceMsForUi
            inferenceCountForUi += 1
            cacheKey = key
            cacheProbs = probs
            cacheSide = side
            cacheLetterbox = lb
            // 真机核对 letterbox 几何：scaled/offset 与源图宽高比对得上，
            // 蒙版坐标映射才可信（审计 02 P1-2 的验收点）。
            DebugLog.i(
                DebugLog.TAG_ML, "segment letterbox",
                mapOf(
                    "key" to key, "src" to "${src.width}x${src.height}",
                    "scaled" to "${lb.scaledW}x${lb.scaledH}",
                    "offset" to "${lb.offsetX},${lb.offsetY}",
                    "inferMs" to lastInferenceMsForUi
                )
            )
            // 换了图 ⇒ 派生产物必须一起作废（它们是从旧 probs 构建的）。
            cacheSkin = null
            cacheObjects = null
            true
        } catch (t: Throwable) {
            if (t is OutOfMemoryError) {
                // ⚠️ OOM 之后**必须把 native 内存还回去**：`CompiledModel`（GPU delegate 可能持
                // 数十 MB）、`Environment`、`inputs`/`outputs` 的 tensor buffer 会全部留在进程里，
                // 而 `disabled = true` 之后**永远不会再用到它们** —— 该释放的不释放，
                // 是 OOM 之后最危险的状态。
                //
                // 同时 OOM 计数：换图是新会话，值得再给一次机会（`invalidate` 会复位计数）。
                // 「一次与分割无关的瞬时 OOM 让自动蒙版在整个进程生命周期内静默降级」
                // 是比「这次失败」严重得多的故障 —— 用户只会看到「自动蒙版不可用」，
                // 像功能 bug 而不像资源问题。
                disabled = true
                oomCount += 1
                if (oomCount >= MAX_OOM_BEFORE_PERMANENT) {
                    permanentlyDisabled = true
                    DebugLog.e(
                        DebugLog.TAG_ML, "OOM x$oomCount -> auto mask disabled permanently",
                        mapOf("key" to key)
                    )
                }
                releaseModel()
                DebugLog.e(DebugLog.TAG_ML, "OOM -> auto mask disabled for this session", mapOf("key" to key))
            } else {
                DebugLog.e(
                    DebugLog.TAG_ML,
                    "segment inference failed",
                    mapOf("key" to key, "err" to (t.message ?: t.javaClass.simpleName)),
                )
            }
            false
        }
    }

    /** 同步懒加载（重复调用只解析一次）。 */
    private fun ensureModel(context: Context): SkinMaskModel? {
        model?.let { return it }
        synchronized(this) {
            model?.let { return it }
            if (modelResolved || permanentlyDisabled) return null
            modelResolved = true
            val m = LiteRtSkinMaskModel.createOrNull(context.applicationContext) { gpuDowngradeCountForUi += 1 }
            model = m
            if (m == null) {
                DebugLog.w(
                    DebugLog.TAG_ML,
                    "auto mask unavailable -> callers fall back to brush/FullMask",
                )
                // v0.7.2（审计 C-F5）：诊断页要能回答「为什么失败」。
                // createOrNull 内部吞掉异常只留 DebugLog —— 这里取不到堆栈摘要时
                // 至少标记「创建返回 null（资产缺失 / 委托初始化失败）」。
                lastLoadErrorForUi = "createOrNull 返回 null（资产缺失或加速器初始化失败，详见日志）"
            } else {
                lastLoadErrorForUi = null
                // SHA-256：加载成功后一次性算（16MB 资产 ≈ 百毫秒级，发生在已处于
                // 后台的加载线程上，不占推理热路径）；失败不致命，诊断页显示「—」。
                // v0.7.3（审计 P3-2）：SHA 移出 synchronized 关键路径 —— 后台一次性协程
                // 懒算（16MB ≈ 百毫秒），期间诊断页显示「—」，不阻塞首次推理。
                if (!shaJobStarted) {
                    shaJobStarted = true
                    CoroutineScope(Dispatchers.Default).launch {
                        modelSha256ForUi = runCatching {
                            val dig = java.security.MessageDigest.getInstance("SHA-256")
                            context.assets.open(LiteRtSkinMaskModel.MODEL_ASSET).use { input ->
                                val buf = ByteArray(1 shl 16)
                                while (true) {
                                    val n = input.read(buf)
                                    if (n < 0) break
                                    dig.update(buf, 0, n)
                                }
                                dig.digest().joinToString("") { "%02x".format(it) }
                            }
                        }.getOrNull()
                        modelHashVerifiedForUi = modelSha256ForUi?.equals(EXPECTED_MODEL_SHA256, ignoreCase = true)
                        if (modelHashVerifiedForUi == false) {
                            DebugLog.e(DebugLog.TAG_ML, "skin mask model sha mismatch", mapOf("sha16" to (modelSha256ForUi?.take(16) ?: "—")))
                        }
                    }
                }
                DebugLog.i(
                    DebugLog.TAG_ML,
                    "skin mask model loaded",
                    mapOf(
                        "accel" to m.acceleratorName,
                        "side" to m.side,
                        "asset" to LiteRtSkinMaskModel.MODEL_ASSET,
                    ),
                )
            }
            return m
        }
    }

    /** 源图变了（重新打开/换图）时调用，丢掉上一次的概率与派生蒙版。 */
    @Synchronized
    fun invalidate() {
        cacheKey = null
        cacheProbs = null
        cacheSide = 0
        cacheLetterbox = null
        cacheSkin = null
        cacheObjects = null
        // 换图 = 新会话：把「本次会话禁用」与 OOM 计数都复位。
        // 以前 `disabled` 从不复位 ⇒ 一次瞬时 OOM 会在整个进程生命周期里静默阉割自动蒙版。
        disabled = false
        oomCount = 0
    }

    /** 连续 OOM 多少次后永久关闭自动蒙版。两次是「偶发」与「必然」的分界。 */
    private const val MAX_OOM_BEFORE_PERMANENT = 2
}
