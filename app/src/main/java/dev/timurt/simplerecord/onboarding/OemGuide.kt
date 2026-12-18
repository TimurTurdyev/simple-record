package dev.timurt.simplerecord.onboarding

import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.annotation.StringRes
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger

/** Firmware families that hide setup switches in their own places. */
enum class Oem { Xiaomi, Samsung, Oplus, Huawei, Vivo, Other }

/** Where each firmware keeps what the setup needs. Screens of other firmwares are guesses until checked on a phone. */
object OemGuide {
    private val log = Logger("Setup")

    fun current(): Oem = of(Build.MANUFACTURER, Build.BRAND)

    fun of(manufacturer: String, brand: String): Oem {
        val names = setOf(manufacturer.lowercase(), brand.lowercase())
        return when {
            names.any { it in XIAOMI } -> Oem.Xiaomi
            "samsung" in names -> Oem.Samsung
            names.any { it in OPLUS } -> Oem.Oplus
            names.any { it in HUAWEI } -> Oem.Huawei
            names.any { it in VIVO } -> Oem.Vivo
            else -> Oem.Other
        }
    }

    /** Where developer options and wireless debugging are on this firmware. */
    @StringRes
    fun pairingHint(oem: Oem): Int? = when (oem) {
        Oem.Xiaomi -> R.string.oem_pairing_xiaomi
        Oem.Samsung -> R.string.oem_pairing_samsung
        Oem.Oplus -> R.string.oem_pairing_oplus
        Oem.Huawei -> R.string.oem_pairing_huawei
        Oem.Vivo -> R.string.oem_pairing_vivo
        Oem.Other -> null
    }

    /** Where the dialer's own recordings usually are. */
    @StringRes
    fun importHint(oem: Oem): Int = when (oem) {
        Oem.Samsung -> R.string.oem_import_samsung
        Oem.Huawei -> R.string.oem_import_huawei
        Oem.Xiaomi -> R.string.oem_import_xiaomi
        Oem.Oplus -> R.string.oem_import_oplus
        Oem.Vivo, Oem.Other -> R.string.oem_import_other
    }

    @StringRes
    fun callsHint(oem: Oem): Int? = if (oem == Oem.Xiaomi) R.string.oem_calls_xiaomi else null

    /** Firmwares with their own autostart manager, which kills a background app regardless of the battery setting. */
    fun hasAutostart(oem: Oem): Boolean = oem in setOf(Oem.Xiaomi, Oem.Oplus, Oem.Huawei, Oem.Vivo)

    @StringRes
    fun autostartHint(oem: Oem): Int = if (oem == Oem.Oplus) R.string.oem_autostart_oplus else R.string.oem_autostart_text

    /** Autostart and battery screens to try in order; the last one, the app's own page, is always there. */
    fun autostartIntents(oem: Oem, packageName: String): List<Intent> {
        val components = when (oem) {
            Oem.Xiaomi -> listOf(
                "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
                "com.miui.powerkeeper" to "com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
            )
            Oem.Oplus -> listOf(
                "com.oplus.safecenter" to "com.oplus.safecenter.permission.startup.StartupAppListActivity",
                "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
                "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
                "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
            )
            Oem.Huawei -> listOf(
                "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                "com.huawei.systemmanager" to "com.huawei.systemmanager.optimize.process.ProtectActivity",
            )
            Oem.Vivo -> listOf(
                "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
            )
            Oem.Samsung -> listOf(
                "com.samsung.android.lool" to "com.samsung.android.sm.battery.ui.BatteryActivity",
            )
            Oem.Other -> emptyList()
        }
        return components.map { (pkg, cls) ->
            Intent().setComponent(ComponentName(pkg, cls))
                .putExtra("package_name", packageName)
                .putExtra("package_label", "Simple Record")
        } + Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
    }

    /** Opens the first of [intents] the firmware has. */
    fun openFirst(context: Context, intents: List<Intent>, what: String): Boolean {
        var tried = 0
        for (intent in intents) {
            tried++
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                log.i { "oem=${current()} $what: intents tried=$tried of ${intents.size}" }
                return true
            } catch (e: ActivityNotFoundException) {
                log.w { "$what: no ${intent.component?.flattenToShortString() ?: intent.action}" }
            } catch (e: SecurityException) {
                log.w { "$what: ${intent.component?.flattenToShortString() ?: intent.action} is closed to apps" }
            }
        }
        log.w { "oem=${current()} $what: none of ${intents.size} screens opened" }
        return false
    }

    private val XIAOMI = setOf("xiaomi", "redmi", "poco")
    private val OPLUS = setOf("oneplus", "oppo", "realme")
    private val HUAWEI = setOf("huawei", "honor")
    private val VIVO = setOf("vivo", "iqoo")
}
