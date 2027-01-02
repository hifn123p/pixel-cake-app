package com.hifn.pixelcake.ui.camera

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.gateway.CameraGateway
import com.hifn.pixelcake.core.camera.PhotoSelection
import com.hifn.pixelcake.ui.components.CapsuleNote
import com.hifn.pixelcake.ui.components.SectionHeader
import com.hifn.pixelcake.ui.components.ParamSwitchRow
import com.hifn.pixelcake.ui.components.amberChipColors
import com.hifn.pixelcake.ui.editor.AppIcons
import com.hifn.pixelcake.ui.editor.PathIcon
import com.hifn.pixelcake.ui.theme.AmberSoftAlpha
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.WsErr
import com.hifn.pixelcake.ui.theme.WsOk
import com.hifn.pixelcake.ui.theme.WsWarn
import com.hifn.pixelcake.ui.theme.SliderThumbShadow
import com.hifn.pixelcake.ui.theme.WorkspaceBg
import com.hifn.pixelcake.ui.theme.containerSurface
import com.hifn.pixelcake.ui.theme.rememberGlassTint
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 会话页：**监看 + 自动出片**。快门以机身为准，取景区右下角另给一枚悬浮遥控快门
 * （三脚架 / 自拍时不碰机身）；手机上不叠电量 / 卡内张数这类机身 HUD（那些读数在机身上看）。
 *
 * ```text
 * 取景画面（weight 撑满上部，三分线叠加；角上只留连接状态 / 当前预设 / 曝光，
 *           右下角是悬浮遥控快门）
 *   最近一张（出片状态条）· 本次已出片数 / 监看提示
 *   [出片设置：当前预设 · 自动出片 · AI 精修]  ← 点开 ModalBottomSheet
 *   机身照片（缩略图横排，点按选择；选片芯片随胶片条一起可滚）
 * ──────────────────────
 * [导入精修]      [批量出片 N 张]     ← 吸底，控制区滚动也不漂
 *
 * 出片设置弹层：出片预设 · 现场出片参数 · 拍完自动出片 · 组级一致性 · 会话诊断
 * ```
 *
 * 取景区占满上部剩余高度；下半控制区封顶 52% 屏高（最低 220dp），内部滚动兜底，
 * 任何屏高下都先保证「看得清构图、看得到最近一张与胶片条」，参数细节按需展开。
 */
@Composable
internal fun CameraSessionPane(
    controller: CameraController,
    gateway: CameraGateway,
    onOpenLocalFile: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val subtitle = when (controller.liveStatus) {
        is LiveStatus.Running -> "已连接 · 取景中"
        is LiveStatus.Starting -> "已连接 · 正在开启取景"
        is LiveStatus.Unavailable -> "已连接 · 本模式无取景"
        is LiveStatus.Failed -> "连接已断开"
        LiveStatus.Paused -> "已连接 · 取景已暂停"
    }
    var showOutputSettings by remember { mutableStateOf(false) }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
    ) {
        // 正常高度下照片条与出片设置入口固定可见；短屏 / 横屏时退化为可滚动控制区，
        // 不让固定内容把取景画面挤到不可用。
        val lowerMaxHeight = (maxHeight * 0.52f).coerceAtLeast(220.dp)
        Column(modifier = Modifier.fillMaxSize()) {
            CameraTopBar(
                title = gateway.label,
                subtitle = subtitle,
                onBack = { controller.onBack(onDismiss) },
                trailing = {
                    TextButton(
                        onClick = { controller.disconnect() },
                        enabled = !controller.batchRunning
                    ) {
                        Text("断开")
                    }
                }
            )
            Viewfinder(
                controller,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .heightIn(min = 160.dp)
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = lowerMaxHeight)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.page)
            ) {
                Spacer(Modifier.height(Spacing.s))
                val shot = controller.lastShot
                if (shot != null) {
                    LastShotCard(shot, exportedCount = controller.exportedHandles.size)
                } else {
                    MonitorHintRow(exportedCount = controller.exportedHandles.size)
                }
                OutputSettingsBar(controller, onOpen = { showOutputSettings = true })
                FilmStrip(controller, gateway, onOpenLocalFile)
                Spacer(Modifier.height(Spacing.s))
            }
            ActionBar(controller, onOpenLocalFile)
        }

        if (showOutputSettings) {
            OutputSettingsSheet(
                controller = controller,
                onDismiss = { showOutputSettings = false }
            )
        }
    }
}

