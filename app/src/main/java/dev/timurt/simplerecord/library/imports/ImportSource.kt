package dev.timurt.simplerecord.library.imports

import android.net.Uri
import android.provider.DocumentsContract

/** What the files in a source folder are: the dialer's calls or the voice recorder's notes. */
enum class ImportKind { Calls, Memos }

/** A folder to bring recordings in from. */
data class ImportSource(val folder: Uri, val kind: ImportKind)

/** The same folder cannot be both sources at once; a folder inside another one is fine. */
fun Uri.sameFolder(other: Uri): Boolean {
    if (authority != other.authority) return false
    val a = runCatching { DocumentsContract.getTreeDocumentId(this) }.getOrNull() ?: return false
    val b = runCatching { DocumentsContract.getTreeDocumentId(other) }.getOrNull() ?: return false
    return a == b
}
