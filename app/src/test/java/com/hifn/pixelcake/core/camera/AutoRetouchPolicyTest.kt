package com.hifn.pixelcake.core.camera

import com.hifn.pixelcake.core.edit.ColorTransferParams
import com.hifn.pixelcake.core.edit.NeutralGrayParams
import com.hifn.pixelcake.core.edit.RetouchState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [AutoRetouchPolicy] 单测（批次B）：降级矩阵、保守强度上限、多人降档、
 * 液化恒关。自动出片「已精修/仅调色」状态必须与实际执行一致，不静默降级。
 */
class AutoRetouchPolicyTest {

    private fun preset(smoothing: Float = 0.3f, colorIntensity: Float = 0.5f) = RetouchState(
        neutralGray = NeutralGrayParams(strength = smoothing, radiusNorm = 0.01f),
        colorTransfer = ColorTransferParams(refId = "warm", intensity = colorIntensity)
    )

    private fun inputs(
        autoEnabled: Boolean = true,
        faceCount: Int? = 1,
        topScore: Float = 0.9f,
        maskAvailable: Boolean = true,
        coverage: Float = 0.1f,
        proxyAspectOk: Boolean = true,
        presetRetouch: RetouchState = preset()
    ) = AutoRetouchPolicy.Inputs(
        autoEnabled, faceCount, topScore, maskAvailable, coverage, proxyAspectOk, presetRetouch
    )

    @Test
    fun singleFaceRefinesWithPresetStrength() {
        val plan = AutoRetouchPolicy.plan(inputs())
        assertEquals(AutoRetouchPolicy.Status.REFINED, plan.status)
        assertEquals(0.3f, plan.smoothing, 1e-6f)
        assertFalse(plan.multiFace)
    }

    @Test
    fun smoothingIsCappedConservatively() {
        val plan = AutoRetouchPolicy.plan(inputs(presetRetouch = preset(smoothing = 0.9f)))
        assertEquals(AutoRetouchPolicy.MAX_SMOOTHING_SINGLE, plan.smoothing, 1e-6f)
    }

    @Test
    fun presetWithoutSmoothingFallsBackToDefault() {
        val plan = AutoRetouchPolicy.plan(inputs(presetRetouch = preset(smoothing = 0f)))
        assertEquals(AutoRetouchPolicy.Status.REFINED, plan.status)
        assertEquals(AutoRetouchPolicy.DEFAULT_SMOOTHING, plan.smoothing, 1e-6f)
    }

    @Test
    fun multiFaceReducesSmoothingAndFlagsReason() {
        val single = AutoRetouchPolicy.plan(inputs(faceCount = 1, presetRetouch = preset(0.9f)))
        val multi = AutoRetouchPolicy.plan(inputs(faceCount = 3, presetRetouch = preset(0.9f)))
        assertEquals(AutoRetouchPolicy.Status.REFINED, multi.status)
        assertTrue(multi.multiFace)
        assertTrue(multi.smoothing < single.smoothing)
        assertTrue(multi.smoothing <= AutoRetouchPolicy.MAX_SMOOTHING_MULTI)
        assertTrue(multi.reason.contains("多人"))
    }

    @Test
    fun topScoreIsTheMostConfidentFaceNotTheLargest() {
        // 列表按面积降序：最大的脸分数低（前景虚化 / 侧脸），后面有一张清晰的脸
        assertEquals(0.95f, AutoRetouchPolicy.topScore(listOf(0.62f, 0.95f, 0.8f)), 0f)
        assertEquals(0f, AutoRetouchPolicy.topScore(emptyList()), 0f)
        // 门槛按最高分判：这张仍然应该精修，而不是「人脸置信低」
        val plan = AutoRetouchPolicy.plan(
            inputs(topScore = AutoRetouchPolicy.topScore(listOf(0.62f, 0.95f)))
        )
        assertEquals(AutoRetouchPolicy.Status.REFINED, plan.status)
        // 全部脸都低于门槛时照常降级
        val low = AutoRetouchPolicy.plan(
            inputs(topScore = AutoRetouchPolicy.topScore(listOf(0.62f, 0.55f)))
        )
        assertEquals("人脸置信低", low.reason)
    }

