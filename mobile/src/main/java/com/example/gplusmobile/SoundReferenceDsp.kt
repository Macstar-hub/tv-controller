package com.example.gplusmobile

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

internal const val REFERENCE_DSP_RATE = 8_000
internal const val REFERENCE_SAMPLE_NS = 125_000L

internal data class ReferenceLevel(val rms: Double, val peak: Double) {
    val dbfs get() = 20 * log10(rms.coerceAtLeast(0.000001))

    companion object {
        fun of(samples: FloatArray): ReferenceLevel {
            var power = 0.0
            var peak = 0.0
            for (sample in samples) {
                val value = sample.toDouble()
                power += value * value
                peak = maxOf(peak, abs(value))
            }
            return ReferenceLevel(sqrt(power / samples.size.coerceAtLeast(1)), peak)
        }
    }
}

/** Streaming low-pass FIR decimator. Both PCM sources are mono at 48 kHz. */
internal class ReferenceResampler {
    private val taps = DoubleArray(49) { index ->
        val distance = index - 24
        val cutoff = 3_300.0 / 48_000
        val sinc = if (distance == 0) 2 * cutoff else sin(2 * PI * cutoff * distance) / (PI * distance)
        sinc * (0.54 - 0.46 * cos(2 * PI * index / 48))
    }
    private val delay = FloatArray(taps.size)
    private var cursor = 0
    private var previousInput = 0.0
    private var previousOutput = 0.0

    init {
        val scale = taps.sum()
        for (i in taps.indices) taps[i] /= scale
    }

    fun reset() {
        delay.fill(0f)
        cursor = 0
        previousInput = 0.0
        previousOutput = 0.0
    }

    fun process(pcm: ShortArray): FloatArray {
        require(pcm.size % 6 == 0)
        val out = FloatArray(pcm.size / 6)
        for (i in pcm.indices) {
            delay[cursor] = pcm[i] / 32_768f
            if (i % 6 == 5) {
                var j = cursor
                var sample = 0.0
                for (tap in taps) {
                    sample += tap * delay[j]
                    if (--j < 0) j = delay.lastIndex
                }
                val dcBlocked = sample - previousInput + 0.98 * previousOutput
                previousInput = sample
                previousOutput = dcBlocked
                out[i / 6] = dcBlocked.toFloat()
            }
            if (++cursor == delay.size) cursor = 0
        }
        return out
    }
}

internal data class ReferenceWindow(val pcm: FloatArray, val nominalIndex: Int)

/** Index sequential windows by the first monotonic clock reading, ignoring small read jitter. */
internal class ReferenceTimeline {
    private val frames = ArrayDeque<FloatArray>()
    private var startNs = 0L
    private var samples = 0
    private var sequence = 0L
    private val resampler = ReferenceResampler()

    fun clear() {
        frames.clear()
        samples = 0
        sequence = 0
        resampler.reset()
    }

    fun append(number: Long, endNs: Long, pcm: ShortArray): Boolean {
        val size = pcm.size / 6
        val restarted = frames.isNotEmpty() &&
            (number != sequence + 1 || abs(endNs - startNs - (samples + size) * REFERENCE_SAMPLE_NS) > 85_000_000L)
        if (restarted) clear()
        if (frames.isEmpty()) startNs = endNs - size * REFERENCE_SAMPLE_NS
        sequence = number
        frames.addLast(resampler.process(pcm))
        samples += size
        if (frames.size > 14) {
            val removed = frames.removeFirst().size
            startNs += removed * REFERENCE_SAMPLE_NS
            samples -= removed
        }
        return restarted
    }

    fun window(tvTimeAtMicStartNs: Long, count: Int): ReferenceWindow? {
        val nominal = ((tvTimeAtMicStartNs - startNs).toDouble() / REFERENCE_SAMPLE_NS).roundToInt()
        val first = nominal - MAX_LAG - FILTER_LENGTH
        val end = nominal - MIN_LAG + count + LEADING_TAPS
        if (first < 0 || end > samples) return null

        val pcm = FloatArray(end - first)
        var frameStart = 0
        for (frame in frames) {
            val from = maxOf(first, frameStart)
            val until = minOf(end, frameStart + frame.size)
            if (from < until) frame.copyInto(pcm, from - first, from - frameStart, until - frameStart)
            frameStart += frame.size
            if (frameStart >= end) break
        }
        return ReferenceWindow(pcm, nominal - first)
    }

    companion object {
        const val FILTER_LENGTH = 96
        const val LEADING_TAPS = 12
        const val MAX_LAG = 3_360 // 420 ms, including device/audio buffering.
        const val MIN_LAG = -480 // A negative residual delay can result from capture buffering.
    }
}

internal class ReferenceClock {
    var offsetNs: Long? = null
        private set
    private var bestRoundTrip = Long.MAX_VALUE
    private var updatedAt = 0L

    fun clear() {
        offsetNs = null
        bestRoundTrip = Long.MAX_VALUE
    }

