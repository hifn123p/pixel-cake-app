package com.hifn.pixelcake.ui.shell

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hifn.pixelcake.ui.editor.AppIcons
import com.hifn.pixelcake.ui.editor.IconDef
import com.hifn.pixelcake.ui.editor.PathIcon
import com.hifn.pixelcake.ui.theme.Motion
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.glassSurface
import com.hifn.pixelcake.ui.theme.rememberGlassTint
import com.hifn.pixelcake.ui.theme.segmentIndicator

/**
 * 一级导航项（`docs/UI_DESIGN.md` §3.3 方案 A）。
 *
 * **刻意只有两个**：`相册历史` 现阶段没有持久化数据源，做了就是空壳，留给 P3（NAS）再提为第三个。
 */
// v0.7.2（审计 A-P3-12）：每个 tab 补上规范 §02 的图标双编码（`#a-image` / `#a-sliders`）——
// 纯文字 tab 与「作品/设置」双 tab 的形态不符，图标也是选中态之外的第二个识别通道。
enum class PixelCakeTab(val label: String, val icon: IconDef) {
    Darkroom("调色台", AppIcons.Image),
    Settings("设置", AppIcons.Sliders)
}

private object Shell {
    /** TabBar 玻璃条高度 */
    val barHeight = 64.dp  // 从 56dp 提升到 64dp，增加触控舒适度

    /** TabBar 玻璃条宽度（UI 3.1 §02：196dp 居中窄胶囊，不再左右各占半屏） */
    val barWidth = 196.dp
}

/**
 * 应用外壳：底部悬浮玻璃 TabBar + 页面转场。
 *
 * 编辑器**不套在这一层里** —— 它是全屏工作台，进入后 TabBar 直接消失（把画面全交给预览区）。
 * 所以调用方应按「编辑器 / 其余」两分支渲染，而不是在 [AppShell] 内部判断。
 *
 * 转场按属性拆开：**缩放走空间弹簧、淡入淡出走 `tween` + `durationFor`**
 * （原因见 `Motion` 的类文档 —— 回弹弹簧绝不能碰 alpha）。TabBar 是 iOS 观感的关键一笔，
 * 所以缩放用空间族而不是淡入替代。
 *
 * @param content 当前 Tab 的页面内容
 */
@Composable
fun AppShell(
    current: PixelCakeTab,
    onSelect: (PixelCakeTab) -> Unit,
    content: @Composable (PixelCakeTab) -> Unit
) {
    Box(modifier = Modifier.fillMaxSize()) {
        // 内容区底部留出玻璃条的高度，避免最后一张卡被压住
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = Shell.barHeight + Spacing.xxl)
        ) {
            AnimatedContent(
                targetState = current,
                transitionSpec = {
                    // Tab 是**平级**的：淡入淡出 + 轻微放大，不做左右推
                    // （左右推是层级导航的语义，用在 Tab 上会让人觉得「迷路了」）
                    (fadeIn(tween(Motion.durationFor(Motion.base), easing = Motion.easingOut)) +
                        scaleIn(
                            initialScale = 0.98f,
                            animationSpec = Motion.springSpatial()
                        )) togetherWith
                        fadeOut(tween(Motion.durationFor(Motion.fast), easing = Motion.easingIn))
                },
                label = "tab"
            ) { tab ->
                content(tab)
            }
        }

        GlassTabBar(
            current = current,
            onSelect = onSelect,
            modifier = Modifier.align(Alignment.BottomCenter)
        )
    }
}

