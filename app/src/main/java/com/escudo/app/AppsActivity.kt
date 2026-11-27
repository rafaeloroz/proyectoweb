package com.escudo.app

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import java.text.DateFormat
import java.util.Date

class AppsActivity : Activity() {

    private lateinit var list: ListView
    private lateinit var cbOnlySuspicious: CheckBox
    private lateinit var tvSummary: TextView
    private var all: List<AppEntry> = emptyList()
    private val shown = ArrayList<AppEntry>()
    private lateinit var adapter: AppAdapter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_apps)
        list = findViewById(R.id.list)
        cbOnlySuspicious = findViewById(R.id.cbOnlySuspicious)
        tvSummary = findViewById(R.id.tvSummary)
        adapter = AppAdapter(this, shown)
        list.adapter = adapter
        cbOnlySuspicious.setOnCheckedChangeListener { _, _ -> applyFilter() }
        findViewById<Button>(R.id.btnMarkReviewed).setOnClickListener {
            Thread {
                Prefs.setKnownPackages(applicationContext, AppScanner.userPackages(applicationContext))
                runOnUiThread {
                    Toast.makeText(this, "Marcadas como revisadas", Toast.LENGTH_SHORT).show()
                    load()
                }
            }.start()
        }
    }

    override fun onResume() {
        super.onResume()
        load() // se recarga al volver de desinstalar
    }

    private fun load() {
        tvSummary.text = "Analizando aplicaciones..."
        Thread {
            AppScanner.ensureBaseline(applicationContext)
            val r = AppScanner.scan(applicationContext)
            runOnUiThread {
                all = r
                applyFilter()
            }
        }.start()
    }

    private fun applyFilter() {
        shown.clear()
        shown.addAll(if (cbOnlySuspicious.isChecked) all.filter { it.reason != null || it.isNew } else all)
        adapter.notifyDataSetChanged()
        val danger = all.count { it.severity == 3 }
        val doubt = all.count { it.severity == 2 }
        val sys = all.count { it.severity == 1 }
        val nuevas = all.count { it.isNew }
        tvSummary.text = "🔴 $danger peligrosa(s) · 🟠 $doubt dudosa(s) · ⚪ $sys del sistema · $nuevas nueva(s)"
    }

    private class AppAdapter(val act: Activity, items: List<AppEntry>) :
        ArrayAdapter<AppEntry>(act, 0, items) {
        private val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT)

        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = convertView ?: LayoutInflater.from(act).inflate(R.layout.item_app, parent, false)
            val e = getItem(position)!!
            v.findViewById<TextView>(R.id.tvName).text =
                (if (e.isNew) "🆕 " else "") + e.label + (if (e.isSystem) " (sistema)" else "")
            v.findViewById<TextView>(R.id.tvDetail).text =
                "${e.pkg}\nInstalada por: ${e.installerLabel}\n${df.format(Date(e.firstInstall))}"
            val tvReason = v.findViewById<TextView>(R.id.tvReason)
            if (e.reason != null) {
                tvReason.visibility = View.VISIBLE
                tvReason.text = when (e.severity) {
                    3 -> "🔴 PELIGROSA – desinstálala\n⚠ "
                    2 -> "🟠 Dudosa – revisa si la instalaste tú\n⚠ "
                    else -> "⚪ Servicio del sistema molesto\n⚠ "
                } + e.reason
                tvReason.setTextColor(
                    when (e.severity) {
                        3 -> Color.rgb(198, 40, 40)
                        2 -> Color.rgb(230, 81, 0)
                        else -> Color.rgb(97, 97, 97)
                    }
                )
            } else {
                tvReason.visibility = View.GONE
            }

            val btnMain = v.findViewById<Button>(R.id.btnUninstall)
            val btnAdb = v.findViewById<Button>(R.id.btnAdb)
            if (e.isSystem) {
                btnMain.text = "Desactivar"
                btnMain.setOnClickListener { openDetails(e.pkg) }
                btnAdb.visibility = View.VISIBLE
                btnAdb.setOnClickListener {
                    val cmd = "adb shell pm uninstall --user 0 ${e.pkg}"
                    val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("adb", cmd))
                    Toast.makeText(act, "Copiado: $cmd", Toast.LENGTH_LONG).show()
                }
            } else {
                btnMain.text = "Desinstalar"
                btnMain.setOnClickListener {
                    act.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${e.pkg}")))
                }
                btnAdb.visibility = View.GONE
            }
            v.findViewById<Button>(R.id.btnDetails).setOnClickListener { openDetails(e.pkg) }
            val btnPerm = v.findViewById<Button>(R.id.btnPerm)
            if (e.isAdmin || e.canOverlay) {
                btnPerm.visibility = View.VISIBLE
                btnPerm.text = if (e.isAdmin) "Quitar administrador" else "Quitar \"mostrar encima\""
                btnPerm.setOnClickListener {
                    if (e.isAdmin) {
                        Toast.makeText(
                            act, "Busca \"Apps de administración del dispositivo\" y desactiva ${e.label}; luego desinstálala",
                            Toast.LENGTH_LONG
                        ).show()
                        act.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS))
                    } else {
                        act.startActivity(
                            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${e.pkg}"))
                        )
                    }
                }
            } else {
                btnPerm.visibility = View.GONE
            }
            return v
        }

        private fun openDetails(pkg: String) {
            act.startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$pkg"))
            )
        }
    }
}
