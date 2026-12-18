package dev.timurt.simplerecord.library.data

import dev.timurt.simplerecord.detection.CallDirection
import java.text.SimpleDateFormat
import java.util.Locale

/** What the file name says about a recording; see RecordingNames for the format. */
data class RecordingName(
    val startedAtMs: Long?,
    val direction: CallDirection,
    val number: String?,
    val part: Int,
    val incomplete: Boolean,
) {
    companion object {
        private val pattern = Regex(
            """^(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2})_(?:(in|out|call)_([+\d]+|unknown)|memo)(?:_part(\d+))?(_incomplete)?\.ogg$""",
        )

        fun parse(fileName: String): RecordingName? {
            val m = pattern.matchEntire(fileName) ?: return null
            val (time, dir, number, part, incomplete) = m.destructured
            val started = runCatching {
                SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.US).parse(time)?.time
            }.getOrNull()
            return RecordingName(
                startedAtMs = started,
                direction = when (dir) {
                    "in" -> CallDirection.Incoming
                    "out" -> CallDirection.Outgoing
                    "" -> CallDirection.Memo
                    else -> CallDirection.Unknown
                },
                number = number.takeIf { it.isNotEmpty() && it != "unknown" },
                part = part.toIntOrNull() ?: 1,
                incomplete = incomplete.isNotEmpty(),
            )
        }
    }
}
