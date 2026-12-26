package com.hifn.pixelcake.core.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [HandleQueryMerge] 单测：多存储卡的句柄合并口径 —— 全查到才可信，否则 null。
 */
class HandleQueryMergeTest {

    @Test
    fun singleStoragePassesThroughSorted() {
        assertEquals(listOf(1, 2, 3), HandleQueryMerge.merge(listOf(listOf(3, 1, 2))))
    }

    @Test
    fun dualStorageIsUnionAscending() {
        val merged = HandleQueryMerge.merge(listOf(listOf(1, 5, 9), listOf(2, 7)))
        assertEquals(listOf(1, 2, 5, 7, 9), merged)
    }

    @Test
    fun handlesSeenOnBothStoragesAreDeduplicated() {
        assertEquals(listOf(1, 2), HandleQueryMerge.merge(listOf(listOf(1, 2), listOf(2, 1))))
    }

    @Test
    fun emptyCardIsValidBaseline() {
        // 空卡 ≠ 查询失败：合法基线（空列表）
        assertEquals(emptyList<Int>(), HandleQueryMerge.merge(listOf(emptyList())))
    }

    @Test
    fun anyFailedStorageMakesWholeRoundUntrustworthy() {
        // 第二张卡这一轮没查到：不能拿第一张卡的部分视图当全卡，否则那张卡恢复后旧片会被当新片
        assertNull(HandleQueryMerge.merge(listOf(listOf(1, 2), null)))
        assertNull(HandleQueryMerge.merge(listOf(null, listOf(1, 2))))
        assertNull(HandleQueryMerge.merge(listOf(listOf(1), emptyList(), null)))
    }

    @Test
    fun noStorageIsFailureNotNullEmptyList() {
        assertNull(HandleQueryMerge.merge(emptyList()))
    }
}
