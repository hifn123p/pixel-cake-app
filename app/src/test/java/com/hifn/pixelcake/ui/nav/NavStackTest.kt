package com.hifn.pixelcake.ui.nav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T2 导航栈不变量：push/pop 语义 / 栈底保护 / replaceTop / resetTo。
 * `mutableStateListOf` 在纯 JVM 上同样工作（快照状态不依赖 Android）。
 */
class NavStackTest {

    private fun stack() = NavStack<AppScreen>(AppScreen.Workspace)

    @Test
    fun initial_isWorkspace() {
        assertEquals(AppScreen.Workspace, stack().current)
    }

    @Test
    fun push_thenPop_returnsToWorkspace() {
        val nav = stack()
        nav.push(AppScreen.Editor)
        assertEquals(AppScreen.Editor, nav.current)
        assertEquals(2, nav.depth)
        assertTrue(nav.pop())
        assertEquals(AppScreen.Workspace, nav.current)
        assertEquals(1, nav.depth)
    }

    @Test
    fun pop_atRoot_returnsFalseAndKeepsWorkspace() {
        val nav = stack()
        assertFalse("栈底永不弹出（App 必须始终有可显示页面）", nav.pop())
        assertEquals(AppScreen.Workspace, nav.current)
    }

    @Test
    fun editorReenter_pushPopPush() {
        val nav = stack()
        nav.push(AppScreen.Editor)
        nav.pop()
        nav.push(AppScreen.Editor)
        assertEquals(AppScreen.Editor, nav.current)
        assertTrue(nav.pop())
        assertEquals(AppScreen.Workspace, nav.current)
    }

    @Test
    fun replaceTop_swapsInPlace() {
        val nav = stack()
        nav.push(AppScreen.Editor)
        nav.replaceTop(AppScreen.Workspace)
        assertEquals(AppScreen.Workspace, nav.current)
        assertEquals(2, nav.depth)
    }

    @Test
    fun resetTo_clearsToSingle() {
        val nav = stack()
        nav.push(AppScreen.Editor)
        nav.push(AppScreen.Editor)
        nav.resetTo(AppScreen.Workspace)
        assertEquals(1, nav.depth)
        assertEquals(AppScreen.Workspace, nav.current)
    }

    @Test
    fun camera_thenEditor_backReturnsToCamera() {
        // v0.9.7 拍完即修的动线：Workspace → Camera → Editor；修完返回应回到相机页，
        // 再返回才回工作台（不能一步跳回首页，也不能卡在相机页）
        val nav = stack()
        nav.push(AppScreen.Camera)
        assertEquals(AppScreen.Camera, nav.current)
        nav.push(AppScreen.Editor)
        assertEquals(AppScreen.Editor, nav.current)
        assertEquals(3, nav.depth)
        assertTrue(nav.pop())
        assertEquals(AppScreen.Camera, nav.current)
        assertTrue(nav.pop())
        assertEquals(AppScreen.Workspace, nav.current)
        assertEquals(1, nav.depth)
    }
}
