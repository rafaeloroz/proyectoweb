package com.escudo.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.os.PowerManager
import android.widget.EditText
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import android.provider.Settings
import android.text.format.Formatter
import android.widget.CheckBox
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

class MainActivity : Activity() {

    private lateinit var swVpn: Switch
    private lateinit var swMonitor: Switch
    private lateinit var tvBlocked: TextView
    private lateinit var tvStatus: TextView
    private lateinit var tvListSize: TextView
    private lateinit var tvRecent: TextView
    private lateinit var tvNewApps: TextView
    private lateinit var btnUpdate: Button
    private lateinit var swGame: Switch
    private lateinit var cbDnd: CheckBox
    private lateinit var tvGame: TextView
    private lateinit var tvStorage: TextView
    private var freeBefore = 0L
    private lateinit var cbStrong: CheckBox
    private lateinit var tvAllowed: TextView
    private lateinit var tvKeepAlive: TextView
    private var ignoreSwitch = false

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 2000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        swVpn = findViewById(R.id.swVpn)
        swMonitor = findViewById(R.id.swMonitor)
        tvBlocked = findViewById(R.id.tvBlocked)
        tvStatus = findViewById(R.id.tvStatus)
        tvListSize = findViewById(R.id.tvListSize)
        tvRecent = findViewById(R.id.tvRecent)
        tvNewApps = findViewById(R.id.tvNewApps)
        btnUpdate = findViewById(R.id.btnUpdate)

        swVpn.setOnCheckedChangeListener { _, checked ->
            if (ignoreSwitch) return@setOnCheckedChangeListener
            if (checked) startVpnFlow() else stopVpn()
        }
        swMonitor.setOnCheckedChangeListener { _, checked ->
            if (ignoreSwitch) return@setOnCheckedChangeListener
            Prefs.setMonitorEnabled(this, checked)
            if (checked) {
                startForegroundService(Intent(this, MonitorService::class.java))
            } else {
                startService(Intent(this, MonitorService::class.java).setAction(MonitorService.ACTION_STOP))
            }
        }
        btnUpdate.setOnClickListener { downloadList() }

        swGame = findViewById(R.id.swGame)
        cbDnd = findViewById(R.id.cbDnd)
        tvGame = findViewById(R.id.tvGame)
        tvStorage = findViewById(R.id.tvStorage)
        findViewById<Button>(R.id.btnCache).setOnClickListener { clearCache() }

