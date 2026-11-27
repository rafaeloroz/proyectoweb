package com.escudo.app

import android.Manifest
import android.app.AppOpsManager
import android.app.admin.DevicePolicyManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.os.Build

data class AppEntry(
    val pkg: String,
    val label: String,
    val installer: String?,
    val installerLabel: String,
    val firstInstall: Long,
    val isSystem: Boolean,
    /** Motivo de sospecha; null si parece instalada normalmente. */
    val reason: String?,
    val isNew: Boolean = false,
    /** Puede dibujar ventanas encima de otras apps (típico del adware). */
    val canOverlay: Boolean = false,
    /** Es administradora del dispositivo (impide desinstalarla). */
    val isAdmin: Boolean = false,
    /** 3 = peligrosa, 2 = dudosa, 1 = servicio del sistema molesto, 0 = normal. */
    val severity: Int = 0,
)

object AppScanner {
    /** Tiendas de aplicaciones reconocidas. */
    private val TRUSTED_STORES = setOf(
        "com.android.vending", "com.sec.android.app.samsungapps", "com.huawei.appmarket",
        "com.xiaomi.market", "com.xiaomi.mipicks", "com.heytap.market", "com.oppo.market",
        "com.bbk.appstore", "com.amazon.venezia", "org.fdroid.fdroid", "com.aurora.store",
        "com.google.android.feedback", "com.looker.droidify", "dev.imranr.obtainium",
    )

    /** Instalador manual (cuando tú abres un APK). */
    private val MANUAL_INSTALLERS = setOf(
        "com.google.android.packageinstaller", "com.android.packageinstaller",
        "com.samsung.android.packageinstaller", "com.miui.packageinstaller",
        "com.android.shell", "com.escudo.app",
    )

    /**
     * Servicios conocidos que instalan apps "sugeridas" en segundo plano
     * (operadoras / fabricantes / publicidad).
     */
    private val SILENT_INSTALLER_PREFIXES = listOf(
        "com.dti.", "com.digitalturbine.", "com.aura.oobe", "com.aura.",
        "com.ironsource.appcloud", "com.facebook.appmanager", "com.facebook.system",
        "com.LogiaGroup.", "com.miui.msa.global", "com.amazon.appmanager",
        "com.tmobile.pr.adapt", "com.att.dh", "com.vzw.hss.myverizon.appmanager",
        "com.huawei.hifolder", "com.transsion.aivoiceassistant.install",
    )

    fun isSilentInstaller(pkg: String?): Boolean =
        pkg != null && SILENT_INSTALLER_PREFIXES.any { pkg.startsWith(it) }

    @Suppress("DEPRECATION")
    fun installerOf(pm: PackageManager, pkg: String): String? = try {
        if (Build.VERSION.SDK_INT >= 30) {
            val info = pm.getInstallSourceInfo(pkg)
            info.installingPackageName ?: info.initiatingPackageName
        } else {
            pm.getInstallerPackageName(pkg)
        }
    } catch (_: Exception) {
        null
    }

