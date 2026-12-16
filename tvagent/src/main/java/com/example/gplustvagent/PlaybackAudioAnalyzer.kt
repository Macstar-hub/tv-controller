package com.example.gplustvagent

import kotlin.math.abs
import kotlin.math.sqrt

internal data class PlaybackAudioLevel(val rms: Double, val peak: Double) {
    val signal get() = when {
        peak == 0.0 -> "No signal"
        rms < 0.01 -> "Low signal"
        else -> "Active audio signal"
    }
}

internal object PlaybackAudioAnalyzer {
    fun analyze(samples: ShortArray, count: Int): PlaybackAudioLevel {
        require(count in 1..samples.size)
        var sumSquares = 0L
        var peak = 0
        for (index in 0 until count) {
            val value = samples[index].toInt()
            sumSquares += value.toLong() * value
            peak = maxOf(peak, abs(value))
        }
        return PlaybackAudioLevel(sqrt(sumSquares.toDouble() / count) / 32_768, peak / 32_768.0)
    }
}
