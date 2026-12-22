package com.example.gplusmobile

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import java.io.DataInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

internal data class ReferencePcm(val sequence: Long, val endNs: Long, val samples: ShortArray)

internal class SoundReferenceMic(
    private val context: Context,
    private val onSamples: (ReferencePcm) -> Unit,
    private val onError: (String) -> Unit,
) {
    private val lock = Any()
    @Volatile private var running = true
    private var recorder: AudioRecord? = null

    @SuppressLint("MissingPermission") // The diagnostics activity requests microphone access first.
    fun start() {
        thread(name = "reference-microphone") {
            try {
                val rate = 48_000
                val channel = AudioFormat.CHANNEL_IN_MONO
                val format = AudioFormat.ENCODING_PCM_16BIT
                val audio = context.getSystemService(AudioManager::class.java)
                val unprocessed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                    audio.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
                val source = if (unprocessed) MediaRecorder.AudioSource.UNPROCESSED else MediaRecorder.AudioSource.VOICE_RECOGNITION
                val window = ShortArray(rate / 10)
                val minimum = AudioRecord.getMinBufferSize(rate, channel, format)
                check(minimum > 0) { "48 kHz mono microphone capture is unavailable." }
                val record = synchronized(lock) {
                    if (!running) return@thread
                    AudioRecord(source, rate, channel, format, maxOf(minimum, window.size * 4)).also {
                        recorder = it
                        check(it.state == AudioRecord.STATE_INITIALIZED) { "Microphone AudioRecord did not initialize." }
                        it.startRecording()
                        check(it.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone recording did not start." }
                    }
                }
                var countInWindow = 0
                var sequence = 0L
                var privacyCheckAt = 0L
                while (running) {
                    val count = record.read(window, countInWindow, window.size - countInWindow, AudioRecord.READ_BLOCKING)
                    if (!running) break
                    check(count > 0) { "Microphone read failed ($count)." }
                    countInWindow += count
                    if (countInWindow == window.size) {
                        val now = SystemClock.elapsedRealtimeNanos()
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && now >= privacyCheckAt) {
                            check(record.activeRecordingConfiguration?.isClientSilenced != true) { "Android silenced the microphone." }
                            privacyCheckAt = now + 500_000_000L
                        }
                        onSamples(ReferencePcm(++sequence, now, window.copyOf()))
                        countInWindow = 0
                    }
                }
            } catch (error: RuntimeException) {
                if (running) onError(error.message ?: "Microphone failed.")
            } finally {
                synchronized(lock) {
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
        thread(name = "reference-microphone-stop") {
            synchronized(lock) {
                recorder?.let { if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) runCatching { it.stop() } }
            }
        }
    }
}

internal data class ReferenceBatch(
    val status: Int,
    val capture: Long,
    val sentByTvNs: Long,
    val requestedNs: Long,
    val receivedNs: Long,
    val frames: List<ReferencePcm>,
)

internal class TvSoundReferenceSource(private val tv: TvConnection) {
    private var captureId = 0L
    private var after = 0L

    fun poll(): ReferenceBatch {
        val path = "/playback/reference/$captureId/$after"
        val http = URL("http", tv.host, 8765, path).openConnection() as HttpURLConnection
        try {
            http.instanceFollowRedirects = false
            http.connectTimeout = 700
            http.readTimeout = 800
            http.setRequestProperty("X-Bridge-Code", tv.code)
            val requested = SystemClock.elapsedRealtimeNanos()
            when (val status = http.responseCode) {
                200 -> Unit
                404 -> throw IOException("Install the updated TV Agent.")
                403 -> throw IOException("Check the TV connection code.")
                else -> throw IOException("TV reference returned HTTP $status.")
            }
            return DataInputStream(http.inputStream.buffered()).use { input ->
                if (input.readInt() != 0x53524631) throw IOException("Invalid TV reference protocol.")
                val status = input.readInt()
                val id = input.readLong()
                if (input.readInt() != 48_000 || status !in 0..2) throw IOException("Invalid TV reference format.")
                val sent = input.readLong()
                val received = SystemClock.elapsedRealtimeNanos()
                val count = input.readInt()
                if (count !in 0..3) throw IOException("Invalid TV reference packet size.")
                var sequence = if (id == captureId) after else 0
                val frames = List(count) {
                    val number = input.readLong()
                    val time = input.readLong()
                    if (number <= sequence || input.readInt() != 9_600) throw IOException("Invalid TV PCM window.")
                    sequence = number
                    ReferencePcm(number, time, ShortArray(9_600) { input.readShort() })
                }
                captureId = id
                after = sequence
                ReferenceBatch(status, id, sent, requested, received, frames)
            }
        } finally {
            http.disconnect()
        }
    }
}
