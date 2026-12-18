package dev.timurt.simplerecord.core.model

import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

/**
 * Something promised in a call or a meeting: by the Mac, which knows who promised what, or found by the phone
 * itself from a day and an hour in the text. [key] is the call's file name, or "meeting:" and the Mac's record for
 * a meeting recorded on the Mac; [atMs] is where it was said. [who] is null when nobody is known. [record] and
 * [title] come from the Mac. [pending] marks a tick made here that the Mac has not taken yet.
 */
data class Task(
    val id: String,
    val key: String,
    val source: Source,
    val who: String?,
    val what: String,
    val dueDate: LocalDate?,
    val dueTime: LocalTime?,
    val atMs: Long?,
    val done: Boolean = false,
    val deleted: Boolean = false,
    val updatedMs: Long = 0,
    val pending: Boolean = false,
    val record: String? = null,
    val title: String? = null,
    val dateMs: Long? = null,
    /** A third person the task is about: "передам Саше", "уточню у Валеры". */
    val about: String? = null,
    /** Items of a task that is a list, ticked off one by one; empty for an ordinary task. */
    val items: List<Item> = emptyList(),
    /** Found in a conversation, a task waits for the user to take it into the list. */
    val state: State = State.Suggested,
    /** Whose task it is; null until the Mac or the phone has worked it out. */
    val dir: Dir? = null,
    /** The Mac's closer look doubts this is a task; it waits folded away until the user decides. */
    val doubt: Boolean = false,
    /** A later record on the same topic sounds like this is done; the task stays open until the user says so. */
    val doneHint: DoneHint? = null,
    /** Fields changed here that the Mac has not got yet ([EDIT_DONE] and the others); only they go to it, so its own changes to the rest stay. */
    val edits: Set<String> = emptySet(),
    /** The words of the promise as the Mac found them, and where they start. */
    val quote: String? = null,
    val quoteAtMs: Long? = null,
    /** What the user wrote under the title, as in a note. */
    val body: String = "",
    val pinned: Boolean = false,
    /** The topic the user put their own task on; a conversation's task is on its record's topic. */
    val topic: String? = null,
    /** Numbers of the person the user's own task is about; the name is [who]. */
    val numbers: List<String> = emptyList(),
    /** Voice notes recorded into the task, by file key. */
    val voices: List<String> = emptyList(),
    /** When each field of the user's own task last changed ([FIELD_TITLE] and the others), for merging with the Mac. */
    val changed: Map<String, Long> = emptyMap(),
) {
    /** [id] stays with the item when the list is reordered or merged; a removed item stays [deleted] for the Mac to learn. */
    data class Item(val index: Int, val text: String, val done: Boolean, val id: String = "", val updatedMs: Long = 0, val deleted: Boolean = false)

    /** Where it was said: the Mac's record id, the time in it, and the words. */
    data class DoneHint(val record: String, val atMs: Long?, val quote: String) {
        fun toJson(): String = JSONObject().put("record", record).put("at_ms", atMs ?: JSONObject.NULL).put("quote", quote).toString()

        companion object {
            fun parse(o: JSONObject?): DoneHint? = o?.let {
                val record = it.optString("record")
                val quote = it.optString("quote")
                if (record.isBlank() || quote.isBlank()) null
                else DoneHint(record, if (it.has("at_ms") && !it.isNull("at_ms")) it.getLong("at_ms") else null, quote)
            }

            fun parse(json: String?): DoneHint? = json?.let { runCatching { parse(JSONObject(it)) }.getOrNull() }
        }
    }

    enum class State { Suggested, Accepted }

    /** [Mine] - the user does it, [Theirs] - promised to the user, [Others] - between other people. */
    enum class Dir { Mine, Theirs, Others }

    val meeting: Boolean get() = key.startsWith(MEETING)

    val own: Boolean get() = source == Source.Own

    /** The title, or the first words of the note when it has none. */
    val heading: String
        get() = what.ifBlank { body.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty() }.ifBlank { items.firstOrNull { !it.deleted }?.text.orEmpty() }.trim()

    /** [who], unless the Mac knows them only as an unnamed voice ("голос 2"), which says nothing to the user. */
    val person: String? get() = who?.takeUnless { VOICE.matches(it.trim()) }

    companion object {
        const val MEETING = "meeting:"
        const val OWN = "own:"
        const val EDIT_DONE = "done"
        const val EDIT_STATE = "state"
        const val EDIT_DUE = "due"
        const val EDIT_WHAT = "what"
        const val EDIT_BODY = "body"
        const val FIELD_TITLE = "title"
        const val FIELD_BODY = "body"
        const val FIELD_ITEMS = "items"
        const val FIELD_DUE = "due"
        const val FIELD_DONE = "done"
        const val FIELD_DELETED = "deleted"
        const val FIELD_PINNED = "pinned"
        const val FIELD_TOPIC = "topic"
        const val FIELD_PERSON = "person"
        private val VOICE = Regex("""(голос|voice)\s*\d+""", RegexOption.IGNORE_CASE)
    }

    /** [Own] - typed in by the user. */
    enum class Source { Phone, Mac, Own }
}
