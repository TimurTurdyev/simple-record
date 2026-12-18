package dev.timurt.simplerecord.shell

/** Constants shared by the app and the shell process over [IShellService]. */
object ShellContract {
    const val END_STOPPED = 0
    const val END_STREAM_EOF = 1
    const val END_PROCESS_EXITED = 2
    const val END_ACCEPT_TIMEOUT = 3
    const val END_IO_ERROR = 4
    const val END_START_FAILED = 5
    /** The app closed its end of the pipe: it died or stopped reading. */
    const val END_APP_GONE = 6
    const val END_READ_ERROR = 7

    const val DIRECT_PLAN_VOICE_CALL = 1
    const val DIRECT_PLAN_SPLIT = 2
    const val DIRECT_PLAN_MESSENGER = 3

    /** Own capture stream: a header, then frames of interleaved little-endian PCM16; see PcmFrameWriter. */
    const val PCM_MAGIC = 0x53525043
    const val PCM_VERSION = 1
    const val PCM_HEADER_BYTES = 12
    const val PCM_FRAME_HEADER_BYTES = 16
    const val PCM_MAX_FRAME_BYTES = 48_000 * 2 * 2
    const val PCM_FLAG_LEFT_SILENCED = 1
    const val PCM_FLAG_RIGHT_SILENCED = 2
    /** Part of the block is zeros put in for a side that did not deliver in time. */
    const val PCM_FLAG_GAP = 4

    const val GRANT_APPOP_PACKAGE = 0
    const val GRANT_APPOP_UID = 1
    const val GRANT_ROLE = 2

    const val OP_MANAGE_ONGOING_CALLS = "android:manage_ongoing_calls"
    const val ROLE_COMPANION_WATCH = "android.app.role.COMPANION_DEVICE_WATCH"

    val allowedGrantNames = setOf(OP_MANAGE_ONGOING_CALLS, ROLE_COMPANION_WATCH)

    const val PROVIDER_SUFFIX = ".shell"
    const val METHOD_ATTACH = "attachShell"
    const val EXTRA_BINDER = "binder"
    /** A messenger call that Telecom does not know about began or ended; repeated every few seconds while it lasts. */
    const val METHOD_VOIP_CALL = "voipCall"
    const val EXTRA_VOIP_STATE = "state"
    const val EXTRA_VOIP_PACKAGE = "package"
    const val EXTRA_VOIP_STARTED_AT = "startedAt"
    /** The other side as the messenger's call notification names it; only with a start, and only when shown. */
    const val EXTRA_VOIP_PEER = "peer"
    const val VOIP_ENDED = 0
    const val VOIP_STARTED = 1
    const val SINGLE_INSTANCE_SOCKET = "simplerecord_shell_lock"
    const val MAIN_CLASS = "dev.timurt.simplerecord.shell.ShellMain"

    const val STATUS_PID = "pid"
    const val STATUS_UID = "uid"
    const val STATUS_STARTED_AT = "startedAt"
    const val STATUS_PRIVATE_KB = "privateKb"
    const val STATUS_PSS_KB = "pssKb"
    const val STATUS_THREADS = "threads"
    const val STATUS_CAPTURES = "captures"
    const val STATUS_CAPTURE_ACTIVE = "captureActive"
    const val STATUS_LAST_END_AT = "lastEndAt"
    const val STATUS_LAST_END_REASON = "lastEndReason"
    /** "scrcpy", "direct" or absent when nothing captures. */
    const val STATUS_CAPTURE_ENGINE = "captureEngine"
    /** PCM_FLAG_*_SILENCED of the running own capture. */
    const val STATUS_SILENCED = "silenced"
    const val STATUS_GUARD_ENABLED = "guardEnabled"
    const val STATUS_GUARD_KNOWN = "guardKnown"
    const val STATUS_GUARD_RESTORES = "guardRestores"
    const val STATUS_GUARD_LAST_RESTORE_AT = "guardLastRestoreAt"
    const val STATUS_GUARD_NETWORK_UNKNOWN = "guardNetworkUnknown"

    /** Shell command that starts the shell process detached from the caller's session. */
    fun startCommand(apkPath: String): String =
        "CLASSPATH=$apkPath setsid app_process /system/bin $MAIN_CLASS >/dev/null 2>&1 &"

    /** For an ADB session that closes right after the command: keep it open until app_process is detached. */
    fun startCommandWaiting(apkPath: String): String = startCommand(apkPath) + " sleep 2"

    /** The same command for a computer: resolves the APK path on the phone. */
    fun adbCommand(packageName: String): String =
        "adb shell '" + startCommand("\$(pm path $packageName | cut -d: -f2)") + "'"

    fun planName(plan: Int): String = when (plan) {
        DIRECT_PLAN_VOICE_CALL -> "voice-call"
        DIRECT_PLAN_SPLIT -> "split"
        DIRECT_PLAN_MESSENGER -> "messenger"
        else -> "unknown($plan)"
    }

    fun endReasonName(reason: Int): String = when (reason) {
        END_STOPPED -> "stopped"
        END_STREAM_EOF -> "stream-eof"
        END_PROCESS_EXITED -> "process-exited"
        END_ACCEPT_TIMEOUT -> "accept-timeout"
        END_IO_ERROR -> "io-error"
        END_START_FAILED -> "start-failed"
        END_APP_GONE -> "app-gone"
        END_READ_ERROR -> "read-error"
        else -> "unknown($reason)"
    }
}
