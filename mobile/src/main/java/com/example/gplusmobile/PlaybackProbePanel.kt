package com.example.gplusmobile

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.roundToInt

internal class PlaybackProbePanel(
    container: LinearLayout,
    private val connection: () -> TvConnection?,
    makeText: () -> TextView,
    rowParams: () -> LinearLayout.LayoutParams,
) {
    private enum class Command(val method: String, val path: String) {
        STATUS("GET", "status"), START("POST", "start"), STOP("POST", "stop")
    }

    private val context = container.context
    private val handler = Handler(Looper.getMainLooper())
    private var visible = false
    private var busy = false
    private var pending: Command? = null
    private var snapshot: JSONObject? = null
    private var endpoint: TvConnection? = null
    private var error: String? = null
    private val poll = Runnable { update() }

    private val summary = makeText().apply {
        text = "Checking TV playback capture…"
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    private val detail = makeText()
    private val meter = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
        max = 1000
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
    }
    private val start = Button(context).apply {
        text = "Start capture"
        setOnClickListener { enqueue(Command.START) }
    }
    private val stop = Button(context).apply {
        text = "Stop capture"
        setOnClickListener { enqueue(Command.STOP) }
    }
    private val copy = Button(context).apply {
        text = "Copy diagnostics"
        setOnClickListener {
            val clipboard = context.getSystemService(ClipboardManager::class.java)
            val report = listOf(summary.text, detail.text).joinToString("\n")
            clipboard.setPrimaryClip(ClipData.newPlainText("TV playback capture diagnostics", report))
            Toast.makeText(context, "Playback diagnostics copied", Toast.LENGTH_SHORT).show()
        }
    }

    init {
        container.addView(summary, rowParams())
        container.addView(meter, rowParams())
        container.addView(detail, rowParams())
        container.addView(start, rowParams())
        container.addView(stop, rowParams())
        container.addView(copy, rowParams())
        render()
    }

    fun setVisible(value: Boolean) {
        visible = value
        handler.removeCallbacks(poll)
        if (value) update()
    }

    private fun enqueue(command: Command) {
        pending = command
        render()
        update()
    }

    private fun update() {
        handler.removeCallbacks(poll)
        if (!visible || busy) return
        val tv = connection()
        if (endpoint != tv) {
            endpoint = tv
            snapshot = null
            error = null
        }
        if (tv == null) {
            error = "Enter the TV IP address and connection code on the remote page."
            pending = null
            render()
            return
        }

        val command = pending ?: Command.STATUS
        busy = true
        thread(name = "tv-playback-diagnostics") {
            val result = runCatching { request(tv, command) }
            handler.post {
                busy = false
                if (pending == command) pending = null
                if (!visible) return@post
                if (connection() != tv) {
                    update()
                    return@post
                }
                result.onSuccess {
                    snapshot = it
                    error = null
                }.onFailure {
                    error = it.message ?: "Could not read playback diagnostics from the TV."
                }
                render()
                if (pending != null) {
                    update()
                } else {
                    val delay = if (error == null && snapshot?.optString("status") == "CAPTURING") 200L else 1_000L
                    handler.postDelayed(poll, delay)
                }
            }
        }
    }

    private fun render() {
        val data = snapshot
        val status = data?.optString("status") ?: "IDLE"
        val signal = data?.optString("signal") ?: "No signal"
        val headline = when {
            error != null -> "TV connection · ${error}"
            status == "REQUESTING" && data?.optString("consent") != "Granted" ->
                "REQUESTING · Open TV Agent on the TV and select Approve / start audio capture."
            else -> "$status · $signal"
        }
        if (summary.text.toString() != headline) summary.text = headline
        val level = data?.optDouble("level", 0.0) ?: 0.0
        meter.progress = if (status == "CAPTURING" && error == null) (level.coerceIn(0.0, 100.0) * 10).roundToInt() else 0
        detail.text = data?.let(::diagnostics).orEmpty()
        start.isEnabled = pending == null && error == null && data?.optBoolean("supported") == true &&
            status != "REQUESTING" && status != "CAPTURING"
        stop.isEnabled = pending == null && (status == "REQUESTING" || status == "CAPTURING")
        copy.isEnabled = data != null
    }

    private fun diagnostics(data: JSONObject): String {
        val rms = data.optDouble("rms", 0.0)
        val peak = data.optDouble("peak", 0.0)
        val level = data.optDouble("level", 0.0)
        val frames = data.optLong("frames")
        val duration = data.optLong("durationMs") / 1_000.0
        val evidence = when {
            frames == 0L -> "No PCM frames received"
            peak == 0.0 -> "PCM frames received · latest window is silent"
            else -> "Non-zero PCM in the latest measured window"
        }
        val audioSession = if (data.isNull("audioSessionId")) "—" else data.optString("audioSessionId")
        return listOf(
            "${data.optString("manufacturer")} ${data.optString("model")} · Android ${data.optString("android")} · SDK ${data.optInt("sdk")}",
            "MediaProjection: ${data.optString("consent")}",
            "AudioRecord initialized: ${if (data.optBoolean("initialized")) "Yes" else "No"}",
            "AudioRecord state: ${data.optString("recordState")}",
            "Audio session ID: $audioSession",
            "${data.optInt("sampleRate")} Hz · mono PCM16 · usages ${data.optString("filters")}",
            String.format(Locale.US, "RMS %.5f · Peak %.5f · Level %.2f%%", rms, peak, level),
            String.format(Locale.US, "PCM frames %,d · Duration %.1fs", frames, duration),
            evidence,
            "Last capture error: ${data.optString("error").ifBlank { "—" }}",
        ).joinToString("\n")
    }

    private fun request(tv: TvConnection, command: Command): JSONObject {
        val url = URL("http", tv.host, 8765, "/playback/${command.path}")
        val http = url.openConnection() as HttpURLConnection
        try {
            http.requestMethod = command.method
            http.instanceFollowRedirects = false
            http.connectTimeout = 1_200
            http.readTimeout = 1_200
            http.setRequestProperty("X-Bridge-Code", tv.code)
            when (val status = http.responseCode) {
                200 -> return http.inputStream.bufferedReader(Charsets.UTF_8).use {
                    val chars = CharArray(4096)
                    var size = 0
                    while (size < chars.size) {
                        val count = it.read(chars, size, chars.size - size)
                        if (count < 0) break
                        size += count
                    }
                    if (size == chars.size) throw IOException("The TV sent an oversized diagnostics response.")
                    JSONObject(String(chars, 0, size))
                }
                403 -> throw IOException("Check the connection code shown on the TV.")
                404 -> throw IOException("Install the updated TV Agent on the television.")
                else -> throw IOException("TV Agent returned HTTP $status.")
            }
        } catch (_: java.net.SocketTimeoutException) {
            throw IOException("Check the network and start remote control in TV Agent.")
        } finally {
            http.disconnect()
        }
    }
}
