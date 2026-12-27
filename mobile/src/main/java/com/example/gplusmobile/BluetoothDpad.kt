package com.example.gplusmobile

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import java.util.ArrayDeque
import java.util.concurrent.Executor

@SuppressLint("MissingPermission") // The activity requests Nearby devices access before opening this profile.
internal class BluetoothDpad(
    private val context: Context,
    private val adapter: BluetoothAdapter,
    private val onStatus: (String) -> Unit,
    private val onConnected: (String) -> Unit,
) : AutoCloseable {
    private val main = Handler(Looper.getMainLooper())
    private var profile: BluetoothHidDevice? = null
    private var gettingProfile = false
    private var registering = false
    private var registered = false
    private var closed = false
    private var foreground = false
    private var retry = 0
    private var registrationRequested = false
    private var connectionDeadline = 0L
    private var onReady: (() -> Unit)? = null
    private var selected: BluetoothDevice? = null
    private var connected: BluetoothDevice? = null
    private var bootModeHost: BluetoothDevice? = null
    private val keyboardQueue = ArrayDeque<DpadReports.Press>()
    private var keyboardHost: BluetoothDevice? = null
    private val sendNextKeyboardStroke = object : Runnable {
        override fun run() {
            val host = connected
            val hid = profile
            if (!registered || host == null || host != keyboardHost || hid == null) {
                clearKeyboardQueue()
                return
            }
            val stroke = keyboardQueue.pollFirst() ?: run {
                keyboardHost = null
                return
            }
            try {
                if (!hid.sendReport(host, stroke.reportId, stroke.down) ||
                    !hid.sendReport(host, stroke.reportId, stroke.up)) {
                    clearKeyboardQueue()
                    onStatus("Bluetooth keyboard stopped sending. Reconnect the TV.")
                    return
                }
            } catch (_: SecurityException) {
                clearKeyboardQueue()
                onStatus("Allow Nearby devices access to type on the TV.")
                return
            }
            if (keyboardQueue.isNotEmpty()) main.postDelayed(this, 25) else keyboardHost = null
        }
    }

    private fun clearKeyboardQueue() {
        main.removeCallbacks(sendNextKeyboardStroke)
        keyboardQueue.clear()
        keyboardHost = null
    }

    private val reconnect = Runnable {
        if (foreground && !closed) reconnectSelected()
    }

    private val checkConnection = Runnable {
        if (foreground && !closed) selected?.let(::connectSelected)
    }

    private val profileTimeout = Runnable {
        if (gettingProfile && !closed) {
            gettingProfile = false
            queueReconnect("The phone did not open Bluetooth HID. Tap Bluetooth remote to try again.")
        }
    }

    val isConnected get() = connected != null

    fun resume(lastAddress: String?) {
        val returning = !foreground
        foreground = true
        val restoring = selected == null && lastAddress != null
        if (!returning && !restoring) return
        retry = 0
        if (restoring) {
            selected = runCatching { adapter.bondedDevices.firstOrNull { it.address == lastAddress } }.getOrNull()
        }
        when {
            onReady != null -> prepare()
            selected != null -> reconnectSelected()
            registrationRequested -> prepare()
        }
    }

    fun recoverIfDisconnected() {
        if (foreground && selected != null && connected == null && connectionDeadline == 0L &&
            !gettingProfile && !registering
        ) {
            retry = 0
            main.removeCallbacks(reconnect)
            reconnectSelected()
        }
    }

    fun clearPendingUiAction() {
        onReady = null
    }

    fun pause() {
        foreground = false
        main.removeCallbacks(reconnect)
        clearConnectionWait()
    }

    private fun reconnectSelected() {
        val device = selected ?: return
        if (!runCatching { adapter.isEnabled }.getOrDefault(false)) {
            onStatus("Turn on Bluetooth to reconnect the TV.")
            return
        }
        try {
            if (device.bondState != BluetoothDevice.BOND_BONDED) {
                selected = null
                connected = null
                onStatus("The TV is no longer paired. Open Bluetooth remote and select Pair new TV.")
                return
            }
            if (registered) connectSelected(device) else prepare()
        } catch (_: SecurityException) {
            onStatus("Allow Nearby devices access to connect the TV.")
        }
    }

    private fun queueReconnect(failure: String) {
        clearConnectionWait()
        main.removeCallbacks(reconnect)
        if (!foreground || closed || connected != null) return
        if (selected == null || retry >= RETRY_DELAYS.size) {
            onStatus(failure)
            return
        }
        main.postDelayed(reconnect, RETRY_DELAYS[retry++])
    }

    private fun clearConnectionWait() {
        connectionDeadline = 0L
        main.removeCallbacks(checkConnection)
    }

    private fun waitForConnection(device: BluetoothDevice) {
        if (connectionDeadline == 0L) {
            connectionDeadline = SystemClock.elapsedRealtime() + CONNECTION_TIMEOUT_MS
            onStatus("Connecting to ${label(device)}…")
        }
        main.removeCallbacks(reconnect)
        main.removeCallbacks(checkConnection)
        main.postDelayed(checkConnection, 750)
    }

    private fun connectionFailed(device: BluetoothDevice) {
        val message = "${label(device)} did not connect as a Bluetooth keyboard. Open the TV's Accessories and try connecting this phone again."
        onStatus("Waiting for ${label(device)} to connect…")
        queueReconnect(message)
    }

    private val registrationTimeout = Runnable {
        if (registering && !closed) {
            registering = false
            onStatus("Waiting for Bluetooth HID registration.")
            queueReconnect("The phone did not register Bluetooth HID. Keep the app open and tap Bluetooth remote to retry.")
        }
    }

    private val listener = object : BluetoothProfile.ServiceListener {
        override fun onServiceConnected(profileId: Int, proxy: BluetoothProfile) {
            main.post {
                if (closed) {
                    adapter.closeProfileProxy(profileId, proxy)
                } else {
                    gettingProfile = false
                    main.removeCallbacks(profileTimeout)
                    profile = proxy as? BluetoothHidDevice
                    if (profile == null) onStatus("This phone does not expose Bluetooth HID.")
                    else register()
                }
            }
        }

        override fun onServiceDisconnected(profileId: Int) {
            main.post {
                profile?.let { runCatching { adapter.closeProfileProxy(profileId, it) } }
                profile = null
                gettingProfile = false
                main.removeCallbacks(profileTimeout)
                registering = false
                main.removeCallbacks(registrationTimeout)
                registered = false
                connected = null
                bootModeHost = null
                clearKeyboardQueue()
                if (!closed) {
                    onStatus("Bluetooth disconnected.")
                    queueReconnect("The phone lost its Bluetooth HID service. Check Bluetooth and open Bluetooth remote again.")
                }
            }
        }
    }

    private val callback = object : BluetoothHidDevice.Callback() {
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, isRegistered: Boolean) {
            if (closed) return
            registering = false
            main.removeCallbacks(registrationTimeout)
            registered = isRegistered
            if (!registered) {
                connected = null
                bootModeHost = null
                clearKeyboardQueue()
                onStatus(if (foreground) "Restoring Bluetooth remote…" else "Bluetooth paused while the app is in the background.")
                queueReconnect("Android stopped Bluetooth HID. Tap Bluetooth remote to retry.")
                return
            }
            if (foreground) {
                val ready = onReady
                onReady = null
                if (ready != null) ready() else selected?.let(::connectSelected)
            }
        }

        override fun onConnectionStateChanged(device: BluetoothDevice, state: Int) {
            if (closed) return
            if (state == BluetoothProfile.STATE_DISCONNECTED && bootModeHost == device) bootModeHost = null
            if (device != selected) {
                if (state == BluetoothProfile.STATE_CONNECTED && selected == null) {
                    onStatus("Accessory paired. Tap Bluetooth remote and select your TV.")
                }
                return
            }
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> markConnected(device)
                BluetoothProfile.STATE_CONNECTING -> if (foreground) waitForConnection(device)
                BluetoothProfile.STATE_DISCONNECTED -> {
                    connected = null
                    clearKeyboardQueue()
                    if (foreground) connectionFailed(device)
                }
            }
        }

        override fun onSetProtocol(device: BluetoothDevice, protocol: Byte) {
            if (closed) return
            if (protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE) {
                bootModeHost = device
            } else if (bootModeHost == device) {
                bootModeHost = null
            }
        }

        override fun onGetReport(device: BluetoothDevice, type: Byte, id: Byte, bufferSize: Int) {
            if (closed || type != BluetoothHidDevice.REPORT_TYPE_INPUT) return
            val report = DpadReports.neutralInput(id.toInt(), bootModeHost == device) ?: return
            runCatching { profile?.replyReport(device, type, id, report) }
        }
    }

    fun prepare(ready: (() -> Unit)? = null) {
        if (closed) return
        registrationRequested = true
        if (ready != null) {
            onReady = ready
            retry = 0
            main.removeCallbacks(reconnect)
        }
        if (!foreground) return
        if (registered) {
            onReady?.also { onReady = null }?.invoke()
            return
        }
        if (profile != null) {
            register()
        } else if (!gettingProfile) {
            onStatus("Opening Bluetooth HID…")
            gettingProfile = runCatching {
                adapter.getProfileProxy(context, listener, BluetoothProfile.HID_DEVICE)
            }.getOrDefault(false)
            if (!gettingProfile) {
                queueReconnect("Android could not open Bluetooth HID on this phone.")
            } else {
                main.postDelayed(profileTimeout, 5_000)
            }
        }
    }

    private fun register() {
        val hid = profile ?: return
        if (!foreground || registering || registered) return
        val sdp = BluetoothHidDeviceAppSdpSettings(
            "GPlus Remote", "TV navigation keys", "GPlus Controller",
            BluetoothHidDevice.SUBCLASS1_COMBO, DpadReports.descriptor,
        )
        registering = runCatching {
            hid.registerApp(sdp, null, null, Executor { main.post(it) }, callback)
        }.getOrDefault(false)
        if (!registering) {
            val failure = "The phone could not register Bluetooth HID. Keep this app open and close other Bluetooth keyboard apps."
            onStatus(failure)
            queueReconnect(failure)
        } else {
            main.postDelayed(registrationTimeout, 4000)
        }
    }

    fun pairedDevices(): List<BluetoothDevice> =
        adapter.bondedDevices.sortedBy { it.name ?: it.address }

    fun connect(device: BluetoothDevice) {
        val old = selected
        selected = device
        onReady = null
        retry = 0
        main.removeCallbacks(reconnect)
        clearConnectionWait()
        if (old != device) {
            connected = null
            clearKeyboardQueue()
            if (old != null) runCatching { profile?.disconnect(old) }
        }
        if (foreground) reconnectSelected()
    }

    private fun connectSelected(device: BluetoothDevice) {
        val hid = profile ?: return
        if (!foreground || !registered) return
        try {
            val state = hid.getConnectionState(device)
            if (state == BluetoothProfile.STATE_CONNECTED) {
                markConnected(device)
                return
            }
            connected = null
            when {
                connectionDeadline != 0L && SystemClock.elapsedRealtime() >= connectionDeadline -> connectionFailed(device)
                connectionDeadline != 0L || state == BluetoothProfile.STATE_CONNECTING ||
                    state == BluetoothProfile.STATE_DISCONNECTING -> waitForConnection(device)
                hid.connect(device) -> waitForConnection(device)
                else -> connectionFailed(device)
            }
        } catch (_: SecurityException) {
            clearConnectionWait()
            onStatus("Allow Nearby devices access to connect the TV.")
        }
    }

    private fun markConnected(device: BluetoothDevice) {
        connected = device
        clearConnectionWait()
        retry = 0
        main.removeCallbacks(reconnect)
        onConnected(device.address)
        onStatus("Bluetooth connected to ${label(device)}")
    }

    val mouseUnavailableReason: String?
        get() = when {
            !foreground || !registered || profile == null || connected == null ->
                "Connect your TV through Bluetooth remote to use Mouse Pad."
            else -> null
        }

    fun moveMouse(x: Int, y: Int) = sendMouse(DpadReports.mouse(x, y))

    fun clickMouse(): Boolean {
        if (!sendMouse(DpadReports.mouse(0, 0, primaryDown = true))) return false
        if (moveMouse(0, 0)) return true
        val host = connected
        connected = null
        if (host != null) runCatching { profile?.disconnect(host) }
        return false
    }

    private fun sendMouse(report: ByteArray): Boolean {
        val hid = profile ?: return false
        val host = connected ?: return false
        if (mouseUnavailableReason != null) return false
        return try {
            hid.sendReport(host, DpadReports.mouseReportId(bootModeHost == host), report)
        } catch (_: SecurityException) {
            false
        }
    }

    fun send(key: DpadKey) {
        val hid = profile
        val host = connected
        if (!registered || hid == null || host == null) {
            if (selected == null) onStatus("Connect your TV through Bluetooth remote first.")
            else {
                if (connectionDeadline == 0L) {
                    retry = 0
                    main.removeCallbacks(reconnect)
                    reconnectSelected()
                }
            }
            return
        }
        val report = DpadReports.press(key, bootModeHost == host)
        try {
            if (!hid.sendReport(host, report.reportId, report.down)) {
                onStatus("The Bluetooth key could not be sent. Reconnect the TV if needed.")
            } else if (!hid.sendReport(host, report.reportId, report.up)) {
                hid.disconnect(host)
                connected = null
                onStatus("Bluetooth stopped before key release. Reconnect the TV.")
            }
        } catch (_: SecurityException) {
            onStatus("Allow Nearby devices access to send Bluetooth keys.")
        }
    }

    fun type(strokes: List<DpadReports.Press>): Boolean {
        val host = connected ?: return false
        if (!foreground || !registered || profile == null) return false
        if (strokes.isEmpty()) return true
        if (keyboardHost != null && keyboardHost != host) clearKeyboardQueue()
        val idle = keyboardQueue.isEmpty()
        keyboardHost = host
        keyboardQueue.addAll(strokes)
        if (idle) main.post(sendNextKeyboardStroke)
        return true
    }

    fun stopTyping() = clearKeyboardQueue()

    fun label(device: BluetoothDevice): String = device.name?.takeIf { it.isNotBlank() } ?: device.address

    override fun close() {
        closed = true
        clearKeyboardQueue()
        onReady = null
        main.removeCallbacks(reconnect)
        main.removeCallbacks(profileTimeout)
        main.removeCallbacks(registrationTimeout)
        clearConnectionWait()
        profile?.let { hid ->
            runCatching { hid.unregisterApp() }
            runCatching { adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hid) }
        }
        profile = null
    }

    companion object {
        private const val CONNECTION_TIMEOUT_MS = 12_000L
        private val RETRY_DELAYS = longArrayOf(800, 1600, 3200)
    }
}
