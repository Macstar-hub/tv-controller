package com.example.gplustvagent

import android.os.Build
import org.json.JSONObject

internal enum class PlaybackStatus { IDLE, REQUESTING, CAPTURING, ERROR }

internal data class PlaybackSnapshot(
    val id: Long = 0,
    val status: PlaybackStatus = PlaybackStatus.IDLE,
    val consent: String = "Not requested",
    val initialized: Boolean = false,
    val recordState: String = "Not created",
    val audioSessionId: Int? = null,
    val sampleRate: Int = 48_000,
    val frames: Long = 0,
    val durationMs: Long = 0,
    val rms: Double = 0.0,
    val peak: Double = 0.0,
    val signal: String = "No signal",
    val error: String? = null,
)

internal object PlaybackProbe {
    @Volatile private var current = PlaybackSnapshot()
    val supported get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

    @Synchronized
    fun request(): Long? {
        if (!supported || current.status == PlaybackStatus.CAPTURING) return null
        if (current.status != PlaybackStatus.REQUESTING) {
            current = PlaybackSnapshot(current.id + 1, PlaybackStatus.REQUESTING, "Waiting for approval on the TV")
        }
        return current.id
    }

    fun needsApproval(id: Long) = current.let {
        it.id == id && it.status == PlaybackStatus.REQUESTING && it.consent != "Granted"
    }

    fun runningCaptureId(): Long? = current.takeIf { it.status == PlaybackStatus.CAPTURING }?.id

    fun isRequested(id: Long) = current.let { it.id == id && it.status == PlaybackStatus.REQUESTING }
    fun isActive(id: Long) = current.let {
        it.id == id && (it.status == PlaybackStatus.REQUESTING || it.status == PlaybackStatus.CAPTURING)
    }

    @Synchronized
    fun update(id: Long, transform: (PlaybackSnapshot) -> PlaybackSnapshot) {
        if (isActive(id)) current = transform(current)
    }

    @Synchronized
    fun stop() {
        if (!isActive(current.id)) return
        current = current.copy(
            id = current.id + 1, status = PlaybackStatus.IDLE, consent = "Stopped",
            recordState = "Stopped", signal = "No signal",
        )
    }

    fun finish(id: Long, message: String, consent: String? = null) {
        update(id) {
            it.copy(status = PlaybackStatus.ERROR, consent = consent ?: it.consent, recordState = "Stopped",
                signal = "No signal", error = message)
        }
    }

    fun json(): String {
        val snapshot = current
        return JSONObject().apply {
            put("supported", supported)
            put("android", Build.VERSION.RELEASE)
            put("sdk", Build.VERSION.SDK_INT)
            put("manufacturer", Build.MANUFACTURER)
            put("model", Build.MODEL)
            put("status", if (supported) snapshot.status.name else "ERROR")
            put("consent", snapshot.consent)
            put("initialized", snapshot.initialized)
            put("recordState", snapshot.recordState)
            put("audioSessionId", snapshot.audioSessionId ?: JSONObject.NULL)
            put("sampleRate", snapshot.sampleRate)
            put("filters", "MEDIA, GAME")
            put("frames", snapshot.frames)
            put("durationMs", snapshot.durationMs)
            put("rms", snapshot.rms)
            put("peak", snapshot.peak)
            put("level", snapshot.rms * 100)
            put("signal", snapshot.signal)
            put("error", if (!supported) "Playback capture requires Android 10 or later." else snapshot.error ?: "")
        }.toString()
    }
}
