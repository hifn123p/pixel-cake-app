package com.hifn.pixelcake.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hifn.pixelcake.ui.theme.ContainerBorderDark
import com.hifn.pixelcake.ui.theme.ContainerBorderLight
import com.hifn.pixelcake.ui.theme.ContainerLevel
import com.hifn.pixelcake.ui.theme.LocalDarkTheme
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.containerColor
import com.hifn.pixelcake.ui.theme.pressScale

/**
 * 预设缩略图组（`docs/UI_DESIGN.md` §1.5 的 **A 档**：预设卡片带**真实缩略图**）。
 *
 * ## 为什么预设值得一张真图
 *
 * 预设的名字（「日系」「莫兰迪」「波特拉」）对绝大多数人是**无信息**的 —— 用户只能靠「点一下看看」
 * 来理解它。而预设恰恰是「一眼定生死」的选择：缩略图把「点开-看-撤销」三次操作压成一次浏览。
 * 竞品（VSCO / 醒图）的预设列表几乎都有缩略图，这不是装饰，是**减少无效操作**。
 *
 * ## 卡片形态（UI3.0 §03 `.pcard`，v0.7.2 对齐，审计 A-P3-6）
 *
 * - **三列**（UI3.1 §03 `.pgrid.c3`）、`aspect-ratio 1 : 0.8`（横向卡片）：名称叠在图内左下角胶囊，
 *   不再占图外一行 —— 旧版「方形小格 + 图下一行字」在几十个预设的场景里信息密度低、行数爆炸；
 *   三列让 330dp 的 Deck 一屏放得下 **6 个完整缩略图**（两列只有 4 个）；
 * - 名称胶囊黑底 **68%**（原 55%）：亮图上白字必须达标；
 * - 选中右上角 18dp 琥珀对勾徽章：选中态从「只看描边」升级为双编码（描边 + 徽章），
 *   勾色用 `onPrimary`（深棕压琥珀 7.87:1，不再是白字压琥珀的 1.76:1）；
 * - 圆角走 [Radius.chip]（12dp）：规范 14px 不在梯上，取最近档（与直方图条同一决策）。
 *
 * ## 为什么不用 `LazyVerticalGrid` / `GridCells.Fixed(3)`
 *
 * 本控件被 `ParamPanel` 放在 `EditorScreen` 的 **`verticalScroll` Column** 里
 * （`docs/UI3.1.html` §06 第 9 条明令：同向嵌套滚动会崩）。`LazyVerticalGrid` 在这里
 * 会拿到无限高约束 ⇒ 抛异常。所以三列用 `BoxWithConstraints` 算固定列宽 + `FlowRow` 排布
 * 实现，视觉与 `GridCells.Fixed(3)` 等价（每行恒 3 格），但没有懒加载。
 *
 * ## 与 [GlassChipRow] 的关系
 *
 * 两者都是「一组互斥小选项」；预设卡片按可用宽度换行，便于直接浏览完整模板列表。
 * 区别只在**信息量**：chip 只承载一个词，本控件承载「一张图 + 一个词」。
 * 所以没有去重构成一个带可选缩略图的巨型控件 —— 那会让 chip 路径多背一层可空判断。
 *
 * ## 选中态用 2px 强调描边（对「1px 描边」纪律的一次显式例外）
 *
 * 缩略图上，1px 强调线在照片的复杂内容上几乎看不见，选中态会**读不出来**。
 * 这是「状态可见性」压过「描边纪律」的场景，因此明确写成 2px，并只用于选中态
 * （未选中仍是 1px 极淡描边，不破坏整体观感）。
 *
 * @param items    选项
 * @param selected 当前选中项；传 null 表示「无选中」
 * @param thumb    取缩略图；**返回 null 表示还在生成中**，此时显示占位底色（不是错误态）
 * @param size     单格**最小**宽度的兜底（超窄屏不挤成一条）；规范固定三列，不随宽度自适应
 */
