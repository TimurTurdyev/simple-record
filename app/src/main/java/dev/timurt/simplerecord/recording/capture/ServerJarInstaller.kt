package dev.timurt.simplerecord.recording.capture

import dev.timurt.simplerecord.core.text.hex
import android.annotation.SuppressLint
import android.content.Context
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

/** Puts the bundled scrcpy-server where the shell user can read it. */
@SuppressLint("SetWorldReadable") // The shell process must read the jar; it re-verifies the hash before use.
class ServerJarInstaller(
    private val context: Context,
    private val dispatchers: AppDispatchers,
) {
    private val mutex = Mutex()
    private var verified: Pair<Long, Long>? = null

    suspend fun install(): File = mutex.withLock {
        withContext(dispatchers.io) {
            val dir = context.getExternalFilesDir(null) ?: context.externalCacheDir
                ?: error("no external app storage")
            val target = File(dir, "scrcpy-server-${BuildConfig.SCRCPY_VERSION}.jar")
            val stamp = target.length() to target.lastModified()
            if (target.exists() && (verified == stamp || target.sha256() == BuildConfig.SCRCPY_SERVER_SHA256)) {
                verified = stamp
                log.d { "server jar already in place: ${target.path}" }
                return@withContext target.also { it.setReadable(true, false) }
            }
            log.d { "extracting server jar" }
            context.assets.open(BuildConfig.SCRCPY_ASSET_NAME).use { input ->
                target.outputStream().use { input.copyTo(it) }
            }
            val hash = target.sha256()
            if (hash != BuildConfig.SCRCPY_SERVER_SHA256) {
                target.delete()
                log.e { "extracted server jar hash mismatch: $hash" }
                error("scrcpy-server hash mismatch after extraction")
            }
            target.setReadable(true, false)
            verified = target.length() to target.lastModified()
            log.i { "server jar installed at ${target.path} (${target.length()} bytes)" }
            target
        }
    }

    private fun File.sha256(): String {
        if (!exists()) return ""
        val digest = MessageDigest.getInstance("SHA-256")
        inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.hex()
    }

    private companion object {
        val log = Logger("ServerJar")
    }
}
