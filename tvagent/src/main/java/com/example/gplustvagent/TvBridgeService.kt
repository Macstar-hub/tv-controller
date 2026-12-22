package com.example.gplustvagent

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.security.SecureRandom
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

internal class TvBridgeService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var server: LanServer? = null
    private var closed = false

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (server != null) return START_STICKY

        startForeground(1, notification())
        updateStatus("Starting…")
        try {
            val audio = getSystemService(AudioManager::class.java)
            server = LanServer(
                connectionCode(this),
                onListening = { main.post { if (!closed) updateStatus("Running in background") } },
                onMessage = { message ->
                    main.post {
                        if (!closed) {
                            lastMessage = message
                            refresh?.invoke()
                        }
                    }
                },
                onVolume = { louder ->
                    try {
                        if (audio.isVolumeFixed) false else {
                            val direction = if (louder) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
                            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, direction, AudioManager.FLAG_SHOW_UI)
                            true
                        }
                    } catch (_: SecurityException) {
                        false
                    }
                },
                mediaVolume = { target, expected -> mediaVolume(audio, target, expected) },
                onPlayback = { command ->
                    when (command) {
                        PlaybackCommand.STATUS -> Unit
                        PlaybackCommand.REQUEST -> PlaybackProbe.request()
                        PlaybackCommand.STOP -> if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            PlaybackCaptureService.stop(this)
                        }
                    }
                    PlaybackProbe.json()
                },
                playbackReference = { capture, after ->
                    PlaybackReferenceBuffer.packet(PlaybackProbe.runningCaptureId(), capture, after)
                },
                onPointer = { action, x, y -> runAccessibilityAction { pointer(action, x, y) } },
                onNavigate = { action -> runAccessibilityAction { navigate(action) } },
                onAppLaunch = { shortcut -> TvAppLauncher.open(this, shortcut) },
                onV2rayVpn = { start -> V2rayVpnControl.send(this, start) },
                vpnState = { vpnState() },
                keyReport = { RemoteKeyReport.completed },
                onError = { error -> main.post { if (!closed) fail(error) } },
            ).also { it.start() }
        } catch (error: java.io.IOException) {
            fail(error)
        }
        return START_STICKY
    }

    private fun mediaVolume(audio: AudioManager, target: Int?, expected: Int?): VolumeReply {
        val stream = AudioManager.STREAM_MUSIC
        return try {
            val minimum = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) audio.getStreamMinVolume(stream) else 0
            val maximum = audio.getStreamMaxVolume(stream)
            val adjustable = !audio.isVolumeFixed && maximum > minimum
            fun reply(status: String) = VolumeReply(
                status, "${audio.getStreamVolume(stream)},$minimum,$maximum,$adjustable"
            )

            when {
                target == null -> reply("200 OK")
                !adjustable || target !in minimum..maximum -> reply("409 Conflict")
                expected != null && audio.getStreamVolume(stream) != expected -> reply("412 Precondition Failed")
                else -> {
                    audio.setStreamVolume(stream, target, 0)
                    reply("200 OK")
                }
            }
        } catch (_: SecurityException) {
            VolumeReply("409 Conflict", "Media volume is unavailable")
        }
    }

    @Suppress("DEPRECATION") // Inspect all TV networks, including a VPN that excludes this app.
    private fun vpnState(): VpnState = try {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        if (connectivity.allNetworks.any { network ->
                connectivity.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }) VpnState.ON else VpnState.OFF
    } catch (_: RuntimeException) {
        VpnState.UNKNOWN
    }

    private fun runAccessibilityAction(action: TvPointerService.() -> Boolean): Boolean? {
        val command = FutureTask {
            if (closed) null else TvPointerService.active?.action()
        }
        if (!main.post(command)) return false
        return try {
            command.get(800, TimeUnit.MILLISECONDS)
        } catch (_: TimeoutException) {
            command.cancel(false)
            false
        } catch (_: java.util.concurrent.ExecutionException) {
            false
        } catch (_: InterruptedException) {
            command.cancel(false)
            Thread.currentThread().interrupt()
            false
        }
    }

    private fun fail(error: Exception) {
        updateStatus("Could not start: ${error.message}")
        stopSelf()
    }

    @Suppress("DEPRECATION")
    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "TV remote control", NotificationManager.IMPORTANCE_LOW)
            )
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 0, Intent(this, TvBridgeService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE
        )
        return builder
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("GPlus TV Agent")
            .setContentText("Ready for commands from your phone")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    override fun onDestroy() {
        closed = true
        server?.close()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) PlaybackCaptureService.stop(this)
        TvPointerService.active?.hidePointer()
        if (!status.startsWith("Could not start")) updateStatus("Stopped")
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL_ID = "tv_bridge"
        private const val ACTION_STOP = "com.example.gplustvagent.STOP"

        var status = "Stopped"
            private set
        var lastMessage = "Waiting for a message…"
            private set
        var refresh: (() -> Unit)? = null

        private fun updateStatus(value: String) {
            status = value
            refresh?.invoke()
        }

        fun connectionCode(context: Context): String {
            val prefs = context.getSharedPreferences("tv_bridge", Context.MODE_PRIVATE)
            prefs.getString("code", null)?.let { return it }
            val code = (SecureRandom().nextInt(90_000_000) + 10_000_000).toString()
            prefs.edit().putString("code", code).apply()
            return code
        }
    }
}
