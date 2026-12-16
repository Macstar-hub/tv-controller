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
    val maxBoostSteps: Int = AdaptiveVolumeController.DEFAULT_BOOST_STEPS,
)

internal enum class SoundMode(val label: String) { MANUAL("Manual"), QUIET("Quiet"), ADAPTIVE("Adaptive") }

internal data class VolumeDecision(val reason: String, val target: Int? = null)

internal data class TvVolume(val level: Int, val min: Int, val max: Int, val adjustable: Boolean)

internal class AdaptiveVolumeController(private val config: AdaptiveVolumeConfig = AdaptiveVolumeConfig()) {
    var maxBoostSteps = config.maxBoostSteps.coerceIn(BOOST_STEPS_RANGE)
        set(value) {
            field = value.coerceIn(BOOST_STEPS_RANGE)
        }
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
        val releaseEvidence = checkNotNull(releaseDelta) <= config.decreaseDb
        releaseSince = if (releaseEvidence) releaseSince ?: now else null
        if (rawDelta <= config.decreaseDb && sustained(releaseSince, now, config.releaseMs)) {
            attackCeilingDb = null
        }
    }

    fun target(now: Long) = decision(now).target

    fun decision(now: Long): VolumeDecision {
        if (mode == SoundMode.MANUAL) return VolumeDecision("Manual mode")
        val tv = volume ?: return VolumeDecision("Waiting for TV volume readback")
        if (!tv.adjustable) return VolumeDecision("TV volume is fixed")
        if (pendingTarget != null) return VolumeDecision("Waiting for volume write acknowledgement")
        if (mode == SoundMode.QUIET) return when {
            6 !in tv.min..tv.max -> VolumeDecision("Quiet volume outside TV range")
            tv.level == 6 -> VolumeDecision("Already at Quiet volume")
            quietCooldown(now) > 0L -> VolumeDecision("Quiet cooldown")
            else -> VolumeDecision("Set Quiet volume", 6)
        }

        if (settling(now)) return VolumeDecision("Settling after TV volume change")
        if (baseline == null) return VolumeDecision("Calibrating baseline")
        val last = sampleAt ?: return VolumeDecision("Waiting for fresh microphone samples")
        if (now - last > MAX_SAMPLE_GAP_MS) return VolumeDecision("Waiting for fresh microphone samples")
        val reference = referenceVolume ?: return VolumeDecision("Waiting for TV reference volume")
        val increaseDelta = delta ?: return VolumeDecision("Waiting for fast estimate")
        val minimum = maxOf(tv.min, config.minimumVolume, reference)
        val maximum = minOf(tv.max, config.maximumVolume, reference + maxBoostSteps)
        val canIncrease = tv.level < maximum && tv.level + 1 >= minimum
        val canDecrease = tv.level > minimum && tv.level - 1 <= maximum
        val threshold = increaseThreshold()

        if (tv.level > maximum && tv.level > minimum) {
            return if (decreaseCooldown(now) == 0L) VolumeDecision("Return to selected boost limit", tv.level - 1)
            else VolumeDecision("Decrease cooldown")
        }

        if (canIncrease && increaseCooldown(now) == 0L && increaseDelta >= threshold &&
            sustained(attackSince, last, config.attackMs)
        ) return VolumeDecision("Sustained noise qualifies for increase", tv.level + 1)
        if (canDecrease && decreaseCooldown(now) == 0L && sustained(releaseSince, last, config.releaseMs)) {
            return VolumeDecision("Sustained lower noise qualifies for decrease", tv.level - 1)
        }

        return VolumeDecision(when {
            attackSince != null || increaseDelta >= threshold -> when {
                !canIncrease && tv.level >= reference + maxBoostSteps -> "At selected boost limit (+${maxBoostSteps} steps)"
                !canIncrease -> "Increase blocked by TV volume limits"
                increaseCooldown(now) > 0L -> "Increase cooldown"
                attackCeilingDb?.let { it < threshold } == true -> "Increase blocked by feedback guard"
                attackSince == null -> "Median level below increase threshold"
                increaseDelta < threshold -> "Fast estimate below increase threshold"
                else -> "Waiting for sustained increase"
            }
            releaseSince != null && canDecrease && decreaseCooldown(now) > 0L -> "Decrease cooldown"
            releaseSince != null && canDecrease -> "Waiting for sustained lower noise"
            releaseSince != null -> "At calibration volume or decrease limit"
            else -> "Noise below increase threshold"
        })
    }

    fun increaseThreshold(): Double {
        val reference = referenceVolume ?: return config.increaseDb
        val boost = ((volume?.level ?: reference) - reference).coerceAtLeast(0)
        // Beyond the third tier, sustained strong pre-adjustment evidence can unlock additional steps.
        return config.increaseDb * (1 + boost.coerceAtMost(2))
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
        const val DEFAULT_BOOST_STEPS = 3
        val BOOST_STEPS_RANGE = 1..10
        private const val MAX_SAMPLE_GAP_MS = 250L
    }
}
