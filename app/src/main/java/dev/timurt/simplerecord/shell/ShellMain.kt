package dev.timurt.simplerecord.shell

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Bundle
import android.os.IBinder
import android.os.Looper
import android.os.Process
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.core.logging.LogLevel
import dev.timurt.simplerecord.core.logging.Logger
import java.io.File
import java.io.IOException
import kotlin.system.exitProcess

/**
 * Entry point of the shell process, started with app_process as uid 2000 through adb or wireless debugging.
 * Hands [ShellService] to the app through its provider and hands it again whenever the app restarts.
 */
object ShellMain {
    private val log = Logger("ShellMain")

    private val deliverNow = Object()

    @JvmStatic
    fun main(args: Array<String>) {
        Logger.minLevel = if (BuildConfig.DEBUG) LogLevel.DEBUG else LogLevel.INFO
        val lock = takeLock() ?: run {
            // A restarted app launches us again: wake the running instance so it re-delivers its binder.
            log.i { "shell process already running, asking it to re-deliver" }
            runCatching { LocalSocket().use { it.connect(LocalSocketAddress(ShellContract.SINGLE_INSTANCE_SOCKET)) } }
                .onFailure { log.w(it) { "cannot reach the running shell process" } }
            // Right after an update the old instance is about to exit on its own; take over if it does.
            waitForLock() ?: exitProcess(0)
        }
        val apk = System.getProperty("java.class.path").orEmpty()
        log.i { "starting pid=${Process.myPid()} uid=${Process.myUid()} apk=$apk" }

        Looper.prepareMainLooper()
        val service = ShellService(apk)
        thread("shell-kick") { acceptKicks(lock) }
        thread("shell-deliver") { deliverLoop(service, apk) }
        Looper.loop()
    }

    private fun takeLock(): LocalServerSocket? =
        try {
            LocalServerSocket(ShellContract.SINGLE_INSTANCE_SOCKET)
        } catch (e: IOException) {
            null
        }

    private fun waitForLock(): LocalServerSocket? {
        val until = System.currentTimeMillis() + TAKE_OVER_MS
        while (System.currentTimeMillis() < until) {
            Thread.sleep(TAKE_OVER_POLL_MS)
            takeLock()?.let {
                log.i { "previous shell process exited, taking over" }
                return it
            }
        }
        return null
    }

    @Volatile private var kicked = false

    private fun acceptKicks(lock: LocalServerSocket) {
        while (true) {
            runCatching { lock.accept().close() }.onFailure { return }
            log.d { "re-delivery requested" }
            synchronized(deliverNow) {
                kicked = true
                deliverNow.notifyAll()
            }
        }
    }

    /**
     * Delivers at start, on a kick, and by itself when the app comes back after dying: without Wi-Fi nothing can
     * kick us. Never starts the app, only waits for the system to.
     */
    private fun deliverLoop(service: ShellService, apk: String) {
        var appToken: IBinder? = null
        var everDelivered = false
        var failures = 0
        var waitingForApp = false
        while (true) {
            if (!File(apk).exists()) {
                log.w { "app was updated or removed, shell process exits" }
                exitProcess(0)
            }
            // isBinderAlive only changes after a death notice, which needs linkToDeath; ping really asks.
            val appAlive = appToken?.pingBinder() == true
            val firstAttempt = !everDelivered && !appAlive
            val appDied = everDelivered && !appAlive
            if (appDied && !waitingForApp) log.i { "app died, waiting for it to come back" }
            waitingForApp = appDied
            if (firstAttempt || kicked || (appDied && appRunning())) {
                kicked = false
                appToken = runCatching { deliver(service) }
                    .onFailure { log.w(it) { "binder delivery failed" } }
                    .getOrNull()
                if (appToken != null) {
                    everDelivered = true
                    failures = 0
                    log.i { "binder delivered to the app" }
                } else if (!everDelivered && ++failures >= MAX_FIRST_DELIVERY_FAILURES) {
                    log.e { "cannot reach the app, shell process exits" }
                    exitProcess(1)
                }
            }
            synchronized(deliverNow) {
                if (!kicked) deliverNow.wait(if (appAlive) POLL_MS else APP_WAIT_POLL_MS)
            }
        }
    }

    /** Whether the app's main process exists; shell may read any process's cmdline. */
    private fun appRunning(): Boolean {
        val dirs = File("/proc").listFiles { f -> f.name.all(Char::isDigit) } ?: return false
        return dirs.any { dir ->
            runCatching { File(dir, "cmdline").readBytes() }.getOrNull()
                ?.let { bytes -> String(bytes).substringBefore('\u0000') == BuildConfig.APPLICATION_ID } == true
        }
    }

    private fun thread(name: String, block: () -> Unit) =
        Thread(block, name).apply { isDaemon = true }.start()

    private fun deliver(service: ShellService): IBinder? {
        val authority = "${BuildConfig.APPLICATION_ID}${ShellContract.PROVIDER_SUFFIX}"
        val extras = Bundle().apply { putBinder(ShellContract.EXTRA_BINDER, service) }
        return ProviderCall.call(authority, ShellContract.METHOD_ATTACH, null, extras)?.getBinder(ShellContract.EXTRA_BINDER)
    }

    private const val POLL_MS = 2_000L
    private const val APP_WAIT_POLL_MS = 1_000L
    // The old instance notices a replaced APK within POLL_MS.
    private const val TAKE_OVER_MS = 3_000L
    private const val TAKE_OVER_POLL_MS = 200L
    private const val MAX_FIRST_DELIVERY_FAILURES = 5
}
