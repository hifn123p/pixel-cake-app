package com.hifn.pixelcake.core.camera

import org.junit.Assert.assertEquals
import org.junit.Test

/** [PhotoSelection] 单测：一键选择的手感（再点即取消）与筛选口径（只认列表里的句柄）。 */
class PhotoSelectionTest {

    @Test
    fun toggleReplacesSelectionWithTarget() {
        assertEquals(setOf(2, 4), PhotoSelection.toggle(emptySet(), setOf(2, 4)))
        // 部分重叠：整体换成目标集合，不做并集
        assertEquals(setOf(2, 4), PhotoSelection.toggle(setOf(1, 2), setOf(2, 4)))
        // 全选状态下点「选星标」：收窄到星标
        assertEquals(setOf(3), PhotoSelection.toggle(setOf(1, 2, 3), setOf(3)))
    }

    @Test
    fun toggleClearsWhenTargetIsAlreadySelected() {
        assertEquals(emptySet<Int>(), PhotoSelection.toggle(setOf(2, 4), setOf(2, 4)))
    }

    @Test
    fun emptyTargetAlwaysClears() {
        assertEquals(emptySet<Int>(), PhotoSelection.toggle(setOf(1), emptySet()))
        assertEquals(emptySet<Int>(), PhotoSelection.toggle(emptySet(), emptySet()))
    }

    @Test
    fun starredPicksOnlyListedStarredHandles() {
        val listed = listOf(10, 11, 12)
        // 9 已经不在列表里（重连后句柄变了）：不带进选择
        assertEquals(setOf(10, 12), PhotoSelection.pick(listed, setOf(9, 10, 12), inMarked = true))
    }

    @Test
    fun unexportedExcludesExportedHandles() {
        val listed = listOf(10, 11, 12, 13)
        assertEquals(setOf(11, 13), PhotoSelection.pick(listed, setOf(10, 12), inMarked = false))
    }
}
