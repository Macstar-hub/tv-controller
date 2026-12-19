package com.example.gplusmobile

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

class SoundReferenceTest {
    @Test
    fun clockOffsetUsesDifferentDeviceTimeOriginsAndRejectsSlowRequests() {
        val clock = ReferenceClock()
        clock.observe(9_000_000_000, 9_020_000_000, 2_010_000_000)
        assertEquals(7_000_000_000L, clock.offsetNs)
        assertTrue(clock.valid(9_020_000_000))
        clock.observe(9_040_000_000, 9_300_000_000, 2_100_000_000)
        assertEquals(7_000_000_000L, clock.offsetNs)
        assertFalse(clock.valid(17_000_000_000))
    }

    @Test
    fun timelineDiscardsSamplesOnPacketGap() {
        val timeline = ReferenceTimeline()
        val frame = ShortArray(9_600) { 1_000 }
        repeat(5) { timeline.append(it + 1L, (it + 1L) * 200_000_000, frame) }
        assertNotNull(timeline.window(650_000_000, 800))
        assertTrue(timeline.append(9, 1_800_000_000, frame))
        assertNull(timeline.window(650_000_000, 800))
    }

    @Test
    fun learnsDelayedEchoAndLeavesIndependentRoomNoiseInResidual() {
        val random = Random(53)
        val aec = ReferenceEchoCanceller()
        val lag = 384
        var estimate: EchoEstimate? = null
        repeat(10) {
            val (mic, reference) = signal(random, lag, gain = 0.65, ambient = 0.004)
            estimate = aec.process(mic, reference, ReferenceLevel.of(mic))
        }
        val quiet = checkNotNull(estimate)
        assertTrue(quiet.detail, quiet.reliable)
        assertEquals(48.0, quiet.delayMs, 1.0)
        assertTrue(quiet.reductionDb > 14)
        val (mic, ref) = signal(random, lag, gain = 0.65, ambient = 0.05)
        val noise = checkNotNull(aec.process(mic, ref, ReferenceLevel.of(mic)))
        assertTrue(noise.residual.rms > quiet.residual.rms * 3)
        assertEquals(0.05 / kotlin.math.sqrt(3.0), noise.residual.rms, 0.005)

        aec.clear()
        val (louder, louderRef) = signal(random, lag, gain = 1.2, ambient = 0.004)
        assertFalse(checkNotNull(aec.process(louder, louderRef, ReferenceLevel.of(louder))).reliable)
        repeat(10) {
            val (samples, reference) = signal(random, lag, gain = 1.2, ambient = 0.004)
            estimate = aec.process(samples, reference, ReferenceLevel.of(samples))
        }
        val afterGainChange = checkNotNull(estimate)
        assertTrue(afterGainChange.reliable)
        assertTrue(abs(afterGainChange.residual.rms - quiet.residual.rms) < 0.004)
    }

    @Test
    fun periodicAudioCannotEstablishAnAmbiguousDelay() {
        val nominal = 3_456
        val periodic = FloatArray(5_000) { (0.25 * kotlin.math.sin(it * kotlin.math.PI / 20)).toFloat() }
        val mic = FloatArray(800) { periodic[nominal + it - 480] }
        assertNull(ReferenceEchoCanceller().process(mic, ReferenceWindow(periodic, nominal), ReferenceLevel.of(mic)))
    }

    @Test
    fun policyOnlyProposesAfterSustainedNoiseAndClearsProposalWhenReferenceFails() {
        val policy = ReferenceVolumePolicy(SoundReferenceConfig())
        val tv = TvVolume(12, 0, 100, true)
        val noise = AmbientReading(-42.0, -50.0, "noise")
        for (now in 0L..900L step 100) assertEquals(12, policy.propose(now, tv, noise).target)
        assertEquals(13, policy.propose(1_000, tv, noise).target)
        assertNull(policy.hold("Reference unavailable").target)
        val returned = AmbientReading(-50.0, -50.0, "quiet")
        for (now in 1_100L..3_500L step 100) assertEquals(13, policy.propose(now, tv, returned).target)
        assertEquals(12, policy.propose(3_600, tv, returned).target)
    }

    private fun signal(random: Random, lag: Int, gain: Double, ambient: Double): Pair<FloatArray, ReferenceWindow> {
        val nominal = 3_456
        val playback = FloatArray(5_000) { (random.nextDouble(-1.0, 1.0) * 0.24).toFloat() }
        val mic = FloatArray(800) {
            val index = nominal + it - lag
            (gain * playback[index] + 0.12 * playback[index - 8] + random.nextDouble(-ambient, ambient)).toFloat()
        }
        return mic to ReferenceWindow(playback, nominal)
    }
}
