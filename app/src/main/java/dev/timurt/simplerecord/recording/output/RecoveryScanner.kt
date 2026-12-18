package dev.timurt.simplerecord.recording.output

import android.net.Uri
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.storage.RecordingFiles

/** Cleans up files left by a process that died mid-recording. Blocking: run on IO at app start. */
class RecoveryScanner(
    private val journal: SessionJournal,
    private val files: RecordingFiles,
) {
    sealed interface Decision {
        data object DropEntry : Decision
        data object DeleteFile : Decision
        data class MarkIncomplete(val newName: String) : Decision
    }

    /** Only entries opened before [beforeMs] are touched, so a session started meanwhile is safe. */
    fun scan(beforeMs: Long) {
        val entries = journal.openEntries().filter { it.startedAtMs < beforeMs }
        if (entries.isEmpty()) {
            log.d { "nothing to recover" }
            return
        }
        var deleted = 0
        var marked = 0
        for (entry in entries) {
            val uri = Uri.parse(entry.location)
            when (val decision = decide(entry, files.size(uri))) {
                Decision.DropEntry -> Unit
                Decision.DeleteFile -> if (files.delete(uri)) deleted++
                is Decision.MarkIncomplete -> {
                    val renamed = files.rename(uri, decision.newName)
                    if (renamed != null) marked++ else log.w { "kept ${entry.name} under its original name" }
                    files.publish(renamed ?: uri)
                }
            }
            journal.close(entry)
        }
        log.i { "recovery: entries=${entries.size} deleted=$deleted marked=$marked" }
    }

    companion object {
        private val log = Logger("Recovery")

        /** Below this an OGG file holds headers and at most a couple of seconds of audio. */
        const val MIN_AUDIO_BYTES = 4 * 1024L

        fun decide(entry: JournalEntry, size: Long?): Decision = when {
            size == null -> Decision.DropEntry
            size < MIN_AUDIO_BYTES -> Decision.DeleteFile
            entry.name.contains(RecordingNames.INCOMPLETE_SUFFIX) -> Decision.DropEntry
            else -> Decision.MarkIncomplete(RecordingNames.incomplete(entry.name))
        }
    }
}
