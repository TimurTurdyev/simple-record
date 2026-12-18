package dev.timurt.simplerecord.library.imports

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.logging.maskNumber
import dev.timurt.simplerecord.core.storage.RecordingFiles
import dev.timurt.simplerecord.core.storage.StorageException
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.library.data.Recording
import dev.timurt.simplerecord.library.data.RecordingName
import dev.timurt.simplerecord.library.data.RecordingsRepository
import dev.timurt.simplerecord.library.imports.ImportRegistry.Outcome
import dev.timurt.simplerecord.recording.capture.CaptureConfig
import dev.timurt.simplerecord.recording.capture.OpusPcmEncoder
import dev.timurt.simplerecord.recording.output.OggAudioWriter
import dev.timurt.simplerecord.recording.output.RecordingNames
import dev.timurt.simplerecord.transcription.audio.CallAudioReader
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Brings recordings other apps made - the dialer's calls, the voice recorder's notes - into the library,
 * encoded and named like ours. Originals are only read. A file is either complete or absent: it is written
 * hidden and shown only at the end.
 */
class RecordingImporter(
    private val context: Context,
    private val files: RecordingFiles,
    private val recordings: RecordingsRepository,
    private val callLog: CallLogSource,
    private val registry: ImportRegistry,
    /** Where our recordings live; null is the default MediaStore folder. */
    private val target: suspend () -> Uri?,
    private val dispatchers: AppDispatchers,
) {
    private val mutex = Mutex()

    suspend fun lastRun(): ImportRegistry.Summary? = withContext(dispatchers.io) {
        registry.load()
        registry.last
    }

    /** A file in the dialer's folder, read with one query per folder: one by one costs five binder calls a file. */
    private class ForeignFile(val uri: Uri, val name: String, val size: Long, val modifiedMs: Long) {
        val key: String get() = "$uri|$size|$modifiedMs"
    }

    /** [skip] drops calls the settings do not keep, the same way as our own recordings; notes are never dropped. */
    suspend fun run(
        sources: List<ImportSource>,
        deleteOriginals: Boolean = false,
        skip: suspend (call: CallInfo, durationMs: Long) -> Boolean = { _, _ -> false },
    ): ImportRegistry.Summary =
        mutex.withLock {
            withContext(dispatchers.io) { runLocked(sources, deleteOriginals, skip) }
        }

    /** What the originals take, so the setting that deletes them can show a number. */
    suspend fun sourcesSize(sources: List<ImportSource>): Long = withContext(dispatchers.io) {
        sourceFiles(sources).sumOf { (_, file) -> file.size }
    }

    /** A folder that is itself a source is walked by that source alone, so a nested pair brings in no file twice. */
    private fun sourceFiles(sources: List<ImportSource>): List<Pair<ImportKind, ForeignFile>> {
        val unique = sources.distinctBy { treeId(it.folder) ?: it.folder.toString() }
        return unique.flatMap { s ->
            val own = treeId(s.folder)
            val others = unique.filter { it.folder.authority == s.folder.authority }.mapNotNull { treeId(it.folder) }.filterTo(HashSet()) { it != own }
            audioFiles(s.folder, others).map { s.kind to it }
        }
    }

    private fun treeId(tree: Uri): String? = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull()

    private suspend fun runLocked(sources: List<ImportSource>, deleteOriginals: Boolean, skip: suspend (CallInfo, Long) -> Boolean): ImportRegistry.Summary {
        registry.load()
        val folder = target()?.takeIf { files.isFolderUsable(it) }
        folder?.let { f ->
            val removed = files.deleteByPrefix(f, TEMP_PREFIX)
            if (removed > 0) log.i { "removed $removed unfinished imports" }
        }
        val own = recordings.list()
        val ownNames = own.mapTo(HashSet()) { it.fileName }
        val now = System.currentTimeMillis()
        var found = 0
        var imported = 0
        var skipped = 0
        var failed = 0
        try {
            for ((kind, doc) in sourceFiles(sources)) {
                currentCoroutineContext().ensureActive()
                if (registry.settled(doc.key)) continue
                // The dialer may still be writing it.
                if (now - doc.modifiedMs < SETTLE_MS) continue
                found++
                registry.attempt(doc.key)
                val outcome = try {
                    importOne(doc, kind, folder, own, ownNames, skip)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.w(e) { "import failed for ${tag(doc.name)}" }
                    Outcome.Failed
                }
                registry.record(doc.key, outcome)
                when (outcome) {
                    Outcome.Imported -> {
                        imported++
                        registry.save()
                        if (deleteOriginals) deleteOriginal(doc)
                    }
                    Outcome.Skipped -> skipped++
                    Outcome.Failed -> failed++
                }
            }
        } finally {
            // Also when the system stops the job: a deleted import must not come back on the next run.
            registry.save()
        }
        val summary = ImportRegistry.Summary(now, found, imported, skipped, failed)
        registry.save(summary)
        log.i { "import run: found=$found imported=$imported skipped=$skipped failed=$failed" }
        return summary
    }

    private suspend fun importOne(
        doc: ForeignFile,
        kind: ImportKind,
        folder: Uri?,
        own: List<Recording>,
        ownNames: MutableSet<String>,
        skip: suspend (CallInfo, Long) -> Boolean,
    ): Outcome {
        val name = doc.name
        // The source folder may hold ours too, memos among them.
        if (RecordingName.parse(name) != null) return Outcome.Skipped.also { log.d { "skipped: our own file" } }
        val durationMs = CallAudioReader(context).durationUs(doc.uri)?.div(1000) ?: throw StorageException("no duration")
        val foreign = ForeignName.parse(name)
        log.d { "parsed ${tag(name)}: start=${foreign.startedAtMs} number=${maskNumber(foreign.number)} direction=${foreign.direction}" }
        val start = foreign.startedAtMs ?: (doc.modifiedMs - durationMs)
        // A recorder's folder holds notes. The call log would pin the number of a nearby call on a note of about its length.
        if (kind == ImportKind.Memos) return importAs(CallInfo(null, CallDirection.Memo, start), doc, folder, ownNames)
        val calls = callLog.calls(start - LOG_WINDOW_MS, start + durationMs + LOG_WINDOW_MS)
        // Ours of the same call: started about as theirs, or overlapping it (a dialer recording started by hand).
        val ownCall = { at: Long, length: Long, number: String? ->
            own.any { r ->
                val info = r.info ?: return@any false
                val ownStart = info.startedAtMs ?: return@any false
                val ownEnd = ownStart + (r.durationMs ?: 0)
                info.direction != CallDirection.Memo && CallLogMatch.sameNumber(info.number, number) &&
                    (abs(ownStart - at) <= OWN_TOLERANCE_MS || (at < ownEnd && ownStart < at + length))
            }
        }
        val match = CallLogMatch.match(start, doc.modifiedMs, durationMs, foreign.number, calls) { ownCall(it.startedAtMs, it.durationMs, it.number) }
        val logged = when (match) {
            is CallLogMatch.Result.OwnRecording -> return Outcome.Skipped.also { log.i { "skipped: this call was recorded by us" } }
            is CallLogMatch.Result.Found -> match.call
            CallLogMatch.Result.Ambiguous, CallLogMatch.Result.None -> null
        }
        if (logged == null && ownCall(start, durationMs, foreign.number)) return Outcome.Skipped.also { log.i { "skipped: a call of ours at that time" } }
        val call = CallInfo(
            number = logged?.number ?: foreign.number,
            direction = logged?.direction ?: foreign.direction ?: CallDirection.Unknown,
            startedAtMs = logged?.startedAtMs ?: start,
        )
        if (skip(call, logged?.durationMs ?: durationMs)) return Outcome.Skipped.also { log.i { "skipped: a short call the settings drop" } }
        log.d { "matched in the call log: ${logged != null}" }
        return importAs(call, doc, folder, ownNames)
    }

    private suspend fun importAs(call: CallInfo, doc: ForeignFile, folder: Uri?, ownNames: MutableSet<String>): Outcome {
        val finalName = RecordingNames.forCall(call, 1)
        if (finalName in ownNames) return Outcome.Skipped.also { log.i { "skipped: ${maskNumber(finalName)} exists" } }
        // The attempt is on disk before the transcoding: a file that crashes the codec is not retried forever.
        registry.save()
        write(doc.uri, folder, finalName)
        ownNames += finalName
        log.i { "imported as ${maskNumber(finalName)}" }
        return Outcome.Imported
    }

    private suspend fun write(source: Uri, folder: Uri?, finalName: String) {
        val file = if (folder != null) {
            files.createHidden(folder, "$TEMP_PREFIX${Integer.toHexString(finalName.hashCode())}.part")
        } else {
            files.create(null, finalName)
        }
        var done = false
        try {
            val writer = OggAudioWriter(file, files.openForWrite(file))
            try {
                encode(source, writer)
            } finally {
                writer.finish()
            }
            if (writer.mediaPackets == 0L) throw StorageException("no audio decoded")
            if (folder != null) {
                files.rename(file.uri, finalName) ?: throw StorageException("cannot rename to the final name")
            } else {
                files.publish(file.uri)
            }
            done = true
        } finally {
            if (!done) files.delete(file.uri)
        }
    }

    /** Stereo recordings of other dialers are mixed down: their channel layout is anyone's guess. */
    private suspend fun encode(source: Uri, writer: OggAudioWriter) {
        val context = currentCoroutineContext()
        OpusPcmEncoder(RATE, 1, CaptureConfig().bitRate).use { encoder ->
            var pcm = ShortArray(0)
            var samples = 0L
            CallAudioReader(this.context, RATE).read(source, channel = CallAudioReader.Channel.Mix) { chunk ->
                if (!context.isActive) return@read false
                if (pcm.size < chunk.size) pcm = ShortArray(chunk.size)
                for (i in chunk.indices) pcm[i] = (chunk[i] * 32767f).coerceIn(-32768f, 32767f).toInt().toShort()
                encoder.encode(pcm, chunk.size, samples * 1_000_000 / RATE, writer::write)
                samples += chunk.size
                true
            }
            context.ensureActive()
            encoder.finish(samples * 1_000_000 / RATE, writer::write)
        }
    }

    private fun audioFiles(tree: Uri, skip: Set<String>): List<ForeignFile> {
        val result = ArrayList<ForeignFile>()
        fun walk(parentId: String, depth: Int) {
            val children = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentId)
            val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED)
            context.contentResolver.query(children, columns, null, null, null)?.use { c ->
                while (c.moveToNext()) {
                    val id = c.getString(0) ?: continue
                    val name = c.getString(1) ?: continue
                    if (name.startsWith(".")) continue
                    if (c.getString(2) == Document.MIME_TYPE_DIR) {
                        if (id !in skip && depth < MAX_DEPTH) walk(id, depth + 1)
                    } else if (name.substringAfterLast('.', "").lowercase() in EXTENSIONS) {
                        result += ForeignFile(DocumentsContract.buildDocumentUriUsingTree(tree, id), name, c.getLong(3), c.getLong(4))
                    }
                }
            }
        }
        runCatching { walk(DocumentsContract.getTreeDocumentId(tree), 0) }
            .onFailure { log.w(it) { "import folder not accessible" } }
        return result
    }

    /** Only once the copy is on disk and written down. A foreign folder has no trash: this is for good. */
    private fun deleteOriginal(doc: ForeignFile) {
        val gone = runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc.uri) }.getOrDefault(false)
        if (gone) log.i { "original deleted: ${tag(doc.name)}" } else log.w { "original not deleted: ${tag(doc.name)}" }
    }

    /** Dialers put contact names into file names: the log gets a stand-in. */
    private fun tag(name: String) = "file#${Integer.toHexString(name.hashCode())}.${name.substringAfterLast('.', "")}"

    private companion object {
        val log = Logger("Import")
        const val RATE = 48_000
        const val TEMP_PREFIX = ".import-"
        const val SETTLE_MS = 20_000L
        const val LOG_WINDOW_MS = 10 * 60_000L
        // Our name has the moment Telecom saw the call; the log has it too, a dialer's file the answer a bit later.
        const val OWN_TOLERANCE_MS = 90_000L
        const val MAX_DEPTH = 2
        // Not the extension of messengers' voice notes: those are no calls.
        val EXTENSIONS = setOf("m4a", "mp3", "amr", "aac", "wav", "3gp", "ogg", "oga")
    }
}