        cbStrong = findViewById(R.id.cbStrong)
        tvAllowed = findViewById(R.id.tvAllowed)
        tvKeepAlive = findViewById(R.id.tvKeepAlive)
        cbStrong.isChecked = Prefs.strongList(this)
        cbStrong.setOnCheckedChangeListener { _, checked ->
            Prefs.setStrongList(this, checked)
            if (checked && !File(filesDir, Blocklist.STRONG_FILE).exists()) {
                download(Blocklist.STRONG_URL, Blocklist.STRONG_FILE)
            } else {
                Thread { Blocklist.load(applicationContext); runOnUiThread { refresh() } }.start()
            }
        }
        val etAllow = findViewById<EditText>(R.id.etAllow)
        findViewById<Button>(R.id.btnAllow).setOnClickListener {
            val d = etAllow.text.toString().trim().lowercase()
                .removePrefix("https://").removePrefix("http://").substringBefore('/').trimEnd('.')
            if (d.contains('.')) {
                allowDomain(d)
                etAllow.setText("")
            } else {
                Toast.makeText(this, "Escribe un dominio, por ejemplo: ejemplo.com", Toast.LENGTH_SHORT).show()
            }
        }
        tvAllowed.setOnLongClickListener {
            Prefs.setAllowed(this, emptySet())
            Blocklist.reloadAllowed(this)
            Toast.makeText(this, "Lista de permitidos vaciada", Toast.LENGTH_SHORT).show()
            refresh()
            true
        }
        tvRecent.setOnClickListener {
            val items = AdBlockVpnService.recentBlocked()
            if (items.isEmpty()) return@setOnClickListener
            AlertDialog.Builder(this)
                .setTitle("¿Algo dejó de funcionar? Toca un dominio para permitirlo")
                .setItems(items.toTypedArray()) { _, i -> allowDomain(items[i]) }
                .setNegativeButton("Cerrar", null)
                .show()
        }
        findViewById<Button>(R.id.btnWho).setOnClickListener { whoShowedAd() }
        findViewById<Button>(R.id.btnAlwaysOn).setOnClickListener {
            Toast.makeText(
                this, "Toca ⚙ junto a \"Escudo\" y activa \"VPN siempre activa\" (no actives \"bloquear conexiones sin VPN\")",
                Toast.LENGTH_LONG
            ).show()
            startActivity(Intent(Settings.ACTION_VPN_SETTINGS))
        }
        findViewById<Button>(R.id.btnBattery).setOnClickListener { requestBattery() }
        findViewById<Button>(R.id.btnAutostart).setOnClickListener { openAutostart() }
        cbDnd.setOnCheckedChangeListener { _, checked ->
            val nm = getSystemService(NotificationManager::class.java)
            if (checked && !nm.isNotificationPolicyAccessGranted) {
                Toast.makeText(this, "Dale permiso a Escudo para controlar \"No molestar\"", Toast.LENGTH_LONG).show()
                startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS))
            }
        }
        swGame.setOnCheckedChangeListener { _, checked ->
            if (ignoreSwitch) return@setOnCheckedChangeListener
            if (checked) {
                startForegroundService(
                    Intent(this, GameModeService::class.java).putExtra(GameModeService.EXTRA_DND, cbDnd.isChecked)
                )
            } else {
                startService(Intent(this, GameModeService::class.java).setAction(GameModeService.ACTION_STOP))
            }
        }
        findViewById<Button>(R.id.btnApps).setOnClickListener {
            startActivity(Intent(this, AppsActivity::class.java))
        }

        Thread {
            AppScanner.ensureBaseline(applicationContext)
            if (!Blocklist.loaded) Blocklist.load(applicationContext)
            runOnUiThread { refresh() }
        }.start()

        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
    }

    override fun onResume() {
        super.onResume()
        syncSwitches()
        handler.post(ticker)
        Thread {
            val n = AppScanner.newSinceLastReview(applicationContext)
            runOnUiThread {
                tvNewApps.text = if (n == 0) "No hay apps nuevas desde la última revisión"
                else "⚠ $n app(s) nueva(s) desde la última revisión"
            }
        }.start()
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    private fun syncSwitches() {
        ignoreSwitch = true
        swVpn.isChecked = AdBlockVpnService.isRunning
        swMonitor.isChecked = MonitorService.isRunning
        swGame.isChecked = GameModeService.isRunning
        ignoreSwitch = false
    }

    private fun privateDnsHost(): String? = try {
        val cm = getSystemService(ConnectivityManager::class.java)
        cm.allNetworks.firstNotNullOfOrNull { n ->
            cm.getLinkProperties(n)?.privateDnsServerName
        }
    } catch (_: Exception) {
        null
    }

    private fun refresh() {
        val sb = StringBuilder()
        if (AdBlockVpnService.isRunning) {
            sb.append("🟢 Bloqueador ACTIVO · consultas revisadas: ${AdBlockVpnService.queryCount.get()}")
        } else {
            sb.append("🔴 Bloqueador APAGADO: activa el interruptor de arriba")
        }
        privateDnsHost()?.let {
            sb.append("\n⚠ Tienes \"DNS privado\" ($it) activado: eso salta el bloqueo. ")
                .append("Ve a Ajustes → Conexiones/Red → DNS privado y ponlo en \"Desactivado\".")
        }
        tvStatus.text = sb.toString()
        val allowed = Prefs.allowed(this)
        tvAllowed.text = if (allowed.isEmpty()) "" else "Permitidos (mantén pulsado para vaciar): " + allowed.sorted().joinToString(", ")
        val ignoring = getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)
        tvKeepAlive.text = (if (ignoring) "✔ Batería sin restricciones" else "✖ La batería puede cerrar Escudo: haz el paso 2") +
            "\nEn Xiaomi también: abre recientes, mantén pulsada Escudo y toca el candado 🔒."
        tvStorage.text = "Espacio libre: " + Formatter.formatShortFileSize(this, freeBytes())
        tvGame.text = if (GameModeService.isRunning) {
            val p = GameModeService.lastPing
            buildString {
                append(if (p >= 0) "Ping: $p ms · Jitter: ${GameModeService.jitter} ms" else "Midiendo ping…")
                append("\nApps en segundo plano cerradas: ${GameModeService.killedApps}")
                if (GameModeService.wifiLowLatency) append("\nWi-Fi en modo baja latencia ✔")
            }
        } else ""
        tvBlocked.text = "Anuncios/rastreadores bloqueados: ${AdBlockVpnService.blockedCount.get()}"
        tvListSize.text = if (Blocklist.loaded) "Dominios en la lista: ${Blocklist.size}" else "Cargando lista..."
        val recent = AdBlockVpnService.recentBlocked()
        tvRecent.text = if (recent.isEmpty()) "(todavía nada)" else recent.joinToString("\n")
    }

    private fun allowDomain(d: String) {
        Prefs.setAllowed(this, Prefs.allowed(this) + d)
        Blocklist.reloadAllowed(this)
        Toast.makeText(this, "Permitido: $d", Toast.LENGTH_SHORT).show()
        refresh()
    }

    private fun requestBattery() {
        val pm = getSystemService(PowerManager::class.java)
        if (pm.isIgnoringBatteryOptimizations(packageName)) {
            Toast.makeText(this, "Ya está sin restricciones de batería ✔", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")))
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }
    }

    private fun openAutostart() {
        val candidates = listOf(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
            ComponentName("com.huawei.systemmanager", "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity"),
            ComponentName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity"),
            ComponentName("com.oppo.safe", "com.oppo.safe.permission.startup.StartupAppListActivity"),
            ComponentName("com.vivo.permissionmanager", "com.vivo.permissionmanager.activity.BgStartUpManagerActivity"),
            ComponentName("com.transsion.phonemaster", "com.cyin.himgr.autostart.AutoStartActivity"),
        )
        for (c in candidates) {
            try {
                startActivity(Intent().setComponent(c))
                Toast.makeText(this, "Busca \"Escudo\" y actívalo", Toast.LENGTH_LONG).show()
                return
            } catch (_: Exception) {
            }
        }
        Toast.makeText(this, "Busca \"Inicio automático\" o \"Batería → Sin restricciones\"", Toast.LENGTH_LONG).show()
        startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
    }

    private fun whoShowedAd() {
        if (!AdFinder.hasAccess(this)) {
            AlertDialog.Builder(this)
                .setTitle("Permiso necesario")
                .setMessage("Para saber qué app mostró el anuncio, Escudo necesita \"Acceso a datos de uso\". Actívalo para Escudo y vuelve a tocar el botón.")
                .setPositiveButton("Dar permiso") { _, _ -> startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        Thread {
            val list = AdFinder.recent(applicationContext)
            runOnUiThread {
                if (list.isEmpty()) {
                    Toast.makeText(this, "No se registró ninguna app en los últimos 15 minutos", Toast.LENGTH_LONG).show()
                    return@runOnUiThread
                }
                val now = System.currentTimeMillis()
                val labels = list.map { s ->
                    val mins = (now - s.time) / 60_000
                    val ago = if (mins < 1) "hace menos de 1 min" else "hace $mins min"
                    (if (s.entry?.reason != null) "⚠ " else "") + s.label + " · " + ago
                }
                AlertDialog.Builder(this)
                    .setTitle("Apps que se abrieron (la de arriba es la más reciente). ⚠ = sospechosa")
                    .setItems(labels.toTypedArray()) { _, i -> showSeen(list[i]) }
                    .setNegativeButton("Cerrar", null)
                    .show()
            }
        }.start()
    }

    private fun showSeen(s: AdFinder.Seen) {
        AlertDialog.Builder(this)
            .setTitle(s.label)
            .setMessage(
                s.pkg + "\nInstalada por: " + (s.entry?.installerLabel ?: "?") +
                    (s.entry?.reason?.let { "\n\n⚠ $it" } ?: "\n\nNo parece sospechosa.")
            )
            .setPositiveButton("Desinstalar") { _, _ ->
                startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${s.pkg}")))
            }
            .setNeutralButton("Detalles") { _, _ ->
                startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${s.pkg}")))
            }
            .setNegativeButton("Cerrar", null)
            .show()
    }

    private fun freeBytes(): Long = try {
        StatFs(Environment.getDataDirectory().path).availableBytes
    } catch (_: Exception) {
        0L
    }

    private fun clearCache() {
        try { cacheDir.deleteRecursively() } catch (_: Exception) { }
        if (Build.VERSION.SDK_INT < 30) {
            Toast.makeText(this, "En tu versión de Android, toca \"Liberar espacio\" o \"Borrar caché\"", Toast.LENGTH_LONG).show()
            startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
            return
        }
        if (!Environment.isExternalStorageManager()) {
            AlertDialog.Builder(this)
                .setTitle("Permiso necesario")
                .setMessage(
                    "Android solo deja borrar la caché de todas las apps a las apps con " +
                        "\"Acceso a todos los archivos\". Escudo lo usa únicamente para esto.\n\n" +
                        "Activa el permiso y vuelve a tocar el botón."
                )
                .setPositiveButton("Dar permiso") { _, _ ->
                    try {
                        startActivity(
                            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName"))
                        )
                    } catch (_: ActivityNotFoundException) {
                        startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION))
                    }
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        freeBefore = freeBytes()
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(Intent(StorageManager.ACTION_CLEAR_APP_CACHE), REQ_CACHE)
        } catch (_: Exception) {
            startActivity(Intent(Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
        }
    }

    private fun startVpnFlow() {
        val consent = VpnService.prepare(this)
        if (consent != null) {
            @Suppress("DEPRECATION")
            startActivityForResult(consent, REQ_VPN)
        } else {
            @Suppress("DEPRECATION")
            onActivityResult(REQ_VPN, RESULT_OK, null)
        }
    }

    @Deprecated("API de Activity")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_CACHE) {
            if (resultCode == RESULT_OK) {
                handler.postDelayed({
                    val freed = freeBytes() - freeBefore
                    val msg = if (freed > 0) "Caché borrada: se liberaron " + Formatter.formatShortFileSize(this, freed)
                    else "Caché borrada"
                    Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                    refresh()
                }, 2000)
            }
            return
        }
        if (requestCode != REQ_VPN) return
        if (resultCode == RESULT_OK) {
            Prefs.setVpnEnabled(this, true)
            startForegroundService(
                Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_START)
            )
        } else {
            ignoreSwitch = true
            swVpn.isChecked = false
            ignoreSwitch = false
            Toast.makeText(this, "Se necesita el permiso de VPN para bloquear anuncios", Toast.LENGTH_LONG).show()
        }
    }

    private fun stopVpn() {
        Prefs.setVpnEnabled(this, false)
        startService(Intent(this, AdBlockVpnService::class.java).setAction(AdBlockVpnService.ACTION_STOP))
    }

    private fun downloadList() {
        download(Blocklist.SOURCE_URL, Blocklist.DOWNLOADED_FILE)
        if (Prefs.strongList(this)) download(Blocklist.STRONG_URL, Blocklist.STRONG_FILE)
    }

    private fun download(url: String, fileName: String) {
        btnUpdate.isEnabled = false
        tvListSize.text = "Descargando lista actualizada..."
        Thread {
            val ok = try {
                val tmp = File(filesDir, "$fileName.tmp")
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 60000
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                conn.disconnect()
                tmp.renameTo(File(filesDir, fileName))
                Blocklist.load(applicationContext)
                true
            } catch (_: Exception) {
                false
            }
            runOnUiThread {
                btnUpdate.isEnabled = true
                Toast.makeText(
                    this,
                    if (ok) "Lista actualizada: ${Blocklist.size} dominios" else "No se pudo descargar. Revisa tu conexión.",
                    Toast.LENGTH_LONG
                ).show()
                refresh()
            }
        }.start()
    }

    companion object {
        private const val REQ_VPN = 1
        private const val REQ_CACHE = 3
    }
}
