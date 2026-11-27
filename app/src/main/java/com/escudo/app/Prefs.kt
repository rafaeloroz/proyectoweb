package com.escudo.app

import android.content.Context

object Prefs {
    private fun sp(c: Context) = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE)

    fun vpnEnabled(c: Context) = sp(c).getBoolean("vpn", false)
    fun setVpnEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("vpn", v).apply()

    fun monitorEnabled(c: Context) = sp(c).getBoolean("monitor", false)
    fun setMonitorEnabled(c: Context, v: Boolean) = sp(c).edit().putBoolean("monitor", v).apply()

    /** Paquetes que el usuario ya revisó. null = primera ejecución. */
    fun knownPackages(c: Context): Set<String>? = sp(c).getStringSet("conocidos", null)?.toSet()
    fun setKnownPackages(c: Context, s: Set<String>) = sp(c).edit().putStringSet("conocidos", HashSet(s)).apply()

    fun strongList(c: Context) = sp(c).getBoolean("reforzada", false)
    fun setStrongList(c: Context, v: Boolean) = sp(c).edit().putBoolean("reforzada", v).apply()

    /** Dominios que el usuario desbloqueó porque algo dejó de funcionar. */
    fun allowed(c: Context): Set<String> = sp(c).getStringSet("permitidos", emptySet())!!.toSet()
    fun setAllowed(c: Context, s: Set<String>) = sp(c).edit().putStringSet("permitidos", HashSet(s)).apply()
}
