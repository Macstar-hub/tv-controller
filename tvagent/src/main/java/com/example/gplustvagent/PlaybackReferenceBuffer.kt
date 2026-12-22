package com.example.gplustvagent

import android.os.SystemClock
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream

/** A short, opt-in PCM tail for the Sound Reference test. The playback POC still uses its own metrics. */
internal object PlaybackReferenceBuffer {
    private data class Frame(val sequence: Long, val endNs: Long, val samples: ShortArray)

    private val frames = ArrayDeque<Frame>()
    @Volatile private var enabledId = 0L
    @Volatile private var leaseUntilNs = 0L

    @Synchronized
    fun toggle(id: Long): Boolean {
        frames.clear()
        leaseUntilNs = 0
        enabledId = if (enabledId == id) 0 else id
        return enabledId == id
    }

    @Synchronized
    fun end(id: Long) {
        if (enabledId != id) return
        enabledId = 0
        leaseUntilNs = 0
        frames.clear()
    }

    fun offer(id: Long, sequence: Long, endNs: Long, samples: ShortArray) {
        if (enabledId != id) return
        synchronized(this) {
            if (enabledId != id) return
            if (endNs >= leaseUntilNs) {
                frames.clear()
                return
            }
            if (frames.size == 8) frames.removeFirst()
            frames.addLast(Frame(sequence, endNs, samples.copyOf()))
        }
    }

    fun packet(activeId: Long?, requestedId: Long, after: Long): ByteArray {
        val now = SystemClock.elapsedRealtimeNanos()
        val status = when {
            activeId == null -> 0
            activeId != enabledId -> 1
            else -> 2
        }
        val freshFrames = synchronized(this) {
            if (status != 2 || enabledId != activeId) {
                emptyList()
            } else {
                if (now >= leaseUntilNs) frames.clear()
                leaseUntilNs = now + 2_000_000_000L
                val cursor = if (requestedId == activeId) after else 0
                frames.filter { it.sequence > cursor }.takeLast(3)
            }
        }
        val output = ByteArrayOutputStream()
        DataOutputStream(output).use { data ->
            data.writeInt(0x53524631) // SRF1
            data.writeInt(status)
            data.writeLong(activeId ?: 0)
            data.writeInt(48_000)
            data.writeLong(SystemClock.elapsedRealtimeNanos())
            data.writeInt(freshFrames.size)
            for (frame in freshFrames) {
                data.writeLong(frame.sequence)
                data.writeLong(frame.endNs)
                data.writeInt(frame.samples.size)
                for (sample in frame.samples) data.writeShort(sample.toInt())
            }
        }
        return output.toByteArray()
    }
}
