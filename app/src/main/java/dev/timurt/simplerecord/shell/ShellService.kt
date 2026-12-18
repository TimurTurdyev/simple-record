package dev.timurt.simplerecord.shell

import android.os.Binder
import android.os.Bundle
import java.io.File
import android.os.ParcelFileDescriptor
import android.os.Process
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.core.logging.LogLevel
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.shell.audio.DirectCapture
import dev.timurt.simplerecord.shell.scrcpy.ScrcpyServerProcess
import dev.timurt.simplerecord.shell.voip.CallNotification
import dev.timurt.simplerecord.shell.voip.VoipCallState
import dev.timurt.simplerecord.shell.voip.VoipWatcher
import java.util.concurrent.Executors
import kotlin.system.exitProcess

/** Runs as the shell user in its own process started by [ShellMain]; never touches app state. */
class ShellService(private val apkPath: String) : IShellService.Stub() {

    @Volatile
    private var callback: IShellCallback? = null

    private val scrcpy = ScrcpyServerProcess(::reportEnd)
    private val direct = DirectCapture(::reportEnd)

    private fun reportEnd(scid: String, reason: Int, detail: String) {
        runCatching { callback?.onCaptureEnded(scid, reason, detail) }
            .onFailure { log.w(it) { "app callback unreachable" } }
    }

    private val guard = WirelessGuard { ssid ->
        runCatching { callback?.onNetworkLearned(ssid) }.onFailure { log.w(it) { "app callback unreachable" } }
    }

    // Delivery may wait for the app to start; the watcher keeps its own timing.
    private val voipOut = Executors.newSingleThreadExecutor { r -> Thread(r, "shell-voip-out").apply { isDaemon = true } }
    private val voip = VoipWatcher(::deliverVoip)

    init {
        Logger.minLevel = if (BuildConfig.DEBUG) LogLevel.DEBUG else LogLevel.INFO
        log.i { "shell service up pid=${Process.myPid()} uid=${Process.myUid()}" }
        voip.start()
    }

    /** Through the provider, not the callback: that also starts the app if Android killed it. */
    private fun deliverVoip(change: VoipCallState.Change, startedAtWallMs: Long) {
        val extras = Bundle().apply {
            putInt(ShellContract.EXTRA_VOIP_STATE, if (change is VoipCallState.Change.Started) ShellContract.VOIP_STARTED else ShellContract.VOIP_ENDED)
            putString(ShellContract.EXTRA_VOIP_PACKAGE, change.pkg)
            putLong(ShellContract.EXTRA_VOIP_STARTED_AT, startedAtWallMs)
        }
        voipOut.execute {
            if (change is VoipCallState.Change.Started) peerOf(change)?.let { extras.putString(ShellContract.EXTRA_VOIP_PEER, it) } else peer = null
            runCatching { ProviderCall.call("${BuildConfig.APPLICATION_ID}${ShellContract.PROVIDER_SUFFIX}", ShellContract.METHOD_VOIP_CALL, null, extras) }
                .onFailure { log.w(it) { "voip event not delivered" } }
        }
    }

    /** Touched only on voipOut: the name of the running call, once its notification showed one. */
    private var peer: Pair<Long, String>? = null

    // The user allowed this: only the title of that messenger's call notification, never logged.
    private fun peerOf(call: VoipCallState.Change.Started): String? {
        val pkg = call.pkg ?: return null
        peer?.takeIf { it.first == call.sinceMs }?.let { return it.second }
        val name = ShellCommands.runQuiet("dumpsys", "notification", "--noredact", "--package", pkg)?.let { CallNotification.title(it, pkg) }
        log.d { "call notification name ${if (name == null) "not found yet" else "found"}" }
        if (name != null) peer = call.sinceMs to name
        return name
    }

    override fun setCallback(callback: IShellCallback?) {
        this.callback = callback
        log.d { "callback ${if (callback == null) "cleared" else "set"}" }
    }

    // One capture at a time: a second capture of a call breaks the first. Starts come on any binder thread.
    private val startLock = Any()

    override fun startCapture(serverPath: String, scid: String, bitRate: Int): ParcelFileDescriptor = synchronized(startLock) {
        direct.stop()
        scrcpy.start(serverPath, scid, bitRate)
    }

    override fun startDirectCapture(scid: String, plan: Int): ParcelFileDescriptor = synchronized(startLock) {
        scrcpy.stop()
        // AudioPolicy checks MODIFY_AUDIO_ROUTING of the caller: that is the app here, not the shell.
        val caller = Binder.clearCallingIdentity()
        try {
            direct.start(scid, plan)
        } finally {
            Binder.restoreCallingIdentity(caller)
        }
    }

