package dev.timurt.simplerecord.core.shell

import android.os.Bundle
import dev.timurt.simplerecord.shell.ShellContract

data class ShellHealth(
    val pid: Int,
    val uid: Int,
    val startedAtMs: Long,
    val privateKb: Long,
    val pssKb: Long,
    val threads: Long,
    val captures: Int,
    val captureActive: Boolean,
    val lastEndAtMs: Long,
    val lastEndReason: Int,
    val guardEnabled: Boolean,
    val guardKnownNetworks: Int,
    val guardRestores: Int,
    val guardLastRestoreAtMs: Long,
    val guardNetworkUnknown: Boolean,
    /** "scrcpy", "direct" or null when nothing captures. */
    val captureEngine: String?,
    /** ShellContract.PCM_FLAG_*_SILENCED of the running own capture. */
    val silenced: Int,
) {
    companion object {
        fun from(b: Bundle) = ShellHealth(
            pid = b.getInt(ShellContract.STATUS_PID),
            uid = b.getInt(ShellContract.STATUS_UID),
            startedAtMs = b.getLong(ShellContract.STATUS_STARTED_AT),
            privateKb = b.getLong(ShellContract.STATUS_PRIVATE_KB),
            pssKb = b.getLong(ShellContract.STATUS_PSS_KB),
            threads = b.getLong(ShellContract.STATUS_THREADS),
            captures = b.getInt(ShellContract.STATUS_CAPTURES),
            captureActive = b.getBoolean(ShellContract.STATUS_CAPTURE_ACTIVE),
            lastEndAtMs = b.getLong(ShellContract.STATUS_LAST_END_AT),
            lastEndReason = b.getInt(ShellContract.STATUS_LAST_END_REASON, -1),
            guardEnabled = b.getBoolean(ShellContract.STATUS_GUARD_ENABLED),
            guardKnownNetworks = b.getInt(ShellContract.STATUS_GUARD_KNOWN),
            guardRestores = b.getInt(ShellContract.STATUS_GUARD_RESTORES),
            guardLastRestoreAtMs = b.getLong(ShellContract.STATUS_GUARD_LAST_RESTORE_AT),
            guardNetworkUnknown = b.getBoolean(ShellContract.STATUS_GUARD_NETWORK_UNKNOWN),
            captureEngine = b.getString(ShellContract.STATUS_CAPTURE_ENGINE),
            silenced = b.getInt(ShellContract.STATUS_SILENCED),
        )
    }
}
