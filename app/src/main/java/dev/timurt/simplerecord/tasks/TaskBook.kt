package dev.timurt.simplerecord.tasks

import android.content.Context
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.library.data.ContactsLookup
import dev.timurt.simplerecord.library.data.RecordingName
import dev.timurt.simplerecord.library.labels.Deadlines
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.macsync.PromiseRecord
import dev.timurt.simplerecord.macsync.PromiseTick
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.engine.Side
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import org.json.JSONObject

/**
 * Everything promised in calls, in one list. The Mac knows who promised what; where it has not looked at a call,
 * the phone's own reading of days and hours in the text stands in. A tick made here travels to the Mac.
 */
class TaskBook(
    private val context: Context,
    private val transcriptions: Transcriptions,
    private val contacts: ContactsLookup,
) : MacSync.PromiseBook, MacSync.NoteBook {
    private val _tasks = MutableStateFlow<List<Task>>(emptyList())
    /** Not deleted; the phone's own guesses for a call go once the Mac has promises for it. */
    val tasks: StateFlow<List<Task>> = _tasks.asStateFlow()
    private val prefs = context.getSharedPreferences("tasks", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _arrived = MutableSharedFlow<String>(extraBufferCapacity = 16)
    /** The key of a record the Mac just sent new suggestions for. */
    val arrived: SharedFlow<String> = _arrived.asSharedFlow()
    private val _voices = MutableStateFlow<Map<String, String>>(emptyMap())
    /** Voice notes recorded into tasks: file key to task id. They are part of their task, not records of their own. */
    val voices: StateFlow<Map<String, String>> = _voices.asStateFlow()

    /** Reads new transcripts for days and hours, then publishes the list. */
    suspend fun refresh() = lock.withLock {
        if (prefs.getInt(READ_VERSION, 0) < READ_RULES) {
            transcriptions.forgetTaskScans()
            prefs.edit().putInt(READ_VERSION, READ_RULES).apply()
        }
        val spam = transcriptions.labels().filterValues { it.isSpam }.keys
        val voices = transcriptions.tasks().flatMap { it.voices }.toSet()
        for (key in transcriptions.unscannedForTasks()) {
            if (key !in spam && key !in voices) runCatching { scan(key) }.onFailure { log.w(it) { "cannot read a call for tasks" } }
            transcriptions.markScannedForTasks(key)
        }
        publish()
    }

    private suspend fun scan(key: String) {
        val name = RecordingName.parse(key) ?: return
        val started = name.startedAtMs ?: return
        val segments = transcriptions.transcript(key)
        if (segments.isEmpty()) return
        val now = LocalDateTime.ofInstant(Instant.ofEpochMilli(started), ZoneId.systemDefault())
        val contact = name.number?.let { contacts.names(listOf(it))[it] }
        // A task the user ticked or hid keeps their choice; the rest is read anew.
        val touched = transcriptions.tasks().filter { it.done || it.deleted || it.state == Task.State.Accepted }.map { it.id }.toSet()
        val found = Deadlines.find(segments.map { it.text }, now).mapNotNull { d ->
            val segment = segments.getOrNull(d.line)
            val id = "phone:$key:${segment?.startMs ?: d.line}"
            if (id in touched) return@mapNotNull null
            val who = when (segment?.side) {
                Side.Me -> context.getString(R.string.side_me)
                Side.Them -> contact ?: context.getString(R.string.side_them)
                null -> null
            }
            Task(id, key, Task.Source.Phone, who, sentences(d.phrase, now), d.date, d.time, segment?.startMs, updatedMs = System.currentTimeMillis())
        }
        transcriptions.putTasks(found)
        if (found.isNotEmpty()) log.d { "${found.size} task(s) found in a call" }
    }

    /** A line can run long; the task is only the sentences that name the day or the hour. */
    private fun sentences(phrase: String, now: LocalDateTime): String {
        val parts = phrase.split(SENTENCE).map { it.trim().trimStart('-', '\u2014', ' ') }.filter { it.isNotBlank() }
        return parts.filter { Deadlines.parse(it, now) != null }.joinToString(" ").ifBlank { phrase.trim() }
    }

    /** Ticking a task off also takes it into the list. */
    suspend fun setDone(task: Task, done: Boolean) = change(task, Task.EDIT_DONE, Task.EDIT_STATE) { it.copy(done = done, state = Task.State.Accepted) }

    suspend fun accept(task: Task) = change(task, Task.EDIT_STATE) { it.copy(state = Task.State.Accepted) }

    /** Refuses a suggestion or removes a task; the Mac learns it too and does not bring it back. */
    suspend fun delete(task: Task) = change(task, Task.EDIT_STATE) { it.copy(deleted = true) }

    /** A day set by hand, or none; an hour heard in the call belongs to the day it was said with and goes too. */
    suspend fun setDue(task: Task, date: LocalDate?, time: LocalTime? = null) =
        change(task, Task.EDIT_DUE) { it.copy(dueDate = date, dueTime = time?.takeIf { date != null }) }

    suspend fun setWhat(task: Task, what: String) {
        val text = what.trim().takeIf { it.isNotEmpty() } ?: return
        change(task, Task.EDIT_WHAT) { it.copy(what = text.replaceFirstChar(Char::uppercaseChar)) }
    }

    suspend fun setPinned(task: Task, pinned: Boolean) = change(task) { it.copy(pinned = pinned) }

    /** Only the user's own task takes a person and a topic; a conversation's has them from its record. */
    suspend fun setPerson(task: Task, name: String?, numbers: List<String>) = change(task) { it.copy(who = name, numbers = if (name == null) emptyList() else numbers) }

    suspend fun setTopic(task: Task, topic: String?) = change(task) { it.copy(topic = topic) }

    /**
     * Writes what the note page holds: the title, the text and the list. A new own task is made by its first
     * words; one never written into is not kept. Items keep their ids, removed ones stay marked for the Mac.
     */
    suspend fun save(id: String, title: String, body: String, items: List<Task.Item>) = lock.withLock {
        val now = System.currentTimeMillis()
        val live = items.filter { it.text.isNotBlank() }
        val stored = transcriptions.tasks().firstOrNull { it.id == id }
        val task = stored ?: run {
            if (!id.startsWith(Task.OWN) || title.isBlank() && body.isBlank() && live.isEmpty()) return@withLock
            Task(id, Task.OWN, Task.Source.Own, null, "", null, null, null, dateMs = now, state = Task.State.Accepted, dir = Task.Dir.Mine)
        }
        val before = transcriptions.taskItems(withDeleted = true)[id].orEmpty()
        val list = mergeItems(before, live, now)
        val listChanged = list != before
        if (listChanged) transcriptions.replaceTaskItems(id, list)
        val what = title.trim().replaceFirstChar(Char::uppercaseChar)
        // A day or an hour in the title of the user's own task becomes its deadline, until the user sets one.
        val due = if (task.own && task.dueDate == null && Task.FIELD_DUE !in task.changed) Deadlines.parse(what, LocalDateTime.now()) else null
        // A conversation's task keeps its words when the title is cleared; the user's own may stand on its text alone.
        val edited = task.copy(
            what = if (what.isEmpty() && !task.own) task.what else what,
            body = body.trimEnd(),
            dueDate = due?.date ?: task.dueDate,
            dueTime = due?.time ?: task.dueTime,
        )
        if (stored != null && edited.what == stored.what && edited.body == stored.body && edited.dueDate == stored.dueDate && !listChanged) return@withLock
        val mac = task.source == Task.Source.Mac
        // The Mac takes a promise's title and text; its items stay the phone's own.
        val macEdits = if (mac && stored != null) {
            setOfNotNull(Task.EDIT_WHAT.takeIf { edited.what != stored.what }, Task.EDIT_BODY.takeIf { edited.body != stored.body })
        } else {
            emptySet()
        }
        // A person the note was made with goes to the Mac with its first words.
        val given = if (task.own && task.who != null && Task.FIELD_PERSON !in task.changed) mapOf(Task.FIELD_PERSON to now) else emptyMap()
        val fields = stamped(task, edited, now) + given + (if (listChanged && task.own) mapOf(Task.FIELD_ITEMS to now) else emptyMap())
        transcriptions.putTasks(
            listOf(
                edited.copy(
                    updatedMs = now,
                    pending = mac && (macEdits.isNotEmpty() || task.pending) || task.own,
                    edits = task.edits + macEdits,
                    changed = if (task.own) fields else task.changed,
                ),
            ),
        )
        publish()
    }

    /**
     * An empty own task for a page just opened, so a deadline or a person can be set before the first words;
     * [who] for a note made on a person's page.
     */
    suspend fun create(id: String, who: String? = null, numbers: List<String> = emptyList()) = lock.withLock {
        if (transcriptions.tasks().any { it.id == id }) return@withLock
        val now = System.currentTimeMillis()
        val task = Task(id, Task.OWN, Task.Source.Own, null, "", null, null, null, updatedMs = now, dateMs = now, state = Task.State.Accepted, dir = Task.Dir.Mine)
        transcriptions.putTasks(listOf(task.copy(who = who, numbers = if (who == null) emptyList() else numbers)))
        publish()
    }

    /** The page was left with nothing written and nothing recorded: the task is not kept. */
    suspend fun dropIfBlank(id: String) = lock.withLock {
        val task = transcriptions.tasks().firstOrNull { it.id == id && it.own && !it.deleted } ?: return@withLock
        val items = transcriptions.taskItems()[id].orEmpty()
        if (task.what.isNotBlank() || task.body.isNotBlank() || items.isNotEmpty() || task.voices.isNotEmpty()) return@withLock
        val now = System.currentTimeMillis()
        // Emptied after it was written: the Mac may have it and learns it is gone.
        val shared = task.changed.isNotEmpty()
        val gone = task.copy(deleted = true, updatedMs = now)
        transcriptions.putTasks(listOf(gone.copy(pending = shared, changed = if (shared) stamped(task, gone, now) else task.changed)))
        publish()
    }

    /** Ties a voice note to its task; the words heard live go under the task's text. */
    suspend fun attachVoice(id: String, key: String, words: String?) = lock.withLock {
        val task = transcriptions.tasks().firstOrNull { it.id == id } ?: return@withLock
        if (key in task.voices) return@withLock
        val now = System.currentTimeMillis()
        val text = words?.trim()?.takeIf { it.isNotEmpty() }?.let { w -> listOf(task.body.trimEnd(), w).filter { it.isNotEmpty() }.joinToString("\n") } ?: task.body
        val edited = task.copy(voices = task.voices + key, body = text)
        // The Mac keeps a promise's text; without the edit its next answer would take the words back.
        val macEdits = if (task.source == Task.Source.Mac && text != task.body) setOf(Task.EDIT_BODY) else emptySet()
        transcriptions.putTasks(
            listOf(
                edited.copy(
                    updatedMs = now,
                    pending = task.pending || task.own || macEdits.isNotEmpty(),
                    edits = task.edits + macEdits,
                    changed = if (task.own) stamped(task, edited, now) else task.changed,
                ),
            ),
        )
        publish()
    }

    /** A change made here; for the Mac's task the [fields] it touched are remembered until they reach the Mac. */
    private suspend fun change(task: Task, vararg fields: String, edit: (Task) -> Task) = lock.withLock {
        val now = System.currentTimeMillis()
        val mac = task.source == Task.Source.Mac
        val edited = edit(task)
        transcriptions.putTasks(
            listOf(
                edited.copy(
                    updatedMs = now,
                    // A pin is the phone's own; the Mac hears only of the fields it keeps.
                    pending = mac && (fields.isNotEmpty() || task.pending) || task.own,
                    edits = if (mac) task.edits + fields else emptySet(),
                    changed = if (task.own) stamped(task, edited, now) else task.changed,
                ),
            ),
        )
        publish()
    }

    /** The times of the user's own task with the fields that differ between [before] and [after] set to [now]. */
    private fun stamped(before: Task, after: Task, now: Long): Map<String, Long> {
        val fields = buildList {
            if (before.what != after.what) add(Task.FIELD_TITLE)
            if (before.body != after.body) add(Task.FIELD_BODY)
            if (before.dueDate != after.dueDate || before.dueTime != after.dueTime) add(Task.FIELD_DUE)
            if (before.done != after.done) add(Task.FIELD_DONE)
            if (before.deleted != after.deleted) add(Task.FIELD_DELETED)
            if (before.pinned != after.pinned) add(Task.FIELD_PINNED)
            if (before.topic != after.topic) add(Task.FIELD_TOPIC)
            if (before.who != after.who || before.numbers != after.numbers) add(Task.FIELD_PERSON)
        }
        return after.changed + fields.associateWith { now }
    }

    /** The page's list in its order with ids; an item changed now gets [now], one gone from the page stays removed. */
    private fun mergeItems(before: List<Task.Item>, page: List<Task.Item>, now: Long): List<Task.Item> {
        val old = before.associateBy { it.id }
        val kept = page.map { item ->
            val id = item.id.ifEmpty { UUID.randomUUID().toString() }
            val was = old[id]
            val text = item.text.trim()
            if (was != null && !was.deleted && was.text == text && was.done == item.done) was else Task.Item(0, text, item.done, id, now)
        }
        val ids = kept.map { it.id }.toSet()
        val gone = before.filter { it.id !in ids }.map { if (it.deleted) it else it.copy(deleted = true, updatedMs = now) }
        return (kept + gone).mapIndexed { i, it -> it.copy(index = i) }
    }

    override suspend fun notesPulledUntil(): Long = prefs.getLong(NOTES_PULLED, 0)

    override suspend fun setNotesPulledUntil(macMs: Long) = prefs.edit().putLong(NOTES_PULLED, macMs).apply()

    override suspend fun pendingNotes(): List<JSONObject> = lock.withLock {
        // The tasks typed in before the Mac shared them go there once.
        if (!prefs.getBoolean(NOTES_SHARED, false)) {
            transcriptions.putTasks(transcriptions.tasks().filter { it.own && !it.deleted && !it.pending }.map { it.copy(pending = true) })
            prefs.edit().putBoolean(NOTES_SHARED, true).apply()
        }
        val items = transcriptions.taskItems(withDeleted = true)
        transcriptions.tasks().filter { it.own && it.pending }.map { it.copy(items = items[it.id].orEmpty()) }
            // A page opened a moment ago and still empty has nothing to share.
            .filter { it.deleted || it.heading.isNotEmpty() || it.voices.isNotEmpty() }
            .map(OwnTasks::toJson)
    }

    override suspend fun takeNote(json: JSONObject) = lock.withLock {
        val remote = OwnTasks.fromJson(json)
        val stored = transcriptions.tasks().firstOrNull { it.id == remote.id }
        val before = transcriptions.taskItems(withDeleted = true)[remote.id].orEmpty()
        val merged = if (stored == null) OwnTasks.Merged(remote, false) else OwnTasks.merge(stored.copy(items = before), remote)
        val task = merged.task
        transcriptions.putTasks(listOf(task.copy(pending = merged.pending, updatedMs = maxOf(stored?.updatedMs ?: 0L, task.updatedMs))))
        if (task.items != before) transcriptions.replaceTaskItems(task.id, task.items)
        publish()
    }

    override suspend fun pulledUntil(): Long {
        // The promises gained their words on the Mac: once, the whole list is pulled so the old records get them too.
        if (prefs.getInt(PULL_VERSION, 0) < PULL_RULES) prefs.edit().putLong(PULLED, 0).putInt(PULL_VERSION, PULL_RULES).apply()
        return prefs.getLong(PULLED, 0)
    }

    override suspend fun setPulledUntil(macMs: Long) = prefs.edit().putLong(PULLED, macMs).apply()

    override suspend fun take(record: PromiseRecord) = lock.withLock {
        val key = record.file ?: (Task.MEETING + record.record)
        val local = transcriptions.tasks().filter { it.source == Task.Source.Mac && it.record == record.record }.associateBy { it.id }
        val incoming = record.promises.map { p ->
            val remote = Task(
                id = "mac:${record.record}:${p.id}",
                key = key,
                source = Task.Source.Mac,
                who = p.who.takeIf { it.isNotBlank() },
                what = p.what,
                dueDate = p.dueDate?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                dueTime = null,
                atMs = p.atMs,
                done = p.done,
                updatedMs = p.updatedMs,
                record = record.record,
                title = record.title.takeIf { it.isNotBlank() },
                dateMs = record.dateMs,
                about = p.about,
                state = if (p.state == STATE_ACCEPTED) Task.State.Accepted else Task.State.Suggested,
                dir = p.dir?.let { d -> Task.Dir.entries.firstOrNull { it.name.equals(d, ignoreCase = true) } },
                deleted = p.state == STATE_REJECTED,
                doubt = p.doubt,
                doneHint = p.doneHint,
                quote = p.quote,
                quoteAtMs = p.quoteAtMs,
                body = p.body,
            )
            val mine = local[remote.id]
            when {
                // Gone from the Mac's list once and back now: that was the Mac's doing, not a choice made here.
                mine == null || mine.deleted && mine.updatedMs == 0L -> remote
                // Changed here and not on the Mac yet: those fields stay as set here, the rest comes from the Mac.
                mine.pending || mine.updatedMs > p.updatedMs -> remote.withEdits(mine)
                // Hidden here: stays hidden, the Mac's list does not bring it back.
                mine.deleted && p.state != STATE_ACCEPTED -> remote.copy(deleted = true, updatedMs = mine.updatedMs)
                // A Mac without suggestions says nothing about taking; the choice made here stays.
                p.state == null -> remote.copy(state = mine.state)
                else -> remote
            }.copy(pinned = mine?.pinned ?: false, voices = mine?.voices.orEmpty())
        }
        // The record's list replaces the old one: what is missing was taken back on the Mac.
        val gone = local.values.filter { t -> !t.deleted && incoming.none { it.id == t.id } }.map { it.copy(deleted = true, pending = false, updatedMs = 0) }
        transcriptions.putTasks(incoming + gone)
        // The Mac's own items of a list come before the phone's cutting of the text.
        record.promises.filter { it.items.isNotEmpty() }.forEach { transcriptions.addItemsIfNone("mac:${record.record}:${it.id}", it.items) }
        publish()
        if (incoming.any { it.state == Task.State.Suggested && !it.deleted && it.id !in local }) _arrived.tryEmit(key)
    }

    override suspend fun pending(): List<PromiseTick> =
        transcriptions.tasks().filter { it.pending && it.source == Task.Source.Mac && it.record != null }.map { t ->
            val state = when {
                t.deleted -> STATE_REJECTED
                t.state == Task.State.Accepted -> STATE_ACCEPTED
                else -> "suggested"
            }
            PromiseTick(t.record!!, t.id.substringAfter("mac:${t.record}:"), t.done, state, t.updatedMs, t.dueDate?.toString(), t.what, t.edits, t.body)
        }

    override suspend fun keepOnly(records: Set<String>) = lock.withLock {
        val gone = transcriptions.tasks().filter { it.source == Task.Source.Mac && !it.deleted && it.record != null && it.record !in records }
        if (gone.isNotEmpty()) {
            transcriptions.putTasks(gone.map { it.copy(deleted = true, pending = false, updatedMs = 0) })
            publish()
        }
    }

    override suspend fun sent(tick: PromiseTick) = lock.withLock {
        val id = "mac:${tick.record}:${tick.id}"
        transcriptions.tasks().firstOrNull { it.id == id && it.updatedMs == tick.updatedMs }
            ?.let { transcriptions.putTasks(listOf(it.copy(pending = false, edits = emptySet()))) }
        Unit
    }

    /** The Mac's version of a task with the fields changed here kept; an older phone remembered no fields, it changed done and state. */
    private fun Task.withEdits(mine: Task): Task {
        val e = mine.edits.ifEmpty { setOf(Task.EDIT_DONE, Task.EDIT_STATE) }
        return copy(
            done = if (Task.EDIT_DONE in e) mine.done else done,
            state = if (Task.EDIT_STATE in e) mine.state else state,
            deleted = if (Task.EDIT_STATE in e) mine.deleted else deleted,
            dueDate = if (Task.EDIT_DUE in e) mine.dueDate else dueDate,
            dueTime = if (Task.EDIT_DUE in e) mine.dueTime else dueTime,
            what = if (Task.EDIT_WHAT in e) mine.what else what,
            body = if (Task.EDIT_BODY in e) mine.body else body,
            updatedMs = mine.updatedMs,
            pending = true,
            edits = mine.edits,
        )
    }

    /** A task said as a list gets its items once; the user's ticks and added items stay. */
    private suspend fun publish() {
        val all = transcriptions.tasks()
        val fromMac = all.filter { it.source == Task.Source.Mac }.map { it.key }.toSet()
        // A call in the trash keeps its tasks for when it comes back, out of sight meanwhile.
        val trashed = transcriptions.trash().filterValues { !it.offloaded }.keys
        val shown = all.filter { !it.deleted && it.key !in trashed && (it.source == Task.Source.Mac || it.key !in fromMac) }
        var items = transcriptions.taskItems()
        // The user's own list is made on the page; only the words of a conversation are cut into items.
        val fresh = shown.filter { it.id !in items && !it.own }.mapNotNull { t -> Checklist.items(t.what).takeIf { it.isNotEmpty() }?.let { t.id to it } }
        if (fresh.isNotEmpty()) {
            fresh.forEach { (id, texts) -> transcriptions.addItemsIfNone(id, texts) }
            items = transcriptions.taskItems()
        }
        _tasks.value = shown.map { it.copy(items = items[it.id].orEmpty(), dir = it.dir ?: guessDir(it)) }.filter { it.dir != Task.Dir.Others }
        _voices.value = all.filter { !it.deleted }.flatMap { t -> t.voices.map { it to t.id } }.toMap()
    }

    /** Until the Mac says whose a task is: the user's own words, a promise of the other side of a call, or someone else's. */
    private fun guessDir(t: Task): Task.Dir {
        val who = t.who?.trim()
        val me = context.getString(R.string.side_me)
        return when {
            who == null || who.equals(me, ignoreCase = true) || who.equals(ME, ignoreCase = true) -> Task.Dir.Mine
            t.about?.trim()?.let { it.equals(me, ignoreCase = true) || it.equals(ME, ignoreCase = true) } == true -> Task.Dir.Theirs
            // An unnamed voice of a meeting may well be the user; they decide on the suggestion.
            t.meeting && !who.startsWith(VOICE, ignoreCase = true) -> Task.Dir.Others
            t.meeting -> Task.Dir.Mine
            else -> Task.Dir.Theirs
        }
    }

    private companion object {
        val log = Logger("TaskBook")
        const val PULLED = "pulled_until"
        const val NOTES_PULLED = "notes_pulled_until"
        const val NOTES_SHARED = "notes_shared"
        const val READ_VERSION = "read_version"
        const val PULL_VERSION = "pull_version"
        // Raised when the Mac's list says more than before, so everything is pulled again once.
        const val PULL_RULES = 3
        const val STATE_ACCEPTED = "accepted"
        const val STATE_REJECTED = "rejected"
        // How the Mac names the user and the voices it has no names for.
        const val ME = "я"
        const val VOICE = "голос"
        // Raised when the reading of days and hours changes, so old calls are read again.
        const val READ_RULES = 3
        // After a sentence end; the dash that opens the next reply goes with it.
        val SENTENCE = Regex("(?<=[.!?])\\s+")
    }
}
