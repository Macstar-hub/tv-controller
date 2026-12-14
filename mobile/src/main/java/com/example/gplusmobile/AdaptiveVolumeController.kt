package com.example.gplusmobile

import kotlin.math.log10
import kotlin.math.sqrt

internal object AudioMeasurementProcessor {
    fun rms(samples: ShortArray): Double = sqrt(samples.sumOf {
        val normalized = it / 32768.0
        normalized * normalized
    } / samples.size)

    fun dbfs(rms: Double) = 20 * log10(rms.coerceAtLeast(0.000001))

    fun median(values: Collection<Double>): Double {
        val sorted = values.sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 0) (sorted[middle - 1] + sorted[middle]) / 2 else sorted[middle]
    }
}

internal data class AdaptiveVolumeConfig(
    val calibrationSamples: Int = 30,
    val alpha: Double = 0.15,
    val increaseDb: Double = 5.0,
    val decreaseDb: Double = 2.0,
    val cooldownMs: Long = 5_000,
    val minimumVolume: Int = 0,
    val maximumVolume: Int = Int.MAX_VALUE,
)

internal enum class SoundMode(val label: String) { MANUAL("Manual"), QUIET("Quiet"), ADAPTIVE("Adaptive") }

internal data class TvVolume(val level: Int, val min: Int, val max: Int, val adjustable: Boolean)

internal class AdaptiveVolumeController(private val config: AdaptiveVolumeConfig = AdaptiveVolumeConfig()) {
    var mode = SoundMode.MANUAL
        private set
    var error: String? = null
        private set
    var volume: TvVolume? = null
        private set
    var measured: Double? = null
        private set
    var smoothed: Double? = null
        private set
    var baseline: Double? = null
        private set
    val delta get() = baseline?.let { reference -> smoothed?.minus(reference) }
    var lastAdjustment: String? = null
        private set
    val calibrationProgress get() = calibration.size
    val calibrationTotal get() = config.calibrationSamples
    private val calibration = mutableListOf<Double>()
    private val recent = ArrayDeque<Double>()
    private var referenceVolume: Int? = null
    private var cooldownUntil = 0L

    fun select(next: SoundMode) {
        mode = next
        error = null
        if (next == SoundMode.ADAPTIVE) resetCalibration()
        if (next == SoundMode.QUIET) cooldownUntil = 0
    }

    fun resetCalibration() {
        calibration.clear()
        recent.clear()
        baseline = null
        measured = null
        smoothed = null
        referenceVolume = volume?.level
    }

    fun forgetVolume() {
        volume = null
        referenceVolume = null
    }

    fun fail(message: String) {
        select(SoundMode.MANUAL)
        error = message
    }

    fun observe(snapshot: TvVolume, now: Long) {
        val previous = volume
        volume = snapshot
        if (previous != null && previous != snapshot) {
            cooldownUntil = now + config.cooldownMs
            lastAdjustment = "Change observed on TV · ${previous.level} → ${snapshot.level}"
            if (mode == SoundMode.ADAPTIVE) {
                fail("TV volume or audio output changed. Enable Adaptive Mode to recalibrate.")
            }
        }
        if (referenceVolume == null) referenceVolume = snapshot.level
    }

    fun adjusted(snapshot: TvVolume, now: Long, reason: String) {
        val before = volume?.level
        volume = snapshot
        if (before != snapshot.level) {
            cooldownUntil = now + config.cooldownMs
            lastAdjustment = "$reason · ${before ?: "?"} → ${snapshot.level}"
        }
    }

    fun cooldown(now: Long) = (cooldownUntil - now).coerceIn(0, config.cooldownMs)

    fun measure(db: Double) {
        if (mode != SoundMode.ADAPTIVE || volume == null) return
        measured = db
        if (recent.size == 5) recent.removeFirst()
        recent.addLast(db)
        val median = AudioMeasurementProcessor.median(recent)
        smoothed = smoothed?.let { it + config.alpha * (median - it) } ?: median
        if (baseline == null) {
            calibration.add(db)
            if (calibration.size == config.calibrationSamples) {
                baseline = AudioMeasurementProcessor.median(calibration)
                recent.clear()
                smoothed = baseline
            }
        }
    }

    fun target(now: Long): Int? {
        val tv = volume ?: return null
        if (!tv.adjustable || cooldown(now) > 0) return null
        if (mode == SoundMode.QUIET) return 6.takeIf { it in tv.min..tv.max && tv.level != it }
        if (mode != SoundMode.ADAPTIVE) return null
        val noise = delta ?: return null
        val reference = referenceVolume ?: return null
        val minimum = maxOf(tv.min, config.minimumVolume, reference)
        // The microphone also hears the TV. Cap each noise episode at one step above its calibrated level.
        val maximum = minOf(tv.max, config.maximumVolume, reference + 1)
        return when {
            noise > config.increaseDb && tv.level < maximum -> tv.level + 1
            noise < config.decreaseDb && tv.level > minimum -> tv.level - 1
            else -> null
        }
    }
}
