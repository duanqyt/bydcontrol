package com.dphonor.roadbook.feature.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * ROADMAP F11：Onboarding 步骤状态机单测。
 */
class OnboardingMachineTest {

    // ---- 顺序前进 ----

    @Test
    fun `next walks five steps in order`() {
        val m = OnboardingMachine()
        assertEquals(OnboardingStep.WELCOME, m.step)
        m.next()
        assertEquals(OnboardingStep.PERMISSIONS, m.step)
        m.next()
        assertEquals(OnboardingStep.QR_AUTH, m.step)
        m.next()
        assertEquals(OnboardingStep.AUTOMATION, m.step)
        m.next()
        assertEquals(OnboardingStep.DONE, m.step)
        assertTrue(m.isDone())
    }

    @Test
    fun `next on done stays done`() {
        val m = OnboardingMachine(OnboardingStep.DONE)
        m.next()
        assertEquals(OnboardingStep.DONE, m.step)
    }

    // ---- 跳过规则 ----

    @Test
    fun `skip allowed on permissions and automation`() {
        val m = OnboardingMachine()
        assertFalse(m.canSkip()) // WELCOME 不可跳
        m.next() // PERMISSIONS
        assertTrue(m.canSkip())
        assertTrue(m.skip())
        assertEquals(OnboardingStep.QR_AUTH, m.step)
        assertFalse(m.canSkip()) // QR_AUTH 不可跳
        m.next() // AUTOMATION
        assertTrue(m.canSkip())
        assertTrue(m.skip())
        assertEquals(OnboardingStep.DONE, m.step)
    }

    @Test
    fun `skip rejected on welcome qr and done`() {
        val m = OnboardingMachine()
        assertFalse(m.skip())
        assertEquals(OnboardingStep.WELCOME, m.step)
        val q = OnboardingMachine(OnboardingStep.QR_AUTH)
        assertFalse(q.skip())
        assertEquals(OnboardingStep.QR_AUTH, q.step)
        val d = OnboardingMachine(OnboardingStep.DONE)
        assertFalse(d.skip())
    }

    // ---- 进度 ----

    @Test
    fun `progress covers full range`() {
        val m = OnboardingMachine()
        assertEquals(1f / 5f, m.progress(), 1e-6f)
        repeat(4) { m.next() }
        assertEquals(5f / 5f, m.progress(), 1e-6f)
    }

    // ---- 默认首启口径 ----

    @Test
    fun `onboarded default false constant`() {
        assertEquals(false, OnboardingPrefs.ONBOARDED_DEFAULT)
    }
}
