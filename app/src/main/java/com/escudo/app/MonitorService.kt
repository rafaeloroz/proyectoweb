package com.escudo.app

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.os.IBinder

/** Vigila en tiempo real cuando se instala una app y avisa con opción de desinstalarla. */
class MonitorService : Service() {

    companion object {
        const val ACTION_STOP = "com.escudo.app.MONITOR_STOP"
        private const val NOTIF_ID = 2
        @Volatile var isRunning = false
            private set
    }

    private var receiver: BroadcastReceiver? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            isRunning = false
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat()
        if (receiver == null) register()
        isRunning = true
        BootReceiver.scheduleWatchdog(this)
        return START_STICKY
    }

    private fun startForegroundCompat() {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val n = Notification.Builder(this, EscudoApp.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("Vigilando instalaciones")
            .setContentText("Te avisaré si se instala una app sin tu permiso")
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun register() {
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                val pkg = i.data?.schemeSpecificPart ?: return
                onInstalled(pkg)
            }
        }
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(r, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(r, filter)
        }
        receiver = r
    }

    private fun onInstalled(pkg: String) {
        val e = AppScanner.evaluate(this, pkg) ?: return
        if (e.isSystem) return
        val suspicious = e.reason != null
        val nm = getSystemService(NotificationManager::class.java)
        val id = pkg.hashCode()
        val open = PendingIntent.getActivity(
            this, id, Intent(this, AppsActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val uninstall = PendingIntent.getActivity(
            this, id + 1,
            Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE
        )
        val title = if (suspicious) "⚠ App instalada en segundo plano: ${e.label}" else "Nueva app instalada: ${e.label}"
        val text = e.reason ?: "Instalada por ${e.installerLabel}"
        val n = Notification.Builder(this, EscudoApp.CH_ALERTS)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText("$text\n$pkg"))
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_shield), "Desinstalar", uninstall
                ).build()
            )
            .build()
        nm.notify(id, n)
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Al "cerrar todo" algunos teléfonos matan el servicio: programamos volver en 2 s.
        BootReceiver.schedule(this, 2000)
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        receiver?.let { try { unregisterReceiver(it) } catch (_: Exception) { } }
        receiver = null
        isRunning = false
        super.onDestroy()
    }
}
