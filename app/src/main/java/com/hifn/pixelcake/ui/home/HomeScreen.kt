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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hifn.pixelcake.arw.ArwPreviewDecoder
import com.hifn.pixelcake.camera.UsbCameraScanner
import com.hifn.pixelcake.core.edit.SessionRecord
import com.hifn.pixelcake.diag.DebugLog
import com.hifn.pixelcake.session.ProjectArchive
import com.hifn.pixelcake.session.SessionStore
import com.hifn.pixelcake.ui.components.CardMaterial
import com.hifn.pixelcake.ui.components.GlassCard
import com.hifn.pixelcake.ui.editor.AppIcons
import com.hifn.pixelcake.ui.editor.IconDef
import com.hifn.pixelcake.ui.editor.PathIcon
import com.hifn.pixelcake.ui.settings.AppSettings
import com.hifn.pixelcake.ui.theme.AmberSoftAlpha
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.containerSurface
import com.hifn.pixelcake.ui.theme.pressScale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 调色台（首页）。
 *
 * ## 布局：主任务优先（继续编辑 / 导入照片）+ 联机入口 + 最近 + 流程说明
 *
 * - 顶部暖石墨卡：有会话时直接给「继续编辑」主按钮；无会话时聚焦「开始一次修图」；
 * - 三个入口（相册 / 文件 ARW / 相机直连）：只有「当前主路径」高亮 —— 无会话且无相机时
 *   相册高亮，检测到 USB 相机时相机高亮，已有会话时不再用相机入口抢主视线；
 * - 「最近」区保留会话缩略、步数/时间与继续入口；无会话如实空态；
 * - 「自动出片」三步说明根据 USB 在线状态改标题，有相机时提示已就绪。
 *
 * 整页可滚动：小屏 / 放大文本时内容长高而不是被裁。
 * 相机直连仍是全屏路由 `AppScreen.Camera`，设置入口唯一化到底部 TabBar。
 *
 * @param loading 正在解码（33MP ARW 的代理线性解码耗时可见，必须给反馈）
 * @param message 状态消息（解码失败提示），为空则不显示
 * @param onOpenCamera 打开全屏相机直连（入口卡片 / USB 到场自动打开都走它）
 */
