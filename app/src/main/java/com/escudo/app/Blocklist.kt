package com.escudo.app

import android.content.Context
import java.io.File
import java.util.Locale

/** Lista de dominios de anuncios/rastreadores. Bloquea el dominio y todos sus subdominios. */
object Blocklist {
    const val DOWNLOADED_FILE = "hosts_descargado.txt"
    const val SOURCE_URL = "https://raw.githubusercontent.com/StevenBlack/hosts/master/hosts"
    /** Lista reforzada: HaGeZi Pro (~240.000 dominios de anuncios, rastreo, malware y adware). */
    const val STRONG_FILE = "hosts_reforzada.txt"
    const val STRONG_URL = "https://raw.githubusercontent.com/hagezi/dns-blocklists/main/wildcard/pro-onlydomains.txt"

    @Volatile private var allowed: Set<String> = emptySet()

    @Volatile private var domains: Set<String> = emptySet()
    @Volatile var loaded = false
        private set

    val size: Int get() = domains.size

    private val WS = Regex("\\s+")
    private val IGNORE = setOf(
        "localhost", "localhost.localdomain", "local", "broadcasthost",
        "ip6-localhost", "ip6-loopback", "0.0.0.0", "ip6-localnet",
        "ip6-mcastprefix", "ip6-allnodes", "ip6-allrouters", "ip6-allhosts"
    )
    private val SINK_IPS = setOf("0.0.0.0", "127.0.0.1", "::1", "::", "::0")

    @Synchronized
    fun load(ctx: Context) {
        val set = HashSet<String>(120_000)
        ctx.assets.open("hosts_default.txt").bufferedReader().useLines { lines ->
            lines.forEach { parseLine(it, set) }
        }
        val f = File(ctx.filesDir, DOWNLOADED_FILE)
        if (f.exists()) f.bufferedReader().useLines { lines -> lines.forEach { parseLine(it, set) } }
        val strong = File(ctx.filesDir, STRONG_FILE)
        if (Prefs.strongList(ctx) && strong.exists()) {
            strong.bufferedReader().useLines { lines -> lines.forEach { parseLine(it, set) } }
        }
        allowed = Prefs.allowed(ctx)
        domains = set
        loaded = true
    }

    private fun parseLine(line: String, set: MutableSet<String>) {
        val l = line.substringBefore('#').trim()
        if (l.isEmpty()) return
        val parts = l.split(WS)
        val d = when {
            parts.size >= 2 && parts[0] in SINK_IPS -> parts[1]
            parts.size == 1 -> parts[0]
            else -> return
        }
        val dl = d.lowercase(Locale.ROOT).trimEnd('.')
        if (dl in IGNORE || !dl.contains('.')) return
        set.add(dl)
    }

    fun reloadAllowed(ctx: Context) {
        allowed = Prefs.allowed(ctx)
    }

    private fun isAllowed(name: String): Boolean {
        val a = allowed
        if (a.isEmpty()) return false
        var n = name.trimEnd('.')
        while (true) {
            if (a.contains(n)) return true
            val i = n.indexOf('.')
            if (i < 0) return false
            n = n.substring(i + 1)
        }
    }

    fun isBlocked(name: String): Boolean {
        val s = domains
        if (s.isEmpty()) return false
        if (isAllowed(name)) return false
        var n = name.trimEnd('.')
        while (true) {
            if (s.contains(n)) return true
            val i = n.indexOf('.')
            if (i < 0) return false
            n = n.substring(i + 1)
        }
    }
}
