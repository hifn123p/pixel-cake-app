package com.hifn.pixelcake.ui.camera

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hifn.pixelcake.camera.CameraProbe
import com.hifn.pixelcake.camera.UsbDeviceSummary
import com.hifn.pixelcake.ui.editor.AppIcons
import com.hifn.pixelcake.ui.editor.PathIcon
import com.hifn.pixelcake.ui.theme.AmberSoftAlpha
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.WsErr
import com.hifn.pixelcake.ui.theme.containerSurface

/**
 * 连接页：没插相机 → 引导排查；检测到设备 → 一键连接；连接中 → 逐步日志。
 *
 * 这一页的首要职责不是好看，而是**让「连不上」这件事自己开口**：
 * 卡在哪一步、系统看到了什么、下一步该做什么，全写在屏幕上（也同步进 CAMERA 日志）。
 * 旧版把这三样拆成「1. 检测」「2. 握手」两个按钮加一段提示文字，出了问题只有一行灰字。
 */
@Composable
internal fun CameraConnectPane(
    controller: CameraController,
    onDismiss: () -> Unit,
    showDemo: Boolean
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = Spacing.page)
            .padding(bottom = Spacing.xxl)
    ) {
        CameraTopBar(title = "相机直连", onBack = { controller.onBack(onDismiss) })
        Spacer(Modifier.height(Spacing.m))

        if (controller.connecting) {
            ConnectingCard(controller.steps)
        } else {
            controller.connectError?.let { reason ->
                ConnectErrorCard(reason) { controller.selectedDevice?.let { controller.connect(it) } }
                Spacer(Modifier.height(Spacing.m))
            }
            when {
                !controller.scanned -> Text(
                    "正在检测 USB 设备…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                // 「重新检测」也想直接连：已授权的 Sony 机身在场就自动连接，没授权才留给用户点
                controller.devices.isEmpty() -> NoDeviceCard(onRescan = { controller.scan(autoConnect = true) })

                else -> {
                    for (d in controller.devices) {
                        DeviceRow(
                            summary = d,
                            selected = d.deviceName == controller.selectedDevice,
                            onSelect = { controller.selectedDevice = d.deviceName }
                        )
                    }
                    Spacer(Modifier.height(Spacing.s))
                    SoftCapsuleButton(
                        text = "连接相机",
                        onClick = { controller.selectedDevice?.let { controller.connect(it) } },
                        enabled = controller.selectedDevice != null,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(Spacing.m))
                    ModeHintCard()
                }
            }
        }

        Spacer(Modifier.height(Spacing.l))
        DiagnosticsCard(title = "连接诊断", lines = controller.steps + controller.diagLines)

        if (showDemo) {
            Spacer(Modifier.height(Spacing.m))
            OutlineCapsuleButton(
                text = "演示模式（不接相机，预览界面）",
                onClick = { controller.connectDemo() },
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

/** 连接中：转圈 + 实时步骤（哪一步卡住当场可见，不用等超时）。 */
@Composable
private fun ConnectingCard(steps: List<String>) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.card)
            .containerSurface(Radius.card)
            .padding(Spacing.l)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            Text(
                "正在连接相机…",
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = Spacing.m)
            )
        }
        Text(
            "首次连接会弹出 USB 授权，请点「允许」",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs)
        )
        for ((index, step) in steps.withIndex()) {
            Text(
                "${index + 1}. $step",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = Spacing.xs)
            )
        }
    }
}

/** 连接失败：原因 + 一步可做的重试。原因文案来自会话层，已经是「给用户看的下一步」。 */
@Composable
private fun ConnectErrorCard(reason: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.card)
            .background(WsErr.copy(alpha = 0.10f))
            .border(1.dp, WsErr.copy(alpha = 0.35f), Radius.card)
            .padding(Spacing.l)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            AlertMark()
            Text(
                "连接失败",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = WsErr,
                modifier = Modifier.padding(start = Spacing.s)
            )
        }
        Text(
            reason,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.padding(top = Spacing.s)
        )
        SoftCapsuleButton(
            text = "重新连接",
            onClick = onRetry,
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = Spacing.m)
        )
    }
}