    fun observe(startNs: Long, receivedNs: Long, tvStampNs: Long): Boolean {
        val elapsed = receivedNs - startNs
        if (elapsed !in 0..120_000_000L) return false
        if (elapsed >= bestRoundTrip && receivedNs - updatedAt < 5_000_000_000L) return false
        val next = startNs + elapsed / 2 - tvStampNs
        val changed = offsetNs?.let { abs(it - next) > 12_000_000 } == true
        offsetNs = next
        bestRoundTrip = elapsed
        updatedAt = receivedNs
        return changed
    }

    fun valid(nowNs: Long) = offsetNs != null && nowNs - updatedAt < 7_000_000_000L
}

internal data class EchoEstimate(
    val level: ReferenceLevel,
    val residual: ReferenceLevel,
    val delayMs: Double,
    val reductionDb: Double,
    val confidence: Double,
    val reliable: Boolean,
    val detail: String,
)

internal class ReferenceEchoCanceller {
    private val coefficients = DoubleArray(ReferenceTimeline.FILTER_LENGTH)
    private var previousLag: Int? = null
    private var learned = 0
    private var unmatched = 0
    private var quality = 0.0

    fun clear() {
        coefficients.fill(0.0)
        previousLag = null
        learned = 0
        unmatched = 0
        quality = 0.0
    }

    fun process(mic: FloatArray, ref: ReferenceWindow, micLevel: ReferenceLevel): EchoEstimate? {
        if (micLevel.rms < 0.0003) return null
        var micPower = 0.0
        for (i in mic.indices step 6) micPower += mic[i].toDouble() * mic[i]
        if (micPower < 1e-10) return null
        var strongest = 0.0
        var match = ref.nominalIndex
        val first = ref.nominalIndex - ReferenceTimeline.MAX_LAG
        val last = ref.nominalIndex - ReferenceTimeline.MIN_LAG
        val scores = FloatArray(last - first + 1)
        for (at in first..last) {
            var cross = 0.0
            var power = 0.0
            for (i in mic.indices step 6) {
                val x = ref.pcm[at + i].toDouble()
                cross += mic[i] * x
                power += x * x
            }
            if (power < 0.00005) continue
            val score = abs(cross) / sqrt(micPower * power)
            scores[at - first] = score.toFloat()
            if (score > strongest) {
                strongest = score
                match = at
            }
        }

        var independentPeak = 0.0
        for (at in first..last) {
            if (abs(at - match) >= 64) independentPeak = maxOf(independentPeak, scores[at - first].toDouble())
        }
        val oldLag = previousLag
        val unambiguous = strongest - independentPeak >= 0.035
        val tracksPrevious = oldLag != null && abs(ref.nominalIndex - match - oldLag) <= 8 && learned >= 6
        val matched = strongest >= 0.43 && (unambiguous || tracksPrevious)
        if (!matched) {
            if (oldLag == null || learned < 6 || ++unmatched > 6) {
                clear()
                return null
            }
            match = ref.nominalIndex - oldLag
        } else {
            val newLag = ref.nominalIndex - match
            val shift = if (oldLag == null) 0 else newLag - oldLag
            if (abs(shift) > 16) {
                clear()
            } else if (shift != 0) {
                // Keep the learned impulse response in the same absolute sample positions.
                val old = coefficients.copyOf()
                for (i in coefficients.indices) coefficients[i] = old.getOrElse(i + shift) { 0.0 }
            }
            previousLag = newLag
            unmatched = 0
        }

        val start = match + ReferenceTimeline.LEADING_TAPS
        val adapt = matched && strongest >= if (learned < 6) 0.48 else 0.64
        val echo = FloatArray(mic.size)
        val residual = FloatArray(mic.size)
        for (i in mic.indices) {
            var prediction = 0.0
            var power = 0.0001
            for (tap in coefficients.indices) {
                val x = ref.pcm[start + i - tap].toDouble()
                prediction += coefficients[tap] * x
                power += x * x
            }
            val error = mic[i] - prediction
            echo[i] = prediction.toFloat()
            residual[i] = error.toFloat()
            if (adapt) {
                val correction = 0.13 * error.coerceIn(-1.0, 1.0) / power
                for (tap in coefficients.indices) {
                    coefficients[tap] = (coefficients[tap] + correction * ref.pcm[start + i - tap]).coerceIn(-3.0, 3.0)
                }
            }
        }
        val errorLevel = ReferenceLevel.of(residual)
        val improvement = micLevel.dbfs - errorLevel.dbfs
        if (adapt) {
            learned++
            quality = if (learned == 1) improvement else 0.8 * quality + 0.2 * improvement
        }
        val reliable = learned >= 6 && quality >= 3 && (matched || unmatched <= 3)
        return EchoEstimate(
            ReferenceLevel.of(echo), errorLevel, (ref.nominalIndex - match) / 8.0, improvement,
            if (reliable) (quality / 12).coerceIn(0.3, 1.0) * if (matched) 1.0 else 0.6 else 0.0,
            reliable, if (!reliable) "Learning echo path" else if (matched) "Aligned" else "Holding learned delay",
        )
    }
}
