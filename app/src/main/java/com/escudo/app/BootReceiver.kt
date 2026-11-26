package com.escudo.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED) return
        try {
            if (Prefs.vpnEnabled(context) && VpnService.prepare(context) == null) {
                context.startForegroundService(
                    Intent(context, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_START)
                )
            }
            if (Prefs.monitorEnabled(context)) {
                context.startForegroundService(Intent(context, MonitorService::class.java))
            }
        } catch (_: Exception) {
        }
    }
}
