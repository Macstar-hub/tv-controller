package com.example.gplusmobile

import android.view.Surface
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PointerMotionTest {
    private val start = 1_000_000_000L

    @Test
    fun portraitMapsGyroscopeRotationToRelativeMouseMovement() {
        val motion = PointerMotion()
        assertNull(motion.sample(start, 0f, 0f, Surface.ROTATION_0))
        assertEquals(PointerMotion.Move(17, -17), motion.sample(start + 20_000_000, 1f, -1f, Surface.ROTATION_0))
    }

    @Test
    fun landscapeRemapsAxesAndChangingOrientationClearsMovement() {
        val motion = PointerMotion()
        motion.sample(start, 0f, 0f, Surface.ROTATION_0)
        assertNull(motion.sample(start + 20_000_000, 1f, -1f, Surface.ROTATION_90))
        assertEquals(PointerMotion.Move(17, 17), motion.sample(start + 40_000_000, 1f, -1f, Surface.ROTATION_90))
    }

    @Test
    fun ignoresDriftAndDoesNotJumpAfterSensorGap() {
        val motion = PointerMotion()
        motion.sample(start, 0f, 0f, Surface.ROTATION_0)
        assertNull(motion.sample(start + 20_000_000, 0.02f, -0.02f, Surface.ROTATION_0))
        assertNull(motion.sample(start + 500_000_000, 1f, -1f, Surface.ROTATION_0))
        assertEquals(PointerMotion.Move(17, -17), motion.sample(start + 520_000_000, 1f, -1f, Surface.ROTATION_0))
    }

    @Test
    fun combinesFastSamplesAndLimitsDeltaToOneSignedByte() {
        val motion = PointerMotion()
        motion.sample(start, 0f, 0f, Surface.ROTATION_0)
        assertNull(motion.sample(start + 10_000_000, 10f, -10f, Surface.ROTATION_0))
        assertEquals(PointerMotion.Move(127, -127), motion.sample(start + 20_000_000, 10f, -10f, Surface.ROTATION_0))
        assertNull(motion.sample(start + 40_000_000, 0f, 0f, Surface.ROTATION_0))
    }

    @Test
    fun bootMouseAndReportModeSystemControlShareAnIdButHaveDifferentPayloads() {
        assertEquals(2, DpadReports.mouseReportId(bootMode = true))
        assertEquals(3, DpadReports.mouseReportId(bootMode = false))
        assertArrayEquals(byteArrayOf(0, 0, 0), DpadReports.neutralInput(2, bootMode = true))
        assertArrayEquals(byteArrayOf(0), DpadReports.neutralInput(2, bootMode = false))
        assertNull(DpadReports.neutralInput(3, bootMode = true))
        assertEquals(DpadReports.KEYBOARD, DpadReports.press(DpadKey.OK, bootMode = true).reportId)
    }

    @Test
    fun mouseClickSetsThePrimaryButtonBitWithoutMovingThePointer() {
        assertArrayEquals(byteArrayOf(1, 0, 0), DpadReports.mouse(0, 0, primaryDown = true))
        assertArrayEquals(byteArrayOf(0, 0, 0), DpadReports.mouse(0, 0))
    }

    @Test
    fun mouseReportKeepsButtonsReleasedAndKeyboardReportsKeepTheirFormat() {
        assertArrayEquals(byteArrayOf(0, -127, 127), DpadReports.mouse(-900, 900))
        assertArrayEquals(byteArrayOf(0, 0, 0), DpadReports.neutralInput(DpadReports.MOUSE, bootMode = false))
        assertEquals(DpadReports.SYSTEM_CONTROL, DpadReports.press(DpadKey.OK, bootMode = false).reportId)
        assertEquals(8, DpadReports.press(DpadKey.UP, bootMode = false).down.size)
    }
}
