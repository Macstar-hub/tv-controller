package com.example.gplustvagent

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackAudioAnalyzerTest {
    @Test
    fun silenceAndLowSignalHaveDistinctMeterStates() {
        assertEquals("No signal", PlaybackAudioAnalyzer.analyze(shortArrayOf(0, 0), 2).signal)
        assertEquals("Low signal", PlaybackAudioAnalyzer.analyze(shortArrayOf(32, -32), 2).signal)
    }

    @Test
    fun signedFullScaleReportsNormalizedPeakAndRms() {
        val window = PlaybackAudioAnalyzer.analyze(shortArrayOf(Short.MIN_VALUE, 0, 100), 2)
        assertEquals(1.0, window.peak, 0.0)
        assertEquals(Math.sqrt(0.5), window.rms, 0.000001)
        assertEquals("Active audio signal", window.signal)
    }
}
