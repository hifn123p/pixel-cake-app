package com.hifn.pixelcake.ui.home

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hifn.pixelcake.ui.components.CardMaterial
import com.hifn.pixelcake.ui.components.GlassCard
import com.hifn.pixelcake.ui.editor.AppIcons
import com.hifn.pixelcake.ui.editor.IconDef
import com.hifn.pixelcake.ui.editor.PathIcon
import com.hifn.pixelcake.ui.theme.Glass
import com.hifn.pixelcake.ui.theme.HeroActBg
import com.hifn.pixelcake.ui.theme.HeroCardBottom
import com.hifn.pixelcake.ui.theme.HeroCardGlow
import com.hifn.pixelcake.ui.theme.HeroCardMid
import com.hifn.pixelcake.ui.theme.HeroCardTop
import com.hifn.pixelcake.ui.theme.HeroCardWarm
import com.hifn.pixelcake.ui.theme.Ink
import com.hifn.pixelcake.arw.ArwPreviewDecoder
import com.hifn.pixelcake.camera.UsbCameraScanner
import com.hifn.pixelcake.core.edit.SessionRecord
import com.hifn.pixelcake.diag.DebugLog
import com.hifn.pixelcake.session.SessionStore
import com.hifn.pixelcake.ui.settings.AppSettings
import com.hifn.pixelcake.ui.camera.CameraOpenRequest
import com.hifn.pixelcake.ui.camera.CameraScreen
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.SeedOnDark
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.pressScale
import com.hifn.pixelcake.ui.theme.rememberGlassTint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 调色台（首页，UI 3.0「Aperture」：成片感入口）。
 *
 * ## 首页只有「一张成片卡 + 三个入口」
 *
 * 视觉重心是一张圆角 24dp 的渐变「成片卡」（真机语义：这里会是最新的作品位），
 * 三个入口（相册 / 文件 ARW / 相机直连）以玻璃胶囊沉在卡底 —— 打开哪条路，一眼可选。
 *
 * ## v0.9.6（UI 3.1 §02）这一稿改了什么
 *
 * - **卡片高度真正封顶**：外层 `Box` 吃 `weight(1f)`，内层卡自己 `heightIn(max)`。
 *   旧版把 `heightIn` 直接写在带 `weight` 的子项上 —— Column 给 weight 子项的是
 *   **确定高度**约束，`heightIn` 的结果会被 `coerceIn(constraints.minHeight, …)` 顶回原值，
 *   整条失效 ⇒ 卡实际占 ~72% 屏高。`Box` 测量子项时会把 min 约束清零，所以内层的
 *   `heightIn` 才真正生效（见 [HeroCard]）。
 * - **卡内三段式**：上部作品位（无会话 = 取景框四角 + 光圈徽标；有会话 = 会话原图缩略），
 *   中部标题 + 副标题，下部三个入口胶囊；空态补一句引导文案。
 * - **有会话态**：卡面换成会话原图缩略，标题「继续上次编辑」+ 副标题（步数 / 时间）+
 *   一个琥珀实心主按钮「继续」，三入口降为 48dp 次级胶囊。
 * - **顶栏删设置钮**：设置入口唯一化到底部 TabBar（消除「两个设置入口」的重复）。
 *
 * ## 三个入口直达，不再经过导入 Sheet
 *
 * Sheet 那一跳只是「把同一组选项再念一遍」；入口胶囊本身就是选项。
 * 相机直连走**全屏覆盖层** [CameraScreen]（v0.9.7 起不再是底部 Sheet：取景画面要占满一屏）。
 * 它仍由首页托管、不走导航栈 —— 离开首页（进编辑器 / 返回）即释放 USB 会话，
 * 会话的生命周期与首页严格对齐，不需要在导航层再记一份状态。
 *
 * ## 这一页保留两处玻璃（§1.6 允许的浮层用法）
 *
 * 状态消息卡与成片卡上的入口胶囊是浮层；页面本体是暖纸底。
 *
 * @param onOpenSettings **已停用**（UI 3.1 §02：设置入口唯一化到底部 TabBar）。
 *   参数保留只为不改动 `MainActivity` 的具名调用点；首页不再渲染任何设置按钮。
 * @param loading 正在解码（33MP ARW 的代理线性解码耗时可见，必须给反馈）
 * @param message 状态消息（解码失败提示），为空则不显示
 * @param onOpenLocalFile 相机直连拉取的本地缓存文件 → 打开编辑器（P2）
 */