@Composable
fun HomeScreen(
    settings: AppSettings,
    // 存在未过期的会话存档时，「最近」区给「继续上次编辑」入口
    onResumeSession: () -> Unit = {},
    onImportPhoto: () -> Unit,
    onImportArw: () -> Unit,
    loading: Boolean = false,
    message: String = "",
    onOpenCamera: () -> Unit = {},
    onOpenProject: (SessionRecord) -> Unit = {},
    onDeleteProject: (String) -> Unit = {}
) {
    val context = LocalContext.current
    // 活动存档（冷启动自动恢复 / 误触返回后继续）与最近项目列表分开读：
    // 换图只清活动凭据，项目列表按 srcUri 持久保留，首页「最近」可逐条继续/删除。
    var sessionRecord by remember { mutableStateOf<SessionRecord?>(null) }
    var projects by remember { mutableStateOf<List<SessionRecord>>(emptyList()) }
    var thumbCache by remember { mutableStateOf<Map<String, ImageBitmap>>(emptyMap()) }
    // 相机在线状态：首页入口按真实 USB 情况呈现，未连接时不抢单张精修主路径。
    var usbCameraCount by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) {
        sessionRecord = withContext(Dispatchers.IO) { ProjectArchive.loadActive(context) }
        projects = withContext(Dispatchers.IO) { ProjectArchive.loadProjects(context) }
    }
    // 缩略图按 srcUri 逐个解码（IO 线程）；列表最多 6 条，换图/返回首页后自动重载。
    LaunchedEffect(projects) {
        val uris = projects.map { it.srcUri }
        val loaded = withContext(Dispatchers.IO) {
            uris.associateWith { uri ->
                runCatching { loadSessionThumb(context, Uri.parse(uri))?.asImageBitmap() }
                    .getOrNull()
            }.filterValues { it != null }.mapValues { it.value!! }
        }
        thumbCache = loaded
    }
    LaunchedEffect(Unit) {
        usbCameraCount = withContext(Dispatchers.IO) {
            runCatching { UsbCameraScanner.scan(context).size }.getOrDefault(0)
        }
    }
    // Hero 卡缩略图优先取活动存档，其次取最近列表里同 uri 的已解码缩略图（避免重复解码）。
    val activeUri = sessionRecord?.srcUri
    val sessionThumb = if (activeUri == null) null else thumbCache[activeUri]
    LaunchedEffect(activeUri) {
        if (activeUri != null && !thumbCache.containsKey(activeUri)) {
            val bitmap = withContext(Dispatchers.IO) {
                runCatching { loadSessionThumb(context, Uri.parse(activeUri))?.asImageBitmap() }
                    .getOrNull()
            }
            if (bitmap != null) thumbCache = thumbCache + (activeUri to bitmap)
        }
    }

    // 「连接后自动打开会话」：USB 状态广播 + 到场探测。USB_STATE 是系统保护广播
    // （targetSdk 34+ 的运行时接收器仍需显式 flag）；组合时相机可能已插着
    // （设置刚打开 / 冷启动），所以除了接收器还当场探测一次。
    if (settings.cameraAutoOpen) {
        DisposableEffect(Unit) {
            // 真机连接诊断：USB 广播与到场探测全上日志 —— 用户报「连不上」时
            // 导出的调试日志必须能区分「系统没发广播 / 广播发了但总线上没有设备」。
            fun probeAndMaybeOpen(reason: String) {
                val count = UsbCameraScanner.scan(context).size
                DebugLog.i(
                    DebugLog.TAG_CAMERA, "usb probe",
                    mapOf("reason" to reason, "count" to count.toString())
                )
                // 相机页是一条盖在外壳之上的全屏路由：首页在下面保持组合，返回时不会重建，
                // 所以这个到场探测不会把刚关掉的相机页又推回来。
                if (count > 0) onOpenCamera()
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

            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.page)
                    .padding(top = Spacing.s, bottom = Spacing.xl),
                verticalArrangement = Arrangement.spacedBy(Spacing.l)
            ) {
                // 状态消息只在「解码失败」这类真需要看见的场景出现，因此不占固定高度。
                if (message.isNotEmpty() && !loading) {
                    GlassCard(material = CardMaterial.Glass) {
                        Text(
                            message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                HeroCard(
                    thumb = sessionThumb,
                    hasSession = sessionRecord != null,
                    steps = sessionRecord?.timeline?.size ?: 0,
                    onResume = onResumeSession,
                    resumeEnabled = !loading
                )

                // 三入口：有会话时「继续上次编辑」是主路径；相机在线时才把相机入口推到主位。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(Spacing.m)
                ) {
                    EntryCard(
                        label = "相册",
                        caption = if (sessionRecord == null) "选一张照片" else "换一张照片",
                        def = AppIcons.Image,
                        highlighted = sessionRecord == null && usbCameraCount == 0,
                        enabled = !loading,
                        onClick = onImportPhoto,
                        modifier = Modifier.weight(1f)
                    )
                    EntryCard(
                        label = "文件 ARW",
                        caption = "导入 RAW",
                        def = AppIcons.Folder,
                        highlighted = false,
                        enabled = !loading,
                        onClick = onImportArw,
                        modifier = Modifier.weight(1f)
                    )
                    EntryCard(
                        label = "相机直连",
                        caption = if (usbCameraCount > 0) "检测到相机" else "USB 拍摄",
                        def = AppIcons.Camera,
                        highlighted = usbCameraCount > 0 && !loading,
                        enabled = !loading,
                        onClick = {
                            DebugLog.i(DebugLog.TAG_CAMERA, "camera screen open requested")
                            onOpenCamera()
                        },
                        modifier = Modifier.weight(1f)
                    )
                }

                RecentSection(
                    active = sessionRecord,
                    projects = projects,
                    thumbs = thumbCache,
                    enabled = !loading,
                    onResume = onResumeSession,
                    onOpenProject = onOpenProject,
                    onDeleteProject = { uri ->
                        onDeleteProject(uri)
                        projects = projects.filter { it.srcUri != uri }
                    }
                )

                AutoFlowSection(cameraConnected = usbCameraCount > 0)
            }
        }

        // 解码中：进度盖在页面中央（不可点态由各入口的 enabled 表达）
        if (loading) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f)),
                contentAlignment = Alignment.Center
            ) {
                Row(
                    modifier = Modifier
                        .clip(Radius.pill)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = Spacing.l, vertical = Spacing.m),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(Spacing.s))
                    Text(
                        "正在解码…",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            }
        }
    }
}

// ———————————————————————————————————————————————————————————————
// 顶栏
// ———————————————————————————————————————————————————————————————

