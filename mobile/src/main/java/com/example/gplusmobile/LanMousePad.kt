package com.example.gplusmobile

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

internal class LanMousePad : AutoCloseable {
    private class Session(val tv: TvConnection, val onError: (String) -> Unit) {
        var ready = false
        var inFlight = false
        var clickInFlight = false
        var x = 0
        var y = 0
        var lastSent = 0L
    }

    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private var session: Session? = null
    val enabled get() = session != null
    private val tick = Runnable { sendMotion() }

    fun start(tv: TvConnection, onReady: () -> Unit, onError: (String) -> Unit) {
        val next = Session(tv, onError)
        session = next
        worker.execute {
            val status = request(tv, "/pointer/start")
            main.post {
                if (session !== next) return@post
                if (status == 204) {
                    next.ready = true
                    next.lastSent = SystemClock.elapsedRealtime()
                    onReady()
                    if (session === next) main.postDelayed(tick, FRAME_MS)
                } else {
                    next.onError(errorMessage(status))
                }
            }
        }
    }

    fun move(x: Int, y: Int) {
        val current = session ?: return
        current.x = (current.x + x).coerceIn(-2048, 2048)
        current.y = (current.y + y).coerceIn(-2048, 2048)
    }

    fun click(onResult: (String?) -> Unit) {
        val current = session ?: return
        if (!current.ready || current.clickInFlight) return
        current.clickInFlight = true
        // Apply deltas that were waiting when OK was pressed before selecting the target.
        val path = "/pointer/click/${current.x}/${current.y}"
        current.x = 0
        current.y = 0
        worker.execute {
            val status = request(current.tv, path)
            main.post {
                if (session !== current) return@post
                current.clickInFlight = false
                current.lastSent = SystemClock.elapsedRealtime()
                onResult(when (status) {
                    204 -> null
                    404 -> "Install the updated GPlus TV Agent to click with Mouse Pad."
                    422 -> "The TV could not click here. Move the pointer and try again."
                    else -> errorMessage(status)
                })
            }
        }
    }

    private fun sendMotion() {
        val current = session ?: return
        if (!current.ready) return
        val now = SystemClock.elapsedRealtime()
        if (!current.inFlight && !current.clickInFlight &&
            (current.x != 0 || current.y != 0 || now - current.lastSent >= 1_000)
        ) {
            val path = "/pointer/move/${current.x}/${current.y}"
            current.x = 0
            current.y = 0
            current.inFlight = true
            worker.execute {
                val status = request(current.tv, path)
                main.post {
                    if (session !== current) return@post
                    current.inFlight = false
                    current.lastSent = SystemClock.elapsedRealtime()
                    if (status != 204) current.onError(errorMessage(status))
                }
            }
        }
        main.postDelayed(tick, FRAME_MS)
    }

    fun stop() {
        val current = session ?: return
        session = null
        main.removeCallbacks(tick)
        worker.execute { request(current.tv, "/pointer/stop") }
    }

    override fun close() {
        stop()
        worker.shutdown()
    }

    private fun request(tv: TvConnection, path: String): Int {
        val connection = URL("http", tv.host, 8765, path).openConnection() as HttpURLConnection
        return try {
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 1_200
            connection.readTimeout = 1_200
            connection.setRequestProperty("X-Bridge-Code", tv.code)
            connection.responseCode
        } catch (_: IOException) {
            0
        } finally {
            connection.disconnect()
        }
    }

    private fun errorMessage(status: Int) = when (status) {
        403 -> "Check the connection code shown on the TV."
        404 -> "Install the updated GPlus TV Agent to use the Wi-Fi pointer."
        428 -> "On the TV, open Navigation settings and enable GPlus TV Navigation."
        409 -> "The TV pointer stopped. Tap Mouse Pad to start it again."
        else -> "Could not reach the TV. Check Wi-Fi and start remote control in TV Agent."
    }

    companion object {
        private const val FRAME_MS = 40L
    }
}
