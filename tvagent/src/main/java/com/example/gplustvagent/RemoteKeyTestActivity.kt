package com.example.gplustvagent

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.CountDownTimer
import android.os.SystemClock
import android.view.Gravity
import android.view.KeyEvent
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

internal object RemoteKeyReport {
    @Volatile
    var completed: String? = null
}

class RemoteKeyTestActivity : Activity() {
    private val events = ArrayList<String>(100)
    private lateinit var start: Button
    private lateinit var clear: Button
    private lateinit var status: TextView
    private lateinit var output: TextView
    private var startTime = 0L
    private var timer: CountDownTimer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (32 * resources.displayMetrics.density).toInt()
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padding, padding, padding, padding)
            setBackgroundColor(0xFF101820.toInt())
        }
        layout.addView(TextView(this).apply {
            text = "Remote key test"
            textSize = 26f
            setTextColor(Color.WHITE)
        })
        status = TextView(this).apply {
            textSize = 18f
            setTextColor(Color.WHITE)
        }
        output = TextView(this).apply {
            textSize = 14f
            typeface = Typeface.MONOSPACE
            setTextColor(0xFFB8D8E8.toInt())
        }
        start = Button(this).apply {
            text = "Start 20-second test"
            setOnClickListener { startRecording() }
        }
        clear = Button(this).apply {
            text = "Clear report"
            setOnClickListener {
                RemoteKeyReport.completed = null
                output.text = ""
                showIdleStatus()
            }
        }
        layout.addView(status)
        layout.addView(LinearLayout(this).apply {
            addView(start)
            addView(clear)
        })
        layout.addView(output)
        setContentView(layout)
        showIdleStatus()
        start.requestFocus()
    }

    private fun showIdleStatus() {
        clear.isEnabled = RemoteKeyReport.completed != null
        status.text = if (clear.isEnabled) "Report ready. On the phone, tap Get TV key report."
        else "Start the test, then press one key at a time on the physical remote."
    }

    private fun startRecording() {
        if (timer != null) return
        RemoteKeyReport.completed = null
        events.clear()
        startTime = SystemClock.uptimeMillis()
        output.text = ""
        start.isEnabled = false
        clear.isEnabled = false
        status.text = "Recording • 20 seconds"
        timer = object : CountDownTimer(20_000, 1_000) {
            override fun onTick(remaining: Long) {
                status.text = "Recording • ${(remaining + 999) / 1000} seconds"
            }

            override fun onFinish() = stopRecording()
        }.start()
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (timer == null || !hasWindowFocus()) return super.dispatchKeyEvent(event)
        if (event.eventTime < startTime) return true
        val action = when (event.action) {
            KeyEvent.ACTION_DOWN -> "DOWN"
            KeyEvent.ACTION_UP -> "UP"
            else -> "ACTION_${event.action}"
        }
        val name = KeyEvent.keyCodeToString(event.keyCode)
        events += "+${event.eventTime - startTime}ms $action $name code=${event.keyCode} " +
            "scan=${event.scanCode} repeat=${event.repeatCount} source=0x${event.source.toString(16)}"
        output.text = events.takeLast(4).joinToString("\n")
        if (events.size >= 100) stopRecording()
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) stopRecording()
    }

    override fun onPause() {
        stopRecording()
        super.onPause()
    }

    private fun stopRecording() {
        val active = timer ?: return
        timer = null
        active.cancel()
        val report = events.joinToString("\n").ifBlank { "No key events reached the test screen." }
        RemoteKeyReport.completed = "TV remote key test | ${Build.MODEL} | Android API ${Build.VERSION.SDK_INT}\n$report"
        start.isEnabled = true
        showIdleStatus()
        start.requestFocus()
    }
}
