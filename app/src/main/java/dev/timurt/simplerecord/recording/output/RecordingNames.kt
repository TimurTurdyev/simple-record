package dev.timurt.simplerecord.recording.output

import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object RecordingNames {
    const val EXTENSION = ".ogg"
    const val INCOMPLETE_SUFFIX = "_incomplete"

    fun forCall(call: CallInfo, part: Int): String {
        val time = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).format(Date(call.startedAtMs))
        val partSuffix = if (part > 1) "_part$part" else ""
        if (call.direction == CallDirection.Memo) return "${time}_memo$partSuffix$EXTENSION"
        val direction = when (call.direction) {
            CallDirection.Incoming -> "in"
            CallDirection.Outgoing -> "out"
            else -> "call"
        }
        val number = call.number?.filter { it.isDigit() || it == '+' }?.takeIf { it.isNotEmpty() } ?: "unknown"
        return "${time}_${direction}_$number$partSuffix$EXTENSION"
    }

    fun callKey(call: CallInfo): String =
        "${call.startedAtMs}_${call.number?.filter { it.isDigit() } ?: "unknown"}"

    fun incomplete(name: String): String =
        if (name.endsWith(EXTENSION)) name.removeSuffix(EXTENSION) + INCOMPLETE_SUFFIX + EXTENSION
        else name + INCOMPLETE_SUFFIX
}
