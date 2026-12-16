package com.example.gplusmobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.text.Editable
import android.text.InputFilter
import android.text.InputType
import android.text.TextWatcher
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.view.animation.TranslateAnimation
import android.view.inputmethod.InputMethodManager
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Space
import android.widget.TextView
import android.widget.Toast
import android.widget.ViewAnimator
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

class MainActivity : Activity() {
    private lateinit var pages: ViewAnimator
    private lateinit var playbackProbePanel: PlaybackProbePanel
    private val soundSession get() = (application as ControllerApplication).soundSettings
    private var activityResumed = false
    private var enableAdaptiveAfterResume = false
    private var swipeX = 0f
    private var swipeY = 0f
    private var swipeTime = 0L
    private var swipeEligible = false
    private var textFields = emptyList<EditText>()
    private lateinit var mouseButton: Button
    private lateinit var mouseStatus: TextView
    private var sentMouseMovement = false
    private lateinit var tvConnection: () -> TvConnection?
    private val lanMousePad = LanMousePad()
    private val gyroPointer by lazy {
        GyroPointer(getSystemService(SensorManager::class.java), ::mouseDisplayRotation) { x, y ->
            if (lanMousePad.enabled) {
                lanMousePad.move(x, y)
                return@GyroPointer
            }
            val remote = bluetooth
            if (remote?.moveMouse(x, y) != true) {
                stopMousePad(remote?.mouseUnavailableReason ?: "Mouse Pad disconnected. Reconnect Bluetooth remote and try again.")
            } else if (!sentMouseMovement) {
                sentMouseMovement = true
                mouseStatus.text = "Press OK to click. If no pointer appears, enter the TV IP and code to use Wi-Fi."
            }
        }
    }
    private var bluetooth: BluetoothDpad? = null
    private var bluetoothForeground = false
    private lateinit var bluetoothStatus: TextView
    private val bluetoothPreferences by lazy { getSharedPreferences("bluetooth_remote", MODE_PRIVATE) }

    @SuppressLint("MissingPermission")
    override fun onResume() {
        super.onResume()
        activityResumed = true
        soundSession.updateConnection(tvConnection())
        soundSession.resume(pages.displayedChild == 1, ::renderSoundSettings)
        playbackProbePanel.setVisible(pages.displayedChild == 1)
        bluetoothForeground = true
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return
        val lastTv = bluetoothPreferences.getString("last_tv", null)
        if (lastTv != null && bluetooth == null) {
            val adapter = getSystemService(BluetoothManager::class.java)?.adapter
            if (adapter?.isEnabled == true) bluetoothController(adapter)
        }
        bluetooth?.resume(lastTv)
    }

    override fun onPostResume() {
        super.onPostResume()
        if (enableAdaptiveAfterResume) {
            enableAdaptiveAfterResume = false
            soundSession.select(SoundMode.ADAPTIVE)
        }
    }

    override fun onPause() {
        activityResumed = false
        playbackProbePanel.setVisible(false)
        stopMousePad()
        soundSession.pause()
        bluetoothForeground = false
        bluetooth?.pause()
        super.onPause()
    }

