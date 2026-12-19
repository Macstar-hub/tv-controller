package com.example.gplusmobile

import android.content.Context
import android.os.SystemClock
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sqrt

internal data class SoundReferenceDiagnostics(
    val state: String = "Initializing",
    val microphone: ReferenceLevel? = null,
    val microphoneFrames: Long = 0,
    val microphoneStatus: String = "Starting",
    val reference: ReferenceLevel? = null,
    val referenceFrames: Long = 0,
    val referenceStatus: String = "Waiting for TV",
    val echo: EchoEstimate? = null,
    val ambient: AmbientReading? = null,
    val volume: Int? = null,
    val proposal: ReferenceProposal? = null,
    val error: String? = null,
)

internal class SoundReferenceSession(
    context: Context,
    private val tv: TvConnection,
    private val quiet: Boolean,
    private val onDiagnostics: (SoundReferenceDiagnostics) -> Unit,
) : AutoCloseable {
    private data class VolumeReading(val volume: TvVolume?, val readAt: Long, val error: String? = null)

    private val config = SoundReferenceConfig()
    private val sockets = Executors.newSingleThreadScheduledExecutor()
    private val volumeReader = Executors.newSingleThreadScheduledExecutor()
    private val microphoneQueue = ArrayBlockingQueue<ReferencePcm>(24)
    private val micResampler = ReferenceResampler()
    private val timeline = ReferenceTimeline()
    private val clock = ReferenceClock()
    private val source = TvSoundReferenceSource(tv)
    private val canceller = ReferenceEchoCanceller()
    private val ambient = ReferenceAmbientEstimator(config)
    private val policy = ReferenceVolumePolicy(config)

    @Volatile private var closed = false
    @Volatile private var volumeReading = VolumeReading(null, 0)
    @Volatile private var microphoneError: String? = null
    private var referenceError: String? = null
    private var previousVolume: TvVolume? = null
    private var captureId = 0L
    private var lastReferenceAt = 0L
    private var lastMicSequence = 0L
    private var lastMicAt = 0L
    private var settleUntil = 0L
    private var nextReport = 0L
    private var diagnostics = SoundReferenceDiagnostics()

    private val mic = SoundReferenceMic(context, onSamples = { frame ->
        if (!microphoneQueue.offer(frame)) {
            microphoneQueue.poll()
            microphoneQueue.offer(frame)
        }
    }, onError = { microphoneError = it })

    fun start(microphoneDelayMs: Long = 0) {
        volumeReader.schedule({ if (!closed) mic.start() }, microphoneDelayMs, TimeUnit.MILLISECONDS)
        volumeReader.scheduleWithFixedDelay({
            val result = runCatching { TvVolumeClient.request(tv).volume }
            volumeReading = VolumeReading(result.getOrNull(), SystemClock.elapsedRealtimeNanos(),
                result.exceptionOrNull()?.let { "TV volume readback unavailable." })
        }, microphoneDelayMs, 500, TimeUnit.MILLISECONDS)
        sockets.scheduleWithFixedDelay(::tick, 0, 115, TimeUnit.MILLISECONDS)
    }

    private fun tick() {
        if (closed) return
        try {
            receiveReference()
            val now = SystemClock.elapsedRealtimeNanos()
            readLatestVolume(now)
            consumeMicrophone(now)
            if (microphoneError != null) {
                diagnostics = diagnostics.copy(microphoneStatus = "Error")
                hold("Processing Error", "Microphone failed", microphoneError)
            } else if (lastMicAt != 0L && now - lastMicAt > 1_000_000_000L) {
                diagnostics = diagnostics.copy(microphoneStatus = "No recent samples")
                hold("Processing Error", "Waiting for microphone", "Microphone samples stalled.")
            }
            report(now)
        } catch (_: RuntimeException) {
            resetProcessing()
            hold("Processing Error", "Processing paused", "The echo processor rejected the input window.")
            report(SystemClock.elapsedRealtimeNanos())
        }
    }

    private fun receiveReference() {
        val batch = try {
            source.poll()
        } catch (error: java.io.IOException) {
            referenceUnavailable(error.message ?: "TV reference connection failed.")
            return
        }
        when (batch.status) {
            0 -> { referenceUnavailable("Start and approve Playback Capture on the TV."); return }
            1 -> { referenceUnavailable("On TV Agent, select Toggle LAN sound reference for this capture."); return }
        }
        referenceError = null
        if (batch.capture != captureId) {
            captureId = batch.capture
            clock.clear()
            timeline.clear()
            resetProcessing()
            lastReferenceAt = 0
            diagnostics = diagnostics.copy(reference = null, referenceFrames = 0)
        }

        if (clock.observe(batch.requestedNs, batch.receivedNs, batch.sentByTvNs)) resetProcessing()
        for (frame in batch.frames) {
            if (timeline.append(frame.sequence, frame.endNs, frame.samples)) resetProcessing()
            lastReferenceAt = batch.receivedNs
            diagnostics = diagnostics.copy(reference = rawLevel(frame.samples), referenceFrames = frame.sequence * 9_600,
                referenceStatus = "Receiving PCM")
        }
        if (lastReferenceAt == 0L) {
            diagnostics = diagnostics.copy(referenceStatus = "Waiting for PCM")
            hold("Initializing", "Buffering TV reference")
        } else if (batch.receivedNs - lastReferenceAt > 650_000_000L) {
            referenceUnavailable("TV reference stopped delivering PCM.")
        }
    }

    private fun referenceUnavailable(message: String) {
        referenceError = message
        clock.clear()
        timeline.clear()
        resetProcessing()
        lastReferenceAt = 0
        diagnostics = diagnostics.copy(referenceStatus = "Unavailable", reference = null)
        hold("Reference Unavailable", "No reliable TV reference", message)
    }

    private fun readLatestVolume(now: Long) {
        val reading = volumeReading
        val tv = reading.volume?.takeIf { now - reading.readAt < 1_800_000_000L }
        if (tv != null && previousVolume != tv) {
            if (previousVolume != null) settleUntil = now + 1_200_000_000L
            resetProcessing()
            policy.observeVolume(tv.level)
            previousVolume = tv
        }
        diagnostics = diagnostics.copy(volume = tv?.level)
    }

    private fun consumeMicrophone(now: Long) {
        repeat(5) {
            val queued = microphoneQueue.peek() ?: return
            if (now - queued.endNs < 520_000_000L) return
            val frame = microphoneQueue.poll() ?: return
            if (now - frame.endNs > 1_500_000_000L) return@repeat
            if (lastMicSequence != 0L && frame.sequence != lastMicSequence + 1) {
                micResampler.reset()
                resetProcessing()
            }
            lastMicSequence = frame.sequence
            lastMicAt = frame.endNs
            diagnostics = diagnostics.copy(microphone = rawLevel(frame.samples), microphoneFrames = frame.sequence * 4_800,
                microphoneStatus = "Recording")
            val micPcm = micResampler.process(frame.samples)
            process(frame.endNs, now, micPcm)
        }
    }

    private fun process(endNs: Long, now: Long, pcm: FloatArray) {
        if (referenceError != null || lastReferenceAt == 0L) return
        if (!clock.valid(now)) {
            resetProcessing()
            hold("Synchronization Error", "TV clock alignment unavailable", "Network round-trip delay is too high.")
            return
        }
        if (endNs < settleUntil) {
            hold("Initializing", "TV volume changed · relearning echo")
            return
        }
        if ((diagnostics.reference?.rms ?: 0.0) < 0.0005) {
            resetProcessing()
            diagnostics = diagnostics.copy(referenceStatus = "Low or silent PCM")
            hold("Low Signal", "TV signal too low for a reliable estimate")
            return
        }

        val tvTime = endNs - pcm.size * REFERENCE_SAMPLE_NS - checkNotNull(clock.offsetNs)
        val window = timeline.window(tvTime, pcm.size)
        if (window == null) {
            hold("Synchronization Error", "Waiting for matching TV samples")
            return
        }
        if ((diagnostics.microphone?.peak ?: 0.0) >= 0.995) {
            resetProcessing()
            hold("Processing Error", "Microphone signal is clipping", "Move the phone away from the loud source.")
            return
        }
        val echo = canceller.process(pcm, window, ReferenceLevel.of(pcm))
        if (echo == null || !echo.reliable) {
            hold(if (echo == null) "Synchronization Error" else "Initializing",
                echo?.detail ?: "No stable correlation between the streams")
            diagnostics = diagnostics.copy(echo = echo)
            return
        }

        val estimates = ambient.update(echo.residual)
        val reading = volumeReading
        val volume = reading.volume?.takeIf { now - reading.readAt < 1_800_000_000L && it == previousVolume }
        val proposed = when {
            quiet -> policy.hold("Quiet Mode blocks suggestions")
            volume == null -> policy.hold(reading.error ?: "Waiting for fresh TV volume readback")
            echo.confidence < 0.45 -> policy.hold("Echo estimate confidence is too low")
            else -> policy.propose(endNs / 1_000_000, volume, estimates)
        }
        diagnostics = diagnostics.copy(state = "Active", referenceStatus = "Receiving PCM", echo = echo,
            ambient = estimates, proposal = proposed, error = null)
    }

    private fun resetProcessing() {
        canceller.clear()
        ambient.clear()
        policy.hold("Resetting echo path")
        diagnostics = diagnostics.copy(echo = null, ambient = null)
    }

    private fun hold(state: String, reason: String, error: String? = null) {
        diagnostics = diagnostics.copy(state = state, proposal = policy.hold(reason),
            echo = null, ambient = null, error = error)
    }

    private fun report(now: Long) {
        if (!closed && now >= nextReport) {
            nextReport = now + 250_000_000L
            onDiagnostics(diagnostics)
        }
    }

    override fun close() {
        closed = true
        mic.stop()
        sockets.shutdownNow()
        volumeReader.shutdownNow()
        microphoneQueue.clear()
    }

    private fun rawLevel(pcm: ShortArray): ReferenceLevel {
        var squares = 0L
        var peak = 0
        for (sample in pcm) {
            val value = sample.toInt()
            squares += value.toLong() * value
            peak = maxOf(peak, abs(value))
        }
        return ReferenceLevel(sqrt(squares.toDouble() / pcm.size) / 32_768, peak / 32_768.0)
    }
}
