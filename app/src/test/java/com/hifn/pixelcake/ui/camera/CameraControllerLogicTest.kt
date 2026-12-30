package com.hifn.pixelcake.ui.camera

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 相机页纯文案逻辑（JVM 单测）：批量结果行与自动出片行副标题。
 * 两者都是「状态如实标注」——成功移出选中/失败保留选中、副标题反映
 * 预设名/AI精修/导出去向，文案漂移会直接误导用户，钉死各组合。
 */
class CameraControllerLogicTest {

    @Test
    fun batchResultLineAllOk() {
        assertEquals(
            "批量完成：成功 3",
            batchResultLine(ok = 3, failed = 0, unprocessed = 0, cancelled = false)
        )
    }

    @Test
    fun batchResultLineKeepsFailedSelected() {
        assertEquals(
            "批量完成：成功 2 · 失败 1（失败已保留选中，可重试）",
            batchResultLine(ok = 2, failed = 1, unprocessed = 0, cancelled = false)
        )
        assertEquals(
            "批量完成：成功 0 · 失败 2（失败已保留选中，可重试）",
            batchResultLine(ok = 0, failed = 2, unprocessed = 0, cancelled = false)
        )
    }

    @Test
    fun batchResultLineCancelledCountsUnprocessed() {
        assertEquals(
            "批量已取消：成功 1 · 未处理 2（未处理已保留选中，可重试）",
            batchResultLine(ok = 1, failed = 0, unprocessed = 2, cancelled = true)
        )
        assertEquals(
            "批量已取消：成功 1 · 失败 1 · 未处理 2（失败与未处理已保留选中，可重试）",
            batchResultLine(ok = 1, failed = 1, unprocessed = 2, cancelled = true)
        )
    }

    @Test
    fun autoExportSubtitleReflectsPresetRetouchAndDestination() {
        // 开 + 预设 + AI精修开 + 导出相册
        assertEquals(
            "本次连接：拍到新片套「Portra」预设 · AI精修开 · 导出到相册",
            autoExportSubtitleText(
                tetherOn = true, presetName = "Portra", presetIsAutoScene = false,
                autoRetouch = true, autoExport = true
            )
        )
        // AI精修关：明说只调色
        assertEquals(
            "本次连接：拍到新片套「Portra」预设 · AI精修关（只调色） · 导出到相册",
            autoExportSubtitleText(
                tetherOn = true, presetName = "Portra", presetIsAutoScene = false,
                autoRetouch = false, autoExport = true
            )
        )
        // 原图（none）：按场景自动选，不说套「原图」
        val scene = autoExportSubtitleText(
            tetherOn = true, presetName = "原图", presetIsAutoScene = true,
            autoRetouch = true, autoExport = true
        )
        assertTrue(scene.contains("按场景自动选预设"))
        assertFalse(scene.contains("套「原图」"))
    }

    @Test
    fun autoExportSubtitleCacheOnlyWhenAutoExportOffInSettings() {
        // 设置关自动导出：只下载到缓存，预设/AI精修明说暂不生效，不假装导出相册
        val text = autoExportSubtitleText(
            tetherOn = true, presetName = "Portra", presetIsAutoScene = false,
            autoRetouch = true, autoExport = false
        )
        assertEquals(
            "本次连接：拍到新片只下载到缓存" +
                "（设置里关了自动导出；当前套「Portra」预设、AI精修开，暂不生效）",
            text
        )
        assertFalse(text.contains("导出到相册"))
    }

    @Test
    fun autoExportSubtitleMarksSessionScopeWhenOff() {
        val text = autoExportSubtitleText(
            tetherOn = false, presetName = "Portra", presetIsAutoScene = false,
            autoRetouch = false, autoExport = true
        )
        assertEquals(
            "本次连接已关：只拍不自动出片，可在下方手动选择；" +
                "打开后拍到新片套「Portra」预设 · AI精修关（只调色） · 导出到相册",
            text
        )
    }
}