@Composable
fun HomeScreen(
    settings: AppSettings,
    @Suppress("UNUSED_PARAMETER") onOpenSettings: () -> Unit = {},
    // v0.7.5（流程审计 J2-P1）：存在未过期的会话存档时，首页给「继续上次编辑」入口
    onResumeSession: () -> Unit = {},
    onImportPhoto: () -> Unit,
    onImportArw: () -> Unit,
    loading: Boolean = false,
    message: String = "",
    onOpenLocalFile: (File) -> Unit = {}
) {
    val context = LocalContext.current
    // 只为了把「导出长边」口径递给相机 Sheet；首屏不再展示任何设备信息。
    // v0.7.7（性能审计 P3-5）：binder 探测移出组合期（与 MainActivity 同口径）。
    var profile by remember { mutableStateOf(ResolutionProfile("mid", 4096, 1536)) }
    LaunchedEffect(Unit) {
        profile = withContext(Dispatchers.IO) { context.probeCapabilities().resolutionProfile() }
    }

    var showCamera by remember { mutableStateOf(false) }
    // 插相机把本 App 拉起来（清单的 USB_DEVICE_ATTACHED → MainActivity → CameraOpenRequest）：
    // 首页看到票号就直接进相机页，用户不用再自己找入口。
    val cameraTicket = CameraOpenRequest.ticket
    LaunchedEffect(cameraTicket) {
        // 票据取走即作废：否则从编辑器返回首页（HomeScreen 重新进入组合）时相机页会再弹一次
        if (cameraTicket > 0 && CameraOpenRequest.take(cameraTicket)) showCamera = true
    }
    // v0.9.6（UI 3.1 §02-B）：会话存档在位 ⇒ 成片卡换成会话原图 + 「继续上次编辑」。
    // 存档读取是磁盘 I/O，不在主线程跑。
    var sessionRecord by remember { mutableStateOf<SessionRecord?>(null) }
    var sessionTimeLabel by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        sessionRecord = withContext(Dispatchers.IO) { SessionStore.load(context) }
        sessionTimeLabel = withContext(Dispatchers.IO) { sessionSavedLabel(context) }
    }
    // 缩略图与存档分开加载：解一张 33MP RAW 的内嵌预览要几十~几百毫秒，必须在 IO 线程
    // （见 [loadSessionThumb]）；拿不到就退回空态渐变，不阻断首页。
    var sessionThumb by remember { mutableStateOf<ImageBitmap?>(null) }
    LaunchedEffect(sessionRecord?.srcUri) {
        val uri = sessionRecord?.srcUri
        sessionThumb = if (uri == null) {
            null
        } else {
            loadSessionThumb(context, Uri.parse(uri))?.asImageBitmap()
        }
    }

    // v0.7.2（§M「连接后自动打开会话」）：USB 状态广播 + 到场探测。USB_STATE 是系统
    // 保护广播（targetSdk 34+ 的运行时接收器仍需显式 flag）；组合时相机可能已插着
    // （设置刚打开 / 冷启动），所以除了接收器还当场探测一次。
    if (settings.cameraAutoOpen) {
        DisposableEffect(Unit) {
            // v0.9.4 真机连接诊断：USB 广播与到场探测全上日志 —— 用户报「连不上」时
            // 导出的调试日志必须能区分「系统没发广播 / 广播发了但总线上没有设备」。
            fun probeAndMaybeOpen(reason: String) {
                val count = UsbCameraScanner.scan(context).size
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "usb probe",
                    mapOf("reason" to reason, "count" to count.toString())
                )
                if (count > 0) showCamera = true
            }
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context?, i: Intent?) {
                    probeAndMaybeOpen("usb_state:" + (i?.action ?: ""))
                }
            }
            val filter = IntentFilter("android.hardware.usb.action.USB_STATE")
            context.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            probeAndMaybeOpen("arrival")
            onDispose { context.unregisterReceiver(receiver) }
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            HomeTopBar()

            // 状态消息只在「解码失败」这类真需要看见的场景出现，因此不占固定高度。
            if (message.isNotEmpty() && !loading) {
                GlassCard(
                    material = CardMaterial.Glass,
                    modifier = Modifier
                        .padding(horizontal = Spacing.page)
                        .padding(top = Spacing.s)
                ) {
                    Text(
                        message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // ⚠️ 外层 `Box` 吃 weight，内层卡自己 heightIn —— 顺序不能反：
            // Column 给 weight 子项的是**确定高度**约束，直接在它上面写 heightIn 会被
            // coerceIn 顶回原值（UI 3.1 §06 第 1 条的原始缺陷）。
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.page, vertical = Spacing.m)
            ) {
                HeroCard(
                    loading = loading,
                    session = sessionRecord,
                    thumb = sessionThumb,
                    timeLabel = sessionTimeLabel,
                    onResume = onResumeSession,
                    onPickPhoto = onImportPhoto,
                    onPickArw = onImportArw,
                    onConnectCamera = {
                        DebugLog.i(DebugLog.TAG_CAMERA, "camera sheet open requested")
                        showCamera = true
                    }
                )
            }
        }

        if (showCamera) {
            CameraScreen(
                settings = settings,
                longEdge = profile.fullResLongEdge,
                onOpenLocalFile = onOpenLocalFile,
                onDismiss = { showCamera = false }
            )
        }
    }
}

