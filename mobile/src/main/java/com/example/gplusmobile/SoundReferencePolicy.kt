package com.example.gplusmobile

internal data class SoundReferenceConfig(
    val alpha: Double = 0.18,
    val increaseDb: Double = 5.0,
    val decreaseDb: Double = 2.0,
    val attackMs: Long = 1_000,
    val releaseMs: Long = 2_500,
    val cooldownMs: Long = 2_500,
    val maximumBoost: Int = 3,
    val minimumVolume: Int = 0,
    val maximumVolume: Int = Int.MAX_VALUE,
)

internal data class AmbientReading(val smoothedDb: Double, val floorDb: Double?, val classification: String)

internal class ReferenceAmbientEstimator(private val config: SoundReferenceConfig) {
    private val calibration = DoubleArray(25)
    private var count = 0
    private var floor: Double? = null
    private var smoothed: Double? = null

    fun clear() {
        count = 0
        floor = null
        smoothed = null
    }

    fun update(residual: ReferenceLevel): AmbientReading {
        val db = residual.dbfs
        val filtered = smoothed?.let { it + config.alpha * (db - it) } ?: db
        smoothed = filtered
        if (floor == null) {
            calibration[count++] = db
            if (count == calibration.size) {
                calibration.sort()
                floor = calibration[count / 2].coerceAtLeast(-85.0)
            }
        }
        val baseline = floor
        val label = when {
            baseline == null -> "Calibrating residual floor"
            residual.peak < 0.0003 -> "Silence"
            db - filtered > 6 -> "Transient or rising noise"
            filtered - baseline >= config.increaseDb -> "Elevated residual noise"
            else -> "Quiet / TV playback"
        }
        return AmbientReading(filtered, baseline, label)
    }
}

internal data class ReferenceProposal(val target: Int?, val last: String?, val reason: String)

/** A simulated volume trajectory. This class has no network or TV write access. */
internal class ReferenceVolumePolicy(private val config: SoundReferenceConfig) {
    private var observed: Int? = null
    private var target: Int? = null
    private var lastProposal: String? = null
    private var increaseSince: Long? = null
    private var decreaseSince: Long? = null
    private var previousAt: Long? = null
    private var cooldownUntil = 0L

    fun observeVolume(level: Int) {
        if (level == observed) return
        observed = level
        target = level
        cooldownUntil = 0
        resetEvidence()
    }

    private fun resetEvidence() {
        previousAt = null
        increaseSince = null
        decreaseSince = null
    }

    fun hold(reason: String): ReferenceProposal {
        resetEvidence()
        return ReferenceProposal(null, lastProposal, reason)
    }

    fun propose(nowMs: Long, tv: TvVolume, noise: AmbientReading): ReferenceProposal {
        val baseline = noise.floorDb ?: return hold("Calibrating residual noise floor")
        if (!tv.adjustable) return hold("TV volume is fixed")
        observeVolume(tv.level)
        val current = target ?: tv.level
        val minimum = maxOf(tv.min, config.minimumVolume, tv.level)
        val maximum = minOf(tv.max, config.maximumVolume, tv.level + config.maximumBoost)
        val delta = noise.smoothedDb - baseline
        if (previousAt?.let { nowMs - it > 240 } == true) resetEvidence()
        previousAt = nowMs
        increaseSince = if (delta >= config.increaseDb) increaseSince ?: nowMs else null
        decreaseSince = if (delta <= config.decreaseDb) decreaseSince ?: nowMs else null

        if (nowMs < cooldownUntil) return ReferenceProposal(current, lastProposal, "Proposal cooldown")
        val next = when {
            current < maximum && current + 1 >= minimum &&
                increaseSince?.let { nowMs - it >= config.attackMs } == true -> current + 1
            current > minimum && current - 1 <= maximum &&
                decreaseSince?.let { nowMs - it >= config.releaseMs } == true -> current - 1
            else -> return ReferenceProposal(current, lastProposal, "Waiting for sustained change or at limit")
        }
        val reason = if (next > current) "Sustained residual noise" else "Residual noise returned to baseline"
        target = next
        cooldownUntil = nowMs + config.cooldownMs
        lastProposal = "$current → $next · $reason"
        return ReferenceProposal(next, lastProposal, reason)
    }
}
