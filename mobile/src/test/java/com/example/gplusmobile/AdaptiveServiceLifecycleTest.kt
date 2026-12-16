package com.example.gplusmobile

import org.junit.Assert.*
import org.junit.Test

class AdaptiveServiceLifecycleTest {
    @Test
    fun adaptiveContinuesWhenTheActivityPausesAfterForegroundPromotion() {
        val service = AdaptiveServiceLifecycle()
        val request = service.request()
        assertTrue(service.started(request))
        assertTrue(service.canControl(SoundMode.ADAPTIVE, uiResumed = true))
        assertTrue(service.canControl(SoundMode.ADAPTIVE, uiResumed = false))
    }

    @Test
    fun pendingServiceCannotControlVolumeUntilItHasPromoted() {
        val service = AdaptiveServiceLifecycle()
        val request = service.request()
        assertFalse(service.canControl(SoundMode.ADAPTIVE, uiResumed = true))
        assertFalse(service.canControl(SoundMode.ADAPTIVE, uiResumed = false))
        assertTrue(service.started(request))
        assertTrue(service.canControl(SoundMode.ADAPTIVE, uiResumed = false))
        assertFalse(service.started(request))
    }

    @Test
    fun notificationStopOrModeChangeInvalidatesTheOldStartRequest() {
        val service = AdaptiveServiceLifecycle()
        val old = service.request()
        assertTrue(service.started(old))
        assertTrue(service.cancel())
        assertFalse(service.running)
        assertFalse(service.canControl(SoundMode.ADAPTIVE, uiResumed = false))

        val current = service.request()
        assertNotEquals(old, current)
        assertFalse(service.started(old))
        assertTrue(service.started(current))
    }

    @Test
    fun quietAndManualObservationRemainTiedToTheActivity() {
        val service = AdaptiveServiceLifecycle()
        assertTrue(service.started(service.request()))
        assertTrue(service.canControl(SoundMode.QUIET, uiResumed = true))
        assertTrue(service.canControl(SoundMode.MANUAL, uiResumed = true))
        assertFalse(service.canControl(SoundMode.QUIET, uiResumed = false))
        assertFalse(service.canControl(SoundMode.MANUAL, uiResumed = false))
    }
}