/** 出片设置总入口：现场只露当前预设 / 自动出片 / AI 精修三态，详细参数收纳进 Sheet。 */
@Composable
private fun OutputSettingsBar(controller: CameraController, onOpen: () -> Unit) {
    val preset = controller.currentPreset()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.s)
            .clip(Radius.card)
            .containerSurface(Radius.card)
            .clickable(
                interactionSource = null,
                indication = null,
                onClick = onOpen
            )
            .semantics { contentDescription = "出片设置" }
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "出片设置",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "预设 ${preset.name} · 自动出片 ${if (controller.tetherOn) "开" else "关"} · " +
                    "AI 精修 ${if (controller.autoRetouchEnabled) "开" else "关"}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = Spacing.xs)
            )
        }
        Text(
            "调整",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.padding(start = Spacing.m)
        )
    }
}

/** 出片设置：预设、现场参数、自动出片、组级一致性与会话诊断统一收纳。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun OutputSettingsSheet(controller: CameraController, onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = WorkspaceBg,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.page)
                .padding(bottom = Spacing.xxl)
        ) {
            Text(
                "出片设置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(bottom = Spacing.s)
            )
            PresetRow(controller)
            QuickOutputParamsRow(controller)
            AutoExportRow(controller)
            BaselineRow(controller)
            Spacer(Modifier.height(Spacing.s))
            BatchLedgerCard(controller, onDismiss = onDismiss)
            DiagnosticsCard(title = "会话诊断", lines = controller.diagLines)
            Spacer(Modifier.height(Spacing.m))
        }
    }
}

/** 上次批量出片的落盘账本：进程死亡/重连后仍能看到未完项并一键重试。 */
@Composable
private fun BatchLedgerCard(controller: CameraController, onDismiss: () -> Unit) {
    val batch = controller.ledgerBatch ?: return
    val pending = batch.pendingHandles().size
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = Spacing.s)
            .clip(Radius.card)
            .containerSurface(Radius.card)
            .padding(horizontal = Spacing.l, vertical = Spacing.m)
    ) {
        Text(
            "上次批量出片",
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            "${batch.resultLine()} · 预设 ${batch.presetName}",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs)
        )
        if (pending > 0 && controller.canRetryPendingBatch) {
            TextButton(
                onClick = {
                    onDismiss()
                    controller.retryPendingBatch()
                },
                modifier = Modifier.heightIn(min = 36.dp)
            ) {
                Text("重试未完成 $pending 张")
            }
        } else if (pending > 0) {
            Text(
                "连接该机身并可操作后，可重试未完成 $pending 张。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.xs)
            )
        }
    }
}

/**
 * 取景框：沉浸式占满上部（全宽、weight 撑高，不再是页边距里的 3:2 卡片）。
 * 画面 Fit 呈现（监看构图不能裁切），三分线静态叠加辅助构图；
 * 没有真实对焦数据就不画对焦框 —— 假框只会误导判断焦点在哪。
 * 点按 = 暂停 / 继续拉帧。没有画面时在框里说明**原因和下一步**，不留一块黑。
 *
 * 角上只保留监看必需的三样：连接状态（LIVE）、当前出片预设（上排）、曝光参数（左下）；
 * 右下角是 [FloatingShutter]。电量 / 卡内张数不在手机上叠（机身上有）。
 */
