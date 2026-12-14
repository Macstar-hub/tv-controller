package com.example.gplusmobile

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import kotlin.concurrent.thread

internal class AudioMonitor(
    private val onMeasurement: (Double) -> Unit,
    private val onError: (String) -> Unit,
) {
    @Volatile private var running = true

    @SuppressLint("MissingPermission") // The activity checks RECORD_AUDIO before creating this monitor.
    fun start() {
        thread(name = "ambient-audio") {
            var recorder: AudioRecord? = null
            try {
                val rate = 16_000
                val channel = AudioFormat.CHANNEL_IN_MONO
                val format = AudioFormat.ENCODING_PCM_16BIT
                val window = ShortArray(rate / 4)
                val minimum = AudioRecord.getMinBufferSize(rate, channel, format)
                check(minimum > 0)
                val audio = AudioRecord(MediaRecorder.AudioSource.MIC, rate, channel, format,
                    maxOf(minimum, window.size * 4))
                recorder = audio
                check(audio.state == AudioRecord.STATE_INITIALIZED)
                if (!running) return@thread
                audio.startRecording()
                check(audio.recordingState == AudioRecord.RECORDSTATE_RECORDING)

                val levels = ArrayList<Double>(4)
                var offset = 0
                while (running) {
                    val count = audio.read(window, offset, window.size - offset, AudioRecord.READ_NON_BLOCKING)
                    check(count >= 0)
                    if (count == 0) {
                        Thread.sleep(15)
                        continue
                    }
                    offset += count
                    if (offset < window.size) continue
                    offset = 0
                    levels.add(AudioMeasurementProcessor.dbfs(AudioMeasurementProcessor.rms(window)))
                    if (levels.size < 4) continue
                    check(Build.VERSION.SDK_INT < 29 || audio.activeRecordingConfiguration?.isClientSilenced != true)
                    if (running) onMeasurement(AudioMeasurementProcessor.median(levels))
                    levels.clear()
                }
            } catch (_: RuntimeException) {
                if (running) onError("Microphone recording failed or was silenced by Android.")
            } finally {
                recorder?.let {
                    if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { it.stop() }
                    it.release()
                }
            }
        }
    }

    fun stop() {
        running = false
    }
}
