package com.example.gplustvagent

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle

/** Uses v2rayNG's exported Tasker receiver; Android does not let us control its VPN service directly. */
internal object V2rayVpnControl {
    private const val PACKAGE = "com.v2ray.ang"
    private const val RECEIVER = "com.v2ray.ang.receiver.TaskerReceiver"
    private const val ACTION = "com.twofortyfouram.locale.intent.action.FIRE_SETTING"
    private const val BUNDLE = "com.twofortyfouram.locale.intent.extra.BUNDLE"

    @Suppress("DEPRECATION")
    fun send(context: Context, start: Boolean): VpnCommandResult {
        val manager = context.packageManager
        try {
            manager.getPackageInfo(PACKAGE, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return VpnCommandResult.NOT_INSTALLED
        }
        val component = ComponentName(PACKAGE, RECEIVER)
        val receiver = try {
            manager.getReceiverInfo(component, 0)
        } catch (_: PackageManager.NameNotFoundException) {
            return VpnCommandResult.UNSUPPORTED
        }
        if (!receiver.exported || !receiver.enabled || !receiver.applicationInfo.enabled) {
            return VpnCommandResult.UNSUPPORTED
        }

        val options = Bundle().apply {
            putBoolean("tasker_extra_bundle_switch", start)
            putString("tasker_extra_bundle_guid", "Default")
        }
        return try {
            context.sendBroadcast(Intent(ACTION).apply {
                setComponent(component)
                putExtra(BUNDLE, options)
            })
            VpnCommandResult.SENT
        } catch (_: RuntimeException) {
            VpnCommandResult.FAILED
        }
    }
}