// ———————————————————————————————————————————————————————————————
// 顶栏
// ———————————————————————————————————————————————————————————————

/**
 * 首页顶栏：只有标题。`statusBarsPadding()` 不可省（`enableEdgeToEdge()` 后内容从 y=0 起画）。
 *
 * v0.9.6（UI 3.1 §02）：右侧的 sliders 设置钮**已删除** —— 设置入口唯一化到底部 TabBar，
 * 一屏里出现两个「设置」只会让人怀疑哪个是真的。
 */
@Composable
private fun HomeTopBar() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .height(Spacing.controlHeight + Spacing.m)
            .padding(horizontal = Spacing.page),
        verticalAlignment = Alignment.CenterVertically
    ) {
        // v0.7.3（审计 A7）：顶栏字标 20sp → 15sp SemiBold（§02 `.wm` 15px）
        Text(
            "调色台",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ———————————————————————————————————————————————————————————————
// 成片卡（首页唯一视觉重心）
// ———————————————————————————————————————————————————————————————

/**
 * 成片卡高度上限（UI 3.1 §02-A/B：卡片**填满剩余空间**，只在超大屏上封顶）。
 *
 * 旧版想封 344dp 却因 `heightIn` 写在 `weight` 子项上而失效，卡实际吞掉约 72% 屏高且无内容。
 * 本轮改成「外层 Box 吃 weight + 内层卡自己 heightIn」后封顶才真正生效；上限取 520dp：
 * 常规竖屏（≈812dp）上卡片吃满顶栏与 TabBar 之间的空间，卡面承载三段式内容
 * （作品位 / 标题 / 入口），大卡有大卡的理由；平板与横屏上不至于长成一条色带。
 */
private val HERO_CARD_MAX_HEIGHT = 520.dp

/**
 * 成片卡：圆角 24dp 大卡，**高度封顶**（[HERO_CARD_MAX_HEIGHT]）。
 *
 * ## 为什么 `heightIn` 写在这里而不是调用点
 *
 * 调用点是 `Modifier.weight(1f)` 的子项，Column 给它的是**确定高度**约束；
 * `heightIn` 的测量结果会被 `coerceIn(constraints.minHeight, constraints.maxHeight)`
 * 顶回原值，整条失效（本卡上一版就是「想封顶却失效」，实占 ~72% 屏高）。
 * 本函数是包在 `Box` 里的**内层**节点：`Box` 测量子项时把 min 约束清零，
 * 所以这里的 `heightIn` 才真正生效。
 *
 * ## 卡内三段式（UI 3.1 §02）
 *
 * 上部 = 作品位（无会话：取景框四角 + 右上光圈徽标；有会话：会话原图缩略）；
 * 中部 = 标题 + 副标题（有会话时多一个琥珀实心「继续」主按钮）;
 * 下部 = 三个入口胶囊（无会话 56dp 竖排；有会话降为 48dp 横排次级）。
 *
 * ## 光圈徽标
 *
 * 右上角线性光圈（品牌唯一图形）。
 */
@Composable
private fun HeroCard(
    loading: Boolean,
    session: SessionRecord?,
    thumb: ImageBitmap?,
    timeLabel: String?,
    onResume: () -> Unit,
    onPickPhoto: () -> Unit,
    onPickArw: () -> Unit,
    onConnectCamera: () -> Unit,
    modifier: Modifier = Modifier
) {
    val tint = rememberGlassTint()
    val hasSession = session != null
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(max = HERO_CARD_MAX_HEIGHT)
            .clip(Radius.shell)
            .background(
                // 规范 `.ph-golden` 的 5 个停靠点（v0.7.2 补齐第 4/5 档，审计 A-P3-11/Q7）：
                // 旧版把 E9A25C 放在卡底，缺了最底部 16% 提亮到 F2C078 的「暖光收边」。
                Brush.verticalGradient(
                    0f to HeroCardTop,
                    0.34f to HeroCardMid,
                    0.62f to HeroCardWarm,
                    0.84f to HeroCardBottom,
                    1f to HeroCardGlow
                )
            )
            .border(Glass.borderWidth, tint.border, Radius.shell)
    ) {
        // —— 上部：作品位 ——
        if (thumb != null) {
            // 有会话：卡面就是会话原图（大卡终于有内容 —— 这本来就是「作品位」的语义）
            Image(
                bitmap = thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            // 中央琥珀辉光：让大色块「有呼吸」，调高会与「照片是唯一彩色主体」冲突
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        Brush.radialGradient(
                            colors = listOf(
                                SeedOnDark.copy(alpha = 0.22f),
                                Color.Transparent
                            ),
                            center = Offset(0.62f, 0.55f),
                            radius = 620f
                        )
                    )
            )
        }

        // 底部暗色渐晕：白字压在照片 / #E9A25C 上对比度仅 2.15:1，
        // 加 scrim 后 ≥4.5:1（v0.7.5 复测，WCAG AA 达标）。放在内容之下，不压文字。
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.55f to Color.Transparent,
                        1f to Color.Black.copy(alpha = 0.45f)
                    )
                )
        )

        // 光圈徽标（右上角，品牌锚点）
        PathIcon(
            def = AppIcons.Aperture,
            tint = Color.White.copy(alpha = 0.8f),
            size = 40.dp,
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(Spacing.l)
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(Spacing.l),
            verticalArrangement = Arrangement.Bottom
        ) {
            // 无会话：取景框四角占位（作品位还在等第一张照片）
            if (!hasSession) {
                ViewfinderFrame(modifier = Modifier.align(Alignment.CenterHorizontally))
                Spacer(Modifier.weight(1f).fillMaxWidth())
            }

            // —— 中部：标题 + 副标题 ——
            Text(
                if (hasSession) "继续上次编辑" else "开始一次修图",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White
            )
            Text(
                if (hasSession) {
                    val steps = session?.timeline?.size ?: 0
                    buildString {
                        append(steps)
                        append(" 步调整")
                        if (!timeLabel.isNullOrBlank()) {
                            append(" · ")
                            append(timeLabel)
                        }
                    }
                } else {
                    "全程本机处理 · RAW 16-bit"
                },
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.9f),
                modifier = Modifier.padding(top = Spacing.xs)
            )

            // 有会话：唯一琥珀实心主按钮（三入口降为次级，不再和主动作抢）
            if (hasSession) {
                HeroCta(
                    label = "继续",
                    enabled = !loading,
                    onClick = onResume,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = Spacing.m)
                )
            }

            // —— 下部：三个入口 ——
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = Spacing.m),
                horizontalArrangement = Arrangement.spacedBy(Spacing.s)
            ) {
                HeroAction(
                    "相册", AppIcons.Image, enabled = !loading, onClick = onPickPhoto,
                    compact = hasSession, modifier = Modifier.weight(1f)
                )
                HeroAction(
                    "文件 ARW", AppIcons.Folder, enabled = !loading, onClick = onPickArw,
                    compact = hasSession, modifier = Modifier.weight(1f)
                )
                HeroAction(
                    "相机直连", AppIcons.Camera, enabled = !loading, onClick = onConnectCamera,
                    compact = hasSession, modifier = Modifier.weight(1f)
                )
            }

            // 空态引导（UI 3.1 §02-A）：一大块渐变 + 三个按钮此前没有任何解释
            if (!hasSession) {
                Text(
                    "还没有作品。导入一张照片，成片会出现在这里。",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White.copy(alpha = 0.78f),
                    modifier = Modifier.padding(top = Spacing.s)
                )
            }
        }

        // 解码中：进度环盖在卡中央（不可点态由各入口的 enabled 表达）
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0x66000000)),
                contentAlignment = Alignment.Center
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(32.dp),
                    strokeWidth = 3.dp,
                    color = Color.White
                )
            }
        }
    }
}

