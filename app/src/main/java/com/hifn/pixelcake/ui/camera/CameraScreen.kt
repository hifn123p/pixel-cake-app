package com.hifn.pixelcake.ui.camera

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.hardware.usb.UsbManager
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.hifn.pixelcake.ui.components.CapsuleNote
import com.hifn.pixelcake.ui.editor.AppIcons
import com.hifn.pixelcake.ui.editor.PathIcon
import com.hifn.pixelcake.ui.settings.AppSettings
import com.hifn.pixelcake.ui.theme.LocalDarkTheme
import com.hifn.pixelcake.ui.theme.PixelCakeWorkspaceTheme
import com.hifn.pixelcake.ui.theme.Radius
import com.hifn.pixelcake.ui.theme.Spacing
import com.hifn.pixelcake.ui.theme.WorkspaceBg
import com.hifn.pixelcake.ui.theme.rememberGlassTint
import kotlinx.coroutines.delay
import java.io.File

/**
 * 「USB 到场 → 打开相机页」的一次性信号。
 *
 * 清单里声明了 `USB_DEVICE_ATTACHED`（按 Sony 厂商号过滤）：插上相机时系统会拉起 / 唤起本 App。
 * [MainActivity] 在 `onCreate` / `onNewIntent` 里识别这类 Intent 并 [request]，
 * 根组合（`AppRoot`）看到票号就 push `AppScreen.Camera` —— 用户插上线不用再自己找入口。
 *
 * 做成全局快照状态而不是 Intent 透传：读它的是根组合，而 Intent 只在 Activity 手里，
 * 两者之间没有现成的参数通道。
 */
object CameraOpenRequest {
    var ticket by mutableStateOf(0)
        private set

    fun request() {
        ticket += 1
    }

    /**
     * 取走一张票：票据仍是 [expected] 那一张时清零并返回 true，否则返回 false。
     * 「取走即作废」—— 根组合会因各种原因重组，不清零就会反复弹出相机页。
     */
    fun take(expected: Int): Boolean {
        if (ticket != expected) return false
        ticket = 0
        return true
    }

    /** 这条 Intent 是不是「插上 USB 设备把本 App 拉起来」。 */
    fun fromIntent(intent: Intent?): Boolean =
        intent?.action == UsbManager.ACTION_USB_DEVICE_ATTACHED
}

/**
 * 是否 debug 构建。演示模式的入口只在这里露出 ——
 * 工程没有生成 `BuildConfig`（AGP 默认关闭），所以读 `ApplicationInfo` 的调试标志。
 */
