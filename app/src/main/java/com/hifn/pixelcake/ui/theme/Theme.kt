package com.hifn.pixelcake.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat

/*
 * 三套 scheme 的 token 补齐口径（消除 M3 默认紫灰混入）。
 *
 * 补哪些是 **grep 全仓 + M3 组件默认取色**定的，不是把 ColorScheme 全字段填满：
 * - 直接引用：`surfaceContainerHigh`（HomeScreen 解码中浮标）、`error`（导出/状态行/
 *   设置三处）、`scrim`（HomeScreen 压暗层）；
 * - 组件默认取色：`AlertDialog` 容器 = `surfaceContainerHigh`（全仓 5 处）、
 *   `ModalBottomSheet` 遮罩 = `scrim`（3 处，容器已被显式覆盖为 `surface`）、
 *   `OutlinedTextField` 错误态走 `error` 家族；
 * - `surfaceContainer*` 五档整组映射已有暖石墨容器阶梯（Glass.kt 的
 *   [ContainerLevel] 同源）：**档位越高 = 越亮 = 越浮**，明暗同向。
 *   ⚠️ 这与 M3 浅色默认方向相反（M3 浅色 High 更暗）——本项目以自有阶梯语义为准：
 *   浅色浮标/对话框取近白 [ContainerLightHigh]，压在 scrim 上才读得出「浮」；
 * - `inverse*`：Snackbar/Tooltip 类反色浮层的默认面（任务点名补齐），
 *   浅色取深石墨面 + 琥珀字，深色取纸面 + 深琥珀字，与正色面互为反相；
 * - 未补：`tertiary*` / `secondaryContainer*` / `surfaceDim|Bright|Tint` ——
 *   全仓无直接引用，也无组件默认渲染路径（FilterChip 选中色全站走
 *   `amberChipColors()` 显式覆盖；`surfaceTint` 默认即跟随已设的 `primary`）。
 *   将来真用到再按同一阶梯补，不预填。
 */

/**
 * 浅色普通主题（首页 / 设置）。
 *
 * `background` 用比卡片暗一档的灰（[NeutralSurface]），卡片用 [ContainerLight]，
 * 两者相差约 11 级明度 —— 卡片不再靠玻璃半透明分层，而是靠**实心底色差 + 极淡描边**
 * （见 [containerSurface]）。
 */
private val LightColors = lightColorScheme(
    primary = Seed,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFF6E7CB),
    onPrimaryContainer = Color(0xFF3A2A05),
    secondary = Color(0xFF6B675C),
    onSecondary = Color.White,
    background = NeutralSurface,
    onBackground = Ink,
    surface = ContainerLight,
    onSurface = Ink,
    surfaceVariant = ContainerLightLow,
    onSurfaceVariant = Color(0xFF4A4740),
    surfaceContainerLowest = ContainerLightLowest,
    surfaceContainerLow = ContainerLightLow,
    surfaceContainer = ContainerLight,
    surfaceContainerHigh = ContainerLightHigh,
    surfaceContainerHighest = ContainerLightHighest,
    inverseSurface = ContainerDark,
    inverseOnSurface = OnDarkSurface,
    inversePrimary = SeedOnDark,
    error = Bad,
    onError = Color.White,
    errorContainer = Color(0xFFF7DFD6),
    onErrorContainer = Color(0xFF601410),
    outline = Color(0xFFC7C3B8),
    outlineVariant = Color(0xFFE4E2D9),
    scrim = Color(0xFF161311)
)

/**
 * 深色普通主题。
 *
 * ⚠️ `primary` 用 [SeedOnDark]（而非 [Seed]）：[Seed] 在深底上的对比度只有 4.11 : 1，
 * 达不到 WCAG AA 的正文标准；[SeedOnDark] 是它降饱和 ~13% + 提亮后的派生色，对比度 6.04 : 1。
 */
/**
 * 纸色 Chrome（UI 3.0 §H「自适应亮档」）。
 *
 * 规范 `.litchrome` 的三要素与这套浅色取值**逐一对应**：
 * `--p-deck:#F4F1EA` = [ContainerLight]、`--p-ink:#26241F` = [Ink]、`--p-amber:#B8791A` = [Seed]。
 * 所以不需要新造色板 —— 编辑器在「照片本身很亮」时把 chrome 层切到这套值即可。
 *
 * ⚠️ 只用于 **chrome**（顶栏 / 直方图条 / Deck / Rail），**绝不**用它包住照片：
 * 照片的颜色由像素决定，不是 UI 皮肤。
 */
internal val PaperChromeColors = LightColors