/** 取景框四角标记（设计稿 `.hc-frame`：112dp 方框 + 四角 L 形描边）。 */
@Composable
private fun ViewfinderFrame(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(112.dp)
            .drawBehind {
                val len = 18.dp.toPx()
                val stroke = 1.5.dp.toPx()
                val c = Color.White.copy(alpha = 0.55f)
                val w = size.width
                val h = size.height
                // 左上
                drawLine(c, Offset(0f, 0f), Offset(len, 0f), stroke)
                drawLine(c, Offset(0f, 0f), Offset(0f, len), stroke)
                // 右上
                drawLine(c, Offset(w, 0f), Offset(w - len, 0f), stroke)
                drawLine(c, Offset(w, 0f), Offset(w, len), stroke)
                // 左下
                drawLine(c, Offset(0f, h), Offset(len, h), stroke)
                drawLine(c, Offset(0f, h), Offset(0f, h - len), stroke)
                // 右下
                drawLine(c, Offset(w, h), Offset(w - len, h), stroke)
                drawLine(c, Offset(w, h), Offset(w, h - len), stroke)
            }
    )
}

/** 成片卡上的琥珀实心主按钮（设计稿 `.hc-cta`：48dp / 12dp 圆角 / 深色字）。 */
@Composable
private fun HeroCta(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = modifier
            .pressScale(interaction)
            .height(Spacing.controlHeight)
            .clip(Radius.chip)
            .background(SeedOnDark)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            color = Ink,
            fontWeight = FontWeight.SemiBold
        )
    }
}

