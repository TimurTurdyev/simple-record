package dev.timurt.simplerecord.library.data

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Contact names for numbers; optional, works only with READ_CONTACTS. */
class ContactsLookup(private val context: Context, private val dispatchers: AppDispatchers) {
    private val cache = ConcurrentHashMap<String, String>()
    private val misses = ConcurrentHashMap.newKeySet<String>()
    private var observing = false

    fun granted(): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CONTACTS) == PackageManager.PERMISSION_GRANTED

    suspend fun names(numbers: Collection<String>): Map<String, String> = withContext(dispatchers.io) {
        if (!granted()) return@withContext emptyMap()
        observe()
        val result = HashMap<String, String>()
        for (number in numbers) {
            cache[number]?.let { result[number] = it; continue }
            if (number in misses) continue
            lookupResult(number).onSuccess { name ->
                if (name != null) {
                    cache[number] = name
                    result[number] = name
                } else {
                    misses += number
                }
            }
        }
        log.d { "names resolved ${result.size}/${numbers.size}" }
        result
    }

    /**
     * Whether [number] is a contact; null when that cannot be known (no permission, lookup failed).
     * Anything that deletes a recording must treat null as "do not delete".
     */
    suspend fun isContact(number: String): Boolean? = withContext(dispatchers.io) {
        if (!granted()) return@withContext null
        observe()
        if (cache.containsKey(number)) return@withContext true
        if (number in misses) return@withContext false
        lookupResult(number).fold(
            onSuccess = { name ->
                if (name != null) cache[number] = name else misses += number
                name != null
            },
            onFailure = { null },
        )
    }

    private fun lookupResult(number: String): Result<String?> = runCatching {
        val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(number))
        context.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.onFailure { log.w(it) { "contact lookup failed" } }

    private fun observe() {
        if (observing) return
        observing = true
        context.contentResolver.registerContentObserver(
            ContactsContract.Contacts.CONTENT_URI, true,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    cache.clear()
                    misses.clear()
                }
            },
        )
    }

    private companion object {
        val log = Logger("Contacts")
    }
}
