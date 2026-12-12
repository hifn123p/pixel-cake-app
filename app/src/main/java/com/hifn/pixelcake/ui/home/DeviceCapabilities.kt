package com.hifn.pixelcake.ui.home

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.view.Display
import android.hardware.display.DisplayManager

private const val MIB = 1024L * 1024L

/**
 * 设备能力快照（启动诊断 + 导出档位决策）。
 *
 * v0.9.6（功能审计）：删掉五个**零读取**字段 —— `hdrTypes` / `refreshRateHz` /
 * `fp16SingleMiB` / `fp16TripleMiB` / `fullResFeasible`：全仓只有声明与赋值，
 * 没有任何读取点（`PixelCakeApp` 的启动快照只读 manufacturer/model/soc/android/sdk/abi/
 * 内存/广色域 + [ResolutionProfile]）。连同只服务于它们的 A7C2 尺寸常量、
 * fp16 每像素字节数与 `hdrTypeName` 一并删除 —— 死字段比没有字段更糟：
 * 它让人以为「有内存可行性核算」，而实际算的是没人看的东西。
 */
data class DeviceCapabilities(
    val manufacturer: String,
    val model: String,
    val soc: String,
    val androidVersion: String,
    val sdkInt: Int,
    val abi: String,
    /** 屏幕是否支持广色域（Display P3 及以上） */
    val wideColorGamut: Boolean,
    val totalMemMiB: Long,
    val availMemMiB: Long
)

fun Context.probeCapabilities(): DeviceCapabilities {
    val displayManager = getSystemService(Context.DISPLAY_SERVICE) as DisplayManager
    val display = displayManager.getDisplay(Display.DEFAULT_DISPLAY)
    val memInfo = ActivityManager.MemoryInfo().also {
        (getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(it)
    }

    return DeviceCapabilities(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        soc = Build.SOC_MODEL,
        androidVersion = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty(),
        wideColorGamut = display?.isWideColorGamut ?: false,
        totalMemMiB = memInfo.totalMem / MIB,
        availMemMiB = memInfo.availMem / MIB
    )
}
