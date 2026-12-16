package com.example.gplusmobile

import org.junit.Assert.*
import org.junit.Test

class AdaptiveVolumeControllerTest {
    private val tv = TvVolume(8, 0, 15, true)
    private val config = AdaptiveVolumeConfig(calibrationSamples = 3)

    @Test
    fun pcmRmsAndDecibels() {
        assertEquals(0.5, AudioMeasurementProcessor.rms(shortArrayOf(16384, -16384)), 0.00001)
        assertEquals(1.0, AudioMeasurementProcessor.rms(shortArrayOf(Short.MIN_VALUE)), 0.0)
        assertEquals(-6.0206, AudioMeasurementProcessor.dbfs(0.5), 0.0001)
        assertEquals(-120.0, AudioMeasurementProcessor.dbfs(0.0), 0.00001)
    }

    @Test
    fun calibrationUsesMedianAndSeedsBothEstimators() {
        val rig = Rig()
        rig.sample(-50.0)
        rig.sample(-12.0)
        assertNull(rig.controller.baseline)
        assertNull(rig.target())
        rig.sample(-48.0)
        assertEquals(-48.0, rig.controller.baseline!!, 0.0)
        rig.sample(-38.0, count = 2)
        assertEquals(-43.5, rig.controller.fastEma!!, 0.00001)
        assertEquals(-47.0, rig.controller.slowEma!!, 0.00001)
        rig.controller.resetCalibration()
        assertNull(rig.controller.fastEma)
        assertEquals(0, rig.controller.calibrationProgress)
    }

    @Test
    fun fastAttackRequires300MillisecondsOfMedianEvidenceAndUsesTheFastEma() {
        val rig = calibrated()
        rig.sample(-44.0, count = 4)
        assertNull(rig.target())
        // The second high sample establishes the median and the fifth completes 300 ms.
        rig.sample(-44.0)
        assertEquals(9, rig.target())
        assertTrue(rig.controller.delta!! >= 3)
        assertTrue(rig.controller.releaseDelta!! < 3)
        rig.controller.beginAdjustment(9)
        assertNull(rig.target())
    }

    @Test
    fun isolatedTransientAndInterruptedEvidenceCannotTriggerIncrease() {
        val rig = calibrated()
        rig.sample(-10.0)
        rig.sample(-50.0, count = 6)
        assertEquals(0.0, rig.controller.delta!!, 0.0)
        assertNull(rig.target())

        rig.sample(-40.0, count = 4)
        rig.now += 400
        assertNull(rig.target())
        rig.sample(-40.0, count = 4)
        assertNull(rig.target())
        rig.sample(-40.0, count = 2)
        assertEquals(9, rig.target())
    }

    @Test
    fun settlingFreezesEstimatorsAndTvFeedbackCannotUnlockExtraBoost() {
        val rig = calibrated()
        rig.sample(-46.0, count = 7)
        rig.adjust(9)
        val before = rig.controller.fastEma
        assertTrue(rig.controller.settling(rig.now))
        rig.sample(-29.0, count = 6)
        assertEquals(-29.0, rig.controller.measured!!, 0.0)
        assertEquals(before, rig.controller.fastEma)
        assertNull(rig.target())
        rig.sample(-29.0, count = 30)
        assertFalse(rig.controller.settling(rig.now))
        assertEquals(0L, rig.controller.increaseCooldown(rig.now))
        assertEquals(-50.0, rig.controller.baseline!!, 0.0)
        assertNull(rig.target())
    }

    @Test
    fun stronglyElevatedNoiseAllowsOneStepAtATimeWithOneSecondCooldownAndABoostCap() {
        val rig = calibrated(config.copy(settlingMs = 0))
        rig.sample(-37.0, count = 6)
        rig.adjust(9)
        rig.sample(-37.0, count = 9)
        assertNull(rig.target())
        assertEquals(100L, rig.controller.increaseCooldown(rig.now))
        assertEquals(0L, rig.controller.decreaseCooldown(rig.now))
        rig.sample(-37.0)
        rig.adjust(10)
        rig.sample(-37.0, count = 10)
        rig.adjust(11)
        rig.sample(-30.0, count = 30)
        assertNull(rig.target())
        assertEquals(11, rig.controller.volume?.level)
    }

