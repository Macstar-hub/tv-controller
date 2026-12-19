package com.example.gplusmobile

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build

@SuppressLint("MissingPermission") // Connect permission is checked before starting or restoring HID.
internal class BluetoothRemoteSession(private val context: Context) {
    private val preferences = context.getSharedPreferences("bluetooth_remote", Context.MODE_PRIVATE)
    private var observer: ((String) -> Unit)? = null
    private var status = "Connect Bluetooth to use arrows and OK."
    private var nextRequestId = 0L
    private var requestedId: Long? = null
    private var activeId: Long? = null
    private var pendingDevice: BluetoothDevice? = null
    var remote: BluetoothDpad? = null
        private set
    val hasActiveSession get() = requestedId != null || remote?.isConnected == true

    private val savedAddress: String?
        get() = if (preferences.getBoolean("restore_connection", true)) preferences.getString("last_tv", null) else null

    fun attach(onStatus: (String) -> Unit) {
        observer = onStatus
        onStatus(status)
        if (activeId != null) {
            remote?.recoverIfDisconnected()
        } else if (requestedId == null && savedAddress != null && enabledAdapter() != null) {
            startService()
        } else {
            remote?.resume(null)
        }
    }

    fun detach() {
        observer = null
        remote?.clearPendingUiAction()
        if (requestedId == null) remote?.pause()
    }

    fun controller(adapter: BluetoothAdapter): BluetoothDpad {
        val existing = remote
        if (existing != null) return existing
        return BluetoothDpad(context, adapter, ::setStatus) { address ->
            if (preferences.getString("last_tv", null) != address ||
                !preferences.getBoolean("restore_connection", true)
            ) {
                preferences.edit().putString("last_tv", address).putBoolean("restore_connection", true).apply()
            }
        }.also {
            remote = it
            if (observer != null || activeId != null) it.resume(null)
        }
    }

    fun connect(device: BluetoothDevice) {
        pendingDevice = device
        if (activeId != null) {
            val adapter = enabledAdapter()
            if (adapter != null) connectRequestedDevice(adapter)
            else setStatus("Turn on Bluetooth to connect the TV.")
        } else if (requestedId == null) {
            startService()
        }
    }

    private fun startService() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val id = ++nextRequestId
        requestedId = id
        try {
            val intent = BluetoothRemoteService.startIntent(context, id)
            if (context.startForegroundService(intent) == null) serviceFailed(id)
        } catch (_: IllegalStateException) {
            serviceFailed(id)
        } catch (_: SecurityException) {
            serviceFailed(id)
        }
    }

    fun isRequested(id: Long) = requestedId == id

    fun serviceStarted(id: Long): Boolean {
        if (!isRequested(id)) return false
        val adapter = enabledAdapter() ?: return false
        activeId = id
        connectRequestedDevice(adapter)
        return true
    }

    fun serviceFailed(id: Long) {
        if (!isRequested(id)) return
        requestedId = null
        activeId = null
        setStatus("Android could not keep Bluetooth active in the background.")
        if (observer != null) enabledAdapter()?.let(::connectRequestedDevice)
    }

    fun serviceDestroyed(id: Long) {
        if (!isRequested(id)) return
        requestedId = null
        activeId = null
        pendingDevice = null
        remote?.close()
        remote = null
        setStatus("Bluetooth service stopped. Open Bluetooth remote to connect.")
    }

    fun disconnect(id: Long? = requestedId) {
        if (id != null && !isRequested(id)) return
        requestedId = null
        activeId = null
        pendingDevice = null
        preferences.edit().putBoolean("restore_connection", false).apply()
        remote?.close()
        remote = null
        context.stopService(Intent(context, BluetoothRemoteService::class.java))
        setStatus("Bluetooth disconnected. Select your saved TV to connect.")
    }

    private fun connectRequestedDevice(adapter: BluetoothAdapter) {
        val controller = controller(adapter)
        val device = pendingDevice
        pendingDevice = null
        if (device != null) {
            controller.resume(null)
            controller.connect(device)
        } else {
            controller.resume(savedAddress)
        }
    }

    private fun enabledAdapter(): BluetoothAdapter? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED
        ) return null
        return try {
            context.getSystemService(BluetoothManager::class.java)?.adapter?.takeIf { it.isEnabled }
        } catch (_: SecurityException) {
            null
        }
    }

    private fun setStatus(value: String) {
        status = value
        observer?.invoke(value)
    }
}