@Composable
@OptIn(ExperimentalLayoutApi::class)
fun <T> PresetThumbRow(
    items: List<T>,
    selected: T?,
    label: (T) -> String,
    thumb: (T) -> Bitmap?,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 96.dp
) {
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val gap = Spacing.m
        // UI3.1 §03：固定**三列**（一屏 6 个）。旧版按 ≥104dp 自适应列数，在 340dp Deck 里
        // 只排得下两列 ⇒ 一屏 4 个、剩下的被底缘裁半。
        // ⚠️ 不用 `LazyVerticalGrid(GridCells.Fixed(3))`：本控件位于 `verticalScroll` 的
        // Column 内，同向嵌套滚动会崩（见 KDoc）。
        val cols = 3
        val cellW = (maxWidth - gap * (cols - 1)) / cols
        val cellH = cellW * 0.8f
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap)
        ) {
            items.forEach { item ->
                PresetThumb(
                    label = label(item),
                    image = thumb(item),
                    selected = item == selected,
                    enabled = enabled,
                    width = cellW,
                    height = cellH,
                    onClick = { onSelect(item) }
                )
            }
        }
    }
}

@Composable
private fun PresetThumb(
    label: String,
    image: Bitmap?,
    selected: Boolean,
    enabled: Boolean,
    width: Dp,
    height: Dp,
    onClick: () -> Unit
) {
    val interaction = remember { MutableInteractionSource() }
    val accent = MaterialTheme.colorScheme.primary
    // 只包一层包装、不复制像素；以位图实例为 key，重组时不会反复重建。
    val imageBitmap: ImageBitmap? = remember(image) { image?.asImageBitmap() }
    val borderColor = if (selected) accent else {
        if (LocalDarkTheme.current) ContainerBorderDark else ContainerBorderLight
    }

    Box(
        modifier = Modifier
            .width(width)
            .height(height)
            .pressScale(interaction)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .alpha(if (enabled) 1f else 0.4f)
            .clip(Radius.chip)
            // 占位：暖石墨渐变（缩略图未就绪时是一块有温度的浮面，不是卡通头像/空洞）。
            .background(
                Brush.linearGradient(
                    listOf(
                        ContainerLevel.High.containerColor(),
                        ContainerLevel.Low.containerColor()
                    )
                )
            )
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = borderColor,
                shape = Radius.chip
            )
    ) {
        if (imageBitmap != null) {
            Image(
                bitmap = imageBitmap,
                contentDescription = label,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        }
        // 名称叠在图内左下角（规范 `.pcard .nm`：白字胶囊），替代旧版「图下一行字」。
        // UI3.1 §03：黑底 55% → **68%** —— 亮图上白字必须达标（55% 在高光缩略图上读不清）。
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.BottomStart)
                .padding(6.dp)
                .widthIn(max = width - 12.dp)
                .clip(Radius.pill)
                .background(Color.Black.copy(alpha = 0.68f))
                .padding(horizontal = 8.dp, vertical = 3.dp)
        )
        if (selected) {
            // 右上 18dp 琥珀对勾徽章（规范 `.pcard .ck`）。
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .size(18.dp)
                    .clip(Radius.pill)
                    .background(accent),
                contentAlignment = Alignment.Center
            ) {
                // 对勾用 Canvas 画线（原 "✓" 文字字形与线性图标不同族）；
                // 勾色 onPrimary 压琥珀 7.87:1（审计 P1-4 口径不变）。
                val checkColor = MaterialTheme.colorScheme.onPrimary
                Canvas(modifier = Modifier.size(11.dp)) {
                    val w = size.width
                    val h = size.height
                    drawLine(checkColor, Offset(w * 0.08f, h * 0.55f), Offset(w * 0.38f, h * 0.85f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                    drawLine(checkColor, Offset(w * 0.38f, h * 0.85f), Offset(w * 0.94f, h * 0.15f), strokeWidth = 1.8.dp.toPx(), cap = StrokeCap.Round)
                }
            }
        }
    }
}
