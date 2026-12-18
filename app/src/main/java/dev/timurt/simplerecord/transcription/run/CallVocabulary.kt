package dev.timurt.simplerecord.transcription.run

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.data.TranscriptStore
import dev.timurt.simplerecord.transcription.engine.Hotwords

/** What to listen for in one call: the name the caller has in the contacts and the user's own words. */
class CallVocabulary(private val context: Context, private val store: TranscriptStore) {
    fun forCall(number: String?): String =
        Hotwords.join(listOfNotNull(number?.let(::contactName)), store.dictionary().map { it.stem })

    private fun contactName(number: String): String? {
        if (context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return null
        return runCatching {
            val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
            context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.onFailure { log.w(it) { "contact lookup failed" } }.getOrNull()
    }

    private companion object {
        val log = Logger("CallVocabulary")
    }
}
