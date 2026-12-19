package com.example.gplustvagent

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.projection.MediaProjection
import android.os.Build
import android.os.SystemClock
import kotlin.concurrent.thread

@TargetApi(Build.VERSION_CODES.Q)
internal class PlaybackAudioCapture(
    private val id: Long,
    private val projection: MediaProjection,
    private val onError: (String) -> Unit,
) {
    private val lock = Any()
    private var recorder: AudioRecord? = null
    @Volatile private var running = true

    @SuppressLint("MissingPermission") // The TV grants RECORD_AUDIO before obtaining projection consent.
    fun start() {
        thread(name = "tv-playback-capture") {
            try {
                val rate = 48_000
                val encoding = AudioFormat.ENCODING_PCM_16BIT
                val channel = AudioFormat.CHANNEL_IN_MONO
                val window = ShortArray(rate / 5)
                val minimum = AudioRecord.getMinBufferSize(rate, channel, encoding)
                check(minimum > 0) { "TV rejected 48 kHz mono PCM16 (buffer result $minimum)." }
                val record = synchronized(lock) {
                    if (!running || !PlaybackProbe.isActive(id)) return@thread
                    val format = AudioFormat.Builder().setEncoding(encoding)
                        .setSampleRate(rate).setChannelMask(channel).build()
                    val config = AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .build()
                    AudioRecord.Builder().setAudioFormat(format).setBufferSizeInBytes(maxOf(minimum, window.size * 4))
                        .setAudioPlaybackCaptureConfig(config).build().also { recorder = it }
                }
                check(record.state == AudioRecord.STATE_INITIALIZED) { "AudioRecord did not initialize." }
                PlaybackProbe.update(id) {
                    it.copy(initialized = true, recordState = "Initialized", audioSessionId = record.audioSessionId,
                        sampleRate = record.sampleRate)
                }
                val started = synchronized(lock) {
                    if (!running || !PlaybackProbe.isActive(id)) return@thread
                    record.startRecording()
                    check(record.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "AudioRecord did not start." }
                    SystemClock.elapsedRealtime()
                }
                PlaybackProbe.update(id) {
                    it.copy(status = PlaybackStatus.CAPTURING, recordState = "Recording")
                }
                var frames = 0L
                var offset = 0
                while (running && PlaybackProbe.isActive(id)) {
                    val count = record.read(window, offset, window.size - offset, AudioRecord.READ_BLOCKING)
                    if (!running || !PlaybackProbe.isActive(id)) break
                    check(count > 0) { "AudioRecord.read returned $count." }
                    offset += count
                    frames += count
                    if (offset < window.size) continue
                    PlaybackReferenceBuffer.offer(id, frames / window.size, SystemClock.elapsedRealtimeNanos(), window)
                    val level = PlaybackAudioAnalyzer.analyze(window, offset)
                    val elapsed = SystemClock.elapsedRealtime() - started
                    PlaybackProbe.update(id) {
                        it.copy(rms = level.rms, peak = level.peak, signal = level.signal, frames = frames, durationMs = elapsed)
                    }
                    offset = 0
                }
            } catch (error: RuntimeException) {
                if (running) onError(error.message ?: "Playback AudioRecord failed.")
            } finally {
                PlaybackReferenceBuffer.end(id)
                synchronized(lock) {
                    recorder?.let { record ->
                        if (record.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { record.stop() }
                        record.release()
                    }
                    recorder = null
                }
            }
        }
    }

    fun stop() {
        running = false
        thread(name = "tv-playback-capture-stop") {
            synchronized(lock) {
                recorder?.let { if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { it.stop() } }
            }
        }
    }
}
