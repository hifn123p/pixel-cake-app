package com.hifn.pixelcake.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ToolStrokeUndo] 工具内独立笔迹撤销护栏（R1）：
 * 不触碰主 EditSnapshot 契约的前提下，笔画/祛瑕点可逐笔撤销与重做。
 */
class ToolStrokeUndoTest {

    private val key = { list: List<Pair<Float, Float>> -> list.map { it.first } }

    @Test
    fun empty_undoAndRedoReturnNull() {
        val u = ToolStrokeUndo<Int>()
        assertNull(u.undo(emptyList()))
        assertNull(u.redo(emptyList()))
        assertFalse(u.canUndo)
        assertFalse(u.canRedo)
    }

    @Test
    fun recordThenUndoRestoresBeforeSnapshot_andRedoReapplies() {
        val u = ToolStrokeUndo<Int>()
        var list = listOf(1, 2)
        u.record(list)
        list = list + 3
        assertTrue(u.canUndo)
        val afterUndo = u.undo(list)
        assertEquals(listOf(1, 2), afterUndo)
        assertTrue(u.canRedo)
        val afterRedo = u.redo(afterUndo!!)
        assertEquals(listOf(1, 2, 3), afterRedo)
        assertFalse(u.canRedo)
    }

    @Test
    fun identicalRecord_isIgnored() {
        val u = ToolStrokeUndo<Int>()
        u.record(listOf(1))
        u.record(listOf(1))
        val cur = listOf(1, 2)
        assertEquals(listOf(1), u.undo(cur))
        assertFalse(u.canUndo)
    }

    @Test
    fun newChangeAfterUndo_clearsRedoBranch() {
        val u = ToolStrokeUndo<Int>()
        u.record(listOf(1))
        val cur = listOf(1, 2)
        val back = u.undo(cur)!!
        assertEquals(listOf(1), back)
        assertTrue(u.canRedo)
        u.record(back)
        assertFalse(u.canRedo)
    }

    @Test
    fun clear_removesAllHistory() {
        val u = ToolStrokeUndo<String>()
        u.record(listOf("a"))
        u.clear()
        assertFalse(u.canUndo)
        assertNull(u.undo(listOf("a", "b")))
    }

    @Test
    fun supportsPairStrokesForBrush() {
        val u = ToolStrokeUndo<Pair<Float, Float>>()
        val s0 = listOf(0.1f to 0.2f)
        u.record(s0)
        val s1 = s0 + (0.3f to 0.4f)
        val prev = u.undo(s1)!!
        assertEquals(listOf(0.1f), key(prev))
    }
}
