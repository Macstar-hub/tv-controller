package com.example.gplusmobile

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

internal class ControllerApplication : Application() {
    val bluetoothRemote by lazy { BluetoothRemoteSession(this) }
    val soundLog by lazy { SoundDiagnosticsLog(filesDir) }

    val soundSettings by lazy {
        val preferences = getSharedPreferences("adaptive_volume", MODE_PRIVATE)
        val boostKey = "maximum_boost_steps"
        SoundSettingsSession(
            initialBoostSteps = preferences.getInt(boostKey, AdaptiveVolumeController.DEFAULT_BOOST_STEPS),
            saveBoostSteps = { preferences.edit().putInt(boostKey, it).apply() },
            diagnostics = soundLog,
            hasPermission = { checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED },
            startService = { requestId ->
                val intent = AdaptiveVolumeService.startIntent(this, requestId)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent)
                else startService(intent)
            },
            stopService = { stopService(Intent(this, AdaptiveVolumeService::class.java)) },
        )
    }
}