fun isDebuggable(context: Context): Boolean =
    (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

/**
 * 相机直连 —— **全屏路由** `AppScreen.Camera`（由 `AppRoot` 渲染、盖在 2-Tab 外壳之上）。
 *
 * ## 为什么不是底部 Sheet
 *
 * 取景画面要占住整块屏：Sheet 里塞一个取景框，下面还得挤相册、预设，
 * 结果是每样都看得见、每样都只有一指宽。手机端以监看 + 自动出片为主（快门以机身为准，
 * 取景区右下角另有一枚悬浮遥控快门），动线是「插线 → 监看取景 → 按快门 → 手机看自动出片」，
 * 值得独占一屏。
 *
 * ## 为什么挂在根组合而不是首页
 *
 * 首页画在外壳的留白内容区里、Tab 条画在它上面：挂在首页里的全屏层会被 Tab 条压住，
 * 也够不到屏幕底边（走查截图实证）。所以由 `AppRoot` 把它画在外壳之上；首页在下面
 * 保持组合，返回时不重建。
 *
 * ## 生命周期
 *
 * 离开本页 = 释放 USB 会话（[CameraController.shutdown]）——与旧 Sheet 同一纪律：
 * 相机端不留半开状态。会话内的三个循环挂在 `LaunchedEffect(gateway, …)` 上，
 * 换网关 / 离开组合即自动取消。
 *
 * ## 系统栏
 *
 * 本页用工作台深色主题（取景画面必须是屏幕上唯一的亮色主体）。工作台主题会把系统栏图标
 * 强制成浅色，所以离开时要把图标的明暗**还回外层主题** —— 否则浅色主题的首页会顶着
 * 一排白图标。
 *
 * @param longEdge 导出长边上限，与编辑器导出口径一致（出片所见即所得）
 * @param onOpenLocalFile 拉到本地的缓存文件 → 打开编辑器
 */
@Composable
fun CameraScreen(
    settings: AppSettings,
    longEdge: Int,
    onOpenLocalFile: (File) -> Unit,
    onDismiss: () -> Unit
) {
    // 进入前的生效主题：离开时用它还原系统栏图标
    val outerDark = LocalDarkTheme.current
    val view = LocalView.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember {
        CameraController(context, scope, settings, longEdge)
    }

    val gateway = controller.gateway
    val liveWanted = controller.liveWanted
    val tetherOn = controller.tetherOn

    // 打开页面先扫一次 USB：相机已经插着时「连接」按钮必须立刻可用；
    // 已经拿到过 USB 授权的 Sony 机身则直接连（见 CameraController.scan）。
    LaunchedEffect(Unit) { controller.scan(autoConnect = true) }

    // USB 插拔：刷新列表 / 自动连接 / 拔出即关会话。
    // 这两条是系统广播，用 NOT_EXPORTED 即可收到（系统发件人不受导出限制）。
    DisposableEffect(Unit) {
        val filter = IntentFilter().apply {
            addAction(UsbManager.ACTION_USB_DEVICE_ATTACHED)
            addAction(UsbManager.ACTION_USB_DEVICE_DETACHED)
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(c: Context?, i: Intent?) {
                when (i?.action) {
                    // 广播里带的是「动的那一台」：是相机才连 / 才关，别的 USB 设备插拔只刷新列表
                    UsbManager.ACTION_USB_DEVICE_ATTACHED -> controller.onUsbAttached(i)
                    UsbManager.ACTION_USB_DEVICE_DETACHED -> controller.onUsbDetached(i)
                }
            }
        }
        ContextCompat.registerReceiver(context, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        onDispose { runCatching { context.unregisterReceiver(receiver) } }
    }

    BackHandler(enabled = true) { controller.onBack(onDismiss) }

    PixelCakeWorkspaceTheme {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(WorkspaceBg)
        ) {
            val demoEntry = isDebuggable(context)
            if (gateway == null) {
                CameraConnectPane(
                    controller = controller,
                    onDismiss = onDismiss,
                    showDemo = demoEntry
                )
            } else {
                CameraSessionPane(
                    controller = controller,
                    gateway = gateway,
                    onOpenLocalFile = onOpenLocalFile,
                    onDismiss = onDismiss
                )
                // 三个循环：换网关 / 暂停取景 / 关自动出片即自动取消并按需重启
                LaunchedEffect(gateway, liveWanted) { controller.runLiveLoop(gateway) }
                LaunchedEffect(gateway) { controller.runStatusLoop(gateway) }
                LaunchedEffect(gateway, tetherOn) {
                    if (tetherOn) controller.runTetherLoop(gateway)
                }
            }
            NoticeToast(controller.notice) { controller.consumeNotice() }
        }

        DisposableEffect(Unit) {
            onDispose {
                controller.shutdown()
                // 系统栏图标还回外层主题（理由见类注释）
                val window = (view.context as? Activity)?.window
                if (window != null) {
                    val bars = WindowCompat.getInsetsController(window, view)
                    bars.isAppearanceLightStatusBars = !outerDark
                    bars.isAppearanceLightNavigationBars = !outerDark
                }
            }
        }
    }
}

/** 一次性提示：浮在底部操作条上方，2.8s 自动淡出。 */
@Composable
private fun BoxScope.NoticeToast(text: String?, onConsume: () -> Unit) {
    LaunchedEffect(text) {
        if (text != null) {
            delay(2800)
            onConsume()
        }
    }
    AnimatedVisibility(
        visible = text != null,
        enter = fadeIn(),
        exit = fadeOut(),
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .padding(bottom = 96.dp)
    ) {
        CapsuleNote(
            text = text ?: "",
            modifier = Modifier.padding(horizontal = Spacing.page),
            tint = rememberGlassTint(opaque = true)
        )
    }
}

/** 顶栏：返回 + 标题 / 副标题 + 右侧动作。 */
@Composable
internal fun CameraTopBar(
    title: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(Spacing.controlHeight + Spacing.m)
            .padding(horizontal = Spacing.xs, vertical = Spacing.xs),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(Radius.pill)
                // 不画涟漪：顶栏返回钮只靠图标与热区表达，灰色矩形会压住标题基线
                .clickable(
                    interactionSource = null,
                    indication = null,
                    onClick = onBack
                )
                .semantics { contentDescription = "返回" },
            contentAlignment = Alignment.Center
        ) {
            PathIcon(def = AppIcons.Back, tint = MaterialTheme.colorScheme.onSurface)
        }
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(start = Spacing.xs)
        ) {
            Text(
                title,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (subtitle != null) {
                Text(
                    subtitle,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        trailing?.invoke()
    }
}
