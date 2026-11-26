package com.escudo.app

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import java.net.InetSocketAddress
import java.net.Socket

/**
 * Modo juego: lo que Android permite hacer sin root para mejorar la partida.
 *  - Wi-Fi en modo baja latencia (desactiva el ahorro de energía del Wi-Fi).
 *  - Cierra las apps que están en segundo plano.
 *  - "No molestar" opcional.
 *  - Mide el ping y el jitter cada 5 segundos.
 */
class GameModeService : Service() {

    companion object {
        const val ACTION_STOP = "com.escudo.app.GAME_STOP"
        const val EXTRA_DND = "dnd"
        private const val NOTIF_ID = 3
        @Volatile var isRunning = false
            private set
        @Volatile var lastPing: Int = -1
            private set
        @Volatile var jitter: Int = -1
            private set
        @Volatile var killedApps: Int = 0
            private set
        @Volatile var wifiLowLatency = false
            private set
    }

    private var wifiLock: WifiManager.WifiLock? = null
    private var prevFilter: Int? = null
    private var pinger: Thread? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        startForegroundCompat("Preparando…")
        if (!isRunning) {
            isRunning = true
            acquireWifi()
            killBackground()
            if (intent?.getBooleanExtra(EXTRA_DND, false) == true) enableDnd()
            startPinger()
        }
        return START_NOT_STICKY
    }

    private fun buildNotif(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val stop = PendingIntent.getService(
            this, 3, Intent(this, GameModeService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, EscudoApp.CH_SERVICE)
            .setSmallIcon(R.drawable.ic_shield)
            .setContentTitle("🎮 Modo juego activo")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_shield), "Desactivar", stop
                ).build()
            )
            .build()
    }

    private fun startForegroundCompat(text: String) {
        val n = buildNotif(text)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    private fun acquireWifi() {
        try {
            val wm = applicationContext.getSystemService(WifiManager::class.java) ?: return
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                WifiManager.WIFI_MODE_FULL_LOW_LATENCY
            } else {
                @Suppress("DEPRECATION")
                WifiManager.WIFI_MODE_FULL_HIGH_PERF
            }
            wifiLock = wm.createWifiLock(mode, "escudo:juego").apply {
                setReferenceCounted(false)
                acquire()
            }
            wifiLowLatency = true
        } catch (_: Exception) {
            wifiLowLatency = false
        }
    }

    private fun killBackground() {
        val am = getSystemService(ActivityManager::class.java) ?: return
        var n = 0
        try {
            @Suppress("DEPRECATION")
            for (ai in packageManager.getInstalledApplications(0)) {
                if ((ai.flags and ApplicationInfo.FLAG_SYSTEM) != 0) continue
                if (ai.packageName == packageName) continue
                am.killBackgroundProcesses(ai.packageName)
                n++
            }
        } catch (_: Exception) {
        }
        killedApps = n
    }

    private fun enableDnd() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (!nm.isNotificationPolicyAccessGranted) return
        try {
            prevFilter = nm.currentInterruptionFilter
            nm.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
        } catch (_: Exception) {
            prevFilter = null
        }
    }

    private fun restoreDnd() {
        val f = prevFilter ?: return
        try {
            getSystemService(NotificationManager::class.java)?.setInterruptionFilter(f)
        } catch (_: Exception) {
        }
        prevFilter = null
    }

    private fun measurePing(): Int {
        val start = System.nanoTime()
        return try {
            Socket().use { it.connect(InetSocketAddress("1.1.1.1", 443), 2000) }
            ((System.nanoTime() - start) / 1_000_000).toInt()
        } catch (_: Exception) {
            -1
        }
    }

    private fun startPinger() {
        pinger = Thread({
            val samples = ArrayDeque<Int>()
            val nm = getSystemService(NotificationManager::class.java)
            while (isRunning) {
                val p = measurePing()
                lastPing = p
                if (p >= 0) {
                    samples.addLast(p)
                    while (samples.size > 10) samples.removeFirst()
                    jitter = if (samples.size >= 2) {
                        samples.zipWithNext { a, b -> kotlin.math.abs(a - b) }.average().toInt()
                    } else 0
                }
                val text = (if (p >= 0) "Ping: $p ms · Jitter: $jitter ms" else "Sin conexión") +
                    (if (wifiLowLatency) " · Wi-Fi baja latencia" else "")
                if (isRunning) nm?.notify(NOTIF_ID, buildNotif(text))
                try { Thread.sleep(5000) } catch (_: InterruptedException) { break }
            }
        }, "escudo-ping").also { it.start() }
    }

    override fun onDestroy() {
        isRunning = false
        pinger?.interrupt()
        pinger = null
        try { wifiLock?.release() } catch (_: Exception) { }
        wifiLock = null
        wifiLowLatency = false
        restoreDnd()
        lastPing = -1
        super.onDestroy()
    }
}
