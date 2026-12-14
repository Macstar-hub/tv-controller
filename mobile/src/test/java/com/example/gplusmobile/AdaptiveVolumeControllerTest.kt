package com.example.gplusmobile

import org.junit.Assert.*
import org.junit.Test

class AdaptiveVolumeControllerTest {
    private val tv = TvVolume(8, 0, 15, true)
    private val config = AdaptiveVolumeConfig(calibrationSamples = 3, alpha = 1.0)

    @Test
    fun pcmRmsAndDecibels() {
        assertEquals(0.5, AudioMeasurementProcessor.rms(shortArrayOf(16384, -16384)), 0.00001)
        assertEquals(1.0, AudioMeasurementProcessor.rms(shortArrayOf(Short.MIN_VALUE)), 0.0)
        assertEquals(-6.0206, AudioMeasurementProcessor.dbfs(0.5), 0.0001)
        assertEquals(-120.0, AudioMeasurementProcessor.dbfs(0.0), 0.00001)
    }

    @Test
    fun medianRejectsTransientsAndSupportsEvenWindows() {
        assertEquals(-45.0, AudioMeasurementProcessor.median(listOf(-46.0, -4.0, -45.0)), 0.0)
        assertEquals(-45.0, AudioMeasurementProcessor.median(listOf(-46.0, -44.0)), 0.0)
    }

    @Test
    fun sessionUsesMedianBaselineAndSmoothsWithEma() {
        val controller = AdaptiveVolumeController(config.copy(alpha = 0.15))
        controller.observe(tv, 0)
        controller.select(SoundMode.ADAPTIVE)
        controller.measure(-50.0)
        controller.measure(-10.0)
        assertNull(controller.baseline)
        assertNull(controller.target(0))
        controller.measure(-48.0)
        assertEquals(-48.0, controller.baseline!!, 0.0)
        controller.measure(-38.0)
        assertEquals(-46.5, controller.smoothed!!, 0.00001)
        controller.resetCalibration()
        assertNull(controller.baseline)
        assertEquals(0, controller.calibrationProgress)
    }

    @Test
    fun thresholdsAreStrictAndCooldownPreventsAnImmediateReversal() {
        val controller = calibrated()
        measure(controller, -45.0)
        assertNull(controller.target(0))
        measure(controller, -44.9)
        assertEquals(9, controller.target(0))
        controller.adjusted(tv.copy(level = 9), 100, "Adaptive")

        measure(controller, -42.0)
        assertNull("TV output cannot cause a second raise", controller.target(5_100))
        measure(controller, -48.0)
        assertNull("Exact decrease threshold is in the deadband", controller.target(5_100))
        measure(controller, -48.1)
        assertNull(controller.target(5_099))
        assertEquals(8, controller.target(5_100))
        controller.adjusted(tv, 5_100, "Adaptive")
        assertNull(controller.target(10_100))
        assertEquals(-50.0, controller.baseline!!, 0.0)
    }

    @Test
    fun controllerHonorsConfiguredAndAdvertisedVolumeLimits() {
        val configuredCap = calibrated(config.copy(maximumVolume = 8))
        measure(configuredCap, -35.0)
        assertNull(configuredCap.target(0))

        val actualCap = calibrated(snapshot = tv.copy(max = 8))
        measure(actualCap, -35.0)
        assertNull(actualCap.target(0))

        val floor = calibrated(config.copy(minimumVolume = 9))
        floor.adjusted(tv.copy(level = 9), 0, "Adaptive")
        measure(floor, -55.0)
        assertNull(floor.target(5_000))
    }

    @Test
    fun quietIsExclusiveAndRequiresNativeVolumeSix() {
        val controller = calibrated()
        measure(controller, -35.0)
        controller.select(SoundMode.QUIET)
        assertEquals(SoundMode.QUIET, controller.mode)
        assertEquals(6, controller.target(0))
        controller.adjusted(tv.copy(level = 6), 0, "Quiet")
        measure(controller, -25.0)
        assertNull(controller.target(5_000))
        controller.observe(tv, 6_000)
        assertNull(controller.target(10_999))
        assertEquals(6, controller.target(11_000))
        controller.select(SoundMode.MANUAL)
        assertNull(controller.target(11_000))
        assertEquals(8, controller.volume?.level)

        controller.observe(tv.copy(min = 7), 12_000)
        controller.select(SoundMode.QUIET)
        assertNull(controller.target(12_000))
    }

    @Test
    fun adaptiveMustBeExplicitlyEnabledAndStartsWithFreshCalibration() {
        val controller = calibrated()
        controller.select(SoundMode.MANUAL)
        assertEquals(tv, controller.volume)
        measure(controller, -25.0)
        assertNull(controller.target(0))
        controller.select(SoundMode.QUIET)
        controller.select(SoundMode.ADAPTIVE)
        assertNull(controller.baseline)
        assertNull(controller.target(0))
    }

    @Test
    fun aManualTvChangeStopsAdaptiveAndKeepsTheUsersLevel() {
        val controller = calibrated()
        measure(controller, -35.0)
        controller.observe(tv.copy(level = 10), 100)
        assertEquals(SoundMode.MANUAL, controller.mode)
        assertEquals(10, controller.volume?.level)
        assertNotNull(controller.error)
        assertNull(controller.target(10_000))
    }

    @Test
    fun permissionFailureLeavesManualModeWithAnExplicitError() {
        val controller = calibrated()
        controller.fail("Microphone permission is required")
        assertEquals(SoundMode.MANUAL, controller.mode)
        assertEquals("Microphone permission is required", controller.error)
        assertNull(controller.target(0))
        controller.select(SoundMode.ADAPTIVE)
        assertNull(controller.error)
    }

    @Test
    fun missingTvStatePreventsCalibrationOrCommandsAndDisconnectClearsStaleVolume() {
        val controller = AdaptiveVolumeController(config)
        controller.select(SoundMode.ADAPTIVE)
        measure(controller, -50.0)
        assertEquals(0, controller.calibrationProgress)
        assertNull(controller.target(0))
        controller.observe(tv, 0)
        controller.forgetVolume()
        controller.fail("Could not reach the TV")
        assertNull(controller.volume)
        assertEquals(SoundMode.MANUAL, controller.mode)
        assertEquals("Could not reach the TV", controller.error)
        assertNull(controller.target(0))
    }

    private fun calibrated(settings: AdaptiveVolumeConfig = config, snapshot: TvVolume = tv) =
        AdaptiveVolumeController(settings).apply {
            observe(snapshot, 0)
            select(SoundMode.ADAPTIVE)
            repeat(settings.calibrationSamples) { measure(-50.0) }
        }

    private fun measure(controller: AdaptiveVolumeController, db: Double) {
        repeat(5) { controller.measure(db) }
    }
}
