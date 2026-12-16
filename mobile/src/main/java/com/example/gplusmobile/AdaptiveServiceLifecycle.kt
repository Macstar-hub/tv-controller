package com.example.gplusmobile

// The Activity, foreground service, and session use this state on the main thread.
internal class AdaptiveServiceLifecycle {
    private var nextId = 0L
    var requestId: Long? = null
        private set
    var running = false
        private set

    fun request(): Long {
        val id = ++nextId
        requestId = id
        running = false
        return id
    }

    fun started(id: Long): Boolean {
        if (requestId != id || running) return false
        running = true
        return true
    }

    fun cancel(): Boolean {
        val wasRequested = requestId != null
        requestId = null
        running = false
        return wasRequested
    }

    fun canControl(mode: SoundMode, uiResumed: Boolean) =
        if (mode == SoundMode.ADAPTIVE) running else uiResumed
}