    @Test
    fun aspectGateIgnoresQuarterTurnMismatch() {
        // 竖拍 RAW：代理按 EXIF 摆正成竖幅，相机上报的可能是未旋转的传感器尺寸
        assertTrue(AutoRetouchPolicy.aspectMatches(1080, 1616, 7008, 4672))
        assertTrue(AutoRetouchPolicy.aspectMatches(1616, 1080, 4672, 7008))
        // 同向自然也对得上
        assertTrue(AutoRetouchPolicy.aspectMatches(1616, 1080, 7008, 4672))
    }

    @Test
    fun aspectGateStillCatchesRealFrameMismatch() {
        // 16:9 裁切的内嵌预览 vs 3:2 传感器：交叉比较也不相等，必须拦
        assertFalse(AutoRetouchPolicy.aspectMatches(1920, 1080, 7008, 4672))
        // 代理取错了图（4:3）
        assertFalse(AutoRetouchPolicy.aspectMatches(1440, 1080, 7008, 4672))
    }

    @Test
    fun postRenderCheckIsStrictAboutOrientation() {
        // 渲染后：代理与成片都是最终朝向，转了 90° 就是真对不上
        assertFalse(AutoRetouchPolicy.aspectMatches(1080, 1616, 7008, 4672, allowRotated = false))
        assertTrue(AutoRetouchPolicy.aspectMatches(1080, 1616, 4672, 7008, allowRotated = false))
    }

    @Test
    fun unknownDimensionsNeverBlock() {
        assertTrue(AutoRetouchPolicy.aspectMatches(0, 0, 7008, 4672))
        assertTrue(AutoRetouchPolicy.aspectMatches(1080, 1616, 0, 0))
    }

    @Test
    fun degradationMatrixIsExplicit() {
        val cases = listOf(
            inputs(autoEnabled = false) to "自动精修已关闭",
            inputs(proxyAspectOk = false) to "代理图方向与原图不一致",
            inputs(faceCount = null) to "人脸检测不可用",
            inputs(faceCount = 0) to "未检测到人脸",
            inputs(topScore = 0.65f) to "人脸置信低",
            inputs(maskAvailable = false) to "皮肤蒙版不可用",
            inputs(coverage = 0.001f) to "皮肤覆盖过低",
            inputs(coverage = 0.9f) to "皮肤覆盖异常"
        )
        for ((input, reason) in cases) {
            val plan = AutoRetouchPolicy.plan(input)
            assertEquals(reason, AutoRetouchPolicy.Status.TONING_ONLY, plan.status)
            assertEquals(reason, plan.reason)
            assertEquals(0f, plan.smoothing, 0f)
            // 仅调色仍执行预设追色（不依赖蒙版），但强度封顶
            assertTrue(plan.colorTransfer.intensity <= AutoRetouchPolicy.MAX_COLOR_TRANSFER)
        }
    }

    @Test
    fun colorTransferIsCappedAndPresetRefKept() {
        val plan = AutoRetouchPolicy.plan(inputs(presetRetouch = preset(colorIntensity = 0.9f)))
        assertEquals("warm", plan.colorTransfer.refId)
        assertEquals(AutoRetouchPolicy.MAX_COLOR_TRANSFER, plan.colorTransfer.intensity, 1e-6f)
    }

    @Test
    fun liquifyIsAlwaysOffInAutoPipeline() {
        val aggressive = preset().copy(
            beauty = com.hifn.pixelcake.core.edit.BeautyParams(slimFace = 0.8f, slimJaw = 0.8f)
        )
        val plan = AutoRetouchPolicy.plan(inputs(presetRetouch = aggressive))
        val state = plan.toRetouchState(aggressive)
        assertFalse(state.beauty.hasWiredLiquify)
        assertTrue(state.inpaint.isEmpty())
        assertEquals(plan.smoothing, state.neutralGray.strength, 0f)
    }
}