/** 成片卡上的玻璃入口胶囊（图标 + 11sp 文字；§6.1 红线：图标伴随，允许 11sp）。 */
@Composable
private fun HeroAction(
    label: String,
    // ⚠️ 类型必须是 [IconDef]（`AppIcons` 是个 `object`，**不能**当参数类型）：
    // 写成 `def: AppIcons` 会编译失败（object 类型不是类型表达式）。
    // 调用点传的是 `AppIcons.Image` 这类 `IconDef` 实例，`PathIcon(def = def)` 随之对上。
    def: IconDef,
    enabled: Boolean,
    onClick: () -> Unit,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val interaction = remember { MutableInteractionSource() }
    val base = modifier
        .pressScale(interaction)
        // 规范 `.hc-act`：底 rgba(16,14,17,.45)（原硬编码 0xB8121014 α0.72 偏重 + 违反
        // §9.3-E 收编纪律，审计 C-F7/A-P3-11）；radius 14px 不在圆角梯上，取 chip 档 12dp。
        .clip(Radius.chip)
        .background(HeroActBg)
        .clickable(
            interactionSource = interaction,
            indication = null,
            enabled = enabled,
            onClick = onClick
        )
    if (compact) {
        // 有会话态：三入口降为 48dp 次级胶囊（横排），不再和「继续」主按钮抢层级
        Row(
            modifier = base.height(Spacing.controlHeight),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            PathIcon(def = def, tint = Color.White, size = 19.dp)
            Spacer(Modifier.width(Spacing.xs))
            Text(
                label, style = MaterialTheme.typography.labelSmall, color = Color.White,
                fontWeight = FontWeight.Medium
            )
        }
    } else {
        Column(
            modifier = base.padding(vertical = Spacing.m),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PathIcon(
                def = def,
                tint = Color.White,
                size = 19.dp,
                modifier = Modifier.padding(bottom = Spacing.xs)
            )
            Text(
                label, style = MaterialTheme.typography.labelSmall, color = Color.White,
                fontWeight = FontWeight.Medium
            )
        }
    }
}

