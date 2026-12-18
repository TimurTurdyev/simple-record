package dev.timurt.simplerecord.shell.scrcpy

import dev.timurt.simplerecord.core.text.hex
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.media.MediaFormat
import android.os.ParcelFileDescriptor
import dev.timurt.simplerecord.BuildConfig
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.shell.ShellContract
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Runs scrcpy-server inside the shell process and relays its audio socket into a pipe.
 * Every capture ends exactly once through [onEnded], whatever the cause.
 */
internal class ScrcpyServerProcess(
    private val onEnded: (scid: String, reason: Int, detail: String) -> Unit,
) {
    private val lock = Any()
    private var current: Capture? = null

    @Volatile var started = 0
        private set
    @Volatile var lastEndAt = 0L
        private set
    @Volatile var lastEndReason = -1
        private set
    val active: Boolean get() = synchronized(lock) { current != null }

    fun start(serverPath: String, scid: String, bitRate: Int): ParcelFileDescriptor {
        require(SCID_PATTERN.matches(scid)) { "bad scid" }
        require(bitRate in 6_000..510_000) { "bad bit rate $bitRate" }
        synchronized(lock) {
            current?.end(ShellContract.END_STOPPED, "replaced by $scid")
            val jar = installVerifiedJar(File(serverPath))
            val capture = Capture(scid, jar, bitRate)
            current = capture
            started++
            return capture.start()
        }
    }

    fun stop() {
        val capture = synchronized(lock) { current.also { current = null } }
        capture?.end(ShellContract.END_STOPPED, "stop requested")
    }

    private fun installVerifiedJar(source: File): File {
        val target = File(EXEC_DIR, "simplerecord-scrcpy-server-${BuildConfig.SCRCPY_VERSION}.jar")
        val digest = MessageDigest.getInstance("SHA-256")
        val tmp = File(EXEC_DIR, "${target.name}.tmp")
        source.inputStream().use { input ->
            tmp.outputStream().use { output ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        val actual = digest.hex()
        if (!actual.equals(BuildConfig.SCRCPY_SERVER_SHA256, ignoreCase = true)) {
            tmp.delete()
            log.e { "server jar hash mismatch: $actual" }
            throw IllegalStateException("scrcpy-server hash mismatch")
        }
        if (!tmp.renameTo(target)) throw IllegalStateException("cannot install ${target.path}")
        log.d { "jar verified and installed at ${target.path} (${target.length()} bytes)" }
        return target
    }

    private inner class Capture(val scid: String, val jar: File, val bitRate: Int) {
        private val ended = AtomicBoolean(false)
        private val connected = AtomicBoolean(false)
        private val socketName = "scrcpy_$scid"
        private lateinit var serverSocket: LocalServerSocket
        private var clientSocket: LocalSocket? = null
        private var process: Process? = null
        private lateinit var writeEnd: ParcelFileDescriptor
        @Volatile private var bytesRelayed = 0L

        fun start(): ParcelFileDescriptor {
            serverSocket = LocalServerSocket(socketName)
            val (readEnd, write) = ParcelFileDescriptor.createPipe()
            writeEnd = write
            try {
                process = ProcessBuilder(buildCommand()).apply {
                    environment()["CLASSPATH"] = jar.path
                    redirectErrorStream(true)
                }.start()
            } catch (e: IOException) {
                readEnd.close()
                end(ShellContract.END_START_FAILED, e.message ?: "spawn failed")
                throw IllegalStateException("cannot start scrcpy-server: ${e.message}")
            }
            log.i { "scrcpy-server started scid=$scid version=${BuildConfig.SCRCPY_VERSION} source=voice-call bitRate=$bitRate" }
            thread("scrcpy-out-$scid") { pumpProcessOutput() }
            thread("scrcpy-relay-$scid") { relay() }
            thread("scrcpy-accept-watchdog-$scid") { acceptWatchdog() }
            return readEnd
        }

        private fun buildCommand() = listOf(
            "app_process", "/", "com.genymobile.scrcpy.Server", BuildConfig.SCRCPY_VERSION,
            "scid=$scid",
            "log_level=info",
            "video=false",
            "audio=true",
            "control=false",
            "cleanup=false",
            "tunnel_forward=false",
            "send_dummy_byte=false",
            "send_device_meta=false",
            "send_stream_meta=true",
            "send_frame_meta=true",
            "audio_source=voice-call",
            "audio_codec=$AUDIO_CODEC_NAME",
            "audio_bit_rate=$bitRate",
        )

        private fun pumpProcessOutput() {
            val proc = process ?: return
            try {
                proc.inputStream.bufferedReader().forEachLine { line -> log.d { "server: $line" } }
            } catch (_: IOException) {
                // Stream closes when the process is destroyed.
            }
            val code = runCatching { proc.waitFor() }.getOrDefault(-1)
            end(ShellContract.END_PROCESS_EXITED, "exit code $code")
        }

        private fun acceptWatchdog() {
            Thread.sleep(ACCEPT_TIMEOUT_MS)
            if (connected.get() || ended.get()) return
            log.e { "scrcpy-server did not connect within ${ACCEPT_TIMEOUT_MS}ms" }
            end(ShellContract.END_ACCEPT_TIMEOUT, "no connection in ${ACCEPT_TIMEOUT_MS}ms")
        }

        private fun relay() {
            val socket = try {
                serverSocket.accept()
            } catch (e: IOException) {
                end(ShellContract.END_IO_ERROR, "accept: ${e.message}")
                return
            }
            if (ended.get()) {
                socket.close()
                return
            }
            connected.set(true)
            clientSocket = socket
            log.i { "scrcpy-server connected scid=$scid" }
            try {
                ParcelFileDescriptor.AutoCloseOutputStream(writeEnd).use { output ->
                    val input = socket.inputStream
                    val buffer = ByteArray(RELAY_BUFFER)
                    while (true) {
                        val read = input.read(buffer)
                        if (read < 0) break
                        output.write(buffer, 0, read)
                        bytesRelayed += read
                    }
                }
                end(ShellContract.END_STREAM_EOF, "socket closed by server")
            } catch (e: IOException) {
                end(ShellContract.END_IO_ERROR, e.message ?: "relay failed")
            }
        }

        fun end(reason: Int, detail: String) {
            if (!ended.compareAndSet(false, true)) return
            synchronized(lock) { if (current === this) current = null }
            lastEndAt = System.currentTimeMillis()
            lastEndReason = reason
            log.i { "capture ended scid=$scid reason=${ShellContract.endReasonName(reason)} ($detail) bytes=$bytesRelayed" }
            unblockAccept()
            runCatching { clientSocket?.close() }
            runCatching { serverSocket.close() }
            runCatching { writeEnd.close() }
            process?.let { proc ->
                proc.destroy()
                thread("scrcpy-reaper-$scid") {
                    if (!proc.waitFor(1, TimeUnit.SECONDS)) {
                        log.w { "scrcpy-server ignored SIGTERM, killing scid=$scid" }
                        proc.destroyForcibly()
                    }
                }
            }
            runCatching { onEnded(scid, reason, detail) }
                .onFailure { log.w(it) { "end callback failed" } }
        }

        /** accept() is not reliably interrupted by close(), so connect to ourselves to release it. */
        private fun unblockAccept() {
            if (connected.get()) return
            runCatching {
                LocalSocket().use { it.connect(LocalSocketAddress(socketName)) }
            }
        }
    }

    private fun thread(name: String, block: () -> Unit) {
        Thread(block, name).apply { isDaemon = true }.start()
    }

    private companion object {
        val log = Logger("ScrcpyServer")
        val SCID_PATTERN = Regex("[0-9a-f]{8}")
        const val EXEC_DIR = "/data/local/tmp"
        const val ACCEPT_TIMEOUT_MS = 10_000L
        const val RELAY_BUFFER = 32 * 1024
        val AUDIO_CODEC_NAME = MediaFormat.MIMETYPE_AUDIO_OPUS.substringAfter('/')
    }
}
