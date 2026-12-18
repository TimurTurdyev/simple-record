package dev.timurt.simplerecord.macsync

import android.content.Context
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.text.SearchText
import dev.timurt.simplerecord.core.text.TranscriptSearch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Someone on a Mac record: a name from the voice book or the contacts (blank when only a number is known) and their numbers. */
data class MacPerson(val name: String, val numbers: List<String>)

/** A conversation the Mac has; [file] names the phone's file when the phone sent it, null for what the Mac recorded itself. */
data class MacRecord(
    val id: String,
    val file: String?,
    val title: String,
    val meeting: Boolean,
    val recordedMs: Long,
    val updatedMs: Long,
    val durationMs: Long,
    val people: List<MacPerson>,
) {
    companion object {
        // A Mac that does not say where a record came from: only a meeting can not be from the phone.
        fun fileOf(o: JSONObject): String? = when {
            !o.has("file") -> if (o.optString("kind") == "meeting") null else ""
            o.isNull("file") -> null
            else -> o.optString("file")
        }

        fun parsePeople(list: JSONArray?): List<MacPerson> =
            (0 until (list?.length() ?: 0)).mapNotNull { list!!.optJSONObject(it) }.map { p ->
                val numbers = p.optJSONArray("numbers")
                MacPerson(p.optString("name"), (0 until (numbers?.length() ?: 0)).map { numbers!!.optString(it) }.filter(String::isNotBlank))
            }

        /** null for a deleted record. */
        fun parse(o: JSONObject): MacRecord? {
            if (o.optBoolean("deleted")) return null
            return MacRecord(
                id = o.getString("id"),
                file = fileOf(o),
                title = o.optString("title"),
                meeting = o.optString("kind") == "meeting",
                recordedMs = o.optLong("recorded_ms"),
                updatedMs = o.optLong("updated_ms"),
                durationMs = (o.optDouble("duration", 0.0) * 1000).toLong(),
                people = parsePeople(o.optJSONArray("people")),
            )
        }
    }
}

/** A Mac record opened on the phone: what was said, the summary and the promises. */
data class MacRecordDetail(
    val record: MacRecord,
    val summary: String,
    val segments: List<RemoteTranscript.RemoteSegment>,
    val promises: List<PromiseRecord.Item>,
    /** Sizes of the call's parts as the Mac has them; empty when the Mac has no sound. */
    val audioParts: List<Long>,
    /** The slow work the Mac is doing on the record right now: "review", "summary". */
    val work: Set<String> = emptySet(),
) {
    companion object {
        fun parse(json: String): MacRecordDetail? = runCatching {
            val o = JSONObject(json)
            val segs = o.optJSONArray("segments") ?: JSONArray()
            MacRecordDetail(
                record = MacRecord(
                    id = o.getString("id"),
                    file = MacRecord.fileOf(o),
                    title = o.optString("title"),
                    meeting = o.optString("kind") == "meeting",
                    recordedMs = o.optLong("recorded_ms"),
                    updatedMs = o.optLong("updated_ms"),
                    durationMs = (o.optDouble("duration", 0.0) * 1000).toLong(),
                    people = MacRecord.parsePeople(o.optJSONArray("people")),
                ),
                summary = o.optString("summary"),
                segments = (0 until segs.length()).map { i ->
                    val s = segs.getJSONObject(i)
                    RemoteTranscript.RemoteSegment((s.getDouble("start") * 1000).toLong(), (s.getDouble("end") * 1000).toLong(), s.optString("speaker"), s.optString("text"))
                },
                promises = PromiseRecord.parse(JSONObject().put("record", o.getString("id")).put("promises", o.optJSONArray("promises") ?: JSONArray()))?.promises.orEmpty(),
                audioParts = when (val a = o.opt("audio")) {
                    is JSONArray -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optLong("size") }
                    // An older Mac sends the first part alone.
                    is JSONObject -> listOf(a.optLong("size"))
                    else -> emptyList()
                },
                work = o.optJSONObject("work")?.let { w -> w.keys().asSequence().filter { w.optString(it) == "running" }.toSet() }.orEmpty(),
            )
        }.getOrNull()
    }
}

/**
 * The Mac's list of records, kept on the phone so it shows without the Mac around. [records] are the ones the Mac
 * recorded itself; the phone's own calls are kept for their ids, which the Mac needs to delete one.
 */
class MacRecords(context: Context) {
    private val file = File(context.filesDir, "mac_records.json")
    private var since = 0L
    private var all: List<MacRecord> = emptyList()
    /** Records the Mac said were deleted: one that turns up again was brought back from its trash, not just edited. */
    private val gone = HashSet<String>()
    private val _records = MutableStateFlow(load())
    val records: StateFlow<List<MacRecord>> = _records.asStateFlow()
    private val _everything = MutableStateFlow(all)
    /** With the calls the phone sent: one taken off the phone is still there to read and hear. */
    val everything: StateFlow<List<MacRecord>> = _everything.asStateFlow()

