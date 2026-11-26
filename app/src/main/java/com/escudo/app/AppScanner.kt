package com.escudo.app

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

    fun evaluate(ctx: Context, pkg: String, known: Set<String>? = null): AppEntry? {
        val pm = ctx.packageManager
        val info = try {
            @Suppress("DEPRECATION")
            pm.getPackageInfo(pkg, 0)
        } catch (_: Exception) {
            return null
        }
        return evaluate(pm, info, known)
    }

    private fun evaluate(pm: PackageManager, info: PackageInfo, known: Set<String>?): AppEntry? {
        val ai = info.applicationInfo ?: return null
        val pkg = info.packageName
        val system = isSystem(ai)
        val installer = installerOf(pm, pkg)
        val installerLabel = labelOf(pm, installer)
        val reason: String? = if (system) {
            if (isSilentInstaller(pkg)) "Servicio del sistema que instala apps sin pedir permiso" else null
        } else when {
            isSilentInstaller(installer) -> "Instalada en segundo plano por $installerLabel"
            installer == null -> "Sin instalador registrado (la instaló el sistema u otra app oculta)"
            installer in TRUSTED_STORES || installer in MANUAL_INSTALLERS -> null
            else -> "Instalada por $installerLabel, que no es una tienda de apps"
        }
        val isNew = known != null && !system && pkg !in known
        return AppEntry(
            pkg = pkg,
            label = pm.getApplicationLabel(ai).toString(),
            installer = installer,
            installerLabel = installerLabel,
            firstInstall = info.firstInstallTime,
            isSystem = system,
            reason = reason,
            isNew = isNew,
        )
    }

    /** Apps del usuario + servicios del sistema que instalan apps en silencio. */
    fun scan(ctx: Context): List<AppEntry> {
        val pm = ctx.packageManager
        val known = Prefs.knownPackages(ctx)
        @Suppress("DEPRECATION")
        val all = pm.getInstalledPackages(0)
        return all.asSequence()
            .filter { it.packageName != ctx.packageName }
            .mapNotNull { evaluate(pm, it, known) }
            .filter { !it.isSystem || it.reason != null }
            .sortedWith(
                compareByDescending<AppEntry> { it.reason != null || it.isNew }
                    .thenByDescending { it.firstInstall }
            )
            .toList()
    }

    fun userPackages(ctx: Context): Set<String> {
        @Suppress("DEPRECATION")
        return ctx.packageManager.getInstalledPackages(0)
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