    @Test
    fun slowReleaseRequiresThreeSecondsOfLowerNoiseAndDecreasesGradually() {
        val rig = calibrated(config.copy(slowAlpha = 1.0, settlingMs = 0))
        rig.sample(-36.0, count = 7)
        rig.adjust(9)
        rig.sample(-36.0, count = 10)
        rig.adjust(10)

        // The first complete low median after settling is the third sample.
        rig.sample(-50.0, count = 32)
        assertNull(rig.target())
        rig.sample(-50.0)
        rig.adjust(9)
        assertEquals(3_000L, rig.controller.decreaseCooldown(rig.now))
        assertEquals(0L, rig.controller.increaseCooldown(rig.now))
        rig.sample(-50.0, count = 32)
        assertNull(rig.target())
        rig.sample(-50.0)
        rig.adjust(8)
        rig.sample(-59.0, count = 60)
        assertNull(rig.target())
    }

    @Test
    fun briefPauseInNoiseDoesNotTriggerSlowReleaseAtDefaultAlpha() {
        val rig = calibrated()
        rig.sample(-46.0, count = 30)
        rig.adjust(9)
        rig.sample(-50.0, count = 15)
        assertTrue(rig.controller.releaseDelta!! > 1)
        assertNull(rig.target())
        rig.sample(-46.0, count = 10)
        assertNull(rig.target())
    }

    @Test
    fun defaultSlowEstimatorMustReachThresholdBeforeReleaseTimerStarts() {
        val rig = calibrated()
        rig.sample(-46.0, count = 20)
        rig.adjust(9)
        while (rig.controller.releaseDelta!! > 1 && rig.now < 10_000) {
            rig.sample(-50.0)
            assertNull(rig.target())
        }
        assertTrue(rig.controller.releaseDelta!! <= 1)
        rig.sample(-50.0, count = 29)
        assertNull(rig.target())
        rig.sample(-50.0)
        assertEquals(8, rig.target())
    }

    @Test
    fun increaseCanResumeWhileDecreaseIsOnCooldown() {
        val rig = calibrated(config.copy(slowAlpha = 1.0, settlingMs = 0))
        rig.sample(-40.0, count = 6)
        rig.adjust(9)
        rig.sample(-50.0, count = 33)
        rig.adjust(8)
        rig.sample(-40.0, count = 6)
        assertTrue(rig.controller.decreaseCooldown(rig.now) > 0)
        assertEquals(9, rig.target())
    }

    @Test
    fun volumeTargetsRespectNativeAndConfiguredLimits() {
        for (rig in listOf(
            calibrated(snapshot = tv.copy(max = 8)),
            calibrated(config.copy(maximumVolume = 8)),
            calibrated(config.copy(minimumVolume = 10)),
            calibrated(snapshot = tv.copy(adjustable = false)),
        )) {
            rig.sample(-30.0, count = 30)
            assertNull(rig.target())
        }
        val floor = calibrated(config.copy(minimumVolume = 9, slowAlpha = 1.0))
        floor.controller.adjusted(tv.copy(level = 9), floor.now)
        floor.sample(-60.0, count = 70)
        assertNull(floor.target())
    }

    @Test
    fun quietSetsNativeSixExclusivelyAndWaitsBeforeRestoringIt() {
        val rig = calibrated()
        rig.sample(-39.0, count = 7)
        rig.controller.select(SoundMode.QUIET)
        rig.adjust(6)
        rig.sample(-25.0, count = 10)
        rig.controller.observe(tv, rig.now)
        assertEquals(5_000L, rig.controller.quietCooldown(rig.now))
        rig.now += 4_999
        assertNull(rig.target())
        rig.now++
        assertEquals(6, rig.target())
        rig.controller.select(SoundMode.MANUAL)
        assertEquals(8, rig.controller.volume?.level)
        assertNull(rig.target())
        rig.controller.observe(tv.copy(min = 7), rig.now)
        rig.controller.select(SoundMode.QUIET)
        assertNull(rig.target())
    }

    @Test
    fun disablingAdaptiveLeavesVolumeAndReenablingRequiresFreshCalibration() {
        val rig = calibrated()
        rig.controller.select(SoundMode.MANUAL)
        rig.sample(-24.0, count = 10)
        assertEquals(tv, rig.controller.volume)
        assertNull(rig.target())
        rig.controller.select(SoundMode.QUIET)
        rig.controller.select(SoundMode.ADAPTIVE)
        assertNull(rig.controller.baseline)
        assertNull(rig.target())
    }

    @Test
    fun observedManualOrCompetingWriteStopsAdaptiveAndKeepsTheUsersLevel() {
        val rig = calibrated()
        rig.sample(-36.0, count = 7)
        rig.controller.beginAdjustment(9)
        rig.controller.observe(tv.copy(level = 10), rig.now)
        assertEquals(SoundMode.MANUAL, rig.controller.mode)
        assertEquals(10, rig.controller.volume?.level)
        assertNotNull(rig.controller.error)
        assertNull(rig.target())
    }