/**
 * 首页顶栏：只有标题。`statusBarsPadding()` 不可省（`enableEdgeToEdge()` 后内容从 y=0 起画）。
 * 设置入口唯一化到底部 TabBar，顶栏不放设置钮。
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
        Text(
            "调色台",
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ———————————————————————————————————————————————————————————————
// 暖石墨小卡（约 1/3 屏）
// ———————————————————————————————————————————————————————————————

/**
 * 暖石墨小卡：`inverseSurface → surfaceContainerHighest` 对角渐变 + `primary` 点缀。
 *
 * 颜色全部取 [MaterialTheme.colorScheme] 令牌：浅色模式是深石墨卡压暖纸底，
 * 深色模式令牌自动反转（浅石墨卡），文字统一用 `inverseOnSurface` 与之配对，
 * 不写死任何浅/深色值。有会话时卡面铺会话原图缩略，底部加 `inverseSurface`
 * 渐晕保证标题对比度。
 */
@Composable
private fun HeroCard(
    thumb: ImageBitmap?,
    hasSession: Boolean,
    steps: Int,
    onResume: () -> Unit,
    resumeEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 224.dp)
            .clip(Radius.shell)
            .background(
                // 对角方向：不传 start/end 时渐变覆盖整个绘制尺寸，任何密度下都走满
                //（原先写死 1200×900px，低密度屏上只走到一半）。
                Brush.linearGradient(
                    colors = listOf(scheme.inverseSurface, scheme.surfaceContainerHighest)
                )
            )
            .border(1.dp, scheme.outlineVariant, Radius.shell)
    ) {
        if (thumb != null) {
            // 有会话：卡面就是会话原图（作品位语义）
            Image(
                bitmap = thumb,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize()
            )
        }

        // 底部渐晕：标题压在照片 / 渐变亮端上也要够对比度。放在内容之下，不压文字。
        Box(
            Modifier
                .matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Transparent,
                        0.45f to Color.Transparent,
                        1f to scheme.inverseSurface.copy(alpha = 0.55f)
                    )
                )
        )

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Spacing.l)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // 状态胶囊：本机处理是这张卡要传达的第一件事
                Text(
                    "全程本机处理 · RAW 16-bit",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.inverseOnSurface,
                    modifier = Modifier
                        .clip(Radius.pill)
                        .background(scheme.inverseOnSurface.copy(alpha = 0.14f))
                        .padding(horizontal = Spacing.m, vertical = Spacing.xs)
                )
                // 光圈徽标（品牌锚点），琥珀点缀
                PathIcon(def = AppIcons.Aperture, tint = scheme.primary, size = 28.dp)
            }

            // 无会话：取景框四角占位（作品位还在等第一张照片）
            if (!hasSession) {
                ViewfinderFrame(
                    color = scheme.inverseOnSurface.copy(alpha = 0.5f),
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .padding(vertical = Spacing.l)
                )
            } else {
                Spacer(Modifier.height(Spacing.xxxl))
            }

            Text(
                if (hasSession) "继续上次修图" else "开始一次修图",
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = scheme.inverseOnSurface
            )
            Text(
                if (hasSession) (if (steps > 0) "$steps 步调整已保存，接着完成" else "上次的调整与历史都已保留，接着完成") else "选择一张照片，开始专业人像精修",
                style = MaterialTheme.typography.labelMedium,
                color = scheme.inverseOnSurface.copy(alpha = 0.85f),
                modifier = Modifier.padding(top = Spacing.xs)
            )
            if (hasSession) {
                Spacer(Modifier.height(Spacing.m))
                ResumeHeroButton(enabled = resumeEnabled, onClick = onResume)
            }
        }
    }
}

/** Hero 卡上的主操作：有未完成会话时，一键回到编辑器。 */
@Composable
private fun ResumeHeroButton(enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .pressScale(interaction)
            .height(Spacing.controlHeight)
            .clip(Radius.pill)
            .background(scheme.primary)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = Spacing.xl)
            .semantics { contentDescription = "继续上次编辑" },
        contentAlignment = Alignment.Center
    ) {
        Text(
            "继续编辑",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onPrimary
        )
    }
}