@Composable
private fun Viewfinder(controller: CameraController, modifier: Modifier = Modifier) {
    val frame = controller.liveFrame
    val status = controller.liveStatus
    val remote = controller.gateway?.remoteReady == true
    val hudTint = rememberGlassTint(opaque = true)
    Box(
        modifier = modifier
            .background(Color.Black)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = remote
            ) {
                controller.liveWanted = !controller.liveWanted
            },
        contentAlignment = Alignment.Center
    ) {
        if (frame != null) {
            Image(
                bitmap = frame.asImageBitmap(),
                contentDescription = "取景画面",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )
            ThirdsGrid()
        }

        when (status) {
            is LiveStatus.Starting -> ViewfinderMessage("正在开启取景…", spinner = true)
            is LiveStatus.Running -> {
                if (frame == null) {
                    ViewfinderMessage("等待画面…", spinner = true)
                }
            }
            is LiveStatus.Unavailable -> ViewfinderMessage("取景不可用", detail = status.reason, icon = true)
            is LiveStatus.Failed -> ViewfinderMessage("取景已中断", detail = status.reason, icon = true)
            LiveStatus.Paused -> {
                if (frame == null) {
                    ViewfinderMessage("取景已暂停", detail = "点按此处开始")
                } else {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(Color.Black.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            "已暂停 · 点按继续",
                            style = MaterialTheme.typography.labelMedium,
                            color = Color.White
                        )
                    }
                }
            }
        }

        // 角上读数：只在远程扩展可用时出现（不可用时框里已经写了原因，不再叠读数）
        val showHud = remote && status !is LiveStatus.Unavailable && status !is LiveStatus.Failed
        if (showHud) {
            val liveLabel = when (val s = status) {
                is LiveStatus.Running -> "LIVE · " + "%.0f".format(s.fps) + " fps"
                is LiveStatus.Starting -> "取景启动中"
                else -> "已暂停"
            }
            CapsuleNote(
                text = liveLabel,
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(Spacing.s),
                tint = hudTint,
                // 绿点 = 画面在动；琥珀点 = 还没起来 / 已暂停
                dotColor = if (status is LiveStatus.Running) WsOk else WsWarn
            )
            controller.liveState?.exposureLabel()?.let { label ->
                CapsuleNote(
                    text = label,
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(Spacing.s),
                    tint = hudTint
                )
            }
            CapsuleNote(
                text = "出片 · " + controller.currentPreset().name,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(Spacing.s),
                tint = hudTint
            )
        }

        // 悬浮遥控快门：只看能力表（0x9207），与「取景是否可用」分开门控（能力拆分，审计01 P0-3）；
        // 连接已断就收起，留着一枚点了没反应的按钮只会误导。
        if (controller.gateway?.shutterCapable == true && status !is LiveStatus.Failed) {
            FloatingShutter(
                controller,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(Spacing.m)
            )
        }
    }
}

/**
 * 悬浮遥控快门：压在取景区右下角，不占控制区的一行。
 *
 * 快门在机身上按，也可以在这里按 —— 三脚架 / 自拍时不碰机身，没有按快门带来的抖动。
 * 只在能力表声明遥控开关量时出现（门控见 [Viewfinder]）。视觉 68dp = 外圈 3dp + 隔层 + 42dp 内芯，
 * 热区即视觉（≥48 达标）；外圈下垫一层半透明黑，亮场景里白芯也不「飘」。
 * 自绘控件必须给读屏名称。按下不缩放（`pressScale` 只用于大块可点区域，小控件上会显得抖）；
 * 触发中内芯转琥珀，结果由 [CameraController.lastShot] 接力说明。
 */
@Composable
private fun FloatingShutter(controller: CameraController, modifier: Modifier = Modifier) {
    val enabled = !controller.shutterBusy && !controller.batchRunning
    val firing = controller.shutterBusy
    val ring = if (enabled) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.45f)
    Box(
        modifier = modifier
            .size(68.dp)
            .shadow(
                elevation = 6.dp,
                shape = Radius.pill,
                clip = false,
                ambientColor = SliderThumbShadow,
                spotColor = SliderThumbShadow
            )
            .clip(Radius.pill)
            .background(Color.Black.copy(alpha = 0.30f))
            .border(3.dp, ring, Radius.pill)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
                onClick = { controller.capture() }
            )
            .semantics { contentDescription = "遥控快门" }
            .padding(10.dp),
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .clip(Radius.pill)
                .background(
                    if (firing) MaterialTheme.colorScheme.primary else Color.White
                )
        )
    }
}

