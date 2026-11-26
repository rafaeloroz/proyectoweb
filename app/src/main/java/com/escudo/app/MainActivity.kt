package com.escudo.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.Bundle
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
        tvBlocked.text = "Anuncios/rastreadores bloqueados: ${AdBlockVpnService.blockedCount.get()}"
        tvListSize.text = if (Blocklist.loaded) "Dominios en la lista: ${Blocklist.size}" else "Cargando lista..."
        val recent = AdBlockVpnService.recentBlocked()
        tvRecent.text = if (recent.isEmpty()) "(todavía nada)" else recent.joinToString("\n")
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
        btnUpdate.isEnabled = false
        tvListSize.text = "Descargando lista actualizada..."
        Thread {
            val ok = try {
                val tmp = File(filesDir, Blocklist.DOWNLOADED_FILE + ".tmp")
                val conn = URL(Blocklist.SOURCE_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 15000
                conn.readTimeout = 30000
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
                conn.disconnect()
                tmp.renameTo(File(filesDir, Blocklist.DOWNLOADED_FILE))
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
    }
}
