package com.hifn.pixelcake.ui.editor

/**
 * 编辑器一级工具分类（批次 D 菜单精简：6 类 + 裁剪动作项 → 5 类，AI 置顶）。
 *
 * ## 五个分类 = 用户语言，不是参数语言
 *
 * **AI 精修（默认落点）→ 滤镜 → 调色 → 细节 → 工具**。旧「人像/明暗/颜色/曲线/预设」
 * 是 Lightroom 式参数分类：打开编辑器的第一需求是「一键变好看」，落点却曾是曝光滑杆。
 * 参数引擎一个字段没删 —— HSL/分级/曲线/修饰量全部收进调色/细节的「高级」折叠层，
 * 裁剪/旋转/画笔/作用域入口收进「工具」。
 *
 * Rail（`EditorRail`）是等分胶囊：5 项每项约 68dp，图标 + 11sp 标签绰绰有余。
 * 挂载形态见 [EditorRail]（UI 3.0：Rail 切换的是 Deck 内容，不再是「面板的开关」）。
 */
enum class EditorCategory(val label: String, val scopeMode: ScopeMode) {
    AiRetouch("AI精修", ScopeMode.NotApplicable),
    Filter("滤镜", ScopeMode.NotApplicable),
    Tone("调色", ScopeMode.Layerable),
    Detail("细节", ScopeMode.WholeImageOnly),
    Tools("工具", ScopeMode.Layerable)
}

/**
 * 一级分类与**对象作用域**（批次 5）的关系。三个状态各自解决一个界面判断，
 * 详见 `docs/OBJECT_TONE_DESIGN.md` §9.1（作用域行钉在滚动之外）与 §9.4（整幅阶段的空态）。
 *
 * ## 三态各自的理由
 *
 * - [Layerable]（调色 / 工具）：调色参数全是逐像素项 ⇒ 可以按对象作用；
 *   工具页是作用域图层的入口，作用域行必须在那里可见。
 * - [WholeImageOnly]（细节，含暗角 / 颗粒）：**整幅阶段**。细节是邻域算子
 *   （要一张低频参考图），暗角是画面几何、颗粒是整幅确定性噪声 —— 按对象施加讲不通
 *   （§7）。作用域行仍然显示，那是用户在空态里唯一的出口。
 * - [NotApplicable]（AI 精修 / 滤镜）：**与作用域无关**。AI 精修的画笔/磨皮/美型有自己的蒙版口径
 *   （`RetouchScale.editorSkinMask`），滤镜是一整套参数栈；把它们塞进「按对象分层」是概念错位。
 *   不显示作用域行 ⇒ 也省下约 48dp 的常驻高度。
 */
enum class ScopeMode(val showsScopeBar: Boolean, val layerable: Boolean) {
    Layerable(true, true),
    WholeImageOnly(true, false),
    NotApplicable(false, false)
}