/**
 * 悬浮玻璃 TabBar。
 *
 * 选中指示块用 [animateDpAsState] 在两个等宽格位之间滑动（iOS 观感）；
 * 两个 Tab 等宽，所以不需要测量每个 item 的实际宽度，直接用 `maxWidth / count` 即可。
 *
 * v0.9.6（UI 3.1 §02）收窄成 196dp 后复核过这条算式：`BoxWithConstraints` 里的
 * `maxWidth` 是**实际测得的宽**（196dp 减去左右各 4dp 内边距 = 188dp），两个格位
 * 各 94dp，指示块 `offset(x = itemWidth * index)` + `width(itemWidth)` 与下面
 * `Row` 里两个 `weight(1f)` 的格子严格重合 —— 算式与宽度无关，收窄不改变正确性。
 * 窄胶囊里图标 21dp + 11sp 三字标签（≈33dp）仍放得下。
 *
 * 指示块位移是**空间属性** → 走 [Motion.springSpatial]（阻尼 0.6，滑动到位时轻微回弹）。
 * 强调色一律取 `colorScheme.primary`，不直接写 `Seed` —— 深色主题下 primary 是
 * 降饱和版本，直接写 `Seed` 会既刺眼又对比度不足。
 *
 * 指示块材质走共享的 [segmentIndicator]（UI-6）：原先这里与编辑器工具条
 * 各写了一遍强调色平色块，是审计 L3 记的两套近似实现；收敛后「选中态长什么样」
 * 全 App 只有一处定义。
 *
 * ⚠️ **2026-10-25（UI 3.0）**：`GlassSegmentedBar` 已随 UI 3.0 改版**整包删除**
 * （编辑器工具条改为悬浮胶囊 `Rail.kt` 的 `EditorRail`），所以
 * 「本控件与 `GlassSegmentedBar` 是两份代码、改一处要同步另一处」这条警告**已作废** ——
 * 现在分段控件只剩本文件这一处。下面两条按压反馈的结论仍然有效。
 *
 * ## 按压反馈：**不画涟漪**（`indication = null`）
 *
 * `selectable` 只写 `(selected, onClick)` 会落到「取 `LocalIndication`」的那个重载，
 * 于是在胶囊玻璃条里画出一块 M3 涟漪：**灰底 + 矩形边界（两端直角）+ 相邻两格矩形共边
 * （读成两按钮中间一条分割线）**。一条根因、三个现象。
 *
 * `interactionSource` 一并传 `null` 是有意的：本项**不做**按下缩放，没有消费者
 * 就不必分配 `MutableInteractionSource`。
 */
@Composable
private fun GlassTabBar(
    current: PixelCakeTab,
    onSelect: (PixelCakeTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabs = PixelCakeTab.entries
    val tint = rememberGlassTint()

    Row(
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = Spacing.xl, vertical = Spacing.l)
            // v0.9.6（UI 3.1 §02）：收成 196dp 居中窄胶囊 —— 旧版 `.fillMaxWidth()`
            // 让两个 Tab 各占半屏，一个两项的切换器占了整条底边，既重又和顶栏重复。
            // `modifier` 由调用点 `align(Alignment.BottomCenter)` 居中，这里只定宽。
            .width(Shell.barWidth)
            .height(Shell.barHeight)
            .glassSurface(tint, Radius.pill)
            .padding(horizontal = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxHeight().weight(1f)) {
            val itemWidth = maxWidth / tabs.size
            val index = tabs.indexOf(current).coerceAtLeast(0)
            val indicatorX by animateDpAsState(
                targetValue = itemWidth * index,
                animationSpec = Motion.springSpatial(),
                label = "tabIndicator"
            )
            val accent = MaterialTheme.colorScheme.primary

            // 选中指示块（先画，位于文字之下）
            Box(
                modifier = Modifier
                    .offset(x = indicatorX)
                    .width(itemWidth)
                    .fillMaxHeight()
                    .padding(Spacing.xs)
                    .segmentIndicator(Radius.pill)
            )

            Row(modifier = Modifier.fillMaxSize()) {
                tabs.forEach { tab ->
                    val selected = tab == current
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            // ⚠️ 必须显式传 `indication = null`（理由见本控件 KDoc「按压反馈」）。
                            // 只写 `selectable(selected, onClick)` 会落到「取 LocalIndication」的重载，
                            // 在胶囊里画出方形灰底 —— 就是用户报的「灰底 + 直角 + 中缝」。
                            // `interactionSource = null` 见同一节说明（本项不做按下缩放）。
                            .selectable(
                                selected = selected,
                                interactionSource = null,
                                indication = null,
                                onClick = { onSelect(tab) }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            PathIcon(
                                def = tab.icon,
                                tint = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant,
                                size = 21.dp
                            )
                            Spacer(Modifier.height(3.dp))
                            Text(
                                text = tab.label,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                color = if (selected) accent else MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }
}
