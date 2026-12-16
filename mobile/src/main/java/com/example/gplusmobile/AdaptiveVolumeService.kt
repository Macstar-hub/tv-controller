package com.example.gplusmobile

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

internal class AdaptiveVolumeService : Service() {
    private val session get() = (application as ControllerApplication).soundSettings
    private var activeId: Long? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @SuppressLint("WakelockTimeout") // While listening, release on service shutdown or process termination.
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(EXTRA_REQUEST_ID, 0) ?: 0L
        if (intent?.action == ACTION_STOP) {
            session.stopFromNotification(id)
            if (activeId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!session.isServiceRequested(id)) {
            if (activeId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }

        activeId = id
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            session.permissionDenied()
            return START_NOT_STICKY
        }
        try {
            val notification = notification(id)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            if (wakeLock == null) {
                val manager = getSystemService(PowerManager::class.java)
                wakeLock = manager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GPlus:AdaptiveVolume").apply {
                    setReferenceCounted(false)
                    acquire()
                }
            }
            session.foregroundStarted(id)
        } catch (_: SecurityException) {
            session.foregroundFailed(id)
        } catch (_: IllegalStateException) {
            session.foregroundFailed(id)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        activeId?.let(session::foregroundLost)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun notification(id: Long): Notification {
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getSystemService(NotificationManager::class.java).createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "Adaptive Volume", NotificationManager.IMPORTANCE_LOW)
            )
            Notification.Builder(this, CHANNEL_ID)
        } else {
            Notification.Builder(this).setPriority(Notification.PRIORITY_LOW)
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(OPEN_SOUND_SETTINGS, true)
        }, PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 0, startIntent(this, id).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return builder
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Adaptive Volume is on")
            .setContentText("Using the microphone to adjust your TV volume")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        const val OPEN_SOUND_SETTINGS = "com.example.gplusmobile.OPEN_SOUND_SETTINGS"
        private const val ACTION_STOP = "com.example.gplusmobile.STOP_ADAPTIVE_VOLUME"
        private const val EXTRA_REQUEST_ID = "adaptive_request_id"
        private const val CHANNEL_ID = "adaptive_volume"
        private const val NOTIFICATION_ID = 2

        fun startIntent(context: Context, id: Long) =
            Intent(context, AdaptiveVolumeService::class.java).putExtra(EXTRA_REQUEST_ID, id)
    }
}
