package com.hifn.pixelcake.core.camera

/**
 * 多存储卡的对象句柄合并（纯逻辑，JVM 可测）。
 *
 * 双卡机身可能把新片写到另一张卡上。只查第一张卡时，那张照片会出现在缩略图栏
 * （相册列表本来就是全存储扫的），却永远不会自动出片。
 *
 * - 没有任何存储 / 全部失败 → **null**：与「卡上确实无对象」（空列表）严格区分
 *   （审计 01 P0-2），调用方不得把它当基线；
 * - **任一**存储失败也返回 null：部分视图下，当时失败的那张卡恢复后，它上面的旧片会被
 *   当成新片导出。宁可这一轮不出片，下一轮重查；
 * - 结果去重并按句柄升序（旧 → 新），与单卡查询的口径一致。
 */
object HandleQueryMerge {

    /**
     * @param perStorage 每个存储一次查询的结果；null = 这张卡这一轮没查到
     * @return 合并后的全部对象句柄；null = 这一轮整体不可信
     */
    fun merge(perStorage: List<List<Int>?>): List<Int>? {
        if (perStorage.isEmpty()) return null
        val handles = perStorage.mapNotNull { it }
        // 少了一个 = 有存储这一轮没查到
        if (handles.size != perStorage.size) return null
        return handles.flatten().distinct().sorted()
    }
}
