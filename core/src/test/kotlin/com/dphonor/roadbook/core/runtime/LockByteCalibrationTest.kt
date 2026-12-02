package com.dphonor.roadbook.core.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 锁字节两点标定契约单测（对应 qinl CabinCalib 的 lockedValue/unlockedValue）。 */
class LockByteCalibrationTest {

    @Test
    fun uncalibrated_neverGuessesLockState() {
        val calib = LockByteCalibration(InMemoryKeyValueStore())

        // qinl 的默认 0/15 猜测在本项目被明确禁用。
        assertNull(calib.map(0))
        assertNull(calib.map(15))
        assertNull(calib.map(255))
    }

    @Test
    fun twoPointLearning_enablesMapping() {
        val calib = LockByteCalibration(InMemoryKeyValueStore())

        assertTrue(calib.learn(7, expectedLocked = true))
        // 只有单点：仍未完成标定，不得映射。
        assertNull(calib.map(7))

        assertTrue(calib.learn(13, expectedLocked = false))
        assertEquals(true, calib.map(7))
        assertEquals(false, calib.map(13))
        assertNull(calib.map(9))
        assertNull(calib.map(255))
    }

    @Test
    fun rejects255AndOutOfRangeValues() {
        val store = InMemoryKeyValueStore()
        val calib = LockByteCalibration(store)

        assertFalse(calib.learn(255, expectedLocked = true))
        assertFalse(calib.learn(-1, expectedLocked = true))
        assertFalse(calib.learn(256, expectedLocked = false))
        assertNull(store.read(LockByteCalibration.KEY_LOCKED))
        assertNull(store.read(LockByteCalibration.KEY_UNLOCKED))
        assertNull(calib.map(255))
    }

    @Test
    fun conflictingSecondPoint_isRejected() {
        val store = InMemoryKeyValueStore()
        val calib = LockByteCalibration(store)

        assertTrue(calib.learn(7, expectedLocked = true))
        // 7 已被标为 locked，不能再标成 unlocked，否则两点相同。
        assertFalse(calib.learn(7, expectedLocked = false))
        assertNull(store.read(LockByteCalibration.KEY_UNLOCKED))
        assertNull(calib.map(7))

        // 换一个不同的点即可完成标定。
        assertTrue(calib.learn(13, expectedLocked = false))
        assertEquals(true, calib.map(7))
        assertEquals(false, calib.map(13))
    }

    @Test
    fun calibration_persistsAcrossReload() {
        val store = InMemoryKeyValueStore()
        LockByteCalibration(store).apply {
            learn(7, expectedLocked = true)
            learn(13, expectedLocked = false)
        }

        val reloaded = LockByteCalibration(store)
        assertEquals(true, reloaded.map(7))
        assertEquals(false, reloaded.map(13))
        assertEquals("7", store.read(LockByteCalibration.KEY_LOCKED))
        assertEquals("13", store.read(LockByteCalibration.KEY_UNLOCKED))
    }

    @Test
    fun invalidPersistedValue_isTreatedAsUncalibrated() {
        val store = InMemoryKeyValueStore(
            mapOf(
                LockByteCalibration.KEY_LOCKED to "7",
                LockByteCalibration.KEY_UNLOCKED to "255",
            )
        )
        val calib = LockByteCalibration(store)

        assertNull(calib.map(7))
        assertNull(calib.map(255))
    }

    @Test
    fun reset_clearsBothPoints() {
        val store = InMemoryKeyValueStore()
        val calib = LockByteCalibration(store)
        calib.learn(7, expectedLocked = true)
        calib.learn(13, expectedLocked = false)
        assertEquals(true, calib.map(7))

        calib.reset()

        assertNull(calib.map(7))
        assertNull(calib.map(13))
        assertNull(store.read(LockByteCalibration.KEY_LOCKED))
        assertNull(store.read(LockByteCalibration.KEY_UNLOCKED))
    }
}
