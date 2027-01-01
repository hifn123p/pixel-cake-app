package com.hifn.pixelcake.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.BottomSheetDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hifn.pixelcake.ui.components.GlassCard
import com.hifn.pixelcake.ui.components.SectionHeader
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing

/**
 * 关于（`docs/UI_DESIGN.md` §3.2）。
 *
 * **刻意做成 Sheet 而不是独立页面**：内容量不足以占满一屏，独立成页只会多一跳。
 * 但它**必须有** —— `NOTICE` 里列了 LibRaw 等弱 copyleft 组件的静态链接义务，
 * 以及两个 MediaPipe 模型的 Apache-2.0 署名要求，法律上需要一个用户可达的展示位。
 *
 * 版本号走 [appVersionLabel]（内部用 `PackageManager` 读取），**不用 `BuildConfig`** ——
 * AGP 8 起 `buildConfig` 默认关闭，本项目并未开启，引用它编译不过。
 * 抽成共享函数是为了让设置页与这里显示**同一个口径**的版本号。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AboutSheet(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val version = remember(context) { appVersionLabel(context) }
    // R2：完整第三方声明随 APK 打包在 assets/NOTICE（及 LibRaw 的 CDDL-1.0 全文 LICENSE.CDDL），
    // 用户不联网也能在设备上直接阅读全文（此前只指向「仓库根目录 NOTICE」，用户根本看不到）。
    var showFullNotice by remember { mutableStateOf(false) }
    val fullNoticeText by remember(context, showFullNotice) {
        mutableStateOf(
            if (!showFullNotice) "" else runCatching {
                val notice = context.assets.open("NOTICE").bufferedReader().use { it.readText() }
                val cddl = runCatching {
                    "\n\n—— LibRaw CDDL-1.0 许可证全文（assets/LICENSE.CDDL） ——\n\n" +
                        context.assets.open("LICENSE.CDDL").bufferedReader().use { it.readText() }
                }.getOrDefault("")
                notice + cddl
            }.getOrDefault("读取声明文件失败，可在仓库根目录 NOTICE 查看。")
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = Radius.sheet,
        containerColor = MaterialTheme.colorScheme.surface,
        dragHandle = { BottomSheetDefaults.DragHandle() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = Spacing.page)
                .padding(bottom = Spacing.xxl),
            verticalArrangement = Arrangement.spacedBy(Spacing.cardGap)
        ) {
            Column {
                Text("像素蛋糕 PixelCake", style = MaterialTheme.typography.displaySmall)
                Text(
                    version,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(Spacing.xs))
                Text(
                    "本地 RAW 调色 · 人像精修",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            GlassCard {
                SectionHeader(title = "隐私", subtitle = "为什么可以放心")
                Spacer(Modifier.height(Spacing.s))
                Text(
                    "全部处理在本机完成：不联网、不上传、不收集。照片只在你选定的目录里进出。",
                    style = MaterialTheme.typography.bodyMedium
                )
            }

            GlassCard {
                SectionHeader(title = "开源组件", subtitle = "随包分发的第三方代码与模型")
                Spacer(Modifier.height(Spacing.m))
                LicenseRow("LibRaw", "CDDL-1.0（双许可选用）", "native 全量 RAW 解码（上游源码未修改）")
                LicenseRow("LiteRT", "Apache-2.0", "端侧模型运行时")
                LicenseRow(
                    "MediaPipe SelfieMulticlass 256×256",
                    "Apache-2.0",
                    "皮肤分割（自动蒙版）"
                )
                LicenseRow(
                    "MediaPipe BlazeFace Sparse (Full Range)",
                    "Apache-2.0",
                    "人脸检测（液化锚点）"
                )
                LicenseRow(
                    "MediaPipe FaceMesh V2（关键点）",
                    "Apache-2.0",
                    "478 点人脸关键点（五官/眼部修形）"
                )
                LicenseRow("内置 3D LUT 与预设", "自研", "10 个自研公式 3D LUT 与 54 套参数预设")
            }

            TextButton(
                onClick = { showFullNotice = true },
                modifier = Modifier.fillMaxWidth().padding(top = Spacing.xs)
            ) {
                Text("查看完整第三方声明与许可证全文")
            }
            Text(
                "声明文件已内置在 APK 中，离线可读；LibRaw 源码获取方式与 SHA-256 见完整声明。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    if (showFullNotice) {
        AlertDialog(
            onDismissRequest = { showFullNotice = false },
            title = { Text("第三方许可声明") },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 420.dp)
                        .verticalScroll(rememberScrollState())
                ) {
                    SelectionContainer {
                        Text(
                            text = fullNoticeText,
                            style = MaterialTheme.typography.bodySmall,
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showFullNotice = false }) { Text("关闭") }
            }
        )
    }
}

/**
 * 一条开源组件声明。
 *
 * 层次只用「字重 + 颜色深浅」表达，不放大字号 —— 字号全 App 封顶 5 级。
 */
@Composable
private fun LicenseRow(name: String, license: String, usage: String) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = Spacing.xs),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyMedium)
            Text(
                usage,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            license,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