private val DarkColors = darkColorScheme(
    primary = SeedOnDark,
    onPrimary = Color(0xFF3A2A05),
    primaryContainer = Color(0xFF4A3A14),
    onPrimaryContainer = Color(0xFFFFD9A8),
    secondary = Color(0xFFC9C5BA),
    onSecondary = Color(0xFF332F28),
    background = NeutralSurfaceDark,
    onBackground = OnDarkSurface,
    surface = ContainerDark,
    onSurface = OnDarkSurface,
    surfaceVariant = ContainerDarkHigh,
    onSurfaceVariant = Color(0xFFA5A29A),
    // 容器阶梯 / 反色 / 错误 / scrim 的补齐口径见 LightColors 上方注释。
    // 深色 error 用工作台语义红 [WsErr]（已按 Deck 校验对比度），不再吃 M3 粉红默认。
    surfaceContainerLowest = ContainerDarkLowest,
    surfaceContainerLow = ContainerDarkLow,
    surfaceContainer = ContainerDark,
    surfaceContainerHigh = ContainerDarkHigh,
    surfaceContainerHighest = ContainerDarkHighest,
    inverseSurface = ContainerLight,
    inverseOnSurface = Ink,
    inversePrimary = Seed,
    error = WsErr,
    onError = Color(0xFF3D0E09),
    errorContainer = Color(0xFF5F1D16),
    onErrorContainer = Color(0xFFF5D5CC),
    outline = Color(0xFF77746B),
    outlineVariant = Color(0xFF3B3933),
    scrim = Color(0xFF161311)
)

@Composable
fun PixelCakeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    // 系统栏图标明暗必须跟**生效主题**走（理由见 SystemBarIcons）
    SystemBarIcons(lightBars = !darkTheme)
    // 同时下发 LocalDarkTheme：容器色/玻璃色必须跟随**生效**主题，不能各自按系统 uiMode 猜
    // （编辑页强制深色时，系统浅色会让它们取错色板 —— 详见 LocalDarkTheme 的文档）。
    CompositionLocalProvider(LocalDarkTheme provides darkTheme) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            typography = Typography,
            content = content
        )
    }
}

/**
 * 把系统栏（状态栏 / 导航栏）图标的明暗对齐到**生效主题**。
 *
 * ## 为什么非做不可
 *
 * `MainActivity` 用 `enableEdgeToEdge()` 做沉浸式，而它按**系统 `uiMode`** 决定图标明暗
 * （`SystemBarStyle.auto`）。但编辑页由 [PixelCakeWorkspaceTheme] **强制深色**、并不改变系统 `uiMode` ——
 * 于是系统处于浅色模式时，编辑页会拿到**深色图标压在深色工作台上**：时钟、电量几乎看不见。
 * （`res/values/themes.xml` 里那句 `android:windowLightStatusBar=true` 同样是硬编码的「浅底」假设，
 * 运行时被 `enableEdgeToEdge()` 覆盖，纠正不了这种情况。）
 *
 * 判据与 [LocalDarkTheme] 完全一致：**按生效主题**下发，绝不按系统猜。
 *
 * 用 [LaunchedEffect]（而非 `SideEffect`）是刻意的：后者每次重组都会重设一遍；
 * 而编辑页参数一变就会重组，重复写系统栏属性是白费功夫 —— 只在明暗真正翻转时才写一次。
 *
 * @param lightBars 系统栏是否为「浅底」→ `true` 表示**深色图标**（浅色主题用）。
 *   深色主题、以及强制深色的编辑页一律传 `false`（浅色图标）。
 */
@Composable
private fun SystemBarIcons(lightBars: Boolean) {
    val view = LocalView.current
    // IDE 预览没有真实 Window，跳过；也不要在预览里触发系统调用。
    if (view.isInEditMode) return
    LaunchedEffect(lightBars) {
        val window = (view.context as? Activity)?.window ?: return@LaunchedEffect
        val controller = WindowCompat.getInsetsController(window, view)
        controller.isAppearanceLightStatusBars = lightBars
        controller.isAppearanceLightNavigationBars = lightBars
    }
}

/**
 * 工作台配色（编辑页专用，**恒为深色，不跟随系统**）。
 *
 * 为什么不跟随系统：调色界面若在浅色下，界面自身的亮度会干扰用户对照片明暗与色彩的判断
 * （浅底会让照片显得偏暗，用户会不自觉地调过曝）。Snapseed / Lightroom / VSCO 的编辑页
 * 都是深色 —— 这是行业共识而非个人偏好。见 `docs/UI_DESIGN.md` §8 决策点 1。
 *
 * 编辑页 chrome 明暗动画的深色端（与 [PaperChromeColors] 成对插值）：
 * [WorkspaceColors] 是 private，这里开一个 internal 只读别名给 EditorScreen 用。
 */
internal val WorkspaceChromeColors get() = WorkspaceColors

/**
 * 工作台配色（编辑页专用，**恒为深色，不跟随系统**）。
 *
 * 为什么不跟随系统：调色界面若在浅色下，界面自身的亮度会干扰用户对照片明暗与色彩的判断
 * （浅底会让照片显得偏暗，用户会不自觉地调过曝）。Snapseed / Lightroom / VSCO 的编辑页
 * 都是深色 —— 这是行业共识而非个人偏好。见 `docs/UI_DESIGN.md` §8 决策点 1。
 *
 * `primary` 同样用 [SeedOnDark]：编辑页是深色场景，强调色必须走降饱和版本，
 * 否则选中态会既刺眼又对比度不足。
 */
