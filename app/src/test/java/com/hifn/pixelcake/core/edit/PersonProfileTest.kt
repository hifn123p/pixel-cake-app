package com.hifn.pixelcake.core.edit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 批次 E：人物属性分档倍率、启发式判定、一键建议（纯逻辑）。 */
class PersonProfileTest {

    @Test
    fun multipliersFollowAttributeIntent() {
        val auto = PersonProfile.multipliersFor(PersonAttribute.Auto)
        assertEquals(1f, auto.smoothing, 0f)
        assertEquals(1f, auto.brighten, 0f)

        val male = PersonProfile.multipliersFor(PersonAttribute.Male)
        val female = PersonProfile.multipliersFor(PersonAttribute.Female)
        val child = PersonProfile.multipliersFor(PersonAttribute.Child)
        val elder = PersonProfile.multipliersFor(PersonAttribute.Elder)

        // 男保留纹理、美白更克制；儿童几乎不磨；长辈保皱纹只提气色
        assertTrue(male.smoothing < female.smoothing)
        assertTrue(male.brighten < female.brighten)
        assertTrue(child.smoothing < male.smoothing)
        assertTrue(elder.smoothing < 1f)
        assertTrue(elder.brighten > elder.smoothing)
        // 倍率区间收窄：误判只错一档，不极端
        for (m in listOf(male, female, child, elder)) {
            assertTrue(m.smoothing in 0.3f..1.1f)
            assertTrue(m.brighten in 0.3f..1.1f)
            assertTrue(m.blemish in 0.3f..1.1f)
            assertTrue(m.liquify in 0.3f..1.1f)
        }
    }

    @Test
    fun classifyOnlyStrongSignalsAndNeverGuessesGender() {
        // 儿童强信号：大脸占比 + 高覆盖 + 明亮低饱和肤色
        assertEquals(
            PersonAttribute.Child,
            PersonProfile.classify(
                PersonProfile.Signals(
                    faceAreaRatio = 0.4f, skinMeanR = 0.85f, skinMeanG = 0.68f,
                    skinMeanB = 0.58f, skinCoverage = 0.35f, faceCount = 1
                )
            )
        )
        // 长辈强信号：低饱和偏暗
        assertEquals(
            PersonAttribute.Elder,
            PersonProfile.classify(
                PersonProfile.Signals(
                    faceAreaRatio = 0.15f, skinMeanR = 0.40f, skinMeanG = 0.38f,
                    skinMeanB = 0.36f, skinCoverage = 0.1f, faceCount = 1
                )
            )
        )
        // 普通成人信号回中性，永不猜女/男
        val adult = PersonProfile.classify(
            PersonProfile.Signals(
                faceAreaRatio = 0.1f, skinMeanR = 0.78f, skinMeanG = 0.58f,
                skinMeanB = 0.45f, skinCoverage = 0.12f, faceCount = 1
            )
        )
        assertEquals(PersonAttribute.Auto, adult)
        // 多人 / 无脸 / 无肤色统计一律中性
        assertEquals(
            PersonAttribute.Auto,
            PersonProfile.classify(
                PersonProfile.Signals(
                    faceAreaRatio = 0.4f, skinMeanR = 0.85f, skinMeanG = 0.68f,
                    skinMeanB = 0.58f, skinCoverage = 0.35f, faceCount = 3
                )
            )
        )
        assertEquals(PersonAttribute.Auto, PersonProfile.classify(PersonProfile.Signals()))
    }

    @Test
    fun manualOverrideWinsOverHeuristic() {
        val childSignals = PersonProfile.Signals(
            faceAreaRatio = 0.4f, skinMeanR = 0.85f, skinMeanG = 0.68f,
            skinMeanB = 0.58f, skinCoverage = 0.35f, faceCount = 1
        )
        assertEquals(
            PersonAttribute.Male,
            PersonProfile.resolve(PersonAttribute.Male, childSignals)
        )
        assertEquals(
            PersonAttribute.Child,
            PersonProfile.resolve(PersonAttribute.Auto, childSignals)
        )
        assertEquals(PersonAttribute.Auto, PersonProfile.resolve(PersonAttribute.Auto, null))
    }

    @Test
    fun oneClickOnlyRaisesAndScalesByAttribute() {
        val base = RetouchState(
            neutralGray = NeutralGrayParams(strength = 0.5f),
            skinBrighten = 0.1f,
            autoBlemish = 0f
        )
        val female = PersonProfile.oneClickRetouch(base, 1f, PersonAttribute.Female)
        val child = PersonProfile.oneClickRetouch(base, 1f, PersonAttribute.Child)
        // 只升不降：基线磨皮 0.5 高于建议值，保持不动
        assertEquals(0.5f, female.neutralGray.strength, 1e-6f)
        assertTrue(female.skinBrighten > base.skinBrighten)
        assertTrue(female.autoBlemish > 0f)
        // 儿童档建议明显弱于女档
        assertTrue(child.skinBrighten < female.skinBrighten)
        assertTrue(child.autoBlemish < female.autoBlemish)
        // 强度 0 = 基线原样
        val zero = PersonProfile.oneClickRetouch(base, 0f, PersonAttribute.Female)
        assertEquals(base.skinBrighten, zero.skinBrighten, 1e-6f)
        assertEquals(base.autoBlemish, zero.autoBlemish, 1e-6f)
    }
}
