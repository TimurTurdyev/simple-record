package dev.timurt.simplerecord.core.adb

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.os.Build
import android.provider.Settings
import dev.timurt.simplerecord.core.logging.Logger
import io.github.muntashirakon.adb.AbsAdbConnectionManager
import io.github.muntashirakon.adb.AdbPairingRequiredException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.conscrypt.Conscrypt
import java.io.File
import java.io.IOException
import java.security.PrivateKey
import java.security.Security
import java.security.cert.Certificate
import java.util.concurrent.TimeUnit

class AdbPairingNeededException : Exception("wireless debugging is not paired with Simple Record")

/**
 * Minimal ADB client for the phone's own wireless debugging: pair once, then run one shell command.
 * All calls block: use them on IO.
 */
class WirelessAdb(private val context: Context) {
    private val stateFile = File(context.filesDir, "adb/paired")
    private val identity by lazy { AdbIdentity(File(context.filesDir, "adb")) }

    private val _paired = MutableStateFlow(stateFile.exists())
    val paired: StateFlow<Boolean> = _paired.asStateFlow()

    fun isWirelessDebuggingOn(): Boolean =
        Settings.Global.getInt(context.contentResolver, ADB_WIFI_ENABLED, 0) == 1

    /** Emits the current switch state and every change; OxygenOS turns it off on reboot. */
    fun wirelessDebuggingChanges(): Flow<Boolean> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(isWirelessDebuggingOn())
            }
        }
        context.contentResolver.registerContentObserver(Settings.Global.getUriFor(ADB_WIFI_ENABLED), false, observer)
        trySend(isWirelessDebuggingOn())
        awaitClose { context.contentResolver.unregisterContentObserver(observer) }
    }.distinctUntilChanged()

    fun pair(port: Int, code: String) {
        ensureTls()
        newManager().use { manager ->
            val ok = manager.pair(LOCALHOST, port, code)
            log.i { "pairing on port $port ok=$ok" }
            if (!ok) error("pairing was rejected")
        }
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(System.currentTimeMillis().toString())
        _paired.value = true
    }

    /** Connects to wireless debugging, runs [command] in a shell and returns its output. */
    fun runShell(command: String): String {
        ensureTls()
        newManager().use { manager ->
            val connected = try {
                manager.autoConnect(context, CONNECT_TIMEOUT_MS)
            } catch (e: AdbPairingRequiredException) {
                log.w { "phone does not trust our key any more" }
                stateFile.delete()
                _paired.value = false
                throw AdbPairingNeededException()
            }
            if (!connected) error("cannot connect to wireless debugging")
            log.d { "connected to wireless debugging" }
            val output = StringBuilder()
            manager.openStream("shell:$command").use { stream ->
                val reader = stream.openInputStream().bufferedReader()
                // The library reports the end of a finished command as "Stream closed" instead of EOF.
                try {
                    reader.forEachLine { output.appendLine(it) }
                } catch (e: IOException) {
                    log.d { "shell stream ended: ${e.message}" }
                }
            }
            log.i { "shell command finished, ${output.length} chars of output" }
            return output.toString()
        }
    }

    private fun newManager(): AbsAdbConnectionManager = object : AbsAdbConnectionManager() {
        init {
            setApi(Build.VERSION.SDK_INT)
            setHostAddress(LOCALHOST)
            setTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        }

        override fun getPrivateKey(): PrivateKey = identity.privateKey
        override fun getCertificate(): Certificate = identity.certificate
        override fun getDeviceName(): String = DEVICE_NAME
    }

    private companion object {
        val log = Logger("WirelessAdb")
        const val LOCALHOST = "127.0.0.1"
        const val DEVICE_NAME = "SimpleRecord"
        const val CONNECT_TIMEOUT_MS = 10_000L
        const val ADB_WIFI_ENABLED = "adb_wifi_enabled"

        @Volatile private var tlsReady = false

        /** Pairing needs TLS 1.3 keying-material export, which the platform provider does not expose. */
        fun ensureTls() {
            if (tlsReady) return
            synchronized(this) {
                if (!tlsReady) {
                    Security.insertProviderAt(Conscrypt.newProvider(), 1)
                    tlsReady = true
                }
            }
        }
    }
}