    /** What a pull brought about the phone's own calls, by file name with the Mac's time: deleted everywhere, or back from the Mac's trash. */
    data class Changes(val deleted: List<Pair<String, Long>>, val restored: List<Pair<String, Long>>) {
        companion object {
            val NONE = Changes(emptyList(), emptyList())
        }
    }



    /** The Mac's id of the record of a call the phone sent, by the call's file name. */
    @Synchronized
    fun idOf(file: String): String? = all.firstOrNull { it.file == file }?.id

    fun pulled(): Boolean = since > 0

    /** The Mac's clock at the last pull; 0 for everything. */
    fun since(): Long = since

    /** Changes since the last pull: new and edited records replace theirs, deleted ones go. */
    @Synchronized
    fun take(list: JSONArray, now: Long): Changes {
        val byId = all.associateBy { it.id }.toMutableMap()
        val deleted = ArrayList<Pair<String, Long>>()
        val restored = ArrayList<Pair<String, Long>>()
        for (i in 0 until list.length()) {
            val o = list.optJSONObject(i) ?: continue
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: continue
            val record = MacRecord.parse(o)
            if (record == null) {
                // After the Mac empties its trash only the id is left; the file name is known from before.
                val name = MacRecord.fileOf(o)?.takeIf { it.isNotBlank() } ?: byId[id]?.file
                if (!name.isNullOrBlank()) deleted += name to o.optLong("updated_ms")
                byId.remove(id)
                gone += id
            } else {
                byId[id] = record
                if (gone.remove(id) && !record.file.isNullOrBlank()) restored += record.file to record.updatedMs
            }
        }
        publish(byId.values.toList())
        if (now > 0) since = now
        save()
        return Changes(deleted, restored)
    }

    @Synchronized
    fun clear() {
        publish(emptyList())
        gone.clear()
        since = 0
        file.delete()
    }

    private fun publish(list: List<MacRecord>) {
        all = list.sortedByDescending { it.recordedMs }
        _records.value = all.filter { it.file == null }
        _everything.value = all
    }

    private fun load(): List<MacRecord> = runCatching {
        if (!file.exists()) return emptyList()
        val o = JSONObject(file.readText())
        since = o.optLong("since")
        o.optJSONArray("gone")?.let { g -> (0 until g.length()).forEach { gone += g.optString(it) } }
        val list = o.optJSONArray("records") ?: JSONArray()
        all = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let(MacRecord::parse) }
        all.filter { it.file == null }
    }.onFailure { log.w(it) { "Mac records not read" } }.getOrDefault(emptyList())

    private fun save() {
        val list = JSONArray()
        all.forEach { r ->
            list.put(
                JSONObject().put("id", r.id).put("title", r.title).put("kind", if (r.meeting) "meeting" else "call").put("file", r.file ?: JSONObject.NULL)
                    .put("recorded_ms", r.recordedMs).put("updated_ms", r.updatedMs).put("duration", r.durationMs / 1000.0)
                    .put("people", JSONArray(r.people.map { JSONObject().put("name", it.name).put("numbers", JSONArray(it.numbers)) })),
            )
        }
        file.writeText(JSONObject().put("since", since).put("records", list).put("gone", JSONArray(gone.toList())).toString())
    }

    private companion object {
        val log = Logger("MacRecords")
    }
}

/**
 * The lines under one "## " heading of a Mac summary, list marks and bold dropped; empty when the summary has no
 * such part or says there is nothing in it.
 */
fun summarySection(summary: String, heading: String): List<String> {
    val out = ArrayList<String>()
    var inside = false
    for (raw in summary.lines()) {
        val line = raw.trim()
        if (line.startsWith("#")) {
            inside = line.trimStart('#').trim().equals(heading, ignoreCase = true)
            continue
        }
        if (!inside) continue
        val text = line.replace(LIST_MARK, "").replace("**", "").trim()
        if (text.isNotEmpty() && !NOTHING.matches(text)) out += text
    }
    return out
}

/** The parts of a Mac summary in order: each heading with its non-empty lines as written. */
fun summaryParts(summary: String): List<Pair<String, List<String>>> {
    val out = ArrayList<Pair<String, MutableList<String>>>()
    for (raw in summary.lines()) {
        val line = raw.trim()
        if (line.startsWith("#")) out += line.trimStart('#').trim() to ArrayList() else if (line.isNotEmpty()) out.lastOrNull()?.second?.add(line)
    }
    return out
}

/** Where the decisions, the unconfirmed ones and the open questions of a Mac summary were said, by the item's text as [SearchText.normalize] gives it. */
fun summaryTimes(summary: String, transcript: List<TranscriptSearch.Piece>): Map<String, Long> {
    val items = listOf("Договорились", "Возможно, договорились", "Не решили").flatMap { summarySection(summary, it) }
    val out = HashMap<String, Long>()
    items.zip(TranscriptSearch.find(items, transcript)).forEach { (item, at) -> if (at != null) out.putIfAbsent(SearchText.normalize(item), at) }
    return out
}

private val LIST_MARK = Regex("""^([-*\u2022]|\d+[.)])\s+""")
private val NOTHING = Regex("""^(ничего( конкретного)?|нет|nothing( specific)?|none)[.!]?$""", RegexOption.IGNORE_CASE)
