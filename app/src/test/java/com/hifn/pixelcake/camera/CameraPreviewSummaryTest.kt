package com.hifn.pixelcake.camera

import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPreviewSummaryTest {

    @Test
    fun summarizeParams_formatsKeyParametersInChinese() {
        val s = CameraPreviewStore.summarizeParams(
            presetName = "青橙对比",
            exposureEv = 0.35f,
            contrast = 0.1f,
            temperature = -0.05f,
            smoothing = 0.25f,
            brighten = 0.15f,
            blemish = 0f
        )
        assertTrue(s.contains("青橙对比"))
        assertTrue(s.contains("曝光 +0.35EV"))
        assertTrue(s.contains("磨皮 25%"))
        assertTrue(s.contains("祛痘 0%"))
    }

    @Test
    fun negativeTemperature_prefixedWithMinus() {
        val s = CameraPreviewStore.summarizeParams("原图", 0f, 0f, -0.1f, 0f, 0f, 0f)
        assertTrue(s.contains("色温 -10%"))
    }
}