// ———————————————————————————————————————————————————————————————
// 会话缩略 / 时间（都在 IO 线程调用）
// ———————————————————————————————————————————————————————————————

/**
 * 会话原图缩略（卡片作品位用）。
 *
 * - JPEG/HEIF：`BitmapFactory` 先量边界再按 [maxEdge] 降采样，两次开流，绝不全量解码；
 * - ARW：`BitmapFactory` 解不了 TIFF 容器，走 [ArwPreviewDecoder] 取内嵌预览 JPEG。
 *
 * 任何失败都返回 null（调用方退回空态渐变）—— 首页不因为一张缩略图报错。
 */
private suspend fun loadSessionThumb(context: Context, uri: Uri, maxEdge: Int = 512): Bitmap? =
    withContext(Dispatchers.IO) {
        try {
            val cr = context.contentResolver
            val mime = cr.getType(uri).orEmpty().lowercase()
            val isArw = mime.contains("arw") || uri.toString().endsWith(".arw", ignoreCase = true)
            if (isArw) {
                ArwPreviewDecoder.decodePreview(context, uri, maxEdge)
            } else {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                    null
                } else {
                    val opts = BitmapFactory.Options().apply {
                        inSampleSize = thumbSampleSize(bounds.outWidth, bounds.outHeight, maxEdge)
                    }
                    cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
                }
            }
        } catch (c: CancellationException) {
            throw c
        } catch (t: Throwable) {
            // 缩略图失败 = 退回空态渐变，不阻断首页；CE 已在上臂重抛。
            null
        }
    }

/** 2 的幂降采样系数：结果长边不超过 [maxEdge]。 */
private fun thumbSampleSize(width: Int, height: Int, maxEdge: Int): Int {
    val longEdge = maxOf(width, height)
    var sample = 1
    while (longEdge / sample > maxEdge && sample < 64) sample *= 2
    return sample
}

/**
 * 会话存档的落盘时间（`SessionRecord` 自身不带时间戳，取 SharedPreferences XML 的 mtime）。
 *
 * 取不到就返回 null —— 副标题只显示步数，不编造一个时间。
 */
private fun sessionSavedLabel(context: Context): String? {
    val ms = runCatching {
        // 与 SessionStore 的 PREFS 同名（它是 private 常量，这里只读文件 mtime，
        // 名字对不上也只是没有时间文案，不会崩）。
        val f = File(context.applicationContext.dataDir, "shared_prefs/session_store.xml")
        if (f.exists()) f.lastModified() else 0L
    }.getOrDefault(0L)
    if (ms <= 0L) return null

    val startOfToday = startOfDay(Calendar.getInstance())
    val startOfThen = startOfDay(Calendar.getInstance().apply { timeInMillis = ms })
    val days = ((startOfToday - startOfThen) / 86_400_000L).toInt()
    val hm = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    return when {
        days <= 0 -> "今天 $hm"
        days == 1 -> "昨天 $hm"
        days < 7 -> "$days 天前"
        else -> SimpleDateFormat("MM-dd", Locale.getDefault()).format(Date(ms))
    }
}

private fun startOfDay(calendar: Calendar): Long {
    val c = calendar.clone() as Calendar
    c.set(Calendar.HOUR_OF_DAY, 0)
    c.set(Calendar.MINUTE, 0)
    c.set(Calendar.SECOND, 0)
    c.set(Calendar.MILLISECOND, 0)
    return c.timeInMillis
}
