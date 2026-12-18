package dev.timurt.simplerecord.core.logging

import android.os.Process
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Keeps the last ~2 MB of logs in app-private storage: logcat on OxygenOS is overwritten within minutes.
 * Writes on its own thread so logging never waits for the disk.
 */
class FileLogSink(private val dir: File, private val next: LogSink, private val fileName: String = FILE_NAME) : LogSink {
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "file-log").apply { isDaemon = true } }
    private val time = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US)
    private val pid = Process.myPid()
    private var writer: FileWriter? = null

    val current: File get() = File(dir, fileName)
    val previous: File get() = File(dir, "$fileName.1")

    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        next.write(level, tag, message, error)
        val now = System.currentTimeMillis()
        val thread = Thread.currentThread().name
        executor.execute {
            runCatching {
                val line = buildString {
                    append(time.format(Date(now))).append(' ').append(pid).append(' ')
                    append(level.name.first()).append(' ').append(tag).append(" [").append(thread).append("] ").append(message)
                    if (error != null) append('\n').append(error.stackTraceToString())
                    append('\n')
                }
                out().apply {
                    write(line)
                    flush()
                }
                if (current.length() > MAX_BYTES) rotate()
            }
        }
    }

    /** Waits for queued lines; used before exporting. */
    fun flush() {
        runCatching { executor.submit {}.get(2, TimeUnit.SECONDS) }
    }

    private fun out(): FileWriter = writer ?: run {
        dir.mkdirs()
        FileWriter(current, true).also { writer = it }
    }

    private fun rotate() {
        writer?.close()
        writer = null
        previous.delete()
        current.renameTo(previous)
    }

    private companion object {
        const val FILE_NAME = "app.log"
        const val MAX_BYTES = 1L shl 20
    }
}