private val WorkspaceColors = darkColorScheme(
    primary = SeedOnDark,
    onPrimary = Color(0xFF3A2A05),
    primaryContainer = Color(0xFF4A3A14),
    onPrimaryContainer = Color(0xFFFFD9A8),
    secondary = Color(0xFFC9C5BA),
    onSecondary = Color(0xFF332F28),
    background = WorkspaceBg,
    onBackground = OnDarkSurface,
    surface = ContainerDark,
    onSurface = OnDarkSurface,
    surfaceVariant = ContainerDarkHigh,
    onSurfaceVariant = Color(0xFFA5A29A),
    // 与 DarkColors 同一套补齐（口径见 LightColors 上方注释）：编辑页的
    // AlertDialog / ExportSheet 遮罩 / 状态行 error 都走这里，不再漏 M3 紫灰。
    surfaceContainerLowest = ContainerDarkLowest,
    surfaceContainerLow = ContainerDarkLow,
    surfaceContainer = ContainerDark,
    surfaceContainerHigh = ContainerDarkHigh,
    surfaceContainerHighest = ContainerDarkHighest,
    inverseSurface = ContainerLight,
    inverseOnSurface = Ink,
    inversePrimary = Seed,
    error = WsErr,
    onError = Color(0xFF3D0E09),
    errorContainer = Color(0xFF5F1D16),
    onErrorContainer = Color(0xFFF5D5CC),
    outline = Color(0xFF6B6963),
    outlineVariant = Color(0xFF34322E),
    scrim = Color(0xFF161311)
)

/**
 * 把内容强制套进工作台深色配色。
 *
 * 用法：编辑页整体包一层 —— `PixelCakeWorkspaceTheme { EditorScreen(...) }`。
 * 嵌套 `MaterialTheme` 是官方支持的用法，外层主题与其它页面不受影响。
 *
 * 这里**必须**同时把 `LocalDarkTheme` 置为 `true`：换 `colorScheme` 并不会改变系统的 `uiMode`，
 * 而容器色 / 玻璃色是按「生效主题」解析的 —— 漏了这一句，系统处于浅色模式时编辑页会拿到
 * 浅色色板（一块近白的参数面板压在深色工作台上）。见 [LocalDarkTheme]。
 *
 * ## ⚠️ 还必须下发 `LocalContentColor`（2026-10-01 修）
 *
 * 与上面那条是**同一个根因的第二个面**，而且当年只修了一半：`EditorScreen` 铺底那段注释已经
 * 写明「外层 `Surface` 位于本函数之外、用的是普通主题的 surface」，于是把工作台**底色**改成
 * 自己画 —— 但**文字颜色**没管。`LocalContentColor` **只有 `Surface` 会提供**
 * （`material3:1.4.0`：`ContentColor.kt:33` 默认值就是 `Color.Black`；`Surface.kt:98-109`
 * 才 provide 它），而嵌套 `MaterialTheme` 只换 colorScheme / typography / shapes / motionScheme
 * （见 `MaterialTheme.kt` 的实现体），**不碰** contentColor。
 *
 * 后果是：编辑页里任何**没写 `color`** 的 `Text` 都会继承**外层**主题的 contentColor。
 * 外层浅色 ⇒ `Ink #1B1B1F`；工作台卡片是 `ContainerDark #1B1B22` ⇒ 对比度≈1:1，
 * **文字直接消失**。真机话术：「底部调色工具栏菜单进度条没有对应的文字」。
 * 外层深色时恰好也是浅色值（`OnDarkSurface`），所以这个 bug 只在 App 处于**浅色主题**时出现，
 * 一直潜伏到用户在白天（浅色）打开编辑页才被看见。
 *
 * 取 `WorkspaceColors.onSurface`：这正是「假如这里有一层 `Surface`」会得到的值 ——
 * 所以在深色 App 主题下**零变化**（两边都是 `OnDarkSurface #E6E1E5`），只在浅色下把
 * 「看不见」变回「看得见」。局部仍由 `Surface` 说了算：chip 自带 `Surface`（其 `ChipContent`
 * 里显式 provide `labelColor`）、底部 Sheet 也有自己的 `Surface`，各自覆盖，不受影响。
 */
@Composable
fun PixelCakeWorkspaceTheme(content: @Composable () -> Unit) {
    // 编辑页恒为深色 ⇒ 系统栏必须是**浅色图标**：否则系统浅色模式下会拿到深色图标压在
    // 深色工作台上（时钟 / 电量看不清）。见 SystemBarIcons。
    SystemBarIcons(lightBars = false)
    CompositionLocalProvider(
        LocalDarkTheme provides true,
        // ⚠️ 与 `LocalDarkTheme` 同等重要，别删：理由见上方 KDoc「还必须下发 LocalContentColor」。
        LocalContentColor provides WorkspaceColors.onSurface
    ) {
        MaterialTheme(
            colorScheme = WorkspaceColors,
            typography = Typography,
            content = content
        )
    }
}
