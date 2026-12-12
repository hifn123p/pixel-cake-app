package com.hifn.pixelcake.ui.camera

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hifn.pixelcake.camera.CameraPhoto
import com.hifn.pixelcake.camera.gateway.CameraGateway
import com.hifn.pixelcake.ui.components.CapsuleNote
import com.hifn.pixelcake.ui.components.SectionHeader
import com.hifn.pixelcake.ui.components.amberChipColors
import com.hifn.pixelcake.ui.editor.AppIcons
import com.hifn.pixelcake.ui.editor.PathIcon
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.WsErr
import com.hifn.pixelcake.ui.theme.WsOk
import com.hifn.pixelcake.ui.theme.WsWarn
import com.hifn.pixelcake.ui.theme.WorkspaceBg
import com.hifn.pixelcake.ui.theme.containerSurface
import com.hifn.pixelcake.ui.theme.rememberGlassTint
import java.io.File

/**
 * 会话页：已连上相机之后的全部操作，自上而下就是一条动线 ——
 *
 * ```text
 * 取景画面（读数叠在四角）
 *   遥控快门
 *   刚拍的那张（预览 + 出片进度）
 *   机身照片（缩略图横排，点按选择）
 *   出片预设 · 拍完自动出片
 * ──────────────────────
 * [导入精修]      [批量出片 N 张]     ← 吸底，内容再长也不漂
 * ```
 *
 * 旧版把这些摊成一个纵向表单（「1. 检测」「2. 握手」「3. 批量」三个按钮 + 文字列表），
 * 没有画面、没有缩略图，连上之后用户其实**看不到任何一张照片**。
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

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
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
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = Spacing.page)
            ) {
                Viewfinder(controller)
                Spacer(Modifier.height(Spacing.m))
                ShutterRow(controller)
                controller.lastShot?.let { shot ->
                    Spacer(Modifier.height(Spacing.m))
                    LastShotCard(shot)
                }
                Spacer(Modifier.height(Spacing.s))
                FilmStrip(controller, gateway, onOpenLocalFile)
                Spacer(Modifier.height(Spacing.s))
                PresetRow(controller)
                AutoExportRow(controller)
                Spacer(Modifier.height(Spacing.m))
                DiagnosticsCard(title = "会话诊断", lines = controller.diagLines)
                // 吸底操作条盖在滚动内容之上：末尾留出它的高度（渐变 16 + 进度行 + 按钮 48 +
                // 内边距 24，含系统导航条），滚到底不被遮。
                // 顺序不能反：`navigationBarsPadding` 在外，高度才会在 128dp 之上再加导航条高度。
                Spacer(
                    Modifier
                        .navigationBarsPadding()
                        .height(128.dp)
                )
            }
        }
        ActionBar(controller, onOpenLocalFile)
    }
}

/**
 * 取景框：3:2 画面 + 四角读数。点按 = 暂停 / 继续拉帧。
 * 没有画面时（启动中 / 不可用 / 已断开）在框里说明**原因和下一步**，不留一块黑。
 */
@Composable
private fun Viewfinder(controller: CameraController) {
    val frame = controller.liveFrame
    val status = controller.liveStatus
    val remote = controller.gateway?.remoteReady == true
    val hudTint = rememberGlassTint(opaque = true)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .aspectRatio(3f / 2f)
            .clip(Radius.chip)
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

        // 四角读数：只在远程扩展可用时出现（不可用时框里已经写了原因，不再叠读数）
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
            controller.liveState?.batteryPercent?.let { percent ->
                CapsuleNote(
                    text = "电量 $percent%",
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(Spacing.s),
                    tint = hudTint
                )
            }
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
                    .align(Alignment.BottomEnd)
                    .padding(Spacing.s),
                tint = hudTint
            )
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