/** 一行设备：厂商 / 型号 + VID:PID + USB 模式提示。 */
@Composable
private fun DeviceRow(summary: UsbDeviceSummary, selected: Boolean, onSelect: () -> Unit) {
    val name = "${summary.manufacturer ?: "?"} ${summary.product ?: "USB 设备"}"
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = Spacing.xs)
            .clip(Radius.chip)
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha) else Color.Transparent
            )
            .clickable(
                interactionSource = null,
                indication = null,
                onClick = onSelect
            )
            .padding(horizontal = Spacing.m, vertical = Spacing.s)
            .semantics { contentDescription = "相机设备 $name" },
        verticalAlignment = Alignment.CenterVertically
    ) {
        PathIcon(
            def = AppIcons.Camera,
            tint = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            }
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = Spacing.m)
        ) {
            Text(name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                "${CameraProbe.hex(summary.vendorId)}:${CameraProbe.hex(summary.productId)} · " +
                    CameraProbe.modeHint(summary),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (selected) {
            Text(
                "已选",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
    }
}

/** 检测到设备、但 USB 模式可能不支持取景时的一句提示。 */
@Composable
private fun ModeHintCard() {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.chip)
            .containerSurface(Radius.chip)
            .padding(horizontal = Spacing.m, vertical = Spacing.s),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            "要实时取景和遥控快门，机身的「USB 连接」需设为「PC Remote」；" +
                "MTP 模式下只能浏览照片与出片。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 没检测到相机：三步排查，按「最常见 → 次常见」排序（§29 真机诊断的结论）。 */
@Composable
private fun NoDeviceCard(onRescan: () -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.card)
            .containerSurface(Radius.card)
            .padding(Spacing.l)
    ) {
        PathIcon(
            def = AppIcons.Camera,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            size = 40.dp
        )
        Text(
            "未检测到相机",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = Spacing.s)
        )
        Text(
            "按顺序检查这三处，每处都排掉后再点「重新检测」。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = Spacing.xs)
        )
        Spacer(Modifier.height(Spacing.m))
        StepRow(
            "1",
            "机身「USB 连接」设为「PC Remote」",
            "实时取景和遥控快门需要它；只想传照片可以设为 MTP"
        )
        StepRow(
            "2",
            "用数据线连接，并打开 OTG",
            "一加 / ColorOS：设置里打开「OTG 连接」（闲置约 10 分钟会自动关）"
        )
        StepRow(
            "3",
            "解锁手机，允许 USB 授权",
            "弹出授权框时点「允许」；若被文件管理占用，先退出它的 USB 设备页"
        )
        Spacer(Modifier.height(Spacing.m))
        SoftCapsuleButton(
            text = "重新检测",
            onClick = onRescan,
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun StepRow(number: String, title: String, detail: String) {
    Row(modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs)) {
        Box(
            modifier = Modifier
                .size(24.dp)
                .clip(Radius.pill)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                number,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = Spacing.m)
        ) {
            Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurface)
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * 诊断卡：默认折叠成一行，展开看关键事件（连接步骤 / 轮询 / 出片）。
 * 真机排障时它和 CAMERA 日志是同一批信息的两个出口。
 */
@Composable
internal fun DiagnosticsCard(title: String, lines: List<String>) {
    var expanded by remember { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(Radius.card)
            .containerSurface(Radius.card)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = Spacing.controlHeight)
                .clickable(interactionSource = null, indication = null) { expanded = !expanded }
                .padding(horizontal = Spacing.l, vertical = Spacing.s),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                title,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                if (expanded) "收起" else "展开 ${lines.size} 行",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        if (expanded) {
            if (lines.isEmpty()) {
                Text(
                    "暂无记录",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.l, vertical = Spacing.s)
                )
            }
            for (line in lines.takeLast(40)) {
                Text(
                    line,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = Spacing.l, vertical = 2.dp)
                )
            }
            Spacer(Modifier.height(Spacing.s))
        }
    }
}

/**
 * 主操作胶囊：与编辑页导出钮同一套软底语言 —— primary 14% 软底 + primary 文字
 * + 45% 描边 + [Radius.pill]。就地用 [ButtonDefaults] 模拟，不引新组件；
 * 会话页吸底操作条也用它（同包 internal）。
 */
@Composable
internal fun SoftCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = Radius.pill,
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary.copy(alpha = AmberSoftAlpha),
            contentColor = MaterialTheme.colorScheme.primary,
            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.08f),
            disabledContentColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.4f)
        ),
        border = BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 0.45f else 0.2f)
        ),
        modifier = modifier.height(Spacing.controlHeight)
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** 次操作胶囊：描边 + 正文色，形状与 [SoftCapsuleButton] 一致。 */
@Composable
internal fun OutlineCapsuleButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = Radius.pill,
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = MaterialTheme.colorScheme.onSurface,
            disabledContentColor = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.4f)
        ),
        border = BorderStroke(
            1.dp,
            if (enabled) {
                MaterialTheme.colorScheme.outlineVariant
            } else {
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
            }
        ),
        modifier = modifier.height(Spacing.controlHeight)
    ) {
        Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold)
    }
}

/** 连接失败标记：Canvas 圆圈 + 感叹号，不用 "!" 文字字形。 */
@Composable
private fun AlertMark() {
    Canvas(modifier = Modifier.size(16.dp)) {
        val stroke = 1.5.dp.toPx()
        drawCircle(
            color = WsErr,
            radius = size.minDimension / 2f - stroke / 2f,
            style = Stroke(width = stroke)
        )
        drawLine(
            color = WsErr,
            start = Offset(size.width / 2f, size.height * 0.28f),
            end = Offset(size.width / 2f, size.height * 0.62f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = WsErr,
            radius = stroke * 0.75f,
            center = Offset(size.width / 2f, size.height * 0.76f)
        )
    }
}
