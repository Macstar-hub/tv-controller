package com.example.gplusmobile

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

internal class SoundSettingsSession(
    initialBoostSteps: Int,
    private val saveBoostSteps: (Int) -> Unit,
    private val diagnostics: SoundDiagnosticsLog,
    private val hasPermission: () -> Boolean,
    private val startService: (requestId: Long) -> Unit,
    private val stopService: () -> Unit,
) {
    val controller = AdaptiveVolumeController(AdaptiveVolumeConfig(maxBoostSteps = initialBoostSteps))
    val history = ArrayDeque<String>()
    private val handler = Handler(Looper.getMainLooper())
    private var monitor: AudioMonitor? = null
    private var audioToken = 0
    private var lastAudio = 0L
    private var firstSample = false
    private val service = AdaptiveServiceLifecycle()
    private var resumed = false
    private var visible = false
    private var render: (() -> Unit)? = null
    private var busy = false
    private var refreshAt = 0L
    private var decisionAt = 0L
    private var historyAt = 0L
    private var lastTvReadbackAt: Long? = null
    private val historyClock = SimpleDateFormat("HH:mm:ss", Locale.US)
    val logWriteFailed get() = diagnostics.writeFailed
    var endpoint: TvConnection? = null
        private set
    private val canControl get() = service.canControl(controller.mode, resumed)
    @Volatile private var generation = 0
    private val ticker = Runnable { tick() }
    private val serviceStartTimeout = Runnable {
        if (service.requestId != null && !service.running) {
            fail("Android did not start background monitoring. Open Sound Settings to try again.")
            tick()
        }
    }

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
            !service.running -> "Starting background monitoring"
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

    fun resume(isSoundPageVisible: Boolean, onRender: () -> Unit) {
        resumed = true
        visible = isSoundPageVisible
        render = onRender
        if (service.running) record("APP_FOREGROUND", "App returned to the foreground")
        tick()
    }

    fun pause() {
        resumed = false
        visible = false
        render = null
        if (service.running) record("APP_BACKGROUND", "Adaptive monitoring continues")
        if (!canControl) {
            generation++
            handler.removeCallbacks(ticker)
        }
    }

    fun select(mode: SoundMode) {
        generation++
        stopAdaptiveService()
        controller.select(mode)
        record("MODE", "Selected ${mode.label}")
        decisionAt = 0L
        historyAt = 0L
        if (mode != SoundMode.MANUAL) controller.forgetVolume()
        when {
            mode == SoundMode.MANUAL -> Unit
            endpoint == null -> fail("Enter the TV IP address and connection code on the remote page.")
            mode == SoundMode.ADAPTIVE && !hasPermission() -> fail("Microphone permission is required for Adaptive Mode.")
            mode == SoundMode.ADAPTIVE && !resumed -> fail("Open Sound Settings to start Adaptive Mode.")
            mode == SoundMode.ADAPTIVE -> requestForegroundService()
        }
        refresh()
    }

    private fun requestForegroundService() {
        try {
            startService(service.request())
            handler.postDelayed(serviceStartTimeout, 8_000)
        } catch (_: SecurityException) {
            fail("Android did not allow background microphone access. Open Sound Settings to try again.")
        } catch (_: IllegalStateException) {
            fail("Android could not start Adaptive Mode. Open Sound Settings to try again.")
        }
    }

    fun isServiceRequested(id: Long) = service.requestId == id

    fun foregroundStarted(id: Long) {
        if (!service.started(id)) return
        handler.removeCallbacks(serviceStartTimeout)
        startAudio()
        record("MICROPHONE", "Foreground service ready; waiting for microphone samples")
        refresh()
    }

    fun foregroundFailed(id: Long) {
        if (!isServiceRequested(id)) return
        fail("Android could not start the microphone service. Check microphone access and try again.")
        tick()
    }

    fun foregroundLost(id: Long) {
        if (!isServiceRequested(id)) return
        service.cancel()
        fail("Android stopped Adaptive Mode. Open Sound Settings to restart it.")
        tick()
    }

    fun stopFromNotification(id: Long) {
        if (isServiceRequested(id)) select(SoundMode.MANUAL)
    }

    fun permissionDenied() {
        fail("Microphone permission is required for Adaptive Mode.")
        tick()
    }

    fun setBoostLimit(steps: Int) {
        val previous = controller.maxBoostSteps
        controller.maxBoostSteps = steps
        if (controller.maxBoostSteps == previous) return
        saveBoostSteps(controller.maxBoostSteps)
        record("SETTING", "Maximum Adaptive boost changed to +${controller.maxBoostSteps} steps")
        tick()
    }

    fun recalibrate() {
        if (controller.mode != SoundMode.ADAPTIVE) return
        generation++
        controller.resetCalibration()
        controller.forgetVolume()
        record("CALIBRATION", "Calibration restarted")
        refresh()
    }

    fun manualVolumePressed() {
        if (controller.mode == SoundMode.ADAPTIVE) {
            fail("Manual volume selected. Enable Adaptive Mode to recalibrate.")
            tick()
        }
    }

    fun refresh() {
        refreshAt = 0L
        tick()
    }

    fun updateConnection(selected: TvConnection?) {
        if (selected == endpoint) return
        if (controller.mode != SoundMode.MANUAL) {
            fail("TV connection changed. Select a sound mode again.")
        } else {
            generation++
        }
        endpoint = selected
        controller.forgetVolume()
        refresh()
    }

    private fun tick() {
        handler.removeCallbacks(ticker)
        if (!canControl) {
            if (visible) render?.invoke()
            return
        }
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
        if (visible) render?.invoke()
        if (canControl && (visible || controller.mode != SoundMode.MANUAL || busy)) {
            val delay = if (adaptive) (decisionAt - now).coerceIn(1, DECISION_INTERVAL_MS) else 500
            handler.postDelayed(ticker, delay)
        }
    }

    private fun requestVolume(tv: TvConnection, target: Int? = null, expected: Int? = null) {
        if (target != null) {
            record("VOLUME_REQUEST", controller.decision(SystemClock.elapsedRealtime()).reason, target)
            controller.beginAdjustment(target)
        }
        val ticket = generation
        busy = true
        thread(name = "tv-volume") {
            val result = if (ticket == generation) runCatching { TvVolumeClient.request(tv, target, expected) } else null
            handler.post {
                busy = false
                if (ticket != generation || !canControl || result == null) {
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
        lastTvReadbackAt = now
        val wasAdaptive = controller.mode == SoundMode.ADAPTIVE
        if (target == null || response.changedElsewhere) {
            controller.observe(snapshot, now)
            if (wasAdaptive || controller.mode == SoundMode.QUIET) {
                val detail = if (response.changedElsewhere) "TV volume changed before the write"
                    else controller.error ?: "Confirmed current TV volume"
                record("TV_READBACK", detail, target)
            }
            if (controller.mode != SoundMode.ADAPTIVE && service.requestId != null) {
                generation++
                stopAdaptiveService()
                controller.error?.let { record("STOPPED", it) }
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
            record("VOLUME_ACK", "TV reported ${snapshot.level} after requesting $target", target)
            if (snapshot.level != target) fail("TV reported volume ${snapshot.level} after requesting $target.")
        }
    }

    private fun startAudio() {
        val token = ++audioToken
        lastAudio = SystemClock.elapsedRealtime()
        monitor = AudioMonitor(
            onMeasurement = { db, timestamp ->
                handler.post {
                    if (audioToken != token || !service.running) return@post
                    lastAudio = timestamp
                    firstSample = true
                    controller.measure(db, timestamp)
                    if (timestamp >= historyAt) {
                        historyAt = timestamp + 500
                        val now = SystemClock.elapsedRealtime()
                        val decision = controller.decision(now)
                        val detail = when {
                            controller.baseline == null && controller.volume != null ->
                                "${decision.reason} (${controller.calibrationProgress}/${controller.calibrationTotal} windows)"
                            busy && decision.target != null -> "Waiting for current TV request"
                            else -> decision.reason
                        }
                        record("SAMPLE", detail, sampleAt = timestamp)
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

    private fun stopAdaptiveService() {
        handler.removeCallbacks(serviceStartTimeout)
        stopAudio()
        if (service.cancel()) stopService()
    }

    private fun fail(message: String) {
        generation++
        stopAdaptiveService()
        controller.fail(message)
        record("ERROR", message)
    }

    private fun record(event: String, detail: String, target: Int? = null, sampleAt: Long? = null) {
        val now = SystemClock.elapsedRealtime()
        val timestamp = System.currentTimeMillis() - (now - (sampleAt ?: now)).coerceAtLeast(0)
        val volume = controller.volume
        diagnostics.append(SoundLogEntry(
            timeMs = timestamp,
            event = event,
            mode = controller.mode.label,
            state = state,
            rawDb = controller.measured,
            fastDb = controller.fastEma,
            slowDb = controller.slowEma,
            baselineDb = controller.baseline,
            fastDelta = controller.delta,
            slowDelta = controller.releaseDelta,
            increaseThreshold = controller.increaseThreshold().takeIf { controller.mode == SoundMode.ADAPTIVE },
            tvVolume = volume?.level,
            tvMinimum = volume?.min,
            tvMaximum = volume?.max,
            tvReadbackAgeMs = if (volume != null) lastTvReadbackAt?.let { (sampleAt ?: now).minus(it).coerceAtLeast(0) } else null,
            target = target,
            increaseCooldownMs = controller.increaseCooldown(now),
            decreaseCooldownMs = controller.decreaseCooldown(now),
            detail = detail,
        ))
        val raw = controller.measured?.let { String.format(Locale.US, "%.1f dBFS", it) } ?: "—"
        val delta = controller.delta?.let { String.format(Locale.US, "%+.1f dB", it) } ?: "—"
        val summary = "${historyClock.format(Date(timestamp))} · Mic $raw · Δ $delta · TV ${volume?.level ?: "—"} · $detail"
        if (history.size == 40) history.removeLast()
        history.addFirst(summary)
    }


    companion object {
        private const val DECISION_INTERVAL_MS = 250L
    }
}
