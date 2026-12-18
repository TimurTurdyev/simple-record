package dev.timurt.simplerecord.recording.output

import dev.timurt.simplerecord.core.logging.Logger
import java.io.File
import java.util.Properties
import java.util.UUID

data class JournalEntry(val id: String, val location: String, val name: String, val startedAtMs: Long)

/**
 * One small file per open recording in app-private storage.
 * An entry that survives a restart means the process died before the file was finalized.
 */
class SessionJournal(private val dir: File) {

    fun open(file: RecordingFile, nowMs: Long = System.currentTimeMillis()): JournalEntry {
        val entry = JournalEntry(UUID.randomUUID().toString(), file.location, file.name, nowMs)
        dir.mkdirs()
        val props = Properties().apply {
            setProperty(KEY_URI, entry.location)
            setProperty(KEY_NAME, entry.name)
            setProperty(KEY_STARTED, entry.startedAtMs.toString())
        }
        val tmp = File(dir, "${entry.id}.tmp")
        tmp.outputStream().use { out ->
            props.store(out, null)
            out.fd.sync()
        }
        if (!tmp.renameTo(fileOf(entry.id))) error("cannot write journal entry")
        log.d { "journal open ${entry.id} for ${entry.name}" }
        return entry
    }

    fun close(entry: JournalEntry) {
        if (!fileOf(entry.id).delete()) log.w { "journal entry ${entry.id} was already gone" }
        else log.d { "journal close ${entry.id}" }
    }

    fun openEntries(): List<JournalEntry> {
        val files = dir.listFiles { f -> f.name.endsWith(SUFFIX) } ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                val props = Properties().apply { f.inputStream().use { load(it) } }
                JournalEntry(
                    id = f.name.removeSuffix(SUFFIX),
                    location = props.getProperty(KEY_URI),
                    name = props.getProperty(KEY_NAME),
                    startedAtMs = props.getProperty(KEY_STARTED).toLong(),
                )
            }.onFailure { log.w(it) { "unreadable journal entry ${f.name}, removing" }; f.delete() }
                .getOrNull()
        }
    }

    /**
     * Returns the part number to use for [callKey]: at least [requested] and always after any part
     * already written for this call, also by a previous process.
     */
    fun claimPart(callKey: String, requested: Int, nowMs: Long = System.currentTimeMillis()): Int {
        val partsDir = File(dir, PARTS_DIR).apply { mkdirs() }
        partsDir.listFiles()?.filter { nowMs - it.lastModified() > PARTS_TTL_MS }?.forEach { it.delete() }
        val file = File(partsDir, callKey.filter { it.isLetterOrDigit() || it == '_' })
        val last = runCatching { file.readText().trim().toInt() }.getOrDefault(0)
        val part = maxOf(requested, last + 1)
        file.writeText(part.toString())
        if (part != requested) log.i { "call $callKey continues with part $part" }
        return part
    }

    private fun fileOf(id: String) = File(dir, "$id$SUFFIX")

    private companion object {
        val log = Logger("SessionJournal")
        const val SUFFIX = ".session"
        const val KEY_URI = "uri"
        const val KEY_NAME = "name"
        const val KEY_STARTED = "startedAt"
        const val PARTS_DIR = "parts"
        const val PARTS_TTL_MS = 24L * 60 * 60 * 1000
    }
}