/** 三分线：静态 Canvas 线，低 alpha，不抢画面。只在有画面时叠加。 */
@Composable
private fun ThirdsGrid() {
    Canvas(modifier = Modifier.fillMaxSize()) {
        val lineColor = Color.White.copy(alpha = 0.18f)
        val stroke = 1.dp.toPx()
        for (i in 1..2) {
            val x = size.width * i / 3f
            drawLine(lineColor, Offset(x, 0f), Offset(x, size.height), strokeWidth = stroke)
            val y = size.height * i / 3f
            drawLine(lineColor, Offset(0f, y), Offset(size.width, y), strokeWidth = stroke)
        }
    }
}

@Composable
private fun ViewfinderMessage(title: String, detail: String? = null, spinner: Boolean = false, icon: Boolean = false) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier.padding(Spacing.l)
    ) {
        if (spinner) {
            CircularProgressIndicator(
                modifier = Modifier.size(28.dp),
                strokeWidth = 3.dp,
                color = MaterialTheme.colorScheme.primary
            )
        } else if (icon) {
            PathIcon(def = AppIcons.Camera, tint = Color.White.copy(alpha = 0.55f), size = 36.dp)
        }
        if (spinner || icon) {
            Spacer(Modifier.height(Spacing.m))
        }
        Text(
            title,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White
        )
        if (detail != null) {
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.72f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(top = Spacing.xs)
            )
        }
    }
}

/**
 * 还没拍到第一张时的状态条：说明动线（机身 / 手机上按快门都行）+ 本次已出片数。
 * 拍到之后这一行换成 [LastShotCard]，计数收进卡片右侧。
 */
