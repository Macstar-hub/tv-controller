package com.example.gplustvagent

import android.annotation.TargetApi
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper

@TargetApi(Build.VERSION_CODES.Q)
internal class PlaybackCaptureService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var activeId: Long? = null
    private var projection: MediaProjection? = null
    private var capture: PlaybackAudioCapture? = null

    private var projectionCallback: MediaProjection.Callback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @Suppress("DEPRECATION")
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            PlaybackProbe.stop()
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        val id = intent?.getLongExtra(EXTRA_ID, 0) ?: 0L
        if (activeId == id) return START_NOT_STICKY
        val consent = intent?.getParcelableExtra<Intent>(EXTRA_CONSENT)
        if (!PlaybackProbe.isRequested(id) || consent == null) {
            if (activeId == null) stopSelfResult(startId)
            return START_NOT_STICKY
        }
        releaseCapture()
        activeId = id
        try {
            startForeground(NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            val manager = getSystemService(MediaProjectionManager::class.java)
            val token = checkNotNull(manager.getMediaProjection(Activity.RESULT_OK, consent)) {
                "Android did not grant a MediaProjection token."
            }
            projection = token
            val callback = object : MediaProjection.Callback() {
                override fun onStop() {
                    if (activeId != id) return
                    PlaybackProbe.finish(id, "Android ended MediaProjection.", "Revoked")
                    stopSelf()
                }
            }
            projectionCallback = callback
            token.registerCallback(callback, main)
            capture = PlaybackAudioCapture(id, token) { error ->
                main.post {
                    if (activeId == id) {
                        PlaybackProbe.finish(id, error)
                        stopSelf()
                    }
                }
            }.also { it.start() }
        } catch (error: RuntimeException) {
            PlaybackProbe.finish(id, error.message ?: "Could not start playback capture.")
            stopSelfResult(startId)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        activeId?.let { PlaybackProbe.finish(it, "Playback capture service ended.") }
        activeId = null
        releaseCapture()
        super.onDestroy()
    }

    private fun releaseCapture() {
        capture?.stop()
        capture = null
        projection?.let {
            projectionCallback?.let(it::unregisterCallback)
            it.stop()
        }
        projection = null
        projectionCallback = null
    }

    @Suppress("DEPRECATION")
    private fun notification(): Notification {
        val channel = "tv_playback_capture"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "TV playback capture", NotificationManager.IMPORTANCE_LOW)
        )
        val stop = PendingIntent.getService(this, 0, Intent(this, PlaybackCaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("TV playback capture test")
            .setContentText("Measuring eligible playback audio")
            .setOngoing(true)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .build()
    }

    companion object {
        private const val EXTRA_ID = "capture_id"
        private const val EXTRA_CONSENT = "projection_consent"
        private const val ACTION_STOP = "com.example.gplustvagent.STOP_PLAYBACK_CAPTURE"
        private const val NOTIFICATION_ID = 2

        fun launch(context: Context, id: Long, consent: Intent) {
            context.startForegroundService(Intent(context, PlaybackCaptureService::class.java)
                .putExtra(EXTRA_ID, id).putExtra(EXTRA_CONSENT, consent))
        }

        fun stop(context: Context) {
            PlaybackProbe.stop()
            context.stopService(Intent(context, PlaybackCaptureService::class.java))
        }
    }
}
