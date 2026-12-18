package dev.timurt.simplerecord.recording.output

import android.net.Uri
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.storage.RecordingFiles
import dev.timurt.simplerecord.detection.CallInfo

/** File lifecycle for the session. Implementations block: call on IO. */
interface RecordingOutputs {
    /** Creates and journals a file for [call], returning its writer. */
    suspend fun open(call: CallInfo, part: Int): RecordingWriter

    /** Finalizes the writer; deletes the file if it has no audio. Returns the kept file or null. */
    fun close(writer: RecordingWriter): RecordingFile?
}

class SafRecordingOutputs(
    private val files: RecordingFiles,
    private val journal: SessionJournal,
    private val folder: suspend () -> Uri?,
) : RecordingOutputs {
    private val entries = HashMap<String, JournalEntry>()

    override suspend fun open(call: CallInfo, part: Int): RecordingWriter {
        val effectivePart = journal.claimPart(RecordingNames.callKey(call), part)
        val file = files.create(folder(), RecordingNames.forCall(call, effectivePart))
        val entry = try {
            journal.open(file)
        } catch (e: Exception) {
            files.delete(file.uri)
            throw e
        }
        val writer = try {
            OggAudioWriter(file, files.openForWrite(file))
        } catch (e: Exception) {
            files.delete(file.uri)
            journal.close(entry)
            throw e
        }
        synchronized(entries) { entries[file.location] = entry }
        return writer
    }

    override fun close(writer: RecordingWriter): RecordingFile? {
        val result = writer.finish()
        val file = writer.file
        val kept = if (result.mediaPackets == 0L) {
            log.i { "no audio in ${file.name}, deleting" }
            files.delete(file.uri)
            null
        } else {
            files.publish(file.uri)
            file
        }
        synchronized(entries) { entries.remove(file.location) }?.let(journal::close)
        return kept
    }

    private companion object {
        val log = Logger("RecordingOutputs")
    }
}
