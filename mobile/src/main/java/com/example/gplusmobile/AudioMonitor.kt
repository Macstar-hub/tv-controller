package com.example.gplusmobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import kotlin.concurrent.thread

internal class AudioMonitor(
    private val onMeasurement: (db: Double, timestampMs: Long) -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile private var running = true
    private val recorderLock = Any()
    private var recorder: AudioRecord? = null

    @SuppressLint("MissingPermission") // The activity checks RECORD_AUDIO before creating this monitor.
    fun start() {
        thread(name = "ambient-audio") {
            try {
                val rate = 16_000
                val channel = AudioFormat.CHANNEL_IN_MONO
                val format = AudioFormat.ENCODING_PCM_16BIT
                val window = ShortArray((rate * AudioMeasurementProcessor.WINDOW_MS / 1_000).toInt())
                val minimum = AudioRecord.getMinBufferSize(rate, channel, format)
                check(minimum > 0)

                val audio = synchronized(recorderLock) {
                    if (!running) return@thread
                    AudioRecord(MediaRecorder.AudioSource.MIC, rate, channel, format,
                        maxOf(minimum, window.size * 4)).also {
                        recorder = it
                        check(it.state == AudioRecord.STATE_INITIALIZED)
                        it.startRecording()
                        check(it.recordingState == AudioRecord.RECORDSTATE_RECORDING)
                    }
                }

                var offset = 0
                var checkCaptureAt = 0L
                while (running) {
                    // Only the capture thread waits for PCM. stop() unblocks a pending read off the UI thread.
                    val count = audio.read(window, offset, window.size - offset, AudioRecord.READ_BLOCKING)
                    if (!running) break
                    check(count > 0)
                    offset += count
                    if (offset < window.size) continue
                    offset = 0
                    val now = SystemClock.elapsedRealtime()
                    if (Build.VERSION.SDK_INT >= 29 && now >= checkCaptureAt) {
                        check(audio.activeRecordingConfiguration?.isClientSilenced != true)
                        checkCaptureAt = now + 250
                    }
                    onMeasurement(AudioMeasurementProcessor.dbfs(AudioMeasurementProcessor.rms(window)), now)
                }
            } catch (_: RuntimeException) {
                if (running) onError("Microphone recording failed or was silenced by Android.")
            } finally {
                synchronized(recorderLock) {
                    recorder?.let {
                        if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { it.stop() }
                        it.release()
                    }
                    recorder = null
                }
            }
        }
    }

    fun stop() {
        running = false
        thread(name = "ambient-audio-stop") {
            synchronized(recorderLock) {
                recorder?.let { if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { it.stop() } }
            }
        }
    }
}