    @Test
    fun microphoneFailureAndPermissionDenialLeaveManualModeWithExplicitError() {
        for (message in listOf("Microphone recording failed", "Microphone permission is required")) {
            val rig = calibrated()
            rig.sample(-37.0, count = 6)
            rig.controller.fail(message)
            assertEquals(SoundMode.MANUAL, rig.controller.mode)
            assertEquals(message, rig.controller.error)
            assertNull(rig.target())
        }
    }

    @Test
    fun missingTvStatePreventsCalibrationAndDisconnectClearsStaleVolume() {
        val rig = Rig(snapshot = null)
        rig.sample(-50.0, count = 5)
        assertEquals(0, rig.controller.calibrationProgress)
        assertNull(rig.target())
        rig.controller.observe(tv, rig.now)
        rig.controller.forgetVolume()
        rig.controller.fail("Could not reach the TV")
        assertNull(rig.controller.volume)
        assertEquals(SoundMode.MANUAL, rig.controller.mode)
        assertEquals("Could not reach the TV", rig.controller.error)
        assertNull(rig.target())
    }

    @Test
    fun decisionExplainsCalibrationThresholdAndPendingTvWrite() {
        val rig = Rig()
        rig.sample(-50.0)
        assertEquals("Calibrating baseline", rig.controller.decision(rig.now).reason)
        rig.sample(-50.0, count = 2)
        assertEquals("Noise below increase threshold", rig.controller.decision(rig.now).reason)
        rig.sample(-40.0, count = 2)
        assertEquals("Waiting for sustained increase", rig.controller.decision(rig.now).reason)
        rig.sample(-40.0, count = 3)
        assertEquals(9, rig.controller.decision(rig.now).target)
        rig.controller.beginAdjustment(9)
        assertEquals("Waiting for volume write acknowledgement", rig.controller.decision(rig.now).reason)
    }

    @Test
    fun tenStepSettingCanReachItsCapAndGraduallyReturnToCalibration() {
        val rig = calibrated(config.copy(settlingMs = 0), tv.copy(max = 100))
        rig.controller.maxBoostSteps = 10
        rig.sample(-37.0, count = 6)
        for (next in 9..18) {
            rig.adjust(next)
            rig.sample(-37.0, count = 10)
        }
        assertNull(rig.target())
        assertEquals(18, rig.controller.volume?.level)

        rig.sample(-52.0, count = 60)
        for (next in 17 downTo 8) {
            rig.adjust(next)
            rig.sample(-52.0, count = 32)
            assertNull(rig.target())
            rig.sample(-52.0)
        }
        assertNull(rig.target())
        assertEquals(8, rig.controller.volume?.level)
    }

    @Test
    fun loweringAnActiveBoostLimitReturnsOneStepAtATimeEvenWhileNoiseIsHigh() {
        val rig = calibrated(config.copy(settlingMs = 0))
        rig.sample(-37.0, count = 6)
        for (next in 9..11) {
            rig.adjust(next)
            rig.sample(-37.0, count = 10)
        }

        rig.controller.maxBoostSteps = 1
        rig.adjust(10)
        rig.sample(-37.0, count = 29)
        assertNull(rig.target())
        rig.sample(-37.0)
        rig.adjust(9)
        rig.sample(-37.0, count = 40)
        assertNull(rig.target())
    }

    @Test
    fun shortMedianRiseDoesNotResetSlowReleaseWhenTheSlowEstimateRemainsLow() {
        val rig = calibrated(config.copy(settlingMs = 0))
        rig.sample(-46.0, count = 6)
        rig.adjust(9)
        rig.sample(-55.0, count = 18)
        rig.sample(-48.0, count = 2)
        assertTrue(rig.controller.releaseDelta!! <= 1)
        while (rig.target() == null && rig.now < 5_500) rig.sample(-55.0)
        assertEquals(8, rig.target())
    }

    private fun calibrated(settings: AdaptiveVolumeConfig = config, snapshot: TvVolume = tv) =
        Rig(settings, snapshot).apply { sample(-50.0, settings.calibrationSamples) }

    private inner class Rig(settings: AdaptiveVolumeConfig = config, snapshot: TvVolume? = tv) {
        var now = 0L
        val controller = AdaptiveVolumeController(settings).apply {
            if (snapshot != null) observe(snapshot, 0)
            select(SoundMode.ADAPTIVE)
        }

        fun sample(level: Double, count: Int = 1) {
            repeat(count) {
                now += 100
                controller.measure(level, now)
            }
        }

        fun target() = controller.target(now)

        fun adjust(level: Int) {
            assertEquals(level, target())
            controller.beginAdjustment(level)
            controller.adjusted(checkNotNull(controller.volume).copy(level = level), now)
        }
    }
}
