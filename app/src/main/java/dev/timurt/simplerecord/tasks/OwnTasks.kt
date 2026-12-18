package dev.timurt.simplerecord.tasks

import dev.timurt.simplerecord.core.model.Task
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import java.util.Locale

/**
 * The user's own tasks as the Mac shares them (`/tasks` in phone-sync.md): the JSON both sides speak, and the
 * merge of the two versions of one task. Each field carries the time of its last change; the later side wins.
 */
object OwnTasks {
    val FIELDS = listOf(
        Task.FIELD_TITLE, Task.FIELD_BODY, Task.FIELD_ITEMS, Task.FIELD_DUE, Task.FIELD_DONE, Task.FIELD_DELETED, Task.FIELD_PINNED,
        Task.FIELD_TOPIC, Task.FIELD_PERSON,
    )

    /** [pending]: the phone has something newer than the Mac's version and sends it again. */
    data class Merged(val task: Task, val pending: Boolean)

    fun toJson(t: Task): JSONObject {
        val touched = t.updatedMs.takeIf { it > 0 } ?: t.dateMs ?: 0L
        // A task made before the times were kept: every field counts as changed when the task was last touched.
        val changed = t.changed.ifEmpty { FIELDS.associateWith { touched } }.filterKeys { it in FIELDS }
        val items = t.items.map {
            JSONObject().put("id", it.id).put("text", it.text).put("done", it.done).put("deleted", it.deleted)
                .put("updated_ms", it.updatedMs.takeIf { ms -> ms > 0 } ?: touched)
        }
        return JSONObject()
            .put("id", t.id.removePrefix(Task.OWN))
            .put("title", t.what)
            .put("body", t.body)
            .put("items", JSONArray(items))
            .put("due_date", t.dueDate?.toString() ?: JSONObject.NULL)
            .put("due_time", t.dueTime?.takeIf { t.dueDate != null }?.let { String.format(Locale.ROOT, "%02d:%02d", it.hour, it.minute) } ?: JSONObject.NULL)
            .put("done", t.done)
            .put("deleted", t.deleted)
            .put("pinned", t.pinned)
            .put("topic", t.topic ?: JSONObject.NULL)
            .put("person", t.who?.let { JSONObject().put("name", it).put("numbers", JSONArray(t.numbers)) } ?: JSONObject.NULL)
            .put("created_ms", t.dateMs ?: touched)
            .put("changed_ms", JSONObject(changed))
    }

    fun fromJson(o: JSONObject): Task {
        val person = o.optJSONObject("person")
        val changed = o.optJSONObject("changed_ms")?.let { c -> c.keys().asSequence().filter { it in FIELDS }.associateWith { c.optLong(it) } }.orEmpty()
        val items = o.optJSONArray("items")?.let { a ->
            (0 until a.length()).map { i ->
                val it = a.getJSONObject(i)
                Task.Item(i, it.optString("text"), it.optBoolean("done"), it.getString("id"), it.optLong("updated_ms"), it.optBoolean("deleted"))
            }
        }.orEmpty()
        val due = o.text("due_date")?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        return Task(
            id = Task.OWN + o.getString("id"),
            key = Task.OWN,
            source = Task.Source.Own,
            who = person?.text("name")?.takeIf { it.isNotBlank() },
            what = o.optString("title"),
            dueDate = due,
            dueTime = o.text("due_time")?.takeIf { due != null }?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
            atMs = null,
            done = o.optBoolean("done"),
            deleted = o.optBoolean("deleted"),
            updatedMs = changed.values.maxOrNull() ?: 0L,
            dateMs = o.optLong("created_ms").takeIf { it > 0 },
            items = items,
            state = Task.State.Accepted,
            dir = Task.Dir.Mine,
            body = o.optString("body"),
            pinned = o.optBoolean("pinned"),
            topic = o.text("topic"),
            numbers = person?.optJSONArray("numbers")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(),
            changed = changed,
        )
    }

    /**
     * The phone's version of a task and the Mac's, field by field: the later change wins; at the same time a
     * deletion wins, otherwise the Mac's value stands. Items merge by id the same way; their order comes from the
     * side that changed the list later. What only the phone knows, like its voice notes, stays.
     */
    fun merge(local: Task, remote: Task): Merged {
        val l = local.changed
        val r = remote.changed
        fun mine(field: String) = (l[field] ?: 0L) > (r[field] ?: 0L)
        val deletedTie = (l[Task.FIELD_DELETED] ?: 0L) == (r[Task.FIELD_DELETED] ?: 0L) && (l[Task.FIELD_DELETED] ?: 0L) > 0
        val task = local.copy(
            what = if (mine(Task.FIELD_TITLE)) local.what else remote.what,
            body = if (mine(Task.FIELD_BODY)) local.body else remote.body,
            items = mergeItems(local.items, remote.items, localOrder = mine(Task.FIELD_ITEMS)),
            dueDate = if (mine(Task.FIELD_DUE)) local.dueDate else remote.dueDate,
            dueTime = if (mine(Task.FIELD_DUE)) local.dueTime else remote.dueTime,
            done = if (mine(Task.FIELD_DONE)) local.done else remote.done,
            deleted = when {
                mine(Task.FIELD_DELETED) -> local.deleted
                deletedTie -> local.deleted || remote.deleted
                else -> remote.deleted
            },
            pinned = if (mine(Task.FIELD_PINNED)) local.pinned else remote.pinned,
            topic = if (mine(Task.FIELD_TOPIC)) local.topic else remote.topic,
            who = if (mine(Task.FIELD_PERSON)) local.who else remote.who,
            numbers = if (mine(Task.FIELD_PERSON)) local.numbers else remote.numbers,
            dateMs = listOfNotNull(local.dateMs, remote.dateMs).minOrNull(),
            changed = FIELDS.associateWith { maxOf(l[it] ?: 0L, r[it] ?: 0L) }.filterValues { it > 0 },
        )
        val theirs = remote.items.associateBy { it.id }
        val newerItem = local.items.any { li -> theirs[li.id].let { it == null || li.updatedMs > it.updatedMs } }
        return Merged(task, FIELDS.any(::mine) || newerItem)
    }

    private fun mergeItems(local: List<Task.Item>, remote: List<Task.Item>, localOrder: Boolean): List<Task.Item> {
        val mine = local.associateBy { it.id }
        val theirs = remote.associateBy { it.id }
        val (first, second) = if (localOrder) local to remote else remote to local
        return (first + second).map { it.id }.distinct().map { id ->
            val a = mine[id]
            val b = theirs[id]
            when {
                a == null -> b!!
                b == null -> a
                a.updatedMs > b.updatedMs -> a
                a.updatedMs < b.updatedMs -> b
                a.deleted -> a
                else -> b
            }
        }.mapIndexed { i, it -> it.copy(index = i) }
    }

    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name)
}
