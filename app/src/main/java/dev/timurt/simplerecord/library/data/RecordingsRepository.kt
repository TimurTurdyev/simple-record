package dev.timurt.simplerecord.library.data

import android.app.RecoverableSecurityException
import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.IntentSender
import android.database.ContentObserver
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.storage.RecordingFiles
import dev.timurt.simplerecord.settings.data.SettingsRepository
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class Recording(
    val uri: Uri,
    val fileName: String,
    val sizeBytes: Long,
    val modifiedMs: Long,
    val durationMs: Long?,
    val info: RecordingName?,
) {
    val sortTimeMs: Long get() = info?.startedAtMs ?: modifiedMs
}

sealed interface DeleteResult {
    data object Deleted : DeleteResult
    data object Failed : DeleteResult

    /** MediaStore files from a previous install need the user's confirmation. */
    data class NeedsConsent(val request: IntentSender) : DeleteResult
}

/** Lists recordings from the default MediaStore folder and from the chosen SAF folder. */
class RecordingsRepository(
    private val context: Context,
    private val settings: SettingsRepository,
    private val dispatchers: AppDispatchers,
) {
    private val resolver get() = context.contentResolver
    /** Keyed by uri and size: a file still being written must not keep its early length. */
    private val durations = ConcurrentHashMap<String, Long>()

    private fun durationKey(uri: Uri, size: Long) = "$uri|$size"

    suspend fun list(): List<Recording> = withContext(dispatchers.io) {
        val fromMedia = runCatching { mediaStoreRecordings() }.onFailure { log.w(it) { "MediaStore query failed" } }.getOrDefault(emptyList())
        val fromFolder = settings.current().folder
            ?.let { tree -> runCatching { folderRecordings(tree) }.onFailure { log.w(it) { "folder listing failed" } }.getOrNull() }
            .orEmpty()
        (fromMedia + fromFolder).sortedWith(compareByDescending<Recording> { it.sortTimeMs }.thenBy { it.info?.part ?: 1 }).also {
            log.d { "listed ${it.size} recordings (media=${fromMedia.size}, folder=${fromFolder.size})" }
        }
    }

    private fun mediaStoreRecordings(): List<Recording> {
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.DURATION,
        )
        val selection = "${MediaStore.Audio.Media.RELATIVE_PATH} = ? AND ${MediaStore.Audio.Media.IS_PENDING} = 0"
        val args = arrayOf(RecordingFiles.DEFAULT_DIR + "/")
        val result = ArrayList<Recording>()
        resolver.query(collection, projection, selection, args, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(1) ?: continue
                if (!name.endsWith(".ogg")) continue
                val uri = ContentUris.withAppendedId(collection, c.getLong(0))
                val size = c.getLong(2)
                val duration = c.getLong(4).takeIf { it > 0 } ?: durations[durationKey(uri, size)]
                result += Recording(uri, name, size, c.getLong(3) * 1000, duration, RecordingName.parse(name))
            }
        }
        return result
    }

    private fun folderRecordings(tree: Uri): List<Recording> {
        val dir = DocumentFile.fromTreeUri(context, tree) ?: return emptyList()
        return dir.listFiles().mapNotNull { f ->
            val name = f.name ?: return@mapNotNull null
            if (!f.isFile || name.startsWith(".") || !name.endsWith(".ogg")) return@mapNotNull null
            val size = f.length()
            Recording(f.uri, name, size, f.lastModified(), durations[durationKey(f.uri, size)], RecordingName.parse(name))
        }
    }

    /** The chosen folder's own trash: the system keeps none for it. */
    private fun folderTrash(root: DocumentFile, create: Boolean): DocumentFile? =
        root.findFile(TRASH_DIR)?.takeIf { it.isDirectory } ?: if (create) root.createDirectory(TRASH_DIR) else null

    private fun folderTrashed(tree: Uri): List<Trashed> {
        val root = DocumentFile.fromTreeUri(context, tree) ?: return emptyList()
        val trash = folderTrash(root, create = false) ?: return emptyList()
        return trash.listFiles().mapNotNull { f ->
            val stored = f.name ?: return@mapNotNull null
            val name = stored.replace(TRASHED_PREFIX, "")
            if (!f.isFile || !name.endsWith(".ogg")) return@mapNotNull null
            val size = f.length()
            val expires = TRASHED_PREFIX.find(stored)?.groupValues?.get(1)?.toLongOrNull()?.times(1000)
            Trashed(Recording(f.uri, name, size, f.lastModified(), durations[durationKey(f.uri, size)], RecordingName.parse(name)), expires)
        }
    }

    /** Into the folder's trash, named as the system names its own, so the call keeps its name and its last day is known. */
    private fun toFolderTrash(tree: Uri, r: Recording): Boolean = runCatching {
        val root = DocumentFile.fromTreeUri(context, tree) ?: return false
        val trash = folderTrash(root, create = true) ?: return false
        val moved = DocumentsContract.moveDocument(resolver, r.uri, root.uri, trash.uri) ?: return false
        val expires = (System.currentTimeMillis() + TRASH_KEEP_MS) / 1000
        // Without its date the file stays in the trash until the user empties it, never shorter.
        runCatching { DocumentsContract.renameDocument(resolver, moved, ".trashed-$expires-${r.fileName}") }
            .onFailure { log.w(it) { "kept in the trash without its date: ${r.fileName}" } }
        true
    }.onFailure { log.w(it) { "into the folder trash failed for ${r.fileName}" } }.getOrDefault(false)

    /** Back from the folder's trash under its own name; a file that can not go back stays in the trash. */
    private fun outOfFolderTrash(tree: Uri, r: Recording): Boolean = runCatching {
        val root = DocumentFile.fromTreeUri(context, tree) ?: return false
        val trash = folderTrash(root, create = false) ?: return false
        val stored = DocumentFile.fromSingleUri(context, r.uri)?.name
        val named = if (stored != null && stored != r.fileName) DocumentsContract.renameDocument(resolver, r.uri, r.fileName) ?: return false else r.uri
        DocumentsContract.moveDocument(resolver, named, trash.uri, root.uri) != null
    }.onFailure { log.w(it) { "out of the folder trash failed for ${r.fileName}" } }.getOrDefault(false)

    /** Files in the chosen folder's trash past their 30 days go for good, as the system does with its own. */
    suspend fun dropExpired(): Int = withContext(dispatchers.io) {
        val tree = settings.current().folder ?: return@withContext 0
        val now = System.currentTimeMillis()
        val expired = runCatching { folderTrashed(tree) }.getOrDefault(emptyList()).filter { (it.expiresMs ?: Long.MAX_VALUE) < now }
        expired.count { delete(it.recording) == DeleteResult.Deleted }.also { if (it > 0) log.i { "folder trash: $it past 30 days deleted" } }
    }

    /** Reads the duration from the file once and caches it. */
    suspend fun duration(recording: Recording): Long? = withContext(dispatchers.io) {
        val key = durationKey(recording.uri, recording.sizeBytes)
        recording.durationMs ?: durations[key] ?: runCatching {
            MediaMetadataRetriever().use { r ->
                r.setDataSource(context, recording.uri)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }
        }.getOrNull()?.also { durations[key] = it }
    }

    suspend fun delete(recording: Recording): DeleteResult = withContext(dispatchers.io) {
        val uri = recording.uri
        try {
            val ok = if (uri.authority == MediaStore.AUTHORITY) {
                resolver.delete(uri, null, null) > 0
            } else {
                DocumentsContract.deleteDocument(resolver, uri)
            }
            log.i { "delete ${recording.fileName} ok=$ok" }
            if (ok) DeleteResult.Deleted else DeleteResult.Failed
        } catch (e: RecoverableSecurityException) {
            log.i { "delete needs consent for ${recording.fileName}" }
            DeleteResult.NeedsConsent(MediaStore.createDeleteRequest(resolver, listOf(uri)).intentSender)
        } catch (e: Exception) {
            log.w(e) { "delete failed for ${recording.fileName}" }
            DeleteResult.Failed
        }
    }

    /** Into the system trash or back out of it. [consent] asks once for the files the app may not move itself. */
    data class TrashResult(val done: List<Recording>, val waiting: List<Recording>, val consent: IntentSender?, val failed: Int)

    /**
     * Moves files into the trash, which deletes them for good after 30 days, or brings them back: the system's
     * for the default folder, the app's own `.trash` for a chosen one.
     */
    suspend fun setTrashed(recordings: List<Recording>, trashed: Boolean): TrashResult = withContext(dispatchers.io) {
        val done = ArrayList<Recording>()
        val ask = ArrayList<Recording>()
        var failed = 0
        val tree = settings.current().folder
        for (r in recordings) {
            if (r.uri.authority != MediaStore.AUTHORITY) {
                val moved = tree != null && if (trashed) toFolderTrash(tree, r) else outOfFolderTrash(tree, r)
                if (moved) done += r else failed++
                continue
            }
            try {
                val values = ContentValues().apply { put(MediaStore.MediaColumns.IS_TRASHED, if (trashed) 1 else 0) }
                if (resolver.update(r.uri, values, null, null) > 0) done += r else failed++
            } catch (e: RecoverableSecurityException) {
                ask += r
            } catch (e: Exception) {
                log.w(e) { "trash=$trashed failed for ${r.fileName}" }
                failed++
            }
        }
        log.i { "trash=$trashed: ${done.size} done, ${ask.size} need consent, $failed failed" }
        val consent = if (ask.isEmpty()) null else MediaStore.createTrashRequest(resolver, ask.map { it.uri }, trashed).intentSender
        TrashResult(done, ask, consent, failed)
    }

    /** A file in the trash and when it goes for good; null when that is not known. */
    data class Trashed(val recording: Recording, val expiresMs: Long?)

    /** null when the trash could not be read: then nothing is known about it. */
    suspend fun trashed(): List<Trashed>? = withContext(dispatchers.io) {
        val media = mediaTrashed() ?: return@withContext null
        val folder = settings.current().folder?.let { tree ->
            runCatching { folderTrashed(tree) }.onFailure { log.w(it) { "folder trash listing failed" } }.getOrNull() ?: return@withContext null
        }
        media + folder.orEmpty()
    }

    private fun mediaTrashed(): List<Trashed>? {
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.DISPLAY_NAME,
            MediaStore.Audio.Media.SIZE,
            MediaStore.Audio.Media.DATE_MODIFIED,
            MediaStore.Audio.Media.DURATION,
            MediaStore.MediaColumns.DATE_EXPIRES,
        )
        val args = Bundle().apply {
            putString(ContentResolver.QUERY_ARG_SQL_SELECTION, "${MediaStore.Audio.Media.RELATIVE_PATH} = ?")
            putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, arrayOf(RecordingFiles.DEFAULT_DIR + "/"))
            putInt(MediaStore.QUERY_ARG_MATCH_TRASHED, MediaStore.MATCH_ONLY)
        }
        return runCatching {
            val result = ArrayList<Trashed>()
            resolver.query(collection, projection, args, null)?.use { c ->
                while (c.moveToNext()) {
                    // The system renames a trashed file to ".trashed-<expiry>-<name>"; the call keeps its own name.
                    val name = c.getString(1)?.replace(TRASHED_PREFIX, "") ?: continue
                    if (!name.endsWith(".ogg")) continue
                    val uri = ContentUris.withAppendedId(collection, c.getLong(0))
                    val recording = Recording(uri, name, c.getLong(2), c.getLong(3) * 1000, c.getLong(4).takeIf { it > 0 }, RecordingName.parse(name))
                    result += Trashed(recording, if (c.isNull(5)) null else c.getLong(5) * 1000)
                }
            }
            result
        }.onFailure { log.w(it) { "trash query failed" } }.getOrNull()
    }

    /** One system dialog for all the files that need the user's consent to delete. */
    fun deleteRequest(recordings: List<Recording>): IntentSender =
        MediaStore.createDeleteRequest(resolver, recordings.map { it.uri }).intentSender

    /** Fires when MediaStore audio changes, e.g. a finished recording was published. */
    fun mediaChanges(): Flow<Unit> = callbackFlow {
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        resolver.registerContentObserver(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, observer)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }

    private companion object {
        val TRASHED_PREFIX = Regex("^\\.trashed-(\\d+)-")
        const val TRASH_DIR = ".trash"
        const val TRASH_KEEP_MS = 30L * 24 * 60 * 60 * 1000
        val log = Logger("Recordings")
    }
}