/** 快门行：左「遥控快门」说明 · 中 76dp 快门 · 右本次出片数。 */
@Composable
private fun ShutterRow(controller: CameraController) {
    val canShoot = !controller.shutterBusy && !controller.batchRunning
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                "遥控快门",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                if (controller.gateway?.remoteReady == true) "机身快门同样生效" else "需要机身开启 PC Remote",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        ShutterButton(
            enabled = canShoot,
            firing = controller.shutterBusy,
            onClick = { controller.capture() }
        )
        Column(
            modifier = Modifier.weight(1f),
            horizontalAlignment = Alignment.End
        ) {
            Text(
                controller.exportedHandles.size.toString(),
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

/**
 * 快门钮：外环（可用时琥珀）+ 内芯实心。视觉 76dp，自绘控件必须给读屏名称。
 * 按下不缩放（`pressScale` 只用于大块可点区域，小控件上会显得抖）。
 */
@Composable
private fun ShutterButton(enabled: Boolean, firing: Boolean, onClick: () -> Unit) {
    val ring = if (enabled) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    Box(
        modifier = Modifier
            .size(76.dp)
            .clip(Radius.pill)
            .border(3.dp, ring, Radius.pill)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .semantics { contentDescription = "遥控快门" },
        contentAlignment = Alignment.Center
    ) {
        Box(
            modifier = Modifier
                .size(58.dp)
                .clip(Radius.pill)
                .background(
                    if (firing) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
                )
        )
    }
}

/** 刚拍的那张：预览 + 出片进度。拍完 1 秒内就能在手机上看到构图。 */
@Composable
private fun LastShotCard(shot: CameraController.LastShot) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.card)
            .containerSurface(Radius.card)
            .padding(Spacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(width = 96.dp, height = 64.dp)
                .clip(Radius.chip)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            val preview = shot.preview
            if (preview != null) {
                Image(
                    bitmap = preview.asImageBitmap(),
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
                maxLines = 1
            )
            Text(
                shot.status,
                style = MaterialTheme.typography.labelSmall,
                color = when (shot.ok) {
                    true -> WsOk
                    false -> WsErr
                    null -> MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.padding(top = Spacing.xs)
            )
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

@Composable
private fun ThumbItem(
    controller: CameraController,
    gateway: CameraGateway,
    photo: CameraPhoto,
    onOpen: (File) -> Unit
) {
    val handle = photo.handle
    LaunchedEffect(gateway, handle) { controller.ensureThumb(gateway, handle) }
    val bitmap = controller.thumbs[handle]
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
            .semantics { contentDescription = "照片 " + photo.filename },
        contentAlignment = Alignment.Center
    ) {
        if (bitmap != null) {
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize()
            )
        } else {
            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
        }

        if (photo.isRaw) {
            ThumbBadge(text = "RAW", modifier = Modifier.align(Alignment.BottomStart).padding(4.dp))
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
                .size(32.dp)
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
            Text(
                text = if (starred) "★" else "☆",
                style = MaterialTheme.typography.labelMedium,
                color = if (starred) {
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
                .padding(horizontal = 8.dp, vertical = 4.dp),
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
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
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
                onClick = { controller.presetId = p.id },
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

/** 「拍完自动出片」开关行：整行可拨，读屏合并成一条。 */
@Composable
private fun AutoExportRow(controller: CameraController) {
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
                if (controller.tetherOn) {
                    "机身快门或遥控快门拍到的照片，自动套上面的预设导出到相册"
                } else {
                    "关闭后只拍不导出，可以在上面的相册里手动选择出片"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(checked = controller.tetherOn, onCheckedChange = null)
    }
}

/**
 * 吸底操作条：[导入精修]（选中恰好 1 张时可用）+ [批量出片 N 张]。
 * 批量进行中换成「进度 + 取消」—— 取消只在**文件边界**生效，按钮文案如实说明。
 *
 * 两层底色：按钮坐在**实心底**上，上沿只留一小段渐变让滚动内容淡入。
 * 早先整条铺渐变（透明 → 0.94），操作条本身很矮，透明的上半段正好压在按钮下面 ——
 * 下面的预设芯片、开关文字从按钮四周透出来（走查截图实证）。
 */
@Composable
private fun BoxScope.ActionBar(controller: CameraController, onOpen: (File) -> Unit) {
    Column(
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(Spacing.l)
                .background(
                    Brush.verticalGradient(
                        0f to WorkspaceBg.copy(alpha = 0f),
                        1f to WorkspaceBg
                    )
                )
        )
        Column(
            modifier = Modifier
                .background(WorkspaceBg)
                .navigationBarsPadding()
                .padding(horizontal = Spacing.page, vertical = Spacing.m)
        ) {
            if (controller.batchRunning) {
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
                    TextButton(onClick = { controller.cancelBatch() }) {
                        Text("取消（当前照片处理完即停）")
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
            }

            val single = controller.selectedPhotos.singleOrNull()
            val count = controller.selectedHandles.size
            val idle = !controller.busy && !controller.batchRunning
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.m)) {
                OutlinedButton(
                    onClick = { single?.let { controller.importToEditor(it, onOpen) } },
                    enabled = single != null && idle,
                    modifier = Modifier
                        .weight(1f)
                        .height(Spacing.controlHeight)
                ) {
                    Text(if (single != null) "导入精修" else "导入精修（选 1 张）")
                }
                Button(
                    onClick = { controller.exportSelected() },
                    enabled = count > 0 && idle,
                    modifier = Modifier
                        .weight(1f)
                        .height(Spacing.controlHeight)
                ) {
                    Text(if (count > 0) "批量出片 $count 张" else "批量出片")
                }
            }
        }
    }
}

/** 缩略图尺寸：3:2，一屏能看到 3 张半（半张是「还能横滑」的提示）。 */
private val THUMB_W = 108.dp
private val THUMB_H = 72.dp
