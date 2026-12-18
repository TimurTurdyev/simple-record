package dev.timurt.simplerecord.recording.output

import android.net.Uri
import dev.timurt.simplerecord.recording.capture.AudioPacket

/** [location] is the document uri string; kept as a string so session logic stays free of Android types. */
data class RecordingFile(val location: String, val name: String) {
    val uri: Uri get() = Uri.parse(location)
}

data class FinishResult(val mediaPackets: Long, val durationUs: Long)

class RecordingWriteException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Writes one output file. Not thread-safe: the session calls it from a single coroutine. */
interface RecordingWriter {
    val file: RecordingFile
    val mediaPackets: Long

    /** @throws RecordingWriteException when the file can no longer be written. */
    fun write(packet: AudioPacket)

    /** Finalizes and closes the file. Safe to call once, even after a write error. */
    fun finish(): FinishResult
}
