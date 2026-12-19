package com.example.gplusmobile

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal class SoundReferenceActivity : Activity() {
    private val legacy get() = (application as ControllerApplication).soundSettings
    private var test: SoundReferenceSession? = null
    private var foreground = false
    private var startAfterPermission = false
    private var generation = 0
    private lateinit var report: TextView
    private lateinit var toggle: Button
    private lateinit var scenarioButton: Button
    private var scenario = SCENARIOS.first()
    private val log = ArrayDeque<String>()
    private val logClock = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSSZ", Locale.US)
    private var lastLogAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (20 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        root.addView(TextView(this).apply { text = "Adaptive Volume - Sound Reference"; textSize = 24f })
        root.addView(TextView(this).apply {
            text = "Diagnostics only. Start Playback Capture on TV Agent, approve it, then use Toggle LAN sound reference. Play audio on the TV."
        })
        toggle = Button(this).apply {
            text = "Start diagnostic test"
            setOnClickListener {
                if (test != null) stopTest() else requestStart()
            }
        }
        root.addView(toggle)
        scenarioButton = Button(this).apply {
            text = "Scenario · $scenario"
            setOnClickListener {
                AlertDialog.Builder(this@SoundReferenceActivity).setTitle("Test scenario")
                    .setSingleChoiceItems(SCENARIOS, SCENARIOS.indexOf(scenario)) { dialog, index ->
                        scenario = SCENARIOS[index]
                        text = "Scenario · $scenario"
                        lastLogAt = 0
                        dialog.dismiss()
                    }.show()
            }
        }
        root.addView(scenarioButton)
        root.addView(Button(this).apply {
            text = "Copy test measurements"
            setOnClickListener {
                if (log.isEmpty()) {
                    Toast.makeText(context, "Run the diagnostic test first.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val rows = listOf("timestamp,scenario,state,mic_rms,reference_rms,residual_rms,ambient_dbfs,tv_volume,proposed_volume") + log
                getSystemService(ClipboardManager::class.java).setPrimaryClip(
                    ClipData.newPlainText("Sound Reference test measurements", rows.joinToString("\n"))
                )
                Toast.makeText(context, "Test measurements copied.", Toast.LENGTH_SHORT).show()
            }
        })
        report = TextView(this).apply {
            text = "Ready"
            setTextIsSelectable(true)
        }
        root.addView(report)
        setContentView(ScrollView(this).apply { addView(root) })
    }

    override fun onResume() {
        super.onResume()
        foreground = true
        if (startAfterPermission) {
            startAfterPermission = false
            startTest()
        }
    }

    override fun onPause() {
        foreground = false
        stopTest()
        super.onPause()
    }

    private fun requestStart() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) startTest()
        else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE_PERMISSION)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != MICROPHONE_PERMISSION) return
        if (results.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            report.text = "Microphone permission is required for this test."
        } else if (foreground) {
            startTest()
        } else {
            startAfterPermission = true
        }
    }

    private fun startTest() {
        if (test != null) return
        val host = intent.getStringExtra(HOST) ?: return
        val code = intent.getStringExtra(CODE) ?: return
        // Explicitly starting the alternative mode releases the legacy microphone using its existing toggle.
        val switching = legacy.controller.mode == SoundMode.ADAPTIVE
        if (switching) legacy.select(SoundMode.MANUAL)
        val ticket = ++generation
        test = SoundReferenceSession(applicationContext, TvConnection(host, code), legacy.controller.mode == SoundMode.QUIET) { state ->
            runOnUiThread { if (ticket == generation && foreground) render(state) }
        }.also { it.start(microphoneDelayMs = if (switching) 300 else 0) }
        toggle.text = "Stop diagnostic test"
        report.text = "Initializing"
    }

    private fun stopTest() {
        val active = test ?: return
        generation++
        active.close()
        test = null
        toggle.text = "Start diagnostic test"
        report.text = "Stopped\n${report.text}"
    }

    private fun render(state: SoundReferenceDiagnostics) {
        fun number(value: Double?) = value?.let { String.format(Locale.US, "%.4f", it) } ?: "—"
        fun db(value: Double?) = value?.let { String.format(Locale.US, "%.1f dB", it) } ?: "—"
        fun dbfs(value: Double?) = value?.let { String.format(Locale.US, "%.1f dBFS", it) } ?: "—"
        fun signal(level: ReferenceLevel?) =
            "RMS ${number(level?.rms)} · peak ${number(level?.peak)} · ${dbfs(level?.dbfs)}"
        val echo = state.echo
        report.text = listOf(
            state.state,
            "Microphone · ${state.microphoneStatus}",
            "${signal(state.microphone)} · ${state.microphoneFrames} PCM frames",
            "TV reference · ${state.referenceStatus}",
            "${signal(state.reference)} · ${state.referenceFrames} PCM frames",
            "AEC · ${echo?.detail ?: "Unavailable"}",
            "Synchronization · ${echo?.detail ?: state.state}",
            "Estimated delay · ${echo?.let { String.format(Locale.US, "%.1f ms", it.delayMs) } ?: "—"}",
            "Estimated echo RMS · ${number(echo?.level?.rms)}",
            "Residual · ${signal(echo?.residual)}",
            "Echo reduction estimate · ${db(echo?.reductionDb)}",
            "Ambient estimate · ${dbfs(state.ambient?.let { echo?.residual?.dbfs })}",
            "Smoothed ambient · ${dbfs(state.ambient?.smoothedDb)}",
            "Noise floor · ${dbfs(state.ambient?.floorDb)}",
            "Confidence · ${echo?.let { "${(it.confidence * 100).toInt()}%" } ?: "—"}",
            "Classification · ${state.ambient?.classification ?: "Unknown"}",
            "TV volume · ${state.volume ?: "—"}",
            "Proposed volume · ${state.proposal?.target ?: "—"}",
            "Controller · ${state.proposal?.reason ?: "Waiting"}",
            "Last proposal · ${state.proposal?.last ?: "—"}",
            "Last actual adjustment · None in diagnostic mode",
            "Processing error · ${state.error ?: "—"}",
        ).joinToString("\n")
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastLogAt < 500) return
        lastLogAt = now
        if (log.size == 600) log.removeFirst()
        log.addLast(listOf(logClock.format(Date()), scenario, state.state, state.microphone?.rms, state.reference?.rms,
            echo?.residual?.rms, state.ambient?.let { echo?.residual?.dbfs }, state.volume, state.proposal?.target)
            .joinToString(",") { it?.toString().orEmpty() })
    }

    companion object {
        private const val HOST = "tv_host"
        private const val CODE = "tv_code"
        private const val MICROPHONE_PERMISSION = 91
        private val SCENARIOS = arrayOf(
            "TV playing in a quiet room", "Speaking near the phone", "Background noise", "TV volume changed",
            "TV muted", "Playback paused", "Playback stopped", "Sudden sound", "Reference interrupted and restored",
        )

        fun intent(context: Context, tv: TvConnection) =
            Intent(context, SoundReferenceActivity::class.java).putExtra(HOST, tv.host).putExtra(CODE, tv.code)
    }
}