    override fun stopCapture() {
        scrcpy.stop()
        direct.stop()
    }

    override fun runGrant(kind: Int, name: String, userId: Int): Boolean {
        require(name in ShellContract.allowedGrantNames) { "grant $name is not allowed" }
        val pkg = BuildConfig.APPLICATION_ID
        val uid = Binder.getCallingUid()
        val command = when (kind) {
            ShellContract.GRANT_APPOP_PACKAGE ->
                arrayOf("appops", "set", "--user", "$userId", pkg, name, "allow")
            ShellContract.GRANT_APPOP_UID ->
                arrayOf("appops", "set", "--user", "$userId", "--uid", "$uid", name, "allow")
            ShellContract.GRANT_ROLE ->
                arrayOf("cmd", "role", "add-role-holder", "--user", "$userId", name, pkg)
            else -> throw IllegalArgumentException("unknown grant kind $kind")
        }
        val result = ShellCommands.run(*command)
        log.i { "grant kind=$kind name=$name ok=${result.ok}" }
        return result.ok
    }

    private val startedAt = System.currentTimeMillis()

    override fun status(): Bundle = Bundle().apply {
        putInt(ShellContract.STATUS_PID, Process.myPid())
        putInt(ShellContract.STATUS_UID, Process.myUid())
        putLong(ShellContract.STATUS_STARTED_AT, startedAt)
        val mem = memory()
        putLong(ShellContract.STATUS_PRIVATE_KB, (mem["Private_Clean"] ?: 0) + (mem["Private_Dirty"] ?: 0))
        putLong(ShellContract.STATUS_PSS_KB, mem["Pss"] ?: -1)
        putLong(ShellContract.STATUS_THREADS, procStatus("Threads"))
        putInt(ShellContract.STATUS_CAPTURES, scrcpy.started + direct.started)
        putBoolean(ShellContract.STATUS_CAPTURE_ACTIVE, scrcpy.active || direct.active)
        val directLast = direct.lastEndAt > scrcpy.lastEndAt
        putLong(ShellContract.STATUS_LAST_END_AT, if (directLast) direct.lastEndAt else scrcpy.lastEndAt)
        putInt(ShellContract.STATUS_LAST_END_REASON, if (directLast) direct.lastEndReason else scrcpy.lastEndReason)
        when {
            scrcpy.active -> putString(ShellContract.STATUS_CAPTURE_ENGINE, "scrcpy")
            direct.active -> putString(ShellContract.STATUS_CAPTURE_ENGINE, "direct")
        }
        putInt(ShellContract.STATUS_SILENCED, direct.silenced)
        putBoolean(ShellContract.STATUS_GUARD_ENABLED, guard.enabled)
        putInt(ShellContract.STATUS_GUARD_KNOWN, guard.knownCount)
        putInt(ShellContract.STATUS_GUARD_RESTORES, guard.restores)
        putLong(ShellContract.STATUS_GUARD_LAST_RESTORE_AT, guard.lastRestoreAt)
        putBoolean(ShellContract.STATUS_GUARD_NETWORK_UNKNOWN, guard.networkUnknown)
    }

    /** RSS counts the runtime pages every app_process shares; private and PSS figures are the honest ones. */
    private fun memory(): Map<String, Long> = runCatching {
        File("/proc/self/smaps_rollup").readLines().mapNotNull { line ->
            val key = line.substringBefore(':', "")
            val value = line.substringAfter(':').trim().substringBefore(' ').toLongOrNull()
            if (key.isEmpty() || value == null) null else key to value
        }.toMap()
    }.getOrDefault(emptyMap())

    /** Numeric field from /proc/self/status, e.g. "Threads:  14" -> 14. */
    private fun procStatus(field: String): Long = runCatching {
        File("/proc/self/status").readLines().first { it.startsWith("$field:") }
            .substringAfter(':').trim().substringBefore(' ').toLong()
    }.getOrDefault(-1L)

    override fun apkPath(): String = apkPath

    override fun setWirelessGuard(enabled: Boolean, knownNetworksOnly: Boolean, knownNetworks: Array<String>) =
        guard.configure(enabled, knownNetworksOnly, knownNetworks)

    override fun destroy() {
        log.i { "destroy requested" }
        scrcpy.stop()
        direct.stop()
        exitProcess(0)
    }

    private companion object {
        val log = Logger("ShellService")
    }
}