/** 取景框四角标记（72dp 方框 + 四角 L 形描边）。 */
@Composable
private fun ViewfinderFrame(color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .size(72.dp)
            .drawBehind {
                val len = 14.dp.toPx()
                val stroke = 1.5.dp.toPx()
                val w = size.width
                val h = size.height
                // 左上
                drawLine(color, Offset(0f, 0f), Offset(len, 0f), stroke)
                drawLine(color, Offset(0f, 0f), Offset(0f, len), stroke)
                // 右上
                drawLine(color, Offset(w, 0f), Offset(w - len, 0f), stroke)
                drawLine(color, Offset(w, 0f), Offset(w, len), stroke)
                // 左下
                drawLine(color, Offset(0f, h), Offset(len, h), stroke)
                drawLine(color, Offset(0f, h), Offset(0f, h - len), stroke)
                // 右下
                drawLine(color, Offset(w, h), Offset(w - len, h), stroke)
                drawLine(color, Offset(w, h), Offset(w, h - len), stroke)
            }
    )
}

// ———————————————————————————————————————————————————————————————
// 三入口卡片
// ———————————————————————————————————————————————————————————————

/**
 * 入口卡片：浅色底（`surfaceContainerHigh`）+ 细描边（`outlineVariant`）；
 * [highlighted]（相机直连）换琥珀描边 + `primary` 14% 软底。图标统一 20dp。
 */
@Composable
private fun EntryCard(
    label: String,
    // ⚠️ 类型必须是 [IconDef]（`AppIcons` 是个 `object`，**不能**当参数类型）
    def: IconDef,
    caption: String,
    highlighted: Boolean,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Column(
        modifier = modifier
            .alpha(if (enabled) 1f else 0.45f)
            .pressScale(interaction)
            .clip(Radius.card)
            .background(
                if (highlighted) scheme.primary.copy(alpha = AmberSoftAlpha)
                else scheme.surfaceContainerHigh
            )
            .border(
                1.dp,
                if (highlighted) scheme.primary else scheme.outlineVariant,
                Radius.card
            )
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = Spacing.m, vertical = Spacing.l),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(Radius.pill)
                .background(
                    if (highlighted) scheme.primary.copy(alpha = AmberSoftAlpha)
                    else scheme.surfaceContainerHighest
                ),
            contentAlignment = Alignment.Center
        ) {
            PathIcon(
                def = def,
                tint = if (highlighted) scheme.primary else scheme.onSurfaceVariant,
                size = 20.dp
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = Spacing.s)
        )
        Text(
            caption,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs)
        )
    }
}

// ———————————————————————————————————————————————————————————————
// 最近（会话恢复）
// ———————————————————————————————————————————————————————————————

/**
 * 「最近」区：最多 6 条按 [SessionRecord.updatedAtMs] 倒序的项目快照。
 * 活动凭据 [active] 在最前以琥珀「继续上次编辑」突出；其余项目点整行继续，
 * 右侧给删除按钮（只删档案，不碰原图与相册成片）。无项目时如实空态。
 */
@Composable
private fun RecentSection(
    active: SessionRecord?,
    projects: List<SessionRecord>,
    thumbs: Map<String, ImageBitmap>,
    enabled: Boolean,
    onResume: () -> Unit,
    onOpenProject: (SessionRecord) -> Unit,
    onDeleteProject: (String) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Column {
        SectionTitle("最近")
        Spacer(Modifier.height(Spacing.m))
        if (projects.isEmpty() && active == null) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(Radius.card)
                    .background(scheme.surfaceContainerHigh)
                    .border(1.dp, scheme.outlineVariant, Radius.card)
                    .padding(Spacing.l),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "还没有最近作品",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSurface
                )
                Text(
                    "导入照片或连接相机后会出现在这里",
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = Spacing.m)
                )
            }
            return@Column
        }
        // 活动会话不在项目列表里时补在首位（旧存档升格前的过渡态）
        val ordered = if (active != null && projects.none { it.srcUri == active.srcUri }) {
            listOf(active) + projects
        } else {
            projects
        }
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            for (record in ordered.take(ProjectArchive.MAX_PROJECTS)) {
                val isActive = active?.srcUri == record.srcUri
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(Radius.card)
                        .containerSurface(Radius.card)
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            enabled = enabled,
                            onClick = { if (isActive) onResume() else onOpenProject(record) }
                        )
                        .padding(Spacing.l),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(52.dp)
                            .clip(Radius.chip)
                            .background(scheme.surfaceContainerHighest),
                        contentAlignment = Alignment.Center
                    ) {
                        val thumb = thumbs[record.srcUri]
                        if (thumb != null) {
                            Image(
                                bitmap = thumb,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            PathIcon(def = AppIcons.Aperture, tint = scheme.primary, size = 20.dp)
                        }
                    }
                    Spacer(Modifier.width(Spacing.m))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            if (isActive) "继续上次编辑" else projectLabel(record.srcUri),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurface,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                        )
                        Text(
                            buildString {
                                append(record.timeline.size)
                                append(" 步调整")
                                val label = recordTimeLabel(record.updatedAtMs)
                                if (!label.isNullOrBlank()) {
                                    append(" · ")
                                    append(label)
                                }
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = scheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = Spacing.xs)
                        )
                    }
                    if (isActive) {
                        Spacer(Modifier.width(Spacing.s))
                        ResumeButton(enabled = enabled, onClick = onResume)
                    } else {
                        TextButton(
                            onClick = { onDeleteProject(record.srcUri) },
                            enabled = enabled,
                            modifier = Modifier.heightIn(min = 40.dp)
                        ) {
                            Text("删除", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }
            }
        }
    }
}

