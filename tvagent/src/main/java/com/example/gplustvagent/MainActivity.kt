package com.example.gplustvagent

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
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

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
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
        layout.addView(message)
        setContentView(layout)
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
}
