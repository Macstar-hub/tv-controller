package com.example.gplusmobile

import org.junit.Assert.assertEquals
import org.junit.Test

class SoundDiagnosticsLogTest {
    @Test
    fun csvKeepsTheTimestampNumericLevelsUnknownReadbackAndQuotedReason() {
        val sample = SoundLogEntry(
            timeMs = 0, event = "SAMPLE", mode = "Adaptive", state = "Calibrating",
            rawDb = -42.125, fastDb = null, slowDb = null, baselineDb = -50.0,
            fastDelta = null, slowDelta = null, increaseThreshold = 3.0,
            tvVolume = null, tvMinimum = null, tvMaximum = null, tvReadbackAgeMs = null,
            target = 9, increaseCooldownMs = 0, decreaseCooldownMs = 0,
            detail = "Waiting, reason \"unknown\"",
        )

        val csv = sample.csv("2026-12-16T13:40:00.500+0330")
        assertEquals(
            "2026-12-16T13:40:00.500+0330,SAMPLE,Adaptive,Calibrating,-42.13,,,-50.00,,,3.00,,,,,9,0,0," +
                "\"Waiting, reason \"\"unknown\"\"\"",
            csv,
        )
    }
}
