package dev.timurt.simplerecord.library.imports

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CallLog
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.CallDirection

/** Calls from the system call log; empty without READ_CALL_LOG. Blocking: call off the main thread. */
class CallLogSource(private val context: Context) {
    fun calls(fromMs: Long, toMs: Long): List<LogCall> {
        if (context.checkSelfPermission(Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) return emptyList()
        val result = ArrayList<LogCall>()
        runCatching {
            context.contentResolver.query(
                CallLog.Calls.CONTENT_URI,
                arrayOf(CallLog.Calls.NUMBER, CallLog.Calls.DATE, CallLog.Calls.DURATION, CallLog.Calls.TYPE),
                "${CallLog.Calls.DATE} BETWEEN ? AND ?",
                arrayOf(fromMs.toString(), toMs.toString()),
                "${CallLog.Calls.DATE} ASC",
            )?.use { c ->
                while (c.moveToNext()) {
                    val direction = when (c.getInt(3)) {
                        CallLog.Calls.INCOMING_TYPE, CallLog.Calls.ANSWERED_EXTERNALLY_TYPE -> CallDirection.Incoming
                        CallLog.Calls.OUTGOING_TYPE -> CallDirection.Outgoing
                        // Missed, rejected and blocked calls were never talked, so nothing was recorded.
                        else -> continue
                    }
                    result += LogCall(c.getLong(1), c.getLong(2) * 1000, c.getString(0)?.takeIf { it.isNotBlank() }, direction)
                }
            }
        }.onFailure { log.w(it) { "call log not readable" } }
        return result
    }

    private companion object {
        val log = Logger("Import")
    }
}
