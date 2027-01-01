package com.hifn.pixelcake.core.edit

/**
 * 工具内**笔迹级独立撤销/重做**（R1，用户 2027-01-01 拍板）。
 *
 * 背景契约：`brushStrokes`（皮肤画笔蒙版）与手动祛瑕点**刻意不进 `EditSnapshot`**
 * （见 `EditModel.kt` 与 `SessionPersistence.kt` 的历史决定：画笔描迹不回退主时间线）。
 * 但用户在画布上画几十笔后需要一个能反悔的「撤销上一笔」。
 *
 * 本类把「笔迹列表的离散变更」（添加一笔、清除全部）存成双栈快照：
 * - 每次离散动作前调 [record]，之后外部再把新列表写进 Compose 状态；
 * - [undo] / [redo] 返回**应恢复到的旧列表**（调用方赋给对应状态）；
 * - 连续 stroke 只在「抬笔或换工具或点清除」形成一次离散动作（由 UI 的落笔回调粒度保证），
 *   拖动中途的高频插值点只是当前这一笔的内部点，撤一步就是撤整笔。
 *
 * 纯 Kotlin、零 Android 依赖，供 JVM 单测直接钉死。
 */
class ToolStrokeUndo<T>(private val maxDepth: Int = 50) {
    private val undoStack = ArrayList<List<T>>()
    private val redoStack = ArrayList<List<T>>()

    val canUndo: Boolean get() = undoStack.isNotEmpty()
    val canRedo: Boolean get() = redoStack.isNotEmpty()

    /** 在应用一次新变更**之前**记录当前状态。与栈顶相同则忽略（避免「没变也占一格」）。 */
    fun record(current: List<T>) {
        if (undoStack.lastOrNull() == current) return
        undoStack.add(current.toList())
        if (undoStack.size > maxDepth) undoStack.removeAt(0)
        redoStack.clear()
    }

    /** 弹出一笔撤销，返回应恢复的状态（调用方负责赋回自己的 state）；不可撤销返回 null。 */
    fun undo(current: List<T>): List<T>? {
        if (undoStack.isEmpty()) return null
        val prev = undoStack.removeAt(undoStack.lastIndex)
        redoStack.add(current.toList())
        return prev
    }

    /** 重做一步，返回应恢复的状态；不可重做返回 null。 */
    fun redo(current: List<T>): List<T>? {
        if (redoStack.isEmpty()) return null
        val next = redoStack.removeAt(redoStack.lastIndex)
        undoStack.add(current.toList())
        return next
    }

    /** 换图 / 重置会话时清空工具撤销历史（避免跨图恢复笔迹）。 */
    fun clear() {
        undoStack.clear()
        redoStack.clear()
    }
}
