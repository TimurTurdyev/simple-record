package dev.timurt.simplerecord.onboarding

import android.content.Intent
import android.net.Uri
import android.provider.Settings as AndroidSettings
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager

data class SetupState(
    val notifications: Boolean = false,
    val phonePermissions: Boolean = false,
    val ongoingCalls: Boolean = false,
    val batteryUnrestricted: Boolean = false,
    /** Null means the default MediaStore folder. */
    val customFolderName: String? = null,
    val contacts: Boolean = false,
)

object SetupChecks {
    /** Asks whether to trust each new network before wireless debugging works there. */
    const val ANDROID_17 = 37

    /** Developer options scrolled to wireless debugging, where pairing and the switch live. */
    fun wirelessDebuggingIntent(): Intent =
        Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS).putExtra(":settings:fragment_args_key", "toggle_adb_wireless")

    /** Some firmwares hide developer options until they are turned on: then the general settings. */
    fun openWirelessDebugging(context: Context): Boolean = OemGuide.openFirst(
        context,
        listOf(wirelessDebuggingIntent(), Intent(AndroidSettings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS), Intent(AndroidSettings.ACTION_SETTINGS)),
        "wireless debugging",
    )

    fun batteryIntent(packageName: String): Intent =
        Intent(AndroidSettings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName"))

    val phonePermissions = arrayOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG)

    fun notificationsGranted(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun phonePermissionsGranted(context: Context): Boolean =
        phonePermissions.all { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }

    fun batteryUnrestricted(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)
}
