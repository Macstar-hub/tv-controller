package com.example.gplusmobile

import android.annotation.TargetApi
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder

internal class BluetoothRemoteService : Service() {
    private val session get() = (application as ControllerApplication).bluetoothRemote
    private var activeId: Long? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val id = intent?.getLongExtra(EXTRA_ID, 0) ?: 0L
        if (intent?.action == ACTION_DISCONNECT) {
            session.disconnect(id)
            if (activeId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        if (!session.isRequested(id) || Build.VERSION.SDK_INT < Build.VERSION_CODES.P) {
            if (activeId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }

        activeId = id
        try {
            val notification = notification(id)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            if (!session.serviceStarted(id)) {
                session.serviceFailed(id)
                stopSelfResult(startId)
            }
        } catch (_: SecurityException) {
            session.serviceFailed(id)
            stopSelfResult(startId)
        } catch (_: IllegalStateException) {
            session.serviceFailed(id)
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        activeId?.let(session::serviceDestroyed)
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    @TargetApi(Build.VERSION_CODES.O)
    private fun notification(id: Long): Notification {
        val channel = "bluetooth_remote"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "Bluetooth remote", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        val disconnect = PendingIntent.getService(this, 0, startIntent(this, id).setAction(ACTION_DISCONNECT),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_menu_manage)
            .setContentTitle("Bluetooth remote")
            .setContentText("Keeping the TV connection available")
            .setContentIntent(open)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Disconnect", disconnect).build())
            .build()
    }

    companion object {
        private const val EXTRA_ID = "bluetooth_session_id"
        private const val ACTION_DISCONNECT = "com.example.gplusmobile.DISCONNECT_BLUETOOTH_REMOTE"
        private const val NOTIFICATION_ID = 3

        fun startIntent(context: Context, id: Long): Intent =
            Intent(context, BluetoothRemoteService::class.java).putExtra(EXTRA_ID, id)
    }
}
