package com.example.gplusmobile

import kotlin.math.log10
import kotlin.math.sqrt

internal object AudioMeasurementProcessor {
    const val WINDOW_MS = 100L

    fun rms(samples: ShortArray): Double = sqrt(samples.sumOf {
        val normalized = it / 32768.0
        normalized * normalized
    } / samples.size)

    fun dbfs(rms: Double) = 20 * log10(rms.coerceAtLeast(0.000001))

    fun median(a: Double, b: Double, c: Double) =
        maxOf(minOf(a, b), minOf(maxOf(a, b), c))

    fun medianOfCalibration(samples: DoubleArray): Double {
        samples.sort()
        val middle = samples.size / 2
        return if (samples.size % 2 == 0) (samples[middle - 1] + samples[middle]) / 2 else samples[middle]
    }
}

internal data class AdaptiveVolumeConfig(
    val calibrationSamples: Int = 300,
    val fastAlpha: Double = 0.45,
    val slowAlpha: Double = 0.10,
    val increaseDb: Double = 3.0,
    val decreaseDb: Double = 1.0,
    val attackMs: Long = 300,
    val releaseMs: Long = 3_000,
    val increaseCooldownMs: Long = 1_000,
    val decreaseCooldownMs: Long = 3_000,
    val settlingMs: Long = 650,
    val quietCooldownMs: Long = 5_000,
    val minimumVolume: Int = 0,
    val maximumVolume: Int = Int.MAX_VALUE,
    val maxBoostSteps: Int = 3,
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
    var fastEma: Double? = null
        private set
    var slowEma: Double? = null
        private set
    var baseline: Double? = null
        private set
    val delta get() = baseline?.let { reference -> fastEma?.minus(reference) }
    val releaseDelta get() = baseline?.let { reference -> slowEma?.minus(reference) }
    var lastAdjustment: String? = null
        private set
    var calibrationProgress = 0
        private set
    val calibrationTotal get() = config.calibrationSamples
    private val calibration = DoubleArray(config.calibrationSamples)
    private var referenceVolume: Int? = null
    private var quietUntil = 0L
    private var increaseUntil = 0L
    private var decreaseUntil = 0L
    private var settlingUntil = 0L
    private var pendingTarget: Int? = null
    private var attackCeilingDb: Double? = null
    private var previousRaw: Double? = null
    private var secondPreviousRaw: Double? = null
    private var filteredDelta: Double? = null
    private var sampleAt: Long? = null
    private var attackSince: Long? = null
    private var releaseSince: Long? = null

    fun select(next: SoundMode) {
        mode = next
        error = null
        pendingTarget = null
        if (next == SoundMode.ADAPTIVE) resetCalibration()
        if (next == SoundMode.QUIET) quietUntil = 0
    }

    fun resetCalibration() {
        calibrationProgress = 0
        baseline = null
        measured = null
        fastEma = null
        slowEma = null
        referenceVolume = volume?.level
        pendingTarget = null
        attackCeilingDb = null
        increaseUntil = 0
        decreaseUntil = 0
        settlingUntil = 0
        resetEvidence()
    }

    fun forgetVolume() {
        volume = null
        referenceVolume = null
        pendingTarget = null
    }

    fun fail(message: String) {
        select(SoundMode.MANUAL)
        error = message
    }

    fun observe(snapshot: TvVolume, now: Long) {
        val previous = volume
        volume = snapshot
        pendingTarget = null
        if (previous != null && previous != snapshot) {
            quietUntil = now + config.quietCooldownMs
            lastAdjustment = "Change observed on TV · ${previous.level} → ${snapshot.level}"
            if (mode == SoundMode.ADAPTIVE) {
                fail("TV volume or audio output changed. Enable Adaptive Mode to recalibrate.")
            }
        }
        if (referenceVolume == null) referenceVolume = snapshot.level
    }

    fun beginAdjustment(target: Int) {
        pendingTarget = target
        val current = volume?.level ?: return
        if (mode == SoundMode.ADAPTIVE && target > current && attackCeilingDb == null) {
            // Further steps in this episode may use strong noise observed before the first write.
            // TV output heard after that write cannot unlock a higher gain tier.
            attackCeilingDb = filteredDelta
        }
    }

    fun adjusted(snapshot: TvVolume, now: Long) {
        val before = volume?.level
        volume = snapshot
        pendingTarget = null
        if (before == null || before == snapshot.level) return
        lastAdjustment = "${mode.label} · $before → ${snapshot.level}"
        if (mode == SoundMode.QUIET) {
            quietUntil = now + config.quietCooldownMs
        } else if (mode == SoundMode.ADAPTIVE) {
            if (snapshot.level > before) increaseUntil = now + config.increaseCooldownMs
            else decreaseUntil = now + config.decreaseCooldownMs
            settlingUntil = now + config.settlingMs
            resetEvidence()
        }
    }

    fun settling(now: Long) = mode == SoundMode.ADAPTIVE && (pendingTarget != null || now < settlingUntil)
    fun increaseCooldown(now: Long) = (increaseUntil - now).coerceAtLeast(0)
    fun decreaseCooldown(now: Long) = (decreaseUntil - now).coerceAtLeast(0)
    fun quietCooldown(now: Long) = (quietUntil - now).coerceAtLeast(0)

    fun measure(db: Double, now: Long) {
        if (mode != SoundMode.ADAPTIVE || !db.isFinite()) return
        measured = db
        if (volume == null || settling(now)) return
        val last = sampleAt
        if (last != null && now <= last) return
        if (last != null && now - last > MAX_SAMPLE_GAP_MS) resetEvidence()
        sampleAt = now

        val reference = baseline
        if (reference == null) {
            calibration[calibrationProgress++] = db
            if (calibrationProgress == calibration.size) {
                val calibrated = AudioMeasurementProcessor.medianOfCalibration(calibration)
                baseline = calibrated
                fastEma = calibrated
                slowEma = calibrated
                previousRaw = calibrated
                secondPreviousRaw = calibrated
            }
            return
        }

        val first = secondPreviousRaw
        val second = previousRaw
        secondPreviousRaw = second
        previousRaw = db
        if (first == null || second == null) return
        val median = AudioMeasurementProcessor.median(first, second, db)
        val fast = checkNotNull(fastEma)
        val slow = checkNotNull(slowEma)
        fastEma = fast + config.fastAlpha * (median - fast)
        slowEma = slow + config.slowAlpha * (median - slow)
        val rawDelta = median - reference
        filteredDelta = rawDelta

        val threshold = increaseThreshold()
        val attackEvidence = minOf(rawDelta, attackCeilingDb ?: rawDelta)
        attackSince = if (attackEvidence >= threshold) attackSince ?: now else null
        val releaseEvidence = rawDelta <= config.decreaseDb && checkNotNull(releaseDelta) <= config.decreaseDb
        releaseSince = if (releaseEvidence) releaseSince ?: now else null
        if (releaseEvidence) attackCeilingDb = null
    }

    fun target(now: Long): Int? {
        val tv = volume ?: return null
        if (!tv.adjustable || pendingTarget != null) return null
        if (mode == SoundMode.QUIET) {
            return 6.takeIf { quietCooldown(now) == 0L && it in tv.min..tv.max && tv.level != it }
        }
        if (mode != SoundMode.ADAPTIVE || settling(now)) return null
        val last = sampleAt ?: return null
        if (now - last > MAX_SAMPLE_GAP_MS) return null
        val reference = referenceVolume ?: return null
        val increaseDelta = delta ?: return null
        val minimum = maxOf(tv.min, config.minimumVolume, reference)
        val maximum = minOf(tv.max, config.maximumVolume, reference + config.maxBoostSteps)
        return when {
            tv.level < maximum && tv.level + 1 >= minimum && increaseCooldown(now) == 0L &&
                increaseDelta >= increaseThreshold() && sustained(attackSince, last, config.attackMs) -> tv.level + 1
            tv.level > minimum && tv.level - 1 <= maximum && decreaseCooldown(now) == 0L &&
                sustained(releaseSince, last, config.releaseMs) -> tv.level - 1
            else -> null
        }
    }

    private fun increaseThreshold(): Double {
        val reference = referenceVolume ?: return config.increaseDb
        val boost = ((volume?.level ?: reference) - reference).coerceAtLeast(0)
        return config.increaseDb * (1 + boost)
    }

    private fun sustained(since: Long?, now: Long, duration: Long) = since != null && now - since >= duration

    private fun resetEvidence() {
        previousRaw = null
        secondPreviousRaw = null
        filteredDelta = null
        sampleAt = null
        attackSince = null
        releaseSince = null
    }

    companion object {
        private const val MAX_SAMPLE_GAP_MS = 250L
    }
}
