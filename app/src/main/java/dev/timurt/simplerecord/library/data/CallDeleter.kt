package dev.timurt.simplerecord.library.data

import android.content.IntentSender
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.macsync.MacRecords
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.data.TranscriptStore
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Deleting a call puts every part into the trash for 30 days; its text, marks and tasks stay until the
 * files are gone for good, so a call brought back is whole again. A call is in the trash only with all its parts:
 * a part that went alone comes back.
 */
class CallDeleter(
    private val recordings: RecordingsRepository,
    private val transcriptions: Transcriptions,
    private val onMacOps: suspend () -> Unit,
) : MacSync.DeletionBook {

    /** [Here]: off the phone, the Mac keeps it and the phone shows its copy. [Everywhere]: the Mac deletes it too. [Local]: off the phone, the Mac is not asked and its copy is not shown. */
    enum class Scope(val stored: String) {
        Here(TranscriptStore.SCOPE_HERE),
        Everywhere(TranscriptStore.SCOPE_EVERYWHERE),
        Local(TranscriptStore.SCOPE_LOCAL),
    }

    private val lock = Mutex()

    /** [consent] asks once for every file the app may not move itself; then call [finishConsented] with [waiting]. */
    data class Batch(val deleted: Int, val failed: Int, val consent: IntentSender?, val waiting: List<CallEntry>)

    suspend fun deleteAll(calls: List<CallEntry>, scope: Scope): Batch = lock.withLock {
        val (trashed, waiting, consent) = move(calls, trashed = true)
        record(trashed, scope)
        val failed = calls.size - trashed.size - waiting.size
        log.i { "delete: ${trashed.size} in the trash, $failed failed, ${waiting.size} waiting for consent" }
        Batch(trashed.size, failed, consent, waiting)
    }

    suspend fun delete(call: CallEntry, scope: Scope): DeleteResult {
        val batch = deleteAll(listOf(call), scope)
        return when {
            batch.consent != null -> DeleteResult.NeedsConsent(batch.consent)
            batch.deleted == 1 -> DeleteResult.Deleted
            else -> DeleteResult.Failed
        }
    }

    /** After the system dialog: agreed, the files are in the trash; refused, the parts that went alone come back. */
    suspend fun finishConsented(calls: List<CallEntry>, scope: Scope, granted: Boolean) = lock.withLock {
        if (granted) record(calls, scope) else recordings.setTrashed(calls.flatMap { it.parts }, trashed = false)
        Unit
    }

    private suspend fun record(calls: List<CallEntry>, scope: Scope) {
        val keys = calls.map { it.transcriptKey }
        transcriptions.putTrash(keys, scope.stored)
        if (scope == Scope.Everywhere && keys.isNotEmpty()) {
            transcriptions.putMacOps(keys, deleted = true)
            onMacOps()
        }
    }

    /**
     * Moves the parts of [calls] into the trash or out of it. A call counts only with all its parts; a call that
     * failed halfway gets its moved parts back where they were. Returns the calls moved, the calls waiting for the
     * user's consent, and the consent request.
     */
    private suspend fun move(calls: List<CallEntry>, trashed: Boolean): Triple<List<CallEntry>, List<CallEntry>, IntentSender?> {
        val result = recordings.setTrashed(calls.flatMap { it.parts }, trashed)
        val done = result.done.map { it.uri }.toSet()
        val asked = result.waiting.map { it.uri }.toSet()
        val moved = calls.filter { c -> c.parts.all { it.uri in done } }
        val waiting = calls.filter { c -> c !in moved && c.parts.all { it.uri in done || it.uri in asked } }
        val broken = calls.filter { c -> c !in moved && c !in waiting && c.parts.any { it.uri in done } }
        if (broken.isNotEmpty()) {
            recordings.setTrashed(broken.flatMap { c -> c.parts.filter { it.uri in done } }, !trashed)
            log.w { "${broken.size} call(s) moved halfway, put back" }
        }
        val consent = if (waiting.isEmpty()) null else result.consent
        return Triple(moved, waiting, consent)
    }

    /** Calls in the trash, newest first, with the day the system deletes them. */
    data class TrashedCall(val call: CallEntry, val expiresMs: Long?)

    suspend fun trashed(): List<TrashedCall> {
        val files = recordings.trashed().orEmpty()
        val expires = files.associate { it.recording.uri to it.expiresMs }
        return CallEntry.from(files.map { it.recording }).map { c -> TrashedCall(c, c.parts.mapNotNull { expires[it.uri] }.minOrNull()) }
    }

    suspend fun restore(calls: List<CallEntry>): Batch = lock.withLock {
        val (back, waiting, consent) = move(calls, trashed = false)
        restored(back.map { it.transcriptKey })
        Batch(back.size, calls.size - back.size - waiting.size, consent, waiting)
    }

    suspend fun finishRestored(calls: List<CallEntry>) = lock.withLock { restored(calls.map { it.transcriptKey }) }

    /** A call deleted everywhere and brought back here comes back on the Mac too. */
    private suspend fun restored(keys: List<String>) {
        val trash = transcriptions.trash()
        val everywhere = keys.filter { trash[it]?.everywhere == true }
        transcriptions.putMacOps(everywhere, deleted = false)
        transcriptions.dropTrash(keys)
        if (everywhere.isNotEmpty()) onMacOps()
    }

    override suspend fun pending(): List<MacSync.RecordOp> = transcriptions.macOps().map { MacSync.RecordOp(it.key, it.deleted, it.updatedMs) }

    override suspend fun sent(op: MacSync.RecordOp) = transcriptions.macOpSent(TranscriptStore.MacOp(op.file, op.deleted, op.updatedMs))

    /**
     * Deleted everywhere on the Mac: the call here goes into the trash too. Brought back from the Mac's trash after
     * it was deleted everywhere: it comes back here too. A change made here later than the Mac's wins and goes to
     * it. Files of an earlier install need the user's consent and stay.
     */
    override suspend fun take(changes: MacRecords.Changes) = lock.withLock {
        if (changes.deleted.isEmpty() && changes.restored.isEmpty()) return@withLock
        val ops = transcriptions.macOps().associateBy { it.key }
        val trash = transcriptions.trash()
        val calls = CallEntry.from(recordings.list()).associateBy { it.transcriptKey }
        val toTrash = changes.deleted
            .filter { (file, ms) -> (ops[file]?.updatedMs ?: 0) < ms }
            .mapNotNull { calls[it.first] }
        if (toTrash.isNotEmpty()) {
            val (trashed, _, _) = move(toTrash, trashed = true)
            transcriptions.putTrash(trashed.map { it.transcriptKey }, Scope.Everywhere.stored)
            log.i { "deleted on the Mac: ${trashed.size} call(s) put in the trash here, ${toTrash.size - trashed.size} left" }
        }
        val back = changes.restored.filter { (file, ms) -> trash[file]?.everywhere == true && (ops[file]?.updatedMs ?: 0) < ms }.map { it.first }.toSet()
        if (back.isNotEmpty()) {
            val inTrash = trashed().filter { it.call.transcriptKey in back }.map { it.call }
            val (restored, _, _) = move(inTrash, trashed = false)
            transcriptions.dropTrash(restored.map { it.transcriptKey })
            log.i { "brought back on the Mac: ${restored.size} call(s) back here" }
        }
    }

    /** Deletes calls from the trash for good: the files first, then everything known about them. */
    suspend fun purge(calls: List<CallEntry>): Batch = lock.withLock {
        var failed = 0
        val asked = ArrayList<Recording>()
        val waiting = ArrayList<CallEntry>()
        for (call in calls) {
            val needs = ArrayList<Recording>()
            var callFailed = false
            for (part in call.parts) {
                when (recordings.delete(part)) {
                    DeleteResult.Deleted -> Unit
                    DeleteResult.Failed -> callFailed = true
                    is DeleteResult.NeedsConsent -> needs += part
                }
            }
            when {
                callFailed -> failed++
                needs.isNotEmpty() -> {
                    asked += needs
                    waiting += call
                }
                else -> forget(call.transcriptKey)
            }
        }
        val consent = if (asked.isEmpty()) null else recordings.deleteRequest(asked)
        Batch(calls.size - failed - waiting.size, failed, consent, waiting)
    }

    suspend fun finishPurged(calls: List<CallEntry>) = lock.withLock { calls.forEach { forget(it.transcriptKey) } }

    /** Everything known about a call gone for good; one taken off the phone only stays marked to show the Mac's copy. */
    private suspend fun forget(key: String) = withContext(NonCancellable) {
        val here = transcriptions.trash()[key]?.scope == TranscriptStore.SCOPE_HERE
        transcriptions.delete(key)
        if (here) transcriptions.markOffloaded(listOf(key))
    }

    /**
     * Tidies up after the system: a call it deleted from the trash loses its text too; a call brought back
     * from the trash in another app is no longer counted as deleted.
     */
    suspend fun sweep() = lock.withLock {
        recordings.dropExpired()
        val known = transcriptions.trash().filterValues { !it.offloaded }
        if (known.isEmpty()) return@withLock
        val listed = recordings.list()
        // An empty list may as well be a failed query; nothing is decided on it.
        if (listed.isEmpty()) return@withLock
        val inTrash = recordings.trashed()?.map { it.recording.fileName }?.toSet() ?: return@withLock
        val present = listed.map { it.fileName }.toSet()
        val gone = known.keys.filter { it !in inTrash && it !in present }
        val back = known.keys.filter { it in present }
        gone.forEach { forget(it) }
        if (back.isNotEmpty()) transcriptions.dropTrash(back)
        if (gone.isNotEmpty() || back.isNotEmpty()) log.i { "trash sweep: ${gone.size} gone for good, ${back.size} back" }
    }

    private companion object {
        val log = Logger("CallDeleter")
    }
}
