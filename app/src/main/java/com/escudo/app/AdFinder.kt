package com.escudo.app

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Process

/** Encuentra qué apps estuvieron en pantalla en los últimos minutos (para cazar al que muestra anuncios). */
object AdFinder {

    data class Seen(val pkg: String, val label: String, val time: Long, val entry: AppEntry?)

    private val IGNORE = setOf(
        "com.escudo.app", "android", "com.android.systemui", "com.android.settings",
        "com.miui.securitycenter", "com.miui.home", "com.google.android.permissioncontroller",
        "com.android.permissioncontroller", "com.google.android.packageinstaller",
    )

    fun hasAccess(ctx: Context): Boolean {
        val ops = ctx.getSystemService(AppOpsManager::class.java) ?: return false
        val mode = if (Build.VERSION.SDK_INT >= 29) {
            ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        } else {
            @Suppress("DEPRECATION")
            ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName)
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun recent(ctx: Context, minutes: Int = 15): List<Seen> {
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return emptyList()
        val pm = ctx.packageManager
        val home = try {
            pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
                ?.activityInfo?.packageName
        } catch (_: Exception) {
            null
        }
        val end = System.currentTimeMillis()
        val events = usm.queryEvents(end - minutes * 60_000L, end)
        val last = HashMap<String, Long>()
        val e = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) last[e.packageName] = e.timeStamp
        }
        return last.entries
            .filter { it.key !in IGNORE && it.key != home }
            .sortedByDescending { it.value }
            .take(12)
            .map { (pkg, t) ->
                val entry = AppScanner.evaluate(ctx, pkg)
                Seen(pkg, entry?.label ?: pkg, t, entry)
            }
    }
}
