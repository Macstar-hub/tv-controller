package com.example.gplusmobile

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

internal class VolumeWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        val prefs = context.getSharedPreferences("tv_connection", Context.MODE_PRIVATE)
        val status = if (prefs.getString("ip", null) != null && prefs.getString("code", null) != null) {
            "TV Volume"
        } else "Connect TV in app"
        ids.forEach { manager.updateAppWidget(it, views(context, status)) }
    }

    companion object {
        fun updateStatus(context: Context, status: String) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, VolumeWidgetProvider::class.java))
                .forEach { manager.updateAppWidget(it, views(context, status)) }
        }

        private fun views(context: Context, status: String) = RemoteViews(context.packageName, R.layout.volume_widget).apply {
            setTextViewText(R.id.widget_status, status)
            setOnClickPendingIntent(R.id.widget_down, clickIntent(context, false))
            setOnClickPendingIntent(R.id.widget_up, clickIntent(context, true))
        }

        private fun clickIntent(context: Context, increase: Boolean): PendingIntent {
            val intent = Intent(context, VolumeWidgetActionReceiver::class.java).apply {
                action = if (increase) VolumeWidgetActionReceiver.UP else VolumeWidgetActionReceiver.DOWN
            }
            return PendingIntent.getBroadcast(context, if (increase) 1 else 0, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        }
    }
}

internal class VolumeWidgetActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val increase = when (intent?.action) {
            UP -> true
            DOWN -> false
            else -> return
        }
        val pending = goAsync()
        val appContext = context.applicationContext
        (appContext as? ControllerApplication)?.soundSettings?.manualVolumePressed()
        executor.execute {
            try {
                VolumeWidgetProvider.updateStatus(appContext, "Sending…")
                VolumeWidgetProvider.updateStatus(appContext, sendVolume(appContext, increase))
            } finally {
                pending.finish()
            }
        }
    }

    private fun sendVolume(context: Context, increase: Boolean): String {
        val prefs = context.getSharedPreferences("tv_connection", Context.MODE_PRIVATE)
        val host = prefs.getString("ip", null) ?: return "Connect TV in app"
        val code = prefs.getString("code", null) ?: return "Connect TV in app"
        val path = if (increase) "/volume/up" else "/volume/down"
        return try {
            val connection = URL("http", host, 8765, path).openConnection() as HttpURLConnection
            try {
                connection.requestMethod = "POST"
                connection.instanceFollowRedirects = false
                connection.connectTimeout = 2_000
                connection.readTimeout = 2_000
                connection.setRequestProperty("X-Bridge-Code", code)
                when (connection.responseCode) {
                    200 -> if (increase) "Volume increased" else "Volume decreased"
                    403 -> "Check TV code"
                    409 -> "TV volume unavailable"
                    else -> "TV command failed"
                }
            } finally {
                connection.disconnect()
            }
        } catch (_: Exception) {
            "TV unavailable"
        }
    }

    companion object {
        const val UP = "com.example.gplusmobile.widget.VOLUME_UP"
        const val DOWN = "com.example.gplusmobile.widget.VOLUME_DOWN"
        private val executor = Executors.newSingleThreadExecutor()
    }
}