    override fun onDestroy() {
        lanMousePad.close()
        bluetooth?.close()
        super.onDestroy()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val preferences = getSharedPreferences("tv_connection", MODE_PRIVATE)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(24), dp(24), dp(28))
            isFocusableInTouchMode = true
        }
        val title = TextView(this).apply {
            text = "GPlus Controller"
            textSize = 28f
            setTextColor(color(R.color.remote_text))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            accessibilityHeading()
        }
        val openSound = Button(this).apply {
            text = "Sound settings"
            setOnClickListener { showPage(1) }
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(title, LinearLayout.LayoutParams(0, -2, 1f))
            addView(openSound)
        })

        val volumeUp = controlButton("+", "Increase TV volume")
        val volumeDown = controlButton("−", "Decrease TV volume")

        val result = TextView(this).apply {
            text = "Enter the IP and code shown on your TV."
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(color(R.color.remote_secondary))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            minHeight = dp(38)
        }
        val up = remoteButton("↑", "Up")
        val down = remoteButton("↓", "Down")
        val left = remoteButton("←", "Left")
        val right = remoteButton("→", "Right")
        val ok = remoteButton("OK", "OK", prominent = true)
        val dpad = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_LTR
            addView(buttonRow(Space(context), up, Space(context)))
            addView(buttonRow(left, ok, right))
            addView(buttonRow(Space(context), down, Space(context)))
        }
        val back = remoteButton("‹  Back", "Back").apply { textSize = 16f }
        val home = remoteButton("⌂  Home", "Home").apply { textSize = 16f }
        val controlsPanel = panel("TV controls")
        controlsPanel.addView(rocker("Volume", volumeUp, volumeDown), LinearLayout.LayoutParams(dp(132), -2).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = dp(8)
        })
        controlsPanel.addView(dpad, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        controlsPanel.addView(buttonRow(back, home), fieldParams())
        mouseButton = remoteButton("Mouse Pad", "Turn on Mouse Pad").apply {
            textSize = 16f
            setOnClickListener { toggleMousePad() }
        }
        mouseStatus = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(color(R.color.remote_secondary))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            visibility = View.GONE
        }
        controlsPanel.addView(buttonRow(mouseButton), fieldParams())
        controlsPanel.addView(mouseStatus, fieldParams())
        val bluetoothButton = Button(this).apply {
            text = "Bluetooth remote"
            setOnClickListener { openBluetoothRemote() }
        }
        bluetoothStatus = TextView(this).apply {
            text = "Connect Bluetooth to use arrows and OK."
            setTextColor(color(R.color.remote_secondary))
            gravity = Gravity.CENTER
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        controlsPanel.addView(bluetoothButton, fieldParams())
        controlsPanel.addView(bluetoothStatus, fieldParams())
        controlsPanel.addView(result, LinearLayout.LayoutParams(-1, -2))
        root.addView(controlsPanel, sectionParams())

        val ip = EditText(this).apply {
            hint = "TV IP address"
            inputType = InputType.TYPE_CLASS_PHONE
            setSingleLine(true)
            setText(soundSession.endpoint?.host ?: preferences.getString("ip", ""))
        }
        val code = EditText(this).apply {
            hint = "8-digit TV code"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(8))
            setSingleLine(true)
            setText(soundSession.endpoint?.code ?: preferences.getString("code", ""))
        }
        val connectionPanel = panel("TV connection")
        connectionPanel.addView(ip, fieldParams())
        connectionPanel.addView(code, fieldParams())
        val reportStatus = TextView(this).apply {
            setTextColor(color(R.color.remote_secondary))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val getKeyReport = Button(this).apply { text = "Get TV key report" }
        connectionPanel.addView(getKeyReport, fieldParams())
        connectionPanel.addView(reportStatus)
        root.addView(connectionPanel, sectionParams())

        val message = EditText(this).apply {
            hint = "Type a message for your TV"
            filters = arrayOf(InputFilter.LengthFilter(1000))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP
        }
        textFields = listOf(ip, code, message)
        val send = Button(this).apply { text = "Send to TV" }
        val messagePanel = panel("Message")
        messagePanel.addView(message, fieldParams())
        messagePanel.addView(send, fieldParams())
        root.addView(messagePanel, sectionParams())

        val soundVolumeDown = controlButton("−", "Decrease TV volume")
        val soundVolumeUp = controlButton("+", "Increase TV volume")
        val soundView = soundPage(soundVolumeDown, soundVolumeUp)
        tvConnection = {
            val host = ip.text.toString().trim()
            val pin = code.text.toString()
            if (isIpv4(host) && pin.matches(Regex("[0-9]{8}"))) TvConnection(host, pin) else null
        }
        val connectionWatcher = object : TextWatcher {
            override fun beforeTextChanged(text: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(text: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(text: Editable?) {
                soundSession.updateConnection(tvConnection())
            }
        }
        ip.addTextChangedListener(connectionWatcher)
        code.addTextChangedListener(connectionWatcher)
        pages = ViewAnimator(this).apply {
            animateFirstView = false
            addView(ScrollView(context).apply {
                isFillViewport = true
                addView(root)
            })
            addView(soundView)
        }
        setContentView(pages)
        root.requestFocus()
        if (intent.getBooleanExtra(AdaptiveVolumeService.OPEN_SOUND_SETTINGS, false)) showPage(1)

        val bridgeButtons = listOf(back, home, volumeDown, volumeUp, send, soundVolumeDown, soundVolumeUp)
        fun sendCommand(path: String, body: String = "") {
            val host = ip.text.toString().trim()
            val connectionCode = code.text.toString()
            if (!isIpv4(host) || !connectionCode.matches(Regex("[0-9]{8}"))) {
                result.text = "Enter the TV's IPv4 address and 8-digit connection code."
                if (path.startsWith("/volume/")) soundManualResult.text = result.text
                return
            }
            bridgeButtons.forEach { it.isEnabled = false }
            result.text = "Sending…"
            thread(name = "tv-command") {
                val outcome = try {
                    request(host, connectionCode, path, body)
                } catch (_: IOException) {
                    false to "Could not reach the TV. Check the IP, local network and TV service."
                }
                runOnUiThread {
                    if (isDestroyed) return@runOnUiThread
                    if (outcome.first) preferences.edit().putString("ip", host).putString("code", connectionCode).apply()
                    result.text = outcome.second
                    if (path.startsWith("/volume/")) {
                        soundManualResult.text = outcome.second
                        soundSession.refresh()
                    }
                    bridgeButtons.forEach { it.isEnabled = true }
                }
            }
        }

        getKeyReport.setOnClickListener {
            val host = ip.text.toString().trim()
            val connectionCode = code.text.toString()
            if (!isIpv4(host) || !connectionCode.matches(Regex("[0-9]{8}"))) {
                reportStatus.text = "Enter the TV's IP address and eight-digit TV Agent code."
                return@setOnClickListener
            }
            getKeyReport.isEnabled = false
            thread(name = "tv-key-report") {
                val report = runCatching { fetchKeyReport(host, connectionCode) }
                runOnUiThread {
                    if (!isDestroyed) {
                        getKeyReport.isEnabled = true
                        report.onSuccess { text ->
                            if (text == null) reportStatus.text = "Finish a Remote key test on the TV first."
                            else showKeyReport(text)
                        }.onFailure { error ->
                            reportStatus.text = error.message ?: "Could not read the key report."
                        }
                    }
                }
            }
        }

        val keys = mapOf(up to DpadKey.UP, down to DpadKey.DOWN,
            left to DpadKey.LEFT, right to DpadKey.RIGHT, ok to DpadKey.OK)
        for ((button, key) in keys) {
            button.setOnClickListener {
                if (key == DpadKey.OK && (lanMousePad.enabled || gyroPointer.active)) {
                    clickMousePad()
                    return@setOnClickListener
                }
                val remote = bluetooth
                if (remote != null) remote.send(key)
                else bluetoothStatus.text = "Connect your TV through Bluetooth remote first."
            }
        }
        back.setOnClickListener { sendCommand("/navigation/back") }
        home.setOnClickListener { sendCommand("/navigation/home") }
        val lower = View.OnClickListener {
            soundSession.manualVolumePressed()
            sendCommand("/volume/down")
        }
        val raise = View.OnClickListener {
            soundSession.manualVolumePressed()
            sendCommand("/volume/up")
        }
        volumeDown.setOnClickListener(lower)
        volumeUp.setOnClickListener(raise)
        soundVolumeDown.setOnClickListener(lower)
        soundVolumeUp.setOnClickListener(raise)
        send.setOnClickListener {
            val text = message.text.toString()
            if (text.isBlank()) result.text = "Enter a message."
            else sendCommand("/message", text)
        }
    }

    private lateinit var quietButton: Button
    private lateinit var adaptiveButton: Button
    private lateinit var calibrateButton: Button
    private lateinit var soundStatus: TextView
    private lateinit var soundDiagnostics: TextView
    private lateinit var soundManualResult: TextView

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(AdaptiveVolumeService.OPEN_SOUND_SETTINGS, false)) showPage(1)
    }

    private lateinit var boostLimitButton: Button

    private fun soundPage(volumeDown: Button, volumeUp: Button) = ScrollView(this).apply {
        isFillViewport = true
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            setPadding(dp(24), dp(24), dp(24), dp(28))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = "Sound Settings"
                    textSize = 28f
                    setTextColor(color(R.color.remote_text))
                    accessibilityHeading()
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(Button(context).apply {
                    text = "‹ Remote"
                    contentDescription = "Back to remote controls"
                    setOnClickListener { showPage(0) }
                })
            })

            val modes = panel("Sound mode")
            soundStatus = soundText().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            modes.addView(soundStatus, fieldParams())
            quietButton = Button(context).apply {
                setOnClickListener {
                    val mode = if (soundSession.controller.mode == SoundMode.QUIET) SoundMode.MANUAL else SoundMode.QUIET
                    soundSession.select(mode)
                }
            }
            adaptiveButton = Button(context).apply {
                setOnClickListener {
                    when {
                        soundSession.controller.mode == SoundMode.ADAPTIVE -> soundSession.select(SoundMode.MANUAL)
                        checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ->
                            soundSession.select(SoundMode.ADAPTIVE)
                        else -> requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), MICROPHONE_PERMISSION)
                    }
                }
            }
            modes.addView(quietButton, fieldParams())
            modes.addView(adaptiveButton, fieldParams())
            boostLimitButton = Button(context).apply {
                setOnClickListener {
                    val options = AdaptiveVolumeController.BOOST_STEPS_RANGE
                    val labels = options.map { if (it == 1) "+1 step" else "+$it steps" }.toTypedArray()
                    AlertDialog.Builder(this@MainActivity)
                        .setTitle("Maximum Adaptive boost")
                        .setSingleChoiceItems(labels, soundSession.controller.maxBoostSteps - options.first) { dialog, index ->
                            soundSession.setBoostLimit(options.first + index)
                            dialog.dismiss()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }
            modes.addView(boostLimitButton, fieldParams())
            modes.addView(soundText().apply {
                text = "Adaptive Mode listens to room and TV sound even while the phone is locked. Stop it here or from the Adaptive Volume notification."
            }, fieldParams())
            val rocker = rocker("TV volume", volumeUp, volumeDown)
            modes.addView(rocker, LinearLayout.LayoutParams(dp(132), -2).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(8)
            })
            soundManualResult = soundText().apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
            modes.addView(soundManualResult)
            addView(modes, sectionParams())

            val diagnostics = panel("Diagnostics")
            soundDiagnostics = soundText()
            diagnostics.addView(soundDiagnostics, fieldParams())
            calibrateButton = Button(context).apply {
                text = "Restart calibration"
                setOnClickListener { soundSession.recalibrate() }
            }
            diagnostics.addView(calibrateButton, fieldParams())
            diagnostics.addView(Button(context).apply {
                text = "Recent measurements and decisions"
                setOnClickListener { showSoundHistory() }
            }, fieldParams())
            diagnostics.addView(Button(context).apply {
                text = "Export adaptive log (CSV)"
                setOnClickListener {
                    try {
                        startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                            addCategory(Intent.CATEGORY_OPENABLE)
                            type = "text/csv"
                            putExtra(Intent.EXTRA_TITLE, "adaptive-volume.csv")
                        }, EXPORT_ADAPTIVE_LOG)
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(context, "A document picker is required to export the log.", Toast.LENGTH_LONG).show()
                    }
                }
            }, fieldParams())
            addView(diagnostics, sectionParams())

            val playback = panel("TV Audio Playback Capture")
            playbackProbePanel = PlaybackProbePanel(playback, { tvConnection() }, ::soundText, ::fieldParams)
            addView(playback, sectionParams())
        })
    }

    private fun soundText() = TextView(this).apply {
        textSize = 14f
        setTextColor(color(R.color.remote_secondary))
    }

    private fun renderSoundSettings() {
        val controller = soundSession.controller
        val quiet = controller.mode == SoundMode.QUIET
        val adaptive = controller.mode == SoundMode.ADAPTIVE
        fun level(value: Double?, unit: String) =
            value?.let { String.format(Locale.US, "%.1f %s", it, unit) } ?: "—"

        quietButton.text = if (quiet) "Turn Quiet Mode off" else "Turn Quiet Mode on · volume 6"
        adaptiveButton.text = if (adaptive) "Turn Adaptive Mode off" else "Turn Adaptive Mode on"
        val boost = controller.maxBoostSteps
        boostLimitButton.text = "Maximum Adaptive boost · +$boost ${if (boost == 1) "step" else "steps"}"
        calibrateButton.isEnabled = adaptive
        fun seconds(ms: Long) = String.format(Locale.US, "%.1fs", ms / 1_000.0)
        val tv = controller.volume?.let { "${it.level}  ·  range ${it.min}–${it.max}" } ?: "—"
        val status = "${soundSession.state}  ·  TV volume $tv"
        if (soundStatus.text.toString() != status) soundStatus.text = status
        soundDiagnostics.text = listOf(
            "Mode: ${controller.mode.label}",
            "Quiet: ${if (quiet) "On" else "Off"}  ·  Adaptive: ${if (adaptive) "On" else "Off"}",
            "Microphone permission: " + if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED) "Granted" else "Required",
            "Microphone: ${soundSession.recordingStatus}",
            "Calibration: " + when {
                !adaptive -> "Inactive"
                controller.baseline != null -> "Complete"
                else -> "${seconds(controller.calibrationProgress * AudioMeasurementProcessor.WINDOW_MS)} / " +
                    seconds(controller.calibrationTotal * AudioMeasurementProcessor.WINDOW_MS)
            },
            "Raw microphone: ${level(controller.measured, "dBFS")}",
            "Fast EMA: ${level(controller.fastEma, "dBFS")}",
            "Slow EMA: ${level(controller.slowEma, "dBFS")}",
            "Baseline: ${level(controller.baseline, "dBFS")}",
            "Noise delta: ${level(controller.delta, "dB")} fast · ${level(controller.releaseDelta, "dB")} slow",
            "Increase cooldown: ${seconds(soundSession.increaseCooldown)}",
            "Decrease cooldown: ${seconds(soundSession.decreaseCooldown)}",
            "Settling: ${if (soundSession.settling) "Yes" else "No"}",
            "Quiet cooldown: ${seconds(soundSession.quietCooldown)}",
            "Last adjustment: ${controller.lastAdjustment ?: "—"}",
            "Last error: ${controller.error ?: "—"}",
            if (soundSession.logWriteFailed) "Could not save the latest diagnostics to device storage." else null,
        ).filterNotNull().joinToString("\n")
    }

    private fun showSoundHistory() {
        val report = soundText().apply {
            text = soundSession.history.joinToString("\n").ifBlank { "No measurements or decisions yet." }
            setTextIsSelectable(true)
            setPadding(dp(20), dp(8), dp(20), dp(8))
        }
        AlertDialog.Builder(this)
            .setTitle("Recent measurements and decisions")
            .setView(ScrollView(this).apply { addView(report) })
            .setPositiveButton("Close", null)
            .show()
    }

    private fun showPage(page: Int) {
        if (page == pages.displayedChild) return
        if (page == 1) stopMousePad()
        currentFocus?.let {
            getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(it.windowToken, 0)
            it.clearFocus()
        }
        fun slide(from: Float, to: Float) = TranslateAnimation(
            TranslateAnimation.RELATIVE_TO_SELF, from, TranslateAnimation.RELATIVE_TO_SELF, to,
            TranslateAnimation.RELATIVE_TO_SELF, 0f, TranslateAnimation.RELATIVE_TO_SELF, 0f,
        ).apply { duration = 180 }
        val direction = if (page == 1) 1f else -1f
        pages.inAnimation = slide(direction, 0f)
        pages.outAnimation = slide(0f, -direction)
        pages.displayedChild = page
        pages.currentView.requestFocus()
        soundSession.setVisible(page == 1)
        playbackProbePanel.setVisible(activityResumed && page == 1)
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onBackPressed() {
        if (pages.displayedChild == 1) showPage(0) else super.onBackPressed()
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                swipeX = event.x
                swipeY = event.y
                swipeTime = SystemClock.uptimeMillis()
                val origin = IntArray(2)
                swipeEligible = textFields.none { field ->
                    if (!field.isShown) return@none false
                    field.getLocationOnScreen(origin)
                    event.rawX >= origin[0] && event.rawX < origin[0] + field.width &&
                        event.rawY >= origin[1] && event.rawY < origin[1] + field.height
                }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> swipeEligible = false
            MotionEvent.ACTION_MOVE -> if (abs(event.y - swipeY) > ViewConfiguration.get(this).scaledTouchSlop * 2 &&
                abs(event.y - swipeY) > abs(event.x - swipeX)) swipeEligible = false
            MotionEvent.ACTION_UP -> {
                val dx = event.x - swipeX
                val dy = event.y - swipeY
                val next = if (dx < 0) 1 else 0
                if (swipeEligible && abs(dx) > dp(80) && abs(dx) > 2 * abs(dy) &&
                    SystemClock.uptimeMillis() - swipeTime < 650 && pages.displayedChild != next
                ) {
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                    showPage(next)
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }

    @Suppress("DEPRECATION")
    private fun mouseDisplayRotation() = windowManager.defaultDisplay.rotation

    private fun toggleMousePad() {
        if (gyroPointer.active || lanMousePad.enabled) {
            stopMousePad()
            return
        }
        if (!gyroPointer.available) {
            stopMousePad("Mouse Pad requires a gyroscope.")
            return
        }

        val tv = tvConnection()
        if (tv != null) {
            mouseButton.text = "Mouse Pad · Connecting"
            mouseButton.contentDescription = "Cancel Mouse Pad"
            mouseStatus.text = "Connecting to TV Agent over Wi-Fi…"
            mouseStatus.visibility = View.VISIBLE
            lanMousePad.start(tv, onReady = {
                if (gyroPointer.start()) showMousePadActive()
                else stopMousePad("The phone could not start its gyroscope.")
            }, onError = ::stopMousePad)
            return
        }

        val remote = bluetooth
        val error = when {
            remote == null -> "Enter the TV IP and code to use Mouse Pad over Wi-Fi."
            remote.mouseUnavailableReason != null -> remote.mouseUnavailableReason
            !remote.moveMouse(0, 0) -> "Could not start the TV pointer. Reconnect Bluetooth remote and try again."
            !gyroPointer.start() -> "The phone could not start its gyroscope."
            else -> null
        }
        if (error != null) {
            stopMousePad(error)
            return
        }
        showMousePadActive()
    }

    private fun showMousePadActive() {
        mouseButton.text = "Mouse Pad · On"
        mouseButton.contentDescription = "Turn off Mouse Pad"
        mouseStatus.text = "Rotate the phone to move the TV pointer. Press OK to click."
        mouseStatus.visibility = View.VISIBLE
    }

    private fun clickMousePad() {
        if (lanMousePad.enabled) {
            lanMousePad.click { error ->
                mouseStatus.text = error ?: "Rotate the phone to move the TV pointer. Press OK to click."
            }
        } else if (bluetooth?.clickMouse() != true) {
            stopMousePad("Could not click over Bluetooth. Reconnect Bluetooth remote and try again.")
        }
    }

    private fun stopMousePad(message: String? = null) {
        gyroPointer.stop()
        lanMousePad.stop()
        sentMouseMovement = false
        mouseButton.text = "Mouse Pad"
        mouseButton.contentDescription = "Turn on Mouse Pad"
        mouseStatus.text = message
        mouseStatus.visibility = if (message == null) View.GONE else View.VISIBLE
    }

    @SuppressLint("MissingPermission")
    private fun openBluetoothRemote() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            bluetoothStatus.text = "Bluetooth HID needs Android 9 or later on the phone."
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val required = arrayOf(Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.BLUETOOTH_ADVERTISE)
            val missing = required.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
            if (missing.isNotEmpty()) {
                requestPermissions(missing.toTypedArray(), NEARBY_PERMISSION)
                return
            }
        }
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        if (adapter == null) {
            bluetoothStatus.text = "Bluetooth is unavailable on this phone."
            return
        }
        if (!adapter.isEnabled) {
            launchBluetoothSettings(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), ENABLE_BLUETOOTH)
            return
        }
        showBluetoothTargets(bluetoothController(adapter))
    }

    private fun bluetoothController(adapter: BluetoothAdapter): BluetoothDpad =
        bluetooth ?: BluetoothDpad(
            applicationContext,
            adapter,
            onStatus = {
                bluetoothStatus.text = it
                if (gyroPointer.active && !lanMousePad.enabled) {
                    bluetooth?.mouseUnavailableReason?.let(::stopMousePad)
                }
            },
            onConnected = { address -> bluetoothPreferences.edit().putString("last_tv", address).apply() },
        ).also {
            bluetooth = it
            if (bluetoothForeground) it.resume(bluetoothPreferences.getString("last_tv", null))
        }

    private fun showBluetoothTargets(remote: BluetoothDpad) {
        if (isFinishing || isDestroyed) return
        val devices = try {
            remote.pairedDevices()
        } catch (_: SecurityException) {
            bluetoothStatus.text = "Allow Nearby devices access to choose your TV."
            return
        }
        val dialog = AlertDialog.Builder(this).setTitle("Bluetooth remote")
        if (devices.isEmpty()) {
            dialog.setMessage("Select Pair new TV. Then open Add accessory on the TV and select this phone.")
                .setPositiveButton("Pair new TV") { _, _ -> remote.prepare { makePhoneDiscoverable() } }
                .setNegativeButton("Cancel", null)
        } else {
            dialog.setItems(devices.map(remote::label).toTypedArray()) { _, index ->
                remote.connect(devices[index])
            }
                .setNeutralButton("Pair new TV") { _, _ -> remote.prepare { makePhoneDiscoverable() } }
                .setNegativeButton("Cancel", null)
        }
        dialog.show()
    }

    private fun makePhoneDiscoverable() {
        launchBluetoothSettings(
            Intent(BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE)
                .putExtra(BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 120),
            MAKE_DISCOVERABLE,
        )
    }

    @Suppress("DEPRECATION")
    private fun launchBluetoothSettings(intent: Intent, request: Int) {
        try {
            startActivityForResult(intent, request)
        } catch (_: ActivityNotFoundException) {
            bluetoothStatus.text = "Bluetooth settings are unavailable on this phone."
        } catch (_: SecurityException) {
            bluetoothStatus.text = "Allow Nearby devices access to pair your TV."
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == MICROPHONE_PERMISSION) {
            if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
                if (activityResumed) soundSession.select(SoundMode.ADAPTIVE)
                else enableAdaptiveAfterResume = true
            } else {
                soundSession.permissionDenied()
            }
            return
        }
        if (requestCode != NEARBY_PERMISSION) return
        if (results.isNotEmpty() && results.all { it == PackageManager.PERMISSION_GRANTED }) {
            openBluetoothRemote()
        } else {
            bluetoothStatus.text = "Allow Nearby devices access to use the Bluetooth remote."
        }
    }

    @Deprecated("Uses the system Bluetooth approval screens.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == EXPORT_ADAPTIVE_LOG) {
            if (resultCode == RESULT_OK) data?.data?.let { destination ->
                (application as ControllerApplication).soundLog.export(contentResolver, destination) { saved ->
                    val message = if (saved) "Adaptive log saved." else "Could not export the adaptive log."
                    Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
                }
            }
            return
        }
        when (requestCode) {
            ENABLE_BLUETOOTH -> if (resultCode == RESULT_OK) openBluetoothRemote()
                else bluetoothStatus.text = "Turn on Bluetooth to use the arrows and OK."
            MAKE_DISCOVERABLE -> if (resultCode > 0) {
                bluetooth?.prepare()
                bluetoothStatus.text = "On the TV, open Add accessory and select this phone. Then select your TV here."
            } else {
                bluetoothStatus.text = "Discoverability cancelled. You can still select an already paired TV."
            }
        }
    }

    private fun buttonRow(vararg keys: View) = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        for (key in keys) addView(key, LinearLayout.LayoutParams(0, dp(54), 1f).apply {
            setMargins(dp(4), dp(4), dp(4), dp(4))
        })
    }

    private fun remoteButton(label: String, description: String, prominent: Boolean = false) =
        controlButton(label, description).apply {
            textSize = if (prominent) 20f else 25f
            background = RippleDrawable(
                ColorStateList.valueOf(color(R.color.remote_ripple)),
                surface(if (prominent) R.color.remote_accent else R.color.remote_key, 18),
                null,
            )
            if (prominent) setTextColor(color(R.color.remote_background))
        }

    private fun rocker(label: String, upper: Button, lower: Button) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(TextView(context).apply {
            text = label
            gravity = Gravity.CENTER
            textSize = 15f
            setTextColor(color(R.color.remote_text))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        val keys = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = surface(R.color.remote_key, 34)
            clipToOutline = true
            addView(upper, LinearLayout.LayoutParams(-1, dp(51)))
            addView(View(context).apply { setBackgroundColor(color(R.color.remote_divider)) },
                LinearLayout.LayoutParams(-1, dp(1)).apply {
                    marginStart = dp(18)
                    marginEnd = dp(18)
                })
            addView(lower, LinearLayout.LayoutParams(-1, dp(51)))
        }
        addView(keys, LinearLayout.LayoutParams(-1, -2))
    }

    private fun controlButton(symbol: String, description: String) = Button(this).apply {
        text = symbol
        contentDescription = description
        textSize = 30f
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        setPadding(0, 0, 0, 0)
        stateListAnimator = null
        background = RippleDrawable(
            ColorStateList.valueOf(color(R.color.remote_ripple)),
            null,
            ColorDrawable(Color.WHITE),
        )
        setTextColor(ColorStateList(
            arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()),
            intArrayOf(color(R.color.remote_secondary), color(R.color.remote_text)),
        ))
    }

    private fun panel(heading: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = surface(R.color.remote_panel, 24)
        setPadding(dp(18), dp(16), dp(18), dp(14))
        addView(TextView(context).apply {
            text = heading
            textSize = 17f
            setTextColor(color(R.color.remote_text))
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            accessibilityHeading()
        })
    }

    private fun TextView.accessibilityHeading() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) isAccessibilityHeading = true
    }

    private fun sectionParams() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) }

    private fun fieldParams() = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) }

    private fun surface(backgroundColor: Int, radius: Int) = GradientDrawable().apply {
        setColor(color(backgroundColor))
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), color(R.color.remote_divider))
    }

    private fun color(resource: Int) = getColor(resource)

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private fun isIpv4(value: String): Boolean {
        val parts = value.split('.')
        return parts.size == 4 && parts.all {
            it.length in 1..3 && it.all { digit -> digit in '0'..'9' } && it.toInt() in 0..255
        }
    }

    private fun fetchKeyReport(host: String, code: String): String? {
        val connection = URL("http", host, 8765, "/diagnostics/keys").openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4000
            connection.readTimeout = 5000
            connection.setRequestProperty("X-Bridge-Code", code)
            return when (connection.responseCode) {
                200 -> connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                    val report = StringBuilder()
                    val buffer = CharArray(1024)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        if (report.length + count > 16_384) throw IOException("The key report is too large.")
                        report.append(buffer, 0, count)
                    }
                    report.toString()
                }
                204 -> null
                403 -> throw IOException("Check the eight-digit code shown on the TV.")
                404 -> throw IOException("Update GPlus TV Agent to use the key report.")
                else -> throw IOException("The TV could not provide the key report.")
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun showKeyReport(report: String) {
        val textView = TextView(this).apply {
            text = report
            typeface = Typeface.MONOSPACE
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("TV remote key report")
            .setView(ScrollView(this).apply { addView(textView) })
            .setPositiveButton("Copy") { _, _ ->
                getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("TV remote key report", report))
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun request(host: String, code: String, path: String, body: String): Pair<Boolean, String> {
        val connection = URL("http", host, 8765, path).openConnection() as HttpURLConnection
        try {
            val bytes = body.toByteArray(Charsets.UTF_8)
            connection.requestMethod = "POST"
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 4000
            connection.readTimeout = 5000
            connection.doOutput = true
            connection.setFixedLengthStreamingMode(bytes.size)
            connection.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
            connection.setRequestProperty("X-Bridge-Code", code)
            connection.outputStream.use { it.write(bytes) }
            val status = connection.responseCode
            return when (status) {
                200 -> true to when (path) {
                    "/message" -> "Message sent."
                    "/navigation/back" -> "Back sent."
                    "/navigation/home" -> "Home sent."
                    else -> "Volume command sent."
                }
                403 -> false to "Check the connection code shown on the TV."
                404 -> false to "Update GPlus TV Agent to use this control."
                428 -> false to "On the TV, open Navigation settings and enable GPlus TV Navigation."
                409 -> false to if (path.startsWith("/navigation/")) {
                    "This screen did not offer that navigation action."
                } else {
                    "The TV does not allow this volume change."
                }
                else -> false to "TV returned HTTP $status."
            }
        } finally {
            connection.disconnect()
        }
    }
    companion object {
        private const val EXPORT_ADAPTIVE_LOG = 45
        private const val MICROPHONE_PERMISSION = 44
        private const val NEARBY_PERMISSION = 41
        private const val ENABLE_BLUETOOTH = 42
        private const val MAKE_DISCOVERABLE = 43
    }
}