@Composable
private fun MonitorHintRow(exportedCount: Int) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.card)
            .containerSurface(Radius.card)
            .padding(horizontal = Spacing.l, vertical = Spacing.m),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "按快门拍摄",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "机身或右下角按钮都可以按，照片自动传到这里并按预设出片",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(
                exportedCount.toString(),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                "本次已出片",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 刚拍的那张：修后代理图（按住缩略图看机身原图对比）+ 参数读数 + 出片/降级状态（可展开全文）。 */
@Composable
private fun LastShotCard(shot: CameraController.LastShot, exportedCount: Int) {
    var holdingOriginal by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    var expanded by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.card)
            .containerSurface(Radius.card)
            .padding(Spacing.s)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val orig = shot.originalForCompare ?: shot.preview
            val shownBitmap = if (holdingOriginal || shot.retouched == null) orig else shot.retouched
            val label = if (shot.retouched != null) {
                if (holdingOriginal) "看原图" else "修后预览（按住看原图）"
            } else "机身原图预览"
            Box(
                modifier = Modifier
                    .size(width = 96.dp, height = 64.dp)
                    .clip(Radius.chip)
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .semantics { contentDescription = label }
                    .pointerInput(shot.retouched, orig) {
                        detectTapGestures(
                            onPress = {
                                holdingOriginal = true
                                tryAwaitRelease()
                                holdingOriginal = false
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                if (shownBitmap != null) {
                    Image(
                        bitmap = shownBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize()
                    )
                } else if (shot.ok == null) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                } else {
                    PathIcon(def = AppIcons.Camera, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = Spacing.m, vertical = Spacing.xs)
            ) {
                Text(
                    shot.title,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    shot.status,
                    style = MaterialTheme.typography.labelSmall,
                    color = when (shot.ok) {
                        true -> WsOk
                        false -> WsErr
                        null -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    maxLines = if (expanded) 8 else 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = Spacing.xs)
                )
                if (shot.retouched != null) {
                    Text(
                        if (holdingOriginal) "正在看：机身原图" else "正在看：修后代理图（按住对比）",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        modifier = Modifier.padding(top = Spacing.xs)
                    )
                }
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    exportedCount.toString(),
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    "本次已出片",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (shot.paramSummary.isNotEmpty()) {
            Text(
                shot.paramSummary,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = if (expanded) 6 else 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(top = Spacing.xs)
            )
        }
        if (shot.status.length > 42 || shot.paramSummary.length > 45) {
            TextButton(
                onClick = { expanded = !expanded },
                modifier = Modifier.heightIn(min = 36.dp)
            ) {
                Text(if (expanded) "收起详情" else "展开参数与降级原因")
            }
        }
    }
}

/** 机身照片：缩略图横排，新 → 旧。点按选择；角标区分 RAW / 已出片 / 星标。 */
@Composable
private fun FilmStrip(controller: CameraController, gateway: CameraGateway, onOpen: (File) -> Unit) {
    val photos = controller.photos
    val allSelected = photos.isNotEmpty() && controller.selectedHandles.size == photos.size
    SectionHeader(
        title = "机身照片",
        subtitle = when {
            controller.photosLoading -> "正在读取…"
            photos.isEmpty() -> "卡上没有读到照片"
            else -> photos.size.toString() + " 张 · 点按选择"
        },
        trailing = {
            TextButton(
                onClick = { controller.selectAllOrNone() },
                enabled = photos.isNotEmpty() && !controller.batchRunning
            ) {
                Text(if (allSelected) "全不选" else "全选")
            }
        }
    )
    // 一键挑片：拍完先给几张点星，再「选星标」批量出片；自动出片关过一阵、或个别失败之后，
    // 「选未出片」把剩下的一次选上补出。手感与「全选」一致：正好已选中时再点一次是取消。
    val handles = photos.map { it.handle }
    val starredTarget = PhotoSelection.pick(handles, controller.starredHandles, inMarked = true)
    val unexportedTarget = PhotoSelection.pick(handles, controller.exportedHandles, inMarked = false)
    if (photos.isNotEmpty()) {
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Spacing.s)
        ) {
            PickChip(
                label = "选星标" + if (starredTarget.isEmpty()) "" else " · ${starredTarget.size}",
                selected = controller.selectedHandles.isNotEmpty() && controller.selectedHandles == starredTarget,
                enabled = starredTarget.isNotEmpty() && !controller.batchRunning,
                onClick = { controller.selectStarredOrNone() }
            )
            PickChip(
                label = "选未出片" + if (unexportedTarget.isEmpty()) "" else " · ${unexportedTarget.size}",
                selected = controller.selectedHandles.isNotEmpty() && controller.selectedHandles == unexportedTarget,
                enabled = unexportedTarget.isNotEmpty() && !controller.batchRunning,
                onClick = { controller.selectUnexportedOrNone() }
            )
        }
    }
    val listState = rememberLazyListState()
    // 新片插在最前时把视口拉回去：LazyRow 按 key 锚定「原来排第一的那张」，
    // 不拉的话新片会落在视口左侧外面 —— 拍完反而看不到自己刚拍的（走查截图实证）。
    val newest = photos.firstOrNull()?.handle
    LaunchedEffect(newest) {
        if (newest != null &&
            (listState.firstVisibleItemIndex > 0 || listState.firstVisibleItemScrollOffset > 0)
        ) {
            listState.animateScrollToItem(0)
        }
    }
    LazyRow(
        state = listState,
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s),
        contentPadding = PaddingValues(vertical = Spacing.xs)
    ) {
        items(photos, key = { it.handle }) { photo ->
            ThumbItem(controller, gateway, photo, onOpen)
        }
    }
}

/** 挑片芯片（选星标 / 选未出片）：与预设行同一套琥珀配色与尺寸。 */
@Composable
private fun PickChip(label: String, selected: Boolean, enabled: Boolean, onClick: () -> Unit) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        enabled = enabled,
        shape = Radius.chip,
        modifier = Modifier.height(36.dp),
        label = {
            Text(
                label,
                style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp)
            )
        },
        colors = amberChipColors()
    )
}

