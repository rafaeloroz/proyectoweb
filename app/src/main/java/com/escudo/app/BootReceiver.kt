package com.escudo.app

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build

/**
 * Arranca la protección al encender el teléfono, al actualizar Escudo
 * y cuando el sistema la mata (por ejemplo al "cerrar todo").
 */
class BootReceiver : BroadcastReceiver() {

    companion object {
        const val ACTION_RESTART = "com.escudo.app.RESTART"
        private const val WATCHDOG_MS = 10 * 60 * 1000L

        fun startEnabled(context: Context) {
            try {
                if (Prefs.vpnEnabled(context) && VpnService.prepare(context) == null) {
                    context.startForegroundService(
                        Intent(context, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_START)
                    )
                }
            } catch (_: Exception) {
            }
            try {
                if (Prefs.monitorEnabled(context)) {
                    context.startForegroundService(Intent(context, MonitorService::class.java))
                }
            } catch (_: Exception) {
            }
        }

        /** Programa un reinicio dentro de [delayMs]. Las alarmas exactas permiten arrancar desde segundo plano. */
        fun schedule(context: Context, delayMs: Long) {
            if (!Prefs.vpnEnabled(context) && !Prefs.monitorEnabled(context)) return
            try {
                val am = context.getSystemService(AlarmManager::class.java) ?: return
                val pi = PendingIntent.getBroadcast(
                    context, 7,
                    Intent(context, BootReceiver::class.java).setAction(ACTION_RESTART),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
                )
                val t = System.currentTimeMillis() + delayMs
                if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) {
                    am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
                } else {
                    am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, t, pi)
                }
            } catch (_: Exception) {
            }
        }

        fun scheduleWatchdog(context: Context) = schedule(context, WATCHDOG_MS)
    }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED, ACTION_RESTART -> {
                startEnabled(context)
                scheduleWatchdog(context)
            }
        }
    }
}
