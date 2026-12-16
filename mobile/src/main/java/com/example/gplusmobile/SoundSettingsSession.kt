package com.example.gplusmobile

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.Locale
import kotlin.concurrent.thread

internal class SoundSettingsSession(
    private val connection: () -> TvConnection?,
    private val hasPermission: () -> Boolean,
    private val render: () -> Unit,
) {
    val controller = AdaptiveVolumeController()
    val history = ArrayDeque<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var monitor: AudioMonitor? = null
    private var audioToken = 0
    private var lastAudio = 0L
    private var firstSample = false
    private var resumed = false
    private var visible = false
    private var busy = false
    private var refreshAt = 0L
    private var decisionAt = 0L
    private var historyAt = 0L
    private var endpoint: TvConnection? = null
    @Volatile private var generation = 0
    private val ticker = Runnable { tick() }

    val recordingStatus: String
        get() = when {
            !hasPermission() -> "Permission required"
            monitor == null -> "Stopped"
            !firstSample -> "Starting"
            else -> "Recording locally"
        }

    val state: String
        get() = when {
            controller.error != null -> "Action required"
            controller.mode == SoundMode.QUIET && controller.volume?.level != 6 -> "Setting TV volume to 6"
            controller.mode == SoundMode.QUIET && !resumed -> "Quiet · observation paused"
            controller.mode == SoundMode.QUIET -> "Quiet"
            controller.mode == SoundMode.MANUAL -> "Manual"
            controller.baseline == null -> "Calibrating"
            controller.settling(SystemClock.elapsedRealtime()) -> "Settling"
            increaseCooldown > 0 || decreaseCooldown > 0 -> "Cooldown"
            else -> "Monitoring"
        }

    val increaseCooldown get() = controller.increaseCooldown(SystemClock.elapsedRealtime())
    val decreaseCooldown get() = controller.decreaseCooldown(SystemClock.elapsedRealtime())
    val quietCooldown get() = controller.quietCooldown(SystemClock.elapsedRealtime())
    val settling get() = controller.settling(SystemClock.elapsedRealtime())

    fun setVisible(value: Boolean) {
        visible = value
        refresh()
    }

    fun resume() {
        resumed = true
        if (controller.mode == SoundMode.ADAPTIVE && monitor == null) {
            if (hasPermission()) startAudio() else permissionDenied()
        }
        refresh()
    }

    fun pause() {
        resumed = false
        generation++
        if (controller.mode == SoundMode.ADAPTIVE) {
            controller.fail("Monitoring stopped when the app left the foreground. Enable Adaptive Mode to restart.")
        }
        stopAudio()
        handler.removeCallbacks(ticker)
    }

    fun select(mode: SoundMode) {
        syncEndpoint()
        generation++
        stopAudio()
        controller.select(mode)
        decisionAt = 0L
        historyAt = 0L
        if (mode != SoundMode.MANUAL) controller.forgetVolume()
        if (mode != SoundMode.MANUAL) {
            when {
                endpoint == null -> fail("Enter the TV IP address and connection code on the remote page.")
                mode == SoundMode.ADAPTIVE && !hasPermission() -> permissionDenied()
                mode == SoundMode.ADAPTIVE && resumed -> startAudio()
            }
        }
        addHistory(controller.mode.label)
        refresh()
    }

    fun permissionDenied() {
        fail("Microphone permission is required for Adaptive Mode.")
        render()
    }

    fun recalibrate() {
        if (controller.mode != SoundMode.ADAPTIVE) return
        generation++
        controller.resetCalibration()
        controller.forgetVolume()
        addHistory("Calibration restarted")
        refresh()
    }

    fun manualVolumePressed() {
        if (controller.mode == SoundMode.ADAPTIVE) {
            fail("Manual volume selected. Enable Adaptive Mode to recalibrate.")
            render()
        }
    }

    fun refresh() {
        refreshAt = 0L
        tick()
    }

    private fun syncEndpoint() {
        val selected = connection()
        if (selected == endpoint) return
        if (controller.mode != SoundMode.MANUAL) {
            fail("TV connection changed. Select a sound mode again.")
        } else {
            generation++
        }
        endpoint = selected
        controller.forgetVolume()
        refreshAt = 0L
    }

    private fun tick() {
        handler.removeCallbacks(ticker)
        if (!resumed) {
            render()
            return
        }
        syncEndpoint()
        val now = SystemClock.elapsedRealtime()
        if (monitor != null && (!hasPermission() || now - lastAudio >= 5_000)) {
            fail("No microphone measurements. Check Android microphone access.")
        }
        val tv = endpoint
        val adaptive = controller.mode == SoundMode.ADAPTIVE
        if (adaptive && now >= decisionAt) {
            decisionAt = now + DECISION_INTERVAL_MS
            if (!busy && tv != null) {
                val current = controller.volume
                if (current != null) controller.target(now)?.let { requestVolume(tv, it, current.level) }
            }
        }
        if (!busy && tv != null && (visible || controller.mode != SoundMode.MANUAL) && now >= refreshAt) {
            requestVolume(tv)
        }
        if (visible) render()
        if (visible || controller.mode != SoundMode.MANUAL || busy) {
            val delay = if (adaptive) (decisionAt - now).coerceIn(1, DECISION_INTERVAL_MS) else 500
            handler.postDelayed(ticker, delay)
        }
    }

    private fun requestVolume(tv: TvConnection, target: Int? = null, expected: Int? = null) {
        if (target != null) controller.beginAdjustment(target)
        val ticket = generation
        busy = true
        thread(name = "tv-volume") {
            val result = if (ticket == generation) runCatching { TvVolumeClient.request(tv, target, expected) } else null
            handler.post {
                busy = false
                if (ticket != generation || !resumed || result == null) {
                    tick()
                    return@post
                }
                refreshAt = SystemClock.elapsedRealtime() + 3_000
                result.fold(
                    onSuccess = { response -> applyVolume(tv, response, target) },
                    onFailure = { error ->
                        controller.forgetVolume()
                        val message = (error as? VolumeRequestException)?.message
                            ?: "Could not reach the TV. Check the Wi-Fi and TV Agent."
                        if (controller.error != message && (controller.mode != SoundMode.MANUAL || controller.error == null)) {
                            fail(message)
                        }
                    },
                )
                tick()
            }
        }
    }

    private fun applyVolume(tv: TvConnection, response: VolumeResponse, target: Int?) {
        val now = SystemClock.elapsedRealtime()
        val snapshot = response.volume
        if (target == null || response.changedElsewhere) {
            controller.observe(snapshot, now)
            if (controller.mode != SoundMode.ADAPTIVE && monitor != null) {
                generation++
                stopAudio()
                controller.error?.let(::addHistory)
            }
            if (controller.mode != SoundMode.MANUAL && !snapshot.adjustable) {
                fail("The TV currently uses fixed media volume.")
                return
            }
            if (controller.mode == SoundMode.QUIET && 6 !in snapshot.min..snapshot.max) {
                fail("Volume 6 is outside this TV's media volume range.")
                return
            }
            if (target == null && controller.mode == SoundMode.QUIET) {
                controller.target(now)?.let { requestVolume(tv, it, snapshot.level) }
            }
        } else {
            controller.adjusted(snapshot, now)
            if (snapshot.level == target) controller.lastAdjustment?.let(::addHistory)
            else fail("TV reported volume ${snapshot.level} after requesting $target.")
        }
    }

    private fun startAudio() {
        val token = ++audioToken
        lastAudio = SystemClock.elapsedRealtime()
        monitor = AudioMonitor(
            onMeasurement = { db, timestamp ->
                handler.post {
                    if (audioToken != token || !resumed) return@post
                    lastAudio = timestamp
                    firstSample = true
                    controller.measure(db, timestamp)
                    if (timestamp >= historyAt) {
                        historyAt = timestamp + 500
                        val delta = controller.delta?.let { String.format(Locale.US, "%+.1f dB", it) }
                        val level = String.format(Locale.US, "%.1f dBFS", db)
                        addHistory("$level · ${delta ?: "calibrating"} · $state")
                    }
                }
            },
            onError = { message ->
                handler.post {
                    if (audioToken == token) {
                        fail(message)
                        tick()
                    }
                }
            },
        ).also { it.start() }
    }

    private fun stopAudio() {
        audioToken++
        monitor?.stop()
        monitor = null
        firstSample = false
    }

    private fun fail(message: String) {
        generation++
        stopAudio()
        controller.fail(message)
        addHistory(message)
    }

    private fun addHistory(message: String) {
        if (history.size == 40) history.removeLast()
        history.addFirst(message)
    }

    companion object {
        private const val DECISION_INTERVAL_MS = 250L
    }
}