/** 项目行显示文件名（不含uri 查询串与目录），空名回退「未命名项目」。 */
private fun projectLabel(srcUri: String): String {
    val last = srcUri.substringAfterLast('/').substringBefore('?')
    return last.ifBlank { "未命名项目" }
}

/** 琥珀实心「继续」按钮（胶囊 / `onPrimary` 字）。 */
@Composable
private fun ResumeButton(enabled: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .alpha(if (enabled) 1f else 0.45f)
            .pressScale(interaction)
            .height(Spacing.controlHeight)
            .clip(Radius.pill)
            .background(scheme.primary)
            .clickable(
                interactionSource = interaction,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = Spacing.xl),
        contentAlignment = Alignment.Center
    ) {
        Text(
            "继续",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = scheme.onPrimary
        )
    }
}

// ———————————————————————————————————————————————————————————————
// 自动出片流程说明
// ———————————————————————————————————————————————————————————————

/**
 * 「自动出片」三步说明：纯文案卡片，利用下半屏解释相机直连的完整链路，
 * 文案与设置页口径一致（自动精修是可关的，故写「开启后」）。
 */
@Composable
private fun AutoFlowSection(cameraConnected: Boolean) {
    val scheme = MaterialTheme.colorScheme
    Column {
        SectionTitle(if (cameraConnected) "相机已就绪" else "自动出片")
        Spacer(Modifier.height(Spacing.m))
        if (cameraConnected) {
            Text(
                "检测到 Sony 相机，可以直接进入相机直连开始拍摄。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = Spacing.s)
            )
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(Radius.card)
                .background(scheme.surfaceContainerHigh)
                .border(1.dp, scheme.outlineVariant, Radius.card)
                .padding(Spacing.l),
            verticalArrangement = Arrangement.spacedBy(Spacing.l)
        ) {
            FlowStep(
                number = "1",
                title = if (cameraConnected) "连接已检测到" else "连接相机",
                caption = if (cameraConnected) "进入相机直连即可开始" else "USB 接入相机，进入相机直连"
            )
            FlowStep(
                number = "2",
                title = "拍摄",
                caption = "按下快门，原片自动下载到本机"
            )
            FlowStep(
                number = "3",
                title = "自动精修导出",
                caption = "开启自动精修后，保守修图并导出到相册"
            )
        }
    }
}

@Composable
private fun FlowStep(number: String, title: String, caption: String) {
    val scheme = MaterialTheme.colorScheme
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            modifier = Modifier
                .size(28.dp)
                .clip(Radius.pill)
                .background(scheme.primary.copy(alpha = AmberSoftAlpha)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                number,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = scheme.primary
            )
        }
        Spacer(Modifier.width(Spacing.m))
        Column {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface
            )
            Text(
                caption,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.xs)
            )
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

// ———————————————————————————————————————————————————————————————
// 会话缩略 / 时间（都在 IO 线程调用）
// ———————————————————————————————————————————————————————————————

/**
 * 会话原图缩略（石墨卡作品位与「最近」行共用）。
 *
 * - JPEG/HEIF：`BitmapFactory` 先量边界再按 [maxEdge] 降采样，两次开流，绝不全量解码；
 * - ARW：`BitmapFactory` 解不了 TIFF 容器，走 [ArwPreviewDecoder] 取内嵌预览 JPEG。
 *
 * 任何失败都返回 null（调用方退回石墨渐变 / 占位徽标）—— 首页不因为一张缩略图报错。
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
            // 缩略图失败 = 退回渐变 / 占位，不阻断首页；CE 已在上臂重抛。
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
/** 单个项目的保存时间文案；0 = 旧存档无时间戳，不编造时间。 */
private fun recordTimeLabel(ms: Long): String? {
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
