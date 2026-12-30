package com.hifn.pixelcake.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [ParamAdjustRegistry.activate] 的钉子：照片横拖的激活项只能指向已登记规格，
 * 未登记 label 必须无操作（切组后旧滑块的迟到回调不能把横拖指向空气）。
 */
class ParamAdjustTest {

    private fun spec(label: String, value: Float = 0f) = ParamAdjustSpec(
        label = label,
        range = -1f..1f,
        step = 0.01f,
        format = { "%.2f".format(it) },
        apply = { params, _ -> params },
        value = value
    )

    @Test
    fun firstRegistered_becomesActiveByDefault() {
        val registry = ParamAdjustRegistry()
        registry.register(spec("曝光"))
        registry.register(spec("对比度"))
        assertEquals("曝光", registry.activeLabel)
        assertEquals("曝光", registry.activeSpec()?.label)
    }

    @Test
    fun activate_switchesActiveSpec() {
        val registry = ParamAdjustRegistry()
        registry.register(spec("曝光"))
        registry.register(spec("对比度", value = 0.3f))
        assertTrue(registry.activate("对比度"))
        assertEquals("对比度", registry.activeLabel)
        assertEquals(0.3f, registry.activeSpec()!!.value, 1e-6f)
    }

    @Test
    fun activate_unknownLabel_isNoOpAndReturnsFalse() {
        val registry = ParamAdjustRegistry()
        registry.register(spec("曝光"))
        assertFalse(registry.activate("不存在"))
        // 激活项保持原样，横拖不失效
        assertEquals("曝光", registry.activeLabel)
    }

    @Test
    fun activate_beforeAnyRegister_returnsFalse() {
        val registry = ParamAdjustRegistry()
        assertFalse(registry.activate("曝光"))
        assertNull(registry.activeLabel)
        assertNull(registry.activeSpec())
    }

    @Test
    fun activate_currentLabel_isIdempotent() {
        val registry = ParamAdjustRegistry()
        registry.register(spec("曝光"))
        assertTrue(registry.activate("曝光"))
        assertEquals("曝光", registry.activeLabel)
    }

    @Test
    fun reRegister_doesNotStealActivation() {
        // EditSlider 每次重组都会用最新值重新登记：刷新规格不能把激活项抢回去
        val registry = ParamAdjustRegistry()
        registry.register(spec("曝光"))
        registry.register(spec("对比度"))
        assertTrue(registry.activate("对比度"))
        registry.register(spec("曝光", value = 0.5f))
        assertEquals("对比度", registry.activeLabel)
        assertEquals(0.5f, registry.specs["曝光"]!!.value, 1e-6f)
    }
}