    private fun labelOf(pm: PackageManager, pkg: String?): String {
        if (pkg == null) return "desconocido"
        return try {
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (_: Exception) {
            pkg
        }
    }

    private fun isSystem(ai: ApplicationInfo) =
        (ai.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

    private val ADWARE_WORDS = listOf(
        "cleaner", "clean", "booster", "boost", "limpiador", "limpieza", "limpiar",
        "optimizer", "optimizador", "junk", "speed up", "acelerador", "battery saver",
        "ahorrador de bateria", "ahorrador de batería", "phone master", "cooler", "enfriador",
        "antivirus free", "virus cleaner", "sweep", "sweeper", "cleanup", "clean master",
        "phone cleaner", "file cleaner", "super clean",
    )

    /** Palabras con las que el malware se hace pasar por el sistema. */
    private val SYSTEM_IMPOSTOR_WORDS = listOf(
        "system", "sistema", "service", "servicio", "settings", "ajustes", "configuración",
        "android", "google", "security", "seguridad", "update", "actualización", "network",
        "wi-fi", "wifi", "battery", "core", "framework",
    )

    /** Apps legítimas muy conocidas que no deben marcarse por su nombre. */
    private val IMPOSTOR_SAFE_PREFIXES = listOf(
        "com.google.", "com.android.", "com.samsung.", "com.sec.", "com.miui.", "com.xiaomi.",
        "com.huawei.", "com.motorola.", "com.oppo.", "com.coloros.", "com.oneplus.", "com.realme.",
        "com.transsion.", "com.microsoft.", "com.whatsapp", "com.facebook.", "com.instagram.",
    )

    /** Datos que se calculan una sola vez por análisis. */
    /** Incluye también las apps desactivadas (p. ej. por Play Protect). */
    @Suppress("DEPRECATION")
    val FLAGS = PackageManager.GET_PERMISSIONS or PackageManager.MATCH_DISABLED_COMPONENTS or
        PackageManager.MATCH_DISABLED_UNTIL_USED_COMPONENTS

    private fun isOem(pkg: String) = IMPOSTOR_SAFE_PREFIXES.any { pkg.startsWith(it) } ||
        pkg.startsWith("com.mi.") || pkg.startsWith("com.duokan.") || pkg.startsWith("cn.wps.")

    private class Ctx(c: Context, val known: Set<String>?) {
        val pm: PackageManager = c.packageManager
        /** Momento en que se configuró el teléfono de fábrica (primer arranque). */
        val factoryTime: Long = try {
            @Suppress("DEPRECATION")
            pm.getInstalledPackages(0)
                .filter { p -> p.applicationInfo?.let { (it.flags and ApplicationInfo.FLAG_SYSTEM) != 0 } == true }
                .map { it.firstInstallTime }
                .filter { it > 1_262_304_000_000L }
                .minOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        }
        val ops: AppOpsManager? = c.getSystemService(AppOpsManager::class.java)
        val admins: Set<String> = try {
            c.getSystemService(DevicePolicyManager::class.java)
                ?.activeAdmins?.map { it.packageName }?.toSet() ?: emptySet()
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun canOverlay(cx: Ctx, info: PackageInfo, uid: Int): Boolean {
        if (info.requestedPermissions?.contains(Manifest.permission.SYSTEM_ALERT_WINDOW) != true) return false
        val ops = cx.ops ?: return false
        return try {
            val mode = if (Build.VERSION.SDK_INT >= 29) {
                ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, info.packageName)
            } else {
                @Suppress("DEPRECATION")
                ops.checkOpNoThrow(AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, uid, info.packageName)
            }
            mode == AppOpsManager.MODE_ALLOWED
        } catch (_: Exception) {
            false
        }
    }

    fun evaluate(ctx: Context, pkg: String): AppEntry? {
        val cx = Ctx(ctx, null)
        val info = try {
            @Suppress("DEPRECATION")
            cx.pm.getPackageInfo(pkg, FLAGS)
        } catch (_: Exception) {
            return null
        }
        return evaluate(cx, info)
    }

    private fun evaluate(cx: Ctx, info: PackageInfo): AppEntry? {
        val pm = cx.pm
        val ai = info.applicationInfo ?: return null
        val pkg = info.packageName
        val system = isSystem(ai)
        val label = pm.getApplicationLabel(ai).toString()
        val installer = installerOf(pm, pkg)
        val installerLabel = labelOf(pm, installer)
        val reasons = ArrayList<String>()
        var severity = 0
        val preinstalled = !system && installer == null &&
            (isOem(pkg) || (cx.factoryTime > 0 && kotlin.math.abs(info.firstInstallTime - cx.factoryTime) < 2 * 3600_000L))
        var overlay = false
        val admin = pkg in cx.admins
        if (system) {
            if (isSilentInstaller(pkg)) {
                reasons += "Servicio del sistema que instala apps sin pedir permiso"
                severity = 1
            }
        } else {
            when {
                isSilentInstaller(installer) -> { reasons += "Instalada en segundo plano por $installerLabel"; severity = 3 }
                preinstalled -> {}
                installer == null -> { reasons += "Sin instalador registrado (la instaló otra app a escondidas o por cable)"; severity = 2 }
                installer in TRUSTED_STORES || installer in MANUAL_INSTALLERS -> {}
                else -> { reasons += "Instalada por $installerLabel, que no es una tienda de apps"; severity = 2 }
            }
            val text = (label + " " + pkg).lowercase()
            val oem = preinstalled || isOem(pkg)
            if (!oem && ADWARE_WORDS.any { text.contains(it) }) {
                reasons += "Se presenta como app de limpieza/optimización: muchas de estas son adware"
                severity = 3
            }
            val lowLabel = label.lowercase()
            if (SYSTEM_IMPOSTOR_WORDS.any { lowLabel.contains(it) } &&
                IMPOSTOR_SAFE_PREFIXES.none { pkg.startsWith(it) } &&
                installer != "com.android.vending"
            ) {
                reasons += "Usa un nombre que imita al sistema (\"$label\") pero NO es del sistema: típico de malware"
                severity = 3
            }
            if (!ai.enabled && !oem) {
                reasons += "Está desactivada (posiblemente por Google Play Protect por ser dañina)"
                severity = 3
            }
            overlay = canOverlay(cx, info, ai.uid)
            if (overlay && !oem) {
                reasons += "Puede mostrar ventanas y anuncios encima de otras apps"
                severity = maxOf(severity, 2)
            }
            if (admin && !oem) {
                reasons += "Es administradora del dispositivo, por eso no te deja desinstalarla"
                severity = 3
            }
            if (!oem && pm.getLaunchIntentForPackage(pkg) == null) {
                reasons += "No tiene ícono en el menú de apps (oculta)"
                severity = maxOf(severity, 2)
            }
        }
        val isNew = cx.known != null && !system && pkg !in cx.known
        return AppEntry(
            pkg = pkg,
            label = label,
            installer = installer,
            installerLabel = installerLabel,
            firstInstall = info.firstInstallTime,
            isSystem = system,
            reason = if (reasons.isEmpty()) null else reasons.joinToString("\n⚠ "),
            isNew = isNew,
            canOverlay = overlay,
            isAdmin = admin,
            severity = if (reasons.isEmpty()) 0 else maxOf(severity, 1),
        )
    }

    /** Apps del usuario + servicios del sistema que instalan apps en silencio. */
    fun scan(ctx: Context): List<AppEntry> {
        val cx = Ctx(ctx, Prefs.knownPackages(ctx))
        @Suppress("DEPRECATION")
        val all = cx.pm.getInstalledPackages(FLAGS)
        return all.asSequence()
            .filter { it.packageName != ctx.packageName }
            .mapNotNull { evaluate(cx, it) }
            .filter { !it.isSystem || it.reason != null }
            .sortedWith(
                compareByDescending<AppEntry> { it.severity * 10 + (it.reason?.split('\n')?.size ?: 0) + (if (it.isNew) 5 else 0) }
                    .thenByDescending { it.firstInstall }
            )
            .toList()
    }

    fun userPackages(ctx: Context): Set<String> {
        @Suppress("DEPRECATION")
        return ctx.packageManager.getInstalledPackages(FLAGS)
            .filter { p -> p.applicationInfo?.let { !isSystem(it) } ?: false }
            .map { it.packageName }
            .toSet()
    }

    /** En la primera ejecución toma las apps actuales como referencia. */
    fun ensureBaseline(ctx: Context) {
        if (Prefs.knownPackages(ctx) == null) Prefs.setKnownPackages(ctx, userPackages(ctx))
    }

    fun newSinceLastReview(ctx: Context): Int {
        val known = Prefs.knownPackages(ctx) ?: return 0
        return userPackages(ctx).count { it !in known }
    }
}