@Composable
private fun ThumbItem(
    controller: CameraController,
    gateway: CameraGateway,
    photo: CameraPhoto,
    onOpen: (File) -> Unit
) {
    val handle = photo.handle
    // 重试代次进 key：点占位「重试」后 effect 重跑、重新拉这张缩略图
    val retryEpoch = controller.thumbRetryEpoch[handle] ?: 0
    LaunchedEffect(gateway, handle, retryEpoch) { controller.ensureThumb(gateway, handle) }
    val retouched = controller.retouchedThumbs[handle]
    val bitmap = retouched ?: controller.thumbs[handle]
    val thumbFailed = bitmap == null && handle in controller.thumbFailed
    val selected = handle in controller.selectedHandles
    val starred = handle in controller.starredHandles
    val exported = handle in controller.exportedHandles

    Box(
        modifier = Modifier
            .size(width = THUMB_W, height = THUMB_H)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.White.copy(alpha = 0.12f)
                },
                shape = Radius.chip
            )
            .clip(Radius.chip)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = !controller.batchRunning
            ) {
                controller.toggleSelect(handle)
            }
            .semantics {
                contentDescription = "照片 " + photo.filename +
                    if (thumbFailed) "，缩略图加载失败" else ""
            },
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else if (thumbFailed) {
            // 失败占位：文件名 + 点按重试，不无限转圈。整格点按仍是选择，
            // 重试是内层可点区（与星标/精修角标同一嵌套口径，内层优先）。
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = Spacing.s)
            ) {
                Text(
                    text = photo.filename,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center
                )
                Text(
                    // 108dp 格宽装不下更长的句子；文件名在上一行，这里只给动作
                    text = "失败 · 点按重试",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(Radius.pill)
                        .clickable(
                            interactionSource = null,
                            indication = null,
                            enabled = !controller.batchRunning
                        ) {
                            controller.retryThumb(handle)
                        }
                        .semantics {
                            contentDescription = "重试加载缩略图 " + photo.filename
                        }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                )
            }
        } else {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }

        if (photo.isRaw) {
            ThumbBadge(text = "RAW", modifier = Modifier.align(Alignment.BottomStart).padding(4.dp))
        }
        if (retouched != null && !exported) {
            ThumbBadge(
                text = "精修预览",
                accent = true,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
            )
        }
        if (exported) {
            ThumbBadge(
                text = "已出片",
                accent = true,
                modifier = Modifier.align(Alignment.TopStart).padding(4.dp)
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .size(40.dp)
                .clip(Radius.pill)
                .clickable(
                    interactionSource = null,
                    indication = null,
                    enabled = !controller.batchRunning
                ) {
                    controller.toggleStar(handle)
                }
                .semantics {
                    contentDescription = (if (starred) "取消星标 " else "星标 ") + photo.filename
                },
            contentAlignment = Alignment.Center
        ) {
            StarMark(
                filled = starred,
                tint = if (starred) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.White.copy(alpha = 0.85f)
                }
            )
        }
        Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .clip(Radius.pill)
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(
                    interactionSource = null,
                    indication = null,
                    enabled = !controller.busy && !controller.batchRunning
                ) {
                    controller.importToEditor(photo, onOpen)
                }
                .semantics { contentDescription = "导入精修 " + photo.filename }
                .heightIn(min = 30.dp)
                .padding(horizontal = 10.dp, vertical = 5.dp),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = "精修",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White
            )
        }
    }
}

/** 星标：Canvas 五角星（实心 = 已星标，描边 = 未星标），不用 ★/☆ 文字字形。 */
@Composable
private fun StarMark(filled: Boolean, tint: Color) {
    Canvas(modifier = Modifier.size(18.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val outer = size.minDimension / 2f
        val inner = outer * 0.45f
        val path = Path()
        for (i in 0 until 10) {
            val radius = if (i % 2 == 0) outer else inner
            // 从正上方起笔，每步转 36°
            val angle = -PI / 2.0 + i * PI / 5.0
            val x = cx + (radius * cos(angle)).toFloat()
            val y = cy + (radius * sin(angle)).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
        if (filled) {
            drawPath(path, tint)
        } else {
            drawPath(path, tint, style = Stroke(width = 1.5.dp.toPx()))
        }
    }
}

@Composable
private fun ThumbBadge(text: String, modifier: Modifier = Modifier, accent: Boolean = false) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelSmall,
        color = if (accent) MaterialTheme.colorScheme.primary else Color.White,
        modifier = modifier
            .clip(Radius.pill)
            .background(
                if (accent) {
                    // 选中 / 强调态软底统一 0.14，与 chip / 设备行同口径
                    MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha)
                } else {
                    Color.Black.copy(alpha = 0.55f)
                }
            )
            .padding(horizontal = 5.dp, vertical = 1.dp)
    )
}

