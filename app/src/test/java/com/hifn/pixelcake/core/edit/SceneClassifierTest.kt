package com.hifn.pixelcake.core.edit

import com.hifn.pixelcake.core.edit.preset.Presets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批次 G：场景分类五类判据 + 推荐 id 可解析 + 预设强度自适应缩放。 */
class SceneClassifierTest {

    private fun stats(
        meanLuma: Float = 0.5f,
        darkFrac: Float = 0.1f,
        brightFrac: Float = 0.1f,
        warmth: Float = 0f,
        meanSaturation: Float = 0.3f,
        contrastStd: Float = 0.18f,
        personCoverage: Float = 0.3f,
        skinCoverage: Float = 0.05f,
        skinLuma: Float = 0.5f,
        faceCount: Int = 1
    ) = SceneClassifier.SceneStats(
        meanLuma, darkFrac, brightFrac, warmth, meanSaturation, contrastStd,
        personCoverage, skinCoverage, skinLuma, faceCount
    )

    @Test
    fun nightScene() {
        val r = SceneClassifier.classify(
            stats(meanLuma = 0.15f, darkFrac = 0.7f, brightFrac = 0.05f)
        )
        assertEquals(SceneClassifier.Scene.Night, r.scene)
        assertTrue(r.confidence >= SceneClassifier.MIN_CONFIDENCE)
    }

    @Test
    fun backlitPortraitScene() {
        // 双峰：暗 25% + 亮 35%，肤色明显暗于整图（脸在阴影、背景过曝）
        val r = SceneClassifier.classify(
            stats(
                meanLuma = 0.55f, darkFrac = 0.25f, brightFrac = 0.35f,
                skinLuma = 0.32f
            )
        )
        assertEquals(SceneClassifier.Scene.BacklitPortrait, r.scene)
        assertTrue(r.confidence > 0.7f)
    }

    @Test
    fun indoorWarmScene() {
        val r = SceneClassifier.classify(
            stats(meanLuma = 0.42f, warmth = 0.22f, darkFrac = 0.15f, brightFrac = 0.08f)
        )
        assertEquals(SceneClassifier.Scene.Indoor, r.scene)
    }

    @Test
    fun outdoorDaylightScene() {
        val r = SceneClassifier.classify(
            stats(meanLuma = 0.58f, warmth = 0.02f, darkFrac = 0.08f, brightFrac = 0.12f)
        )
        assertEquals(SceneClassifier.Scene.OutdoorDaylight, r.scene)
    }

    @Test
    fun landscapeSceneAndUnknownCoverageDiscount() {
        val known = SceneClassifier.classify(
            stats(personCoverage = 0.0f, skinCoverage = 0f, faceCount = 0)
        )
        assertEquals(SceneClassifier.Scene.Landscape, known.scene)
        // 覆盖未知（蒙版不可用）时不能把「不知道」说成确定没人
        val unknown = SceneClassifier.classify(
            stats(personCoverage = -1f, skinCoverage = -1f, faceCount = -1)
        )
        assertEquals(SceneClassifier.Scene.Landscape, unknown.scene)
        assertTrue(unknown.confidence < known.confidence)
    }

    @Test
    fun recommendedIdsAllExist() {
        for (scene in SceneClassifier.Scene.entries) {
            val ids = SceneClassifier.recommendedPresetIds(scene)
            assertTrue(ids.isNotEmpty())
            for (id in ids) {
                assertTrue("推荐预设 $id 不存在", Presets.byId(id) != null)
            }
        }
    }

    @Test
    fun familyStrengthConservativeForBacklitAndNight() {
        val backlit = SceneClassifier.familyStrength(
            SceneClassifier.Result(SceneClassifier.Scene.BacklitPortrait, 0.8f)
        )
        val outdoor = SceneClassifier.familyStrength(
            SceneClassifier.Result(SceneClassifier.Scene.OutdoorDaylight, 0.8f)
        )
        assertTrue(backlit < outdoor)
        val lowConf = SceneClassifier.familyStrength(
            SceneClassifier.Result(SceneClassifier.Scene.OutdoorDaylight, 0.3f)
        )
        assertTrue(lowConf < outdoor)
    }

    @Test
    fun adaptiveScalesDownVividScene() {
        val vivid = stats(meanSaturation = 0.6f, contrastStd = 0.32f)
        val f = PresetAdapt.factor(vivid, saturationPush = 0.4f, contrastPush = 0.4f)
        // 饱和罚满 0.35 + 对比罚满 0.25 → 0.4，钳到下限 0.5
        assertEquals(PresetAdapt.MIN_FACTOR, f, 1e-6f)
    }

    @Test
    fun adaptiveLeavesMutedSceneAlone() {
        val muted = stats(meanSaturation = 0.15f, contrastStd = 0.10f)
        assertEquals(1f, PresetAdapt.factor(muted, 0.4f, 0.4f), 1e-6f)
    }

    @Test
    fun adaptiveIgnoresDesaturatingPreset() {
        // 预设本身降饱和/降对比是在收，不叠加过火，不缩放
        val vivid = stats(meanSaturation = 0.6f, contrastStd = 0.32f)
        assertEquals(1f, PresetAdapt.factor(vivid, -0.3f, -0.1f), 1e-6f)
    }

    @Test
    fun adaptivePartialScale() {
        // 饱和 0.40：excess=(0.40-0.25)/0.30=0.5，推力 0.2/0.4=0.5
        // → 罚 0.35*0.5*0.5=0.0875 → factor 0.9125
        val s = stats(meanSaturation = 0.40f, contrastStd = 0.10f)
        assertEquals(0.9125f, PresetAdapt.factor(s, 0.2f, 0f), 1e-4f)
    }

    @Test
    fun statsFromHistogramRoundTrip() {
        // 构造双峰直方图：暗峰在 30、亮峰在 230
        val r = FloatArray(256); val g = FloatArray(256); val b = FloatArray(256)
        for (i in 20..40) { r[i] = 1f; g[i] = 1f; b[i] = 1f }
        for (i in 220..240) { r[i] = 1f; g[i] = 1f; b[i] = 1f }
        val s = SceneClassifier.statsFromHistogram(
            Triple(r, g, b), personCoverage = 0.3f, faceCount = 1
        )!!
        assertTrue(s.darkFrac > 0.4f)
        assertTrue(s.brightFrac > 0.4f)
        assertEquals(
            SceneClassifier.Scene.BacklitPortrait,
            SceneClassifier.classify(s).scene
        )
    }
}
