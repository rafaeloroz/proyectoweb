package com.escudo.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager

class EscudoApp : Application() {
    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_SERVICE, "Protección activa", NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALERTS, "Alertas de apps nuevas", NotificationManager.IMPORTANCE_HIGH)
        )
    }

    companion object {
        const val CH_SERVICE = "servicio"
        const val CH_ALERTS = "alertas"
    }
}
