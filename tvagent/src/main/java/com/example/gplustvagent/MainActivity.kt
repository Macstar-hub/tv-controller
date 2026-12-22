package com.example.gplustvagent

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import java.net.Inet4Address

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var message: TextView
    private var approvalId: Long? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        approvalId = savedInstanceState?.getLong("playbackApprovalId")?.takeIf { it > 0 }
        val service = Intent(this, TvBridgeService::class.java)
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(36, 36, 36, 36)
            setBackgroundColor(0xFF101820.toInt())
        }
        status = TextView(this).apply {
            textSize = 20f
            setTextColor(0xFFB8D8E8.toInt())
            gravity = Gravity.CENTER
        }
        message = TextView(this).apply {
            textSize = 28f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
            maxLines = 4
        }
        val controls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(Button(context).apply {
                text = "Start remote control"
                setOnClickListener {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service)
                    else startService(service)
                }
            })
            addView(Button(context).apply {
                text = "Stop"
                setOnClickListener { stopService(service) }
            })
        }
        val navigationSettings = Button(this).apply {
            text = "Navigation settings"
            setOnClickListener {
                try {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(context, "Open Accessibility from the TV settings.", Toast.LENGTH_LONG).show()
                }
            }
        }
        layout.addView(status)
        layout.addView(controls)
        layout.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            addView(navigationSettings)
            addView(Button(context).apply {
                text = "Remote key test"
                setOnClickListener {
                    startActivity(Intent(this@MainActivity, RemoteKeyTestActivity::class.java))
                }
            })
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            layout.addView(LinearLayout(this).apply {
                gravity = Gravity.CENTER
                addView(Button(context).apply {
                    text = "Approve / start audio capture"
                    setOnClickListener { requestPlaybackApproval() }
                })
                addView(Button(context).apply {
                    text = "Stop audio capture"
                    setOnClickListener { PlaybackCaptureService.stop(this@MainActivity) }
                })
                addView(Button(context).apply {
                    text = "Toggle LAN sound reference"
                    setOnClickListener {
                        val id = PlaybackProbe.runningCaptureId()
                        val result = when {
                            id == null -> "Start and approve audio capture first."
                            PlaybackReferenceBuffer.toggle(id) -> "LAN sound reference allowed for this capture."
                            else -> "LAN sound reference stopped."
                        }
                        Toast.makeText(context, result, Toast.LENGTH_SHORT).show()
                    }
                })
            })
        }
        layout.addView(message)
        setContentView(layout)
    }

    private fun requestPlaybackApproval() {
        if (approvalId != null) return
        val id = PlaybackProbe.request()
        if (id == null || !PlaybackProbe.needsApproval(id)) {
            Toast.makeText(this, "Playback capture is starting or already running.", Toast.LENGTH_SHORT).show()
            return
        }
        approvalId = id
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), AUDIO_PERMISSION)
        } else {
            openProjectionConsent(id)
        }
    }

    @Suppress("DEPRECATION")
    private fun openProjectionConsent(id: Long) {
        if (!PlaybackProbe.isRequested(id)) {
            approvalId = null
            return
        }
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            startActivityForResult(manager.createScreenCaptureIntent(), PROJECTION_CONSENT)
        } catch (_: ActivityNotFoundException) {
            approvalId = null
            PlaybackProbe.finish(id, "No MediaProjection consent screen is available on this TV.")
        } catch (_: SecurityException) {
            approvalId = null
            PlaybackProbe.finish(id, "TV blocked the MediaProjection consent screen.")
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode != AUDIO_PERMISSION) return
        val id = approvalId ?: return
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            openProjectionConsent(id)
        } else {
            approvalId = null
            PlaybackProbe.finish(id, "TV audio capture permission was denied.", "Audio permission denied")
        }
    }

    @Deprecated("Receives the Android MediaProjection consent result.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != PROJECTION_CONSENT) return
        val id = approvalId ?: return
        approvalId = null
        if (!PlaybackProbe.isRequested(id)) return
        if (resultCode != RESULT_OK || data == null) {
            PlaybackProbe.finish(id, "MediaProjection permission was denied or cancelled.", "Denied")
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        PlaybackProbe.update(id) { it.copy(consent = "Granted") }
        try {
            PlaybackCaptureService.launch(this, id, data)
        } catch (error: RuntimeException) {
            PlaybackProbe.finish(id, error.message ?: "Android did not start the playback service.")
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        approvalId?.let { outState.putLong("playbackApprovalId", it) }
    }

    override fun onStart() {
        super.onStart()
        TvBridgeService.refresh = ::refresh
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    override fun onStop() {
        TvBridgeService.refresh = null
        super.onStop()
    }

    private fun refresh() {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val ip = connectivity.getLinkProperties(connectivity.activeNetwork)?.linkAddresses
            ?.firstOrNull { it.address is Inet4Address }?.address?.hostAddress
        status.text = "GPlus TV Agent\n${TvBridgeService.status}\n" +
            "TV IP: ${ip ?: "Connect the TV to Wi-Fi or Ethernet"}\n" +
            "Connection code: ${TvBridgeService.connectionCode(this)}\n" +
            if (TvPointerService.active != null) "Navigation: enabled" else "Navigation: enable GPlus TV Navigation in Accessibility"
        message.text = TvBridgeService.lastMessage
    }

    companion object {
        private const val AUDIO_PERMISSION = 61
        private const val PROJECTION_CONSENT = 62
    }
}
