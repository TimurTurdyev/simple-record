package dev.timurt.simplerecord.library.data

import dev.timurt.simplerecord.transcription.Transcriptions

/** Joins the files of one call (`_partN`, `_incomplete`) and maps a position on the joined timeline. */
object CallParts {

    /** Groups items of the same call (same start time and number), parts in recording order, calls newest first. */
    fun <T> group(items: List<T>, startMs: (T) -> Long, number: (T) -> String?, part: (T) -> Int): List<List<T>> =
        items.groupBy { startMs(it) to number(it) }
            .values
            .map { parts -> parts.sortedBy(part) }
            .sortedByDescending { startMs(it.first()) }

    data class Position(val index: Int, val offsetMs: Long)

    /** Finds which part holds [positionMs] of the joined call; unknown durations count as zero. */
    fun locate(durationsMs: List<Long?>, positionMs: Long): Position {
        var left = positionMs.coerceAtLeast(0)
        durationsMs.forEachIndexed { i, d ->
            val len = d ?: 0
            if (left < len || i == durationsMs.lastIndex) return Position(i, left)
            left -= len
        }
        return Position(0, 0)
    }

    /** Position on the joined timeline for [offsetMs] inside part [index]. */
    fun joined(durationsMs: List<Long?>, index: Int, offsetMs: Long): Long =
        durationsMs.take(index).sumOf { it ?: 0 } + offsetMs
}

/** One call in the list: its recorded files in order. */
data class CallEntry(val parts: List<Recording>) {
    val first: Recording get() = parts.first()
    val key: String get() = first.uri.toString()
    val info: RecordingName? get() = first.info
    val startMs: Long get() = first.sortTimeMs
    val durationMs: Long? get() = if (parts.all { it.durationMs != null }) parts.sumOf { it.durationMs ?: 0 } else null
    val interrupted: Boolean get() = parts.any { it.info?.incomplete == true }

    /** Transcripts and labels are keyed by file name: it survives MediaStore ids and folder changes, unlike URIs. */
    val transcriptKey: String get() = first.fileName

    fun audio(): Transcriptions.CallAudio = Transcriptions.CallAudio(transcriptKey, parts.map { it.uri.toString() }, (durationMs ?: 0) / 1000.0, info?.number)

    companion object {
        fun from(recordings: List<Recording>): List<CallEntry> =
            CallParts.group(recordings, { it.sortTimeMs }, { it.info?.number }, { it.info?.part ?: 1 }).map(::CallEntry)
    }
}
