package com.example.gplustvagent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import java.util.Locale

/** Resolves the app installed on this TV instead of assuming a device-specific package name. */
internal object TvAppLauncher {
    @Suppress("DEPRECATION")
    fun open(context: Context, shortcut: AppShortcut): AppLaunchResult {
        val pm = context.packageManager
        val launchers = listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { category ->
                pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(category), 0)
            }
            .distinctBy { it.activityInfo.packageName to it.activityInfo.name }
        val match = launchers.firstOrNull { it.activityInfo.packageName in shortcut.packages }
            ?: launchers.firstOrNull { shortcut.matchesLabel(it.loadLabel(pm).toString()) }
            ?: return AppLaunchResult.NOT_INSTALLED

        val activity = match.activityInfo
        val intent = Intent(Intent.ACTION_MAIN).apply {
            component = ComponentName(activity.packageName, activity.name)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        }
        return try {
            context.startActivity(intent)
            AppLaunchResult.OPENED
        } catch (_: RuntimeException) {
            AppLaunchResult.FAILED
        }
    }

    private val AppShortcut.packages: Set<String>
        get() = when (this) {
            AppShortcut.YOUTUBE -> setOf("com.google.android.youtube.tv", "com.google.android.youtube")
            AppShortcut.ZARFILM -> setOf("com.zarfilm", "com.zarfilm.android")
            AppShortcut.V2RAY -> setOf("com.v2ray.ang")
        }

    private fun AppShortcut.matchesLabel(label: String): Boolean {
        val normalized = label.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        return when (this) {
            AppShortcut.YOUTUBE -> normalized == "youtube"
            AppShortcut.ZARFILM -> normalized.startsWith("zarfilm") || normalized.startsWith("زارفیلم")
            AppShortcut.V2RAY -> normalized.startsWith("v2ray")
        }
    }
}
