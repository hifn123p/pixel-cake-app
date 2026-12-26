package com.hifn.pixelcake.core.camera

/**
 * 相机页胶片条的「一键选择」策略（纯函数，JVM 单测）。
 *
 * 全选 / 选星标 / 选未出片共用同一个手感：目标集合**已经正好是当前选择**时再点一下是取消，
 * 否则把选择换成目标集合 —— 不必先「全不选」再点下一步。
 */
object PhotoSelection {

    /**
     * @param current 当前选中的句柄
     * @param target 这次要选的句柄（调用方已按条件筛好）
     * @return 新的选择；目标为空时返回空选择（一张星标都没有时「选星标」等于全不选）
     */
    fun toggle(current: Set<Int>, target: Set<Int>): Set<Int> =
        if (target.isNotEmpty() && current == target) emptySet() else target

    /**
     * 从列表里挑出「属于 / 不属于 [marked]」的句柄。
     * 只认仍在列表里的：选星标时某张已经不在卡上（换卡 / 重连后句柄变了），不带进选择。
     *
     * @param handles 当前照片列表的句柄
     * @param marked 星标集合（选星标）或已出片集合（选未出片）
     * @param inMarked true = 要属于 [marked] 的；false = 要不属于的
     */
    fun pick(handles: List<Int>, marked: Set<Int>, inMarked: Boolean): Set<Int> =
        handles.filter { (it in marked) == inMarked }.toSet()
}
