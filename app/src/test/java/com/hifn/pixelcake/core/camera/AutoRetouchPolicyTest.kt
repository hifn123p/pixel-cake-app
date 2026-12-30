package com.hifn.pixelcake.core.camera

import com.hifn.pixelcake.core.edit.BeautyParams
import com.hifn.pixelcake.core.edit.ColorTransferParams
import com.hifn.pixelcake.core.edit.NeutralGrayParams
import com.hifn.pixelcake.core.edit.PersonAttribute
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
        // reason = 原码（日志保留），userReason = 用户话术（状态行展示）
        val cases = listOf(
            Triple(
                inputs(autoEnabled = false),
                "自动精修已关闭", "设置里关了自动精修，只套预设调色"
            ),
            Triple(
                inputs(proxyAspectOk = false),
                "代理图方向与原图不一致", "照片方向没对上，为防修错位置只调色"
            ),
            Triple(
                inputs(faceCount = null),
                "人脸检测不可用", "人脸识别暂时不可用，只套预设调色"
            ),
            Triple(
                inputs(faceCount = 0),
                "未检测到人脸", "没识别到人脸，只套预设调色"
            ),
            Triple(
                inputs(topScore = 0.65f),
                "人脸置信低", "人脸不够清晰，没把握精修，只套预设调色"
            ),
            Triple(
                inputs(maskAvailable = false),
                "皮肤蒙版不可用", "皮肤识别暂时不可用，只套预设调色"
            ),
            Triple(
                inputs(coverage = 0.001f),
                "皮肤覆盖过低", "未可靠识别到皮肤，只套预设调色"
            ),
            Triple(
                inputs(coverage = 0.9f),
                "皮肤覆盖异常", "皮肤识别结果不可靠，只套预设调色"
            )
        )
        for ((input, reason, userReason) in cases) {
            val plan = AutoRetouchPolicy.plan(input)
            assertEquals(reason, AutoRetouchPolicy.Status.TONING_ONLY, plan.status)
            assertEquals(reason, plan.reason)
            assertEquals(reason, userReason, plan.userReason)
            // 状态行用用户话术，不把原码术语甩给用户
            assertEquals("仅调色（$userReason）", plan.statusText)
            assertEquals(0f, plan.smoothing, 0f)
            // 仅调色仍执行预设追色（不依赖蒙版），但强度封顶
            assertTrue(plan.colorTransfer.intensity <= AutoRetouchPolicy.MAX_COLOR_TRANSFER)
        }
    }

    @Test
    fun statusTextAppendsLandmarkNoteOnlyWhenRefined() {
        // 已精修 + 关键点不可用：标注追加进状态行（降级不静默）
        val refinedNoLandmark = AutoRetouchPolicy.plan(
            inputs().copy(landmarkAvailable = false, landmarkCount = 0)
        )
        assertEquals(AutoRetouchPolicy.Status.REFINED, refinedNoLandmark.status)
        assertEquals(
            "已精修（单人精修；关键点不可用：眼部/牙齿跳过）",
            refinedNoLandmark.statusText
        )
        // 已精修 + 关键点正常：不追加
        val refinedOk = AutoRetouchPolicy.plan(
            inputs().copy(landmarkAvailable = true, landmarkCount = 1)
        )
        assertEquals("已精修（单人精修）", refinedOk.statusText)
        // 多人已精修：用户话术 + 关键点标注都在
        val multi = AutoRetouchPolicy.plan(
            inputs(faceCount = 3).copy(landmarkAvailable = true, landmarkCount = 0)
        )
        assertEquals(
            "已精修（多人合影：磨皮轻一点；未检出关键点：眼部/牙齿跳过）",
            multi.statusText
        )
    }

    @Test
    fun statusTextNeverAppendsLandmarkNoteWhenToningOnly() {
        // 陷阱钉死：toningOnly 的 plan 仍带 landmarkNote 默认值
        // （关键点事实未传 ⇒「关键点不可用：眼部/牙齿跳过」），
        // 状态行绝不能把仅调色的原因误报成关键点问题。
        val toning = AutoRetouchPolicy.plan(inputs(coverage = 0.001f))
        assertEquals(AutoRetouchPolicy.Status.TONING_ONLY, toning.status)
        assertTrue(toning.landmarkNote.contains("关键点不可用"))
        assertEquals("仅调色（未可靠识别到皮肤，只套预设调色）", toning.statusText)
        assertFalse(toning.statusText.contains("眼部/牙齿跳过"))
        // 手工构造的仅调色 Plan 带 landmarkNote 同样不追加（门控在 statusText 内）
        val manual = AutoRetouchPolicy.Plan(
            status = AutoRetouchPolicy.Status.TONING_ONLY,
            smoothing = 0f,
            radiusNorm = 0.01f,
            colorTransfer = ColorTransferParams(),
            multiFace = false,
            reason = "代理图不可用",
            landmarkNote = "关键点不可用：眼部/牙齿跳过",
            userReason = "预览图不可用，只套预设调色"
        )
        assertEquals("仅调色（预览图不可用，只套预设调色）", manual.statusText)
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

    // ——— 批次 E：美白/祛痘保守接入 + 人物属性分档 ———

    @Test
    fun brightenAndBlemishDefaultConservativelyAndCap() {
        val plan = AutoRetouchPolicy.plan(inputs())
        assertEquals(AutoRetouchPolicy.DEFAULT_BRIGHTEN, plan.brighten, 1e-6f)
        assertEquals(AutoRetouchPolicy.DEFAULT_BLEMISH, plan.blemish, 1e-6f)

        val aggressive = preset().copy(skinBrighten = 0.9f, autoBlemish = 0.9f)
        val capped = AutoRetouchPolicy.plan(inputs(presetRetouch = aggressive))
        assertEquals(AutoRetouchPolicy.MAX_BRIGHTEN, capped.brighten, 1e-6f)
        assertEquals(AutoRetouchPolicy.MAX_BLEMISH, capped.blemish, 1e-6f)

        // toRetouchState 携带新字段，排除区恒空（自动流水线无用户描迹）
        val state = capped.toRetouchState(aggressive)
        assertEquals(capped.brighten, state.skinBrighten, 0f)
        assertEquals(capped.blemish, state.autoBlemish, 0f)
        assertTrue(state.blemishExclusions.isEmpty())
    }

    @Test
    fun personAttributeScalesAutoStrengths() {
        val neutral = AutoRetouchPolicy.plan(inputs())
        val child = AutoRetouchPolicy.plan(
            inputs().copy(personAttribute = PersonAttribute.Child)
        )
        assertEquals(PersonAttribute.Child, child.personAttribute)
        assertTrue(child.smoothing < neutral.smoothing)
        assertTrue(child.brighten < neutral.brighten)
        assertTrue(child.blemish < neutral.blemish)
        assertTrue(child.reason.contains("儿童"))

        // 多人再降一档（美白/祛痘同磨皮口径）
        val multi = AutoRetouchPolicy.plan(inputs(faceCount = 3))
        assertTrue(multi.brighten < neutral.brighten)
        assertTrue(multi.blemish < neutral.blemish)
    }

    // ———— 批次 F：眼部/牙齿保守档 + 关键点降级矩阵 ————

    @Test
    fun landmarkDetailConservativeDefaults() {
        val plan = AutoRetouchPolicy.plan(
            inputs().copy(landmarkAvailable = true, landmarkCount = 1)
        )
        assertEquals(AutoRetouchPolicy.Status.REFINED, plan.status)
        assertEquals(AutoRetouchPolicy.DEFAULT_UNDER_EYE, plan.underEye, 1e-6f)
        assertEquals(AutoRetouchPolicy.DEFAULT_EYE_SPARKLE, plan.eyeSparkle, 1e-6f)
        assertEquals(AutoRetouchPolicy.DEFAULT_TEETH, plan.teeth, 1e-6f)
        assertEquals("", plan.landmarkNote)
        val state = plan.toRetouchState(preset())
        assertEquals(plan.underEye, state.beauty.underEyeBrighten, 1e-6f)
        assertEquals(plan.teeth, state.beauty.teethWhiten, 1e-6f)
        // 修形与蒙版液化自动恒关
        assertEquals(0f, state.beauty.noseSlim, 0f)
        assertEquals(0f, state.beauty.cheekboneEnhance, 0f)
        assertEquals(0f, state.beauty.jawlineSlim, 0f)
        assertEquals(0f, state.beauty.slimFace, 0f)
    }

    @Test
    fun landmarkDetailPresetCappedAndMultiFaceNotReduced() {
        val strong = preset().copy(
            beauty = BeautyParams(
                underEyeBrighten = 0.9f, eyeSparkle = 0.9f, teethWhiten = 0.9f,
                noseSlim = 0.9f
            )
        )
        val single = AutoRetouchPolicy.plan(
            inputs(presetRetouch = strong).copy(landmarkAvailable = true, landmarkCount = 1)
        )
        assertEquals(AutoRetouchPolicy.MAX_UNDER_EYE, single.underEye, 1e-6f)
        assertEquals(AutoRetouchPolicy.MAX_EYE_SPARKLE, single.eyeSparkle, 1e-6f)
        assertEquals(AutoRetouchPolicy.MAX_TEETH, single.teeth, 1e-6f)
        // 多人逐脸锚定，不降档（与合并蒙版磨皮不同）
        val multi = AutoRetouchPolicy.plan(
            inputs(faceCount = 3, presetRetouch = strong)
                .copy(landmarkAvailable = true, landmarkCount = 3)
        )
        assertEquals(single.underEye, multi.underEye, 1e-6f)
        assertEquals(single.teeth, multi.teeth, 1e-6f)
        assertTrue(multi.smoothing < single.smoothing)
    }

    @Test
    fun landmarkUnavailableZeroesDetailWithNote() {
        // 模型不可用：眼部/牙齿归零 + 标注，其余精修照常
        val unavailable = AutoRetouchPolicy.plan(
            inputs().copy(landmarkAvailable = false, landmarkCount = 0)
        )
        assertEquals(AutoRetouchPolicy.Status.REFINED, unavailable.status)
        assertTrue(unavailable.smoothing > 0f)
        assertEquals(0f, unavailable.underEye, 0f)
        assertEquals(0f, unavailable.eyeSparkle, 0f)
        assertEquals(0f, unavailable.teeth, 0f)
        assertTrue(unavailable.landmarkNote.contains("关键点不可用"))
        // 模型可用但无脸通过门槛：标注不同
        val noFace = AutoRetouchPolicy.plan(
            inputs().copy(landmarkAvailable = true, landmarkCount = 0)
        )
        assertEquals(0f, noFace.underEye, 0f)
        assertTrue(noFace.landmarkNote.contains("未检出关键点"))
        // 旧调用点（不传关键点事实）默认降级标注，不静默
        val legacy = AutoRetouchPolicy.plan(inputs())
        assertEquals(0f, legacy.teeth, 0f)
        assertTrue(legacy.landmarkNote.isNotEmpty())
    }

    @Test
    fun landmarkDetailScalesWithPersonAttribute() {
        val neutral = AutoRetouchPolicy.plan(
            inputs().copy(landmarkAvailable = true, landmarkCount = 1)
        )
        val child = AutoRetouchPolicy.plan(
            inputs().copy(
                personAttribute = PersonAttribute.Child,
                landmarkAvailable = true, landmarkCount = 1
            )
        )
        assertTrue(child.underEye < neutral.underEye)
        assertTrue(child.teeth < neutral.teeth)
    }

    @Test
    fun toningOnlyZeroesBrightenAndBlemish() {
        val plan = AutoRetouchPolicy.plan(inputs(faceCount = 0))
        assertEquals(AutoRetouchPolicy.Status.TONING_ONLY, plan.status)
        assertEquals(0f, plan.brighten, 0f)
        assertEquals(0f, plan.blemish, 0f)
        val state = plan.toRetouchState(preset())
        assertEquals(0f, state.skinBrighten, 0f)
        assertEquals(0f, state.autoBlemish, 0f)
        assertEquals(0f, plan.underEye, 0f)
        assertEquals(0f, state.beauty.teethWhiten, 0f)
    }
}
