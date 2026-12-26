package com.hifn.pixelcake.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * 字阶（UI 3.0「Aperture」：28 / 20 / 15 / 13 / 11 五级）。
 *
 * **严格 5 级**，字重只允许 Regular / Medium / SemiBold 三种。
 * 层次靠「字重 + 颜色深浅」表达，不靠继续加字号。
 *
 * ## 使用红线（§06 性能与字号审计）
 *
 * - 可点击文字标签 ≥ 11sp，且 12sp 以下不得作为**唯一**编码（必须伴随图标或颜色）；
 * - 状态徽章 ≥ 10.5sp；辅助信息（时间戳/参数名）允许 10sp 且必须配 Ink-3 弱色；
 * - 一切数值 tabular-nums（`fontFeatureSettings = "tnum"`）——HUD 读数与滑块数值尤其如此；
 * - 系统字体缩放 fontScale 1.0–1.3 全量适配；≥1.3 在设置提供「放大文本」开关。
 */
val Typography = Typography(
    // v0.7.2 对齐规范 §2.3 真值表「display · 28/36 · Bold」（审计 A-P3-10：原 SemiBold 偏轻，
    // 首页/设置页的大标题压不住）。
    displaySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Bold,
        fontSize = 28.sp,
        lineHeight = 36.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp,
        lineHeight = 28.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
        // 「一切数值 tabular-nums」（§2.3 明文）：回执/读数行多在这一档，
        // 拖滑块时数字不再左右横跳（审计 A-P2-3：此前只有 HUD 一处生效）。
        fontFeatureSettings = "tnum"
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Medium,
        fontSize = 13.sp,
        lineHeight = 18.sp,
        // 同上：滑块数值/分组读数集中在 labelMedium（CJK 字形无 tnum 变体时原样渲染，无副作用）。
        fontFeatureSettings = "tnum"
    ),
    // 第 5 档（caption）：**下限**，只用于「辅助说明 / 状态回显」这类一句话的文字。
    labelSmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 16.sp
    ),
    // —— 漏网字阶收敛（UI 优化批次）：未定义的 M3 样式会吃框架默认
    // （labelLarge 14sp / headlineSmall 24sp / bodyLarge 16sp），与五级字阶混排。
    // 全部别名回既有五级：一处收敛，chip/按钮/对话框标题全局合规。
    displayMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Bold,
        fontSize = 28.sp, lineHeight = 36.sp
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp, lineHeight = 28.sp
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp, lineHeight = 28.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 20.sp, lineHeight = 28.sp
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.SemiBold,
        fontSize = 15.sp, lineHeight = 22.sp
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Normal,
        fontSize = 15.sp, lineHeight = 22.sp, fontFeatureSettings = "tnum"
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.Default, fontWeight = FontWeight.Medium,
        fontSize = 13.sp, lineHeight = 18.sp, fontFeatureSettings = "tnum"
    ),
    // `bodySmall` 与 labelMedium 同号会撞级，这里别名到 caption 档（11sp），
    // 而不是去改所有历史调用点：一处收敛，全局立刻合规。
    bodySmall = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 16.sp,
        letterSpacing = 0.4.sp
    )
)
