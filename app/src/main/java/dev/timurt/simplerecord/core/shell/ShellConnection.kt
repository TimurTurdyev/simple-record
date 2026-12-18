package dev.timurt.simplerecord.core.shell

import android.content.Context
import android.os.Binder
import android.os.IBinder
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.core.adb.WirelessAdb
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.settings.data.Settings
import dev.timurt.simplerecord.settings.data.SettingsRepository
import kotlinx.coroutines.flow.combine
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.shell.IShellCallback
import dev.timurt.simplerecord.shell.IShellService
import dev.timurt.simplerecord.shell.ShellContract
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class ShellStatus { Stopped, Starting, Running }

data class CaptureEnd(val scid: String, val reason: Int, val detail: String)

/** A messenger call the shell process noticed by the audio mode; [pkg] is null when Android hides it. */
/** [peer] is the other side as the messenger's call notification names it, when the shell could read it. */
data class VoipCall(val started: Boolean, val pkg: String?, val startedAtMs: Long, val peer: String? = null)

class ShellUnavailableException(message: String) : Exception(message)

/** Connection to our own shell process (see ShellMain), started through the phone's wireless debugging or adb. */
class ShellConnection(
    private val context: Context,
    private val adb: WirelessAdb,
    private val settings: SettingsRepository,
    private val dispatchers: AppDispatchers,
    private val scope: CoroutineScope,
) {
    private val _status = MutableStateFlow(ShellStatus.Stopped)
    val status: StateFlow<ShellStatus> = _status.asStateFlow()

    private val _captureEnds = MutableSharedFlow<CaptureEnd>(extraBufferCapacity = 8, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val captureEnds: SharedFlow<CaptureEnd> = _captureEnds.asSharedFlow()

    // A channel, not a SharedFlow: the event that starts the app arrives before anyone collects.
    private val _voipCalls = Channel<VoipCall>(capacity = 16, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    /** For one collector. */
    val voipCalls: Flow<VoipCall> = _voipCalls.receiveAsFlow()

    /** Called by [ShellBinderProvider] on a binder thread. */
    fun onVoipCall(call: VoipCall) {
        _voipCalls.trySend(call)
    }

    val adbCommand: String = ShellContract.adbCommand(BuildConfig.APPLICATION_ID)

    @Volatile private var service: IShellService? = null
    private val launchMutex = Mutex()

    /** Lets the shell process notice when this app process dies. */
    private val appToken = Binder()

    private val callback = object : IShellCallback.Stub() {
        override fun onCaptureEnded(scid: String, reason: Int, detail: String) {
            log.i { "capture ended scid=$scid reason=${ShellContract.endReasonName(reason)} ($detail)" }
            _captureEnds.tryEmit(CaptureEnd(scid, reason, detail))
        }

        override fun onNetworkLearned(ssid: String) {
            scope.launch { settings.addKnownNetwork(ssid) }
        }
    }

    init {
        // Keeps the shell process's wireless guard in sync with the settings.
        scope.launch {
            combine(settings.settings, status) { s, st -> s to st }
                .collect { (s, st) -> if (st == ShellStatus.Running) pushGuard(s) }
        }
    }

    private fun pushGuard(s: Settings) {
        val shell = current() ?: return
        runCatching { shell.setWirelessGuard(s.keepWirelessDebugging, s.knownNetworksOnly, s.knownNetworks.toTypedArray()) }
            .onFailure { log.w(it) { "cannot configure wireless guard" } }
    }

    /** Called by [ShellBinderProvider] on a binder thread. */
    fun attach(binder: IBinder): IBinder {
        val shell = IShellService.Stub.asInterface(binder)
        val ownApk = context.applicationInfo.sourceDir
        val shellApk = runCatching { shell.apkPath() }.getOrNull()
        if (shellApk != ownApk) {
            log.w { "shell process runs another APK ($shellApk), asking it to exit" }
            runCatching { shell.destroy() }
            return appToken
        }
        shell.setCallback(callback)
        binder.linkToDeath({
            log.w { "shell process died" }
            if (service === shell) service = null
            _status.value = ShellStatus.Stopped
            scope.launch {
                delay(RESTART_DELAY_MS)
                ensureRunning("process died")
            }
        }, 0)
        service = shell
        _status.value = ShellStatus.Running
        log.i { "shell process attached" }
        return appToken
    }

    fun current(): IShellService? = service?.takeIf { it.asBinder().isBinderAlive }

    fun canLaunch(): Boolean = adb.paired.value && adb.isWirelessDebuggingOn()

    /** Starts the shell process in the background if some launcher is available; never throws. */
    suspend fun ensureRunning(reason: String) {
        if (current() != null || !canLaunch()) return
        log.i { "ensuring shell process ($reason)" }
        runCatching { connect() }.onFailure { log.w(it) { "shell process not started ($reason)" } }
    }

    /** Health snapshot from the shell process, or null when it is not running. */
    suspend fun health(): ShellHealth? = withContext(dispatchers.io) {
        val shell = current() ?: return@withContext null
        runCatching { ShellHealth.from(shell.status()) }.onFailure { log.w(it) { "status call failed" } }.getOrNull()
    }

    /** Stops the shell process and starts a fresh one. */
    suspend fun restart() {
        // Without a launcher a stopped process cannot come back, and every call after that would go unrecorded.
        if (!canLaunch()) throw ShellUnavailableException("cannot launch a new shell process")
        log.i { "restart requested" }
        current()?.let { shell ->
            // destroy() exits the process, so the call itself fails with DeadObjectException.
            withContext(dispatchers.io) { runCatching { shell.destroy() } }
            withTimeoutOrNull(ATTACH_TIMEOUT_MS) { status.first { it == ShellStatus.Stopped } }
            service = null
        }
        connect()
    }

    /** Returns the running shell service, starting it through wireless debugging when possible. */
    suspend fun connect(): IShellService {
        current()?.let { return it }
        return launchMutex.withLock {
            current()?.let { return@withLock it }
            if (!canLaunch()) {
                // Without wireless debugging a live shell process still finds the restarted app by itself.
                log.i { "cannot launch, waiting for the shell process to attach" }
                withTimeoutOrNull(SELF_ATTACH_MS) { status.first { it == ShellStatus.Running } }
                current()?.let { return@withLock it }
            }
            start()
            val attached = withTimeoutOrNull(ATTACH_TIMEOUT_MS) { status.first { it == ShellStatus.Running } }
            current().takeIf { attached != null }
                ?: throw ShellUnavailableException("shell process did not attach").also {
                    _status.value = ShellStatus.Stopped
                    log.e { "shell process did not attach within ${ATTACH_TIMEOUT_MS}ms" }
                }
        }
    }

    private suspend fun start() {
        if (!adb.paired.value) throw ShellUnavailableException("wireless debugging is not paired")
        if (!adb.isWirelessDebuggingOn()) throw ShellUnavailableException("wireless debugging is off")
        _status.value = ShellStatus.Starting
        log.i { "starting shell process through wireless debugging" }
        try {
            withContext(dispatchers.io) {
                adb.runShell(ShellContract.startCommandWaiting(context.applicationInfo.sourceDir))
            }
        } catch (e: Exception) {
            _status.value = ShellStatus.Stopped
            throw ShellUnavailableException("launch failed: ${e.message}")
        }
    }

    private companion object {
        val log = Logger("ShellConnection")
        const val ATTACH_TIMEOUT_MS = 15_000L
        const val SELF_ATTACH_MS = 4_000L
        const val RESTART_DELAY_MS = 2_000L
    }
}
