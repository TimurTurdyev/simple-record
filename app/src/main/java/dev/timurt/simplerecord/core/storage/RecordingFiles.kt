package dev.timurt.simplerecord.core.storage

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.recording.output.RecordingFile

class StorageException(message: String) : Exception(message)

/**
 * Recordings go to MediaStore (Recordings/Simple Record) unless the user picked a SAF folder.
 * MediaStore files stay pending, hidden from players, until [publish]. All calls block: use them on IO.
 */
class RecordingFiles(private val context: Context) {
    private val resolver get() = context.contentResolver

    fun isFolderUsable(treeUri: Uri): Boolean {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return false
        return dir.exists() && dir.canWrite()
    }

    fun folderName(treeUri: Uri): String? = DocumentFile.fromTreeUri(context, treeUri)?.name

    fun create(treeUri: Uri?, name: String): RecordingFile {
        if (treeUri != null) {
            if (isFolderUsable(treeUri)) return createInTree(treeUri, name)
            log.w { "chosen folder is not usable, falling back to $DEFAULT_DIR" }
        }
        return createInMediaStore(name)
    }

    /** A file in the chosen folder the library does not list: hidden name, and a type no provider adds ".ogg" for. */
    fun createHidden(treeUri: Uri, name: String): RecordingFile {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: throw StorageException("folder is not accessible")
        val doc = dir.createFile(HIDDEN_MIME_TYPE, name) ?: throw StorageException("cannot create $name")
        return RecordingFile(doc.uri.toString(), doc.name ?: name)
    }

    /** Deletes the chosen folder's files whose names start with [prefix]; returns how many. */
    fun deleteByPrefix(treeUri: Uri, prefix: String): Int {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: return 0
        return dir.listFiles().count { f -> f.isFile && f.name?.startsWith(prefix) == true && f.delete() }
    }

    private fun createInTree(treeUri: Uri, name: String): RecordingFile {
        val dir = DocumentFile.fromTreeUri(context, treeUri) ?: throw StorageException("folder is not accessible")
        val doc = dir.createFile(MIME_TYPE, name) ?: throw StorageException("cannot create $name")
        val actualName = doc.name ?: name
        log.i { "created $actualName in chosen folder" }
        return RecordingFile(doc.uri.toString(), actualName)
    }

    private fun createInMediaStore(name: String): RecordingFile {
        val values = ContentValues().apply {
            put(MediaStore.Audio.Media.DISPLAY_NAME, name)
            put(MediaStore.Audio.Media.MIME_TYPE, MIME_TYPE)
            put(MediaStore.Audio.Media.RELATIVE_PATH, DEFAULT_DIR)
            put(MediaStore.Audio.Media.IS_PENDING, 1)
        }
        val collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values) ?: throw StorageException("cannot create $name")
        val actualName = displayName(uri) ?: name
        log.i { "created $actualName in $DEFAULT_DIR" }
        return RecordingFile(uri.toString(), actualName)
    }

    fun openForWrite(file: RecordingFile): ParcelFileDescriptor =
        resolver.openFileDescriptor(file.uri, "rw") ?: throw StorageException("cannot open ${file.name}")

    /** Makes a finished MediaStore file visible to other apps; no-op for SAF files. */
    fun publish(uri: Uri) {
        if (!isMedia(uri)) return
        val values = ContentValues().apply { put(MediaStore.Audio.Media.IS_PENDING, 0) }
        runCatching { resolver.update(uri, values, null, null) }.onFailure { log.w(it) { "publish failed" } }
    }

    /** Returns null when the file no longer exists. */
    fun size(uri: Uri): Long? = runCatching {
        resolver.openFileDescriptor(uri, "r")?.use { it.statSize }
    }.getOrNull()

    fun delete(uri: Uri): Boolean = runCatching {
        if (isMedia(uri)) resolver.delete(uri, null, null) > 0 else DocumentsContract.deleteDocument(resolver, uri)
    }.onFailure { log.w(it) { "delete failed" } }.getOrDefault(false)

    fun rename(uri: Uri, newName: String): Uri? = runCatching {
        if (isMedia(uri)) {
            val values = ContentValues().apply { put(MediaStore.Audio.Media.DISPLAY_NAME, newName) }
            uri.takeIf { resolver.update(it, values, null, null) > 0 }
        } else {
            DocumentsContract.renameDocument(resolver, uri, newName)
        }
    }.onFailure { log.w(it) { "rename to $newName failed" } }.getOrNull()

    private fun displayName(uri: Uri): String? = runCatching {
        resolver.query(uri, arrayOf(MediaStore.Audio.Media.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun isMedia(uri: Uri) = uri.authority == MediaStore.AUTHORITY

    companion object {
        private val log = Logger("RecordingFiles")
        private const val MIME_TYPE = "audio/ogg"
        private const val HIDDEN_MIME_TYPE = "application/octet-stream"
        val DEFAULT_DIR: String =
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) Environment.DIRECTORY_RECORDINGS else Environment.DIRECTORY_MUSIC) +
                "/Simple Record"
    }
}