/** 出片预设：单行横滚（套数多，换行会把整页撑长）。与设置页的「默认修图参数」是同一个键。 */
@Composable
private fun PresetRow(controller: CameraController) {
    SectionHeader(title = "出片预设", subtitle = "拍完自动套用，也用于批量出片")
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s)
    ) {
        for (p in controller.allPresets) {
            FilterChip(
                selected = p.id == controller.presetId,
                onClick = { controller.setPreset(p.id) },
                shape = Radius.chip,
                modifier = Modifier.height(36.dp),
                label = {
                    Text(
                        p.name,
                        style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp)
                    )
                },
                colors = amberChipColors()
            )
        }
    }
}

/**
 * 基准张 / 组级同步（批次 G）：同组照片向基准锚对齐曝光/色温/肤色。
 * 范围 = 本次联机会话（断开/换预设重置自动锚）；手动批量与系留共用同一锚。
 * 参数基准在编辑器「AI精修」页设（当前调法快照），这里选基准张与同步开关。
 */
@Composable
private fun BaselineRow(controller: CameraController) {
    SectionHeader(title = "组级一致性", subtitle = controller.anchorLabel)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(Spacing.s)
    ) {
        TextButton(
            modifier = Modifier.heightIn(min = 44.dp),
            onClick = { controller.designateBaselineFromSelected() },
            enabled = !controller.batchRunning
        ) { Text("选中设为基准张") }
        TextButton(
            modifier = Modifier.heightIn(min = 44.dp),
            onClick = { controller.setBaselineSync(!controller.baselineSyncOn) },
            enabled = !controller.batchRunning
        ) { Text(if (controller.baselineSyncOn) "同步到同组：开" else "同步到同组：关") }
        TextButton(
            modifier = Modifier.heightIn(min = 44.dp),
            onClick = { controller.clearBaseline() },
            enabled = !controller.batchRunning
        ) { Text("清除基准") }
    }
    Text(
        "首张成功精修自动成锚，后续向锚对齐（漂移死区+上限钳制）；" +
            "基准张在处理到它时成为锚，之前的照片不回溯。同步开时以编辑器设的基准参数为基底。",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
}

/**
 * 「拍完自动出片」开关行：整行可拨，读屏合并成一条。开关配色走琥珀软底语言。
 * 副标题是动态真实口径（[autoExportSubtitleText]）：当前预设名 / AI精修开否 /
 * 导出到相册还是仅下载缓存，并注明开关只管本次连接——设置里关了自动导出时
 * 不再假装「导出到相册」。
 */
/** 现场出片快捷参数（R3）：不退出相机、不断开 USB，直接改 AppSettings 同一键。 */
@Composable
private fun QuickOutputParamsRow(controller: CameraController) {
    SectionHeader(title = "现场出片参数", subtitle = "直接生效，无需去设置页")
    ParamSwitchRow(
        title = "自动出片 AI 精修",
        subtitle = if (controller.quickAutoRetouch) "开：保守磨皮/美白/曝光修正" else "关：只套预设调色与追色",
        checked = controller.quickAutoRetouch,
        onCheckedChange = { controller.quickAutoRetouch = it }
    )
    ParamSwitchRow(
        title = "白平衡氛围档",
        subtitle = if (controller.quickWbAmbience) "保留暖光氛围" else "标准白平衡",
        checked = controller.quickWbAmbience,
        onCheckedChange = { controller.quickWbAmbience = it }
    )
    ParamSwitchRow(
        title = "预设强度自适应",
        subtitle = if (controller.quickPresetAdaptive) "按场景自动缩放预设强度" else "固定预设原始强度",
        checked = controller.quickPresetAdaptive,
        onCheckedChange = { controller.quickPresetAdaptive = it }
    )
}

