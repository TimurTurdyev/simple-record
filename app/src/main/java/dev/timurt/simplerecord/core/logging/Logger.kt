package dev.timurt.simplerecord.core.logging

import android.util.Log

enum class LogLevel(val priority: Int) {
    VERBOSE(Log.VERBOSE),
    DEBUG(Log.DEBUG),
    INFO(Log.INFO),
    WARN(Log.WARN),
    ERROR(Log.ERROR),
}

fun interface LogSink {
    fun write(level: LogLevel, tag: String, message: String, error: Throwable?)
}

object LogcatSink : LogSink {
    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        val text = if (error == null) message else "$message\n${Log.getStackTraceString(error)}"
        Log.println(level.priority, tag, text)
    }
}

/**
 * Tagged logger. Messages are lambdas so filtered levels cost nothing.
 * Phone numbers must go through [maskNumber] before they reach a message.
 */
class Logger(name: String) {
    private val tag = TAG_PREFIX + name

    fun v(message: () -> String) = log(LogLevel.VERBOSE, null, message)
    fun d(message: () -> String) = log(LogLevel.DEBUG, null, message)
    fun i(message: () -> String) = log(LogLevel.INFO, null, message)
    fun w(error: Throwable? = null, message: () -> String) = log(LogLevel.WARN, error, message)
    fun e(error: Throwable? = null, message: () -> String) = log(LogLevel.ERROR, error, message)

    private inline fun log(level: LogLevel, error: Throwable?, message: () -> String) {
        if (level < minLevel) return
        sink.write(level, tag, message(), error)
    }

    companion object {
        const val TAG_PREFIX = "SR:"

        @Volatile
        var minLevel: LogLevel = LogLevel.DEBUG

        @Volatile
        var sink: LogSink = LogcatSink
    }
}

fun maskNumber(number: String?): String {
    if (number.isNullOrBlank()) return "unknown"
    val digits = number.count { it.isDigit() }
    if (digits <= 2) return "*".repeat(digits)
    var toHide = digits - 2
    return buildString(number.length) {
        for (ch in number) {
            if (ch.isDigit() && toHide > 0) {
                append('*')
                toHide--
            } else {
                append(ch)
            }
        }
    }
}
