package dev.timurt.simplerecord.detection

import android.Manifest
import android.app.AppOpsManager
import android.content.Context
import android.os.Build
import android.os.Process
import androidx.core.content.PermissionChecker
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.ShellConnection
import dev.timurt.simplerecord.shell.ShellContract
import kotlinx.coroutines.withContext

/** Lets Telecom bind our InCallService without being the default dialer. */
class OngoingCallsAccess(
    private val context: Context,
    private val shellConnection: ShellConnection,
    private val dispatchers: AppDispatchers,
) {
    /** signature|appop permission: for third-party apps the appop decides, not the permission flag. */
    fun isGranted(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return false
        val mode = context.getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(ShellContract.OP_MANAGE_ONGOING_CALLS, Process.myUid(), context.packageName)
        return mode == AppOpsManager.MODE_ALLOWED ||
            PermissionChecker.checkSelfPermission(context, Manifest.permission.MANAGE_ONGOING_CALLS) == PermissionChecker.PERMISSION_GRANTED
    }

    /** Tries appop for the package, then for the uid, then the companion watch role. */
    suspend fun grant(): Boolean = withContext(dispatchers.io) {
        if (isGranted()) return@withContext true
        val shell = shellConnection.connect()
        val userId = Process.myUserHandle().hashCode()
        val steps = listOf(
            ShellContract.GRANT_APPOP_PACKAGE to ShellContract.OP_MANAGE_ONGOING_CALLS,
            ShellContract.GRANT_APPOP_UID to ShellContract.OP_MANAGE_ONGOING_CALLS,
            ShellContract.GRANT_ROLE to ShellContract.ROLE_COMPANION_WATCH,
        )
        for ((kind, name) in steps) {
            val ran = runCatching { shell.runGrant(kind, name, userId) }
                .onFailure { log.w(it) { "grant step $kind failed" } }
                .getOrDefault(false)
            val granted = isGranted()
            log.i { "grant step kind=$kind name=$name ran=$ran granted=$granted" }
            if (granted) return@withContext true
        }
        false
    }

    private companion object {
        val log = Logger("OngoingCalls")
    }
}