@Composable
private fun AutoExportRow(controller: CameraController) {
    val preset = controller.currentPreset()
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = Spacing.controlHeight)
            .toggleable(
                value = controller.tetherOn,
                role = Role.Switch,
                // 显式传 indication = null：默认涟漪会在这个整行上画出一块方形灰底
                interactionSource = null,
                indication = null,
                onValueChange = { controller.tetherOn = it }
            ),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "拍完自动出片",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                autoExportSubtitleText(
                    tetherOn = controller.tetherOn,
                    presetName = preset.name,
                    // id="none" 时分析层按场景自动选预设族，不说套「原图」
                    presetIsAutoScene = preset.id == "none",
                    autoRetouch = controller.autoRetouchEnabled,
                    autoExport = controller.tetherAutoExportEnabled
                ),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = controller.tetherOn,
            onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = MaterialTheme.colorScheme.primary,
                checkedTrackColor = MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha),
                checkedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f),
                uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                uncheckedTrackColor = Color.Transparent,
                uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant
            )
        )
    }
}

/**
 * 吸底操作条：[导入精修]（选中恰好 1 张时可用）+ [批量出片 N 张]。
 * 批量进行中换成「进度 + 取消」—— 取消只在**文件边界**生效，按钮文案如实说明。
 * 批量收场后按钮上方常驻一行结果（成功移出选中、失败保留选中），下一次操作消失。
 *
 * 现在是布局里的正常一员（不再浮在滚动内容之上）：控制区自己滚，
 * 操作条恒在底边，按钮底下不会透出滚动文字，也不用给滚动区留垫高。
 * 按钮走全 App 软底胶囊语言（见 CameraConnectPane 的 SoftCapsuleButton）。
 */
@Composable
private fun ActionBar(controller: CameraController, onOpen: (File) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(WorkspaceBg)
            .navigationBarsPadding()
            .padding(horizontal = Spacing.page, vertical = Spacing.m)
    ) {
        if (controller.batchRunning) {
            if (controller.batchProgressPct >= 0) {
                LinearProgressIndicator(
                    progress = { (controller.batchProgressPct / 100f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().padding(bottom = Spacing.s)
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = Spacing.s),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = controller.progressText ?: "批量出片中…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = { controller.cancelBatch(); controller.cancelAutoOutput() },
                    modifier = Modifier.heightIn(min = 44.dp)
                ) {
                    Text("取消（当前张处理完即停）")
                }
            }
        } else {
            controller.progressText?.let { hint ->
                Text(
                    text = hint,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = Spacing.s)
                )
            }
            // 批量结果常驻一行（成功已移出选中、失败保留选中）：不走 2.8s
            // 淡出的 NoticeToast，留着对照选中状态，下一次操作由 controller 清掉。
            controller.batchResultText?.let { result ->
                Text(
                    text = result,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = if (controller.batchResultWarn) {
                        WsWarn
                    } else {
                        WsOk
                    },
                    modifier = Modifier
                        .padding(bottom = Spacing.s)
                        .semantics { liveRegion = LiveRegionMode.Polite }
                )
            }
        }

        val single = controller.selectedPhotos.singleOrNull()
        val count = controller.selectedHandles.size
        val idle = !controller.busy && !controller.batchRunning
        Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
            OutlineCapsuleButton(
                text = if (single != null) "导入精修" else "导入精修（选 1 张）",
                onClick = { single?.let { controller.importToEditor(it, onOpen) } },
                enabled = single != null && idle,
                modifier = Modifier.weight(1f)
            )
            SoftCapsuleButton(
                text = if (count > 0) "批量出片 $count 张" else "批量出片",
                onClick = { controller.exportSelected() },
                enabled = count > 0 && idle,
                modifier = Modifier.weight(1f)
            )
        }
    }
}

/** 缩略图尺寸：3:2，一屏能看到 3 张半（半张是「还能横滑」的提示）。 */
private val THUMB_W = 108.dp
private val THUMB_H = 72.dp
