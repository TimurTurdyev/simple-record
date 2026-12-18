package dev.timurt.simplerecord.transcription.data

import dev.timurt.simplerecord.core.model.Mark
import dev.timurt.simplerecord.core.model.RecordTopic
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.model.Topic
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.text.SearchText
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.transcription.engine.Side
import dev.timurt.simplerecord.transcription.engine.Word
import dev.timurt.simplerecord.transcription.voice.VoicePrint
import java.nio.ByteBuffer
import java.nio.ByteOrder
import dev.timurt.simplerecord.transcription.engine.Words

enum class JobState { Queued, Running, Done, Failed }

/** Why a transcription failed; stored by name, shown as text by the UI. */
enum class JobError { NoModel, Audio, Crashed, Engine }

/** A call waiting for or done with transcription. [key] is the file name of the call's first part. */
data class TranscriptJob(
    val key: String,
    val parts: List<String>,
    val durationSec: Double,
    val state: JobState,
    val progress: Float,
    val error: JobError?,
    val attempts: Int,
    val number: String? = null,
)

/**
 * Transcripts and the work queue in one SQLite file. Shared by the app and the `:asr` process;
 * WAL lets one write while the other reads.
 */
/** What the app knows about a call beyond its transcript. [userSpam] overrides the rules once the user said so. */
data class CallLabel(
    val key: String,
    val spam: Boolean,
    val reasons: List<String>,
    val spamAtMs: Long,
    val userSpam: Boolean?,
    val starred: Boolean,
    /** Set by the user, mostly for voice notes; the file name stays the key. */
    val title: String? = null,
    /** Calls joined in one recording: a second call or a conference. Null when it was one call. */
    val parties: Int? = null,
    /** The other side of a call without a number, as the messenger named it. */
    val peer: String? = null,
) {
    val isSpam: Boolean get() = userSpam ?: spam
}

class TranscriptStore(context: Context) : SQLiteOpenHelper(context, "transcripts.db", null, 21) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE jobs (
                key TEXT PRIMARY KEY, parts TEXT NOT NULL, duration_sec REAL NOT NULL DEFAULT 0,
                state INTEGER NOT NULL, progress REAL NOT NULL DEFAULT 0, error TEXT,
                attempts INTEGER NOT NULL DEFAULT 0, priority INTEGER NOT NULL DEFAULT 0, updated_ms INTEGER NOT NULL, number TEXT)""",
        )
        db.execSQL(
            """CREATE TABLE segments (
                key TEXT NOT NULL, idx INTEGER NOT NULL, start_ms INTEGER NOT NULL, end_ms INTEGER NOT NULL,
                text TEXT NOT NULL, words TEXT NOT NULL, side INTEGER, PRIMARY KEY (key, idx))""",
        )
        createSearch(db)
        createLabels(db)
        createMarks(db)
        createDictionary(db)
        createTasks(db)
        createPrints(db)
        createTaskItems(db)
        createTrash(db)
        createTopics(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createLabels(db) else if (oldVersion < 3) db.execSQL("ALTER TABLE labels ADD COLUMN title TEXT")
        if (oldVersion < 3) {
            createMarks(db)
        } else {
            if (oldVersion < 4) db.execSQL("ALTER TABLE marks ADD COLUMN note TEXT")
            if (oldVersion < 5) {
                db.execSQL("ALTER TABLE marks ADD COLUMN id TEXT")
                db.execSQL("ALTER TABLE marks ADD COLUMN created_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE marks ADD COLUMN updated_ms INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE marks ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
                val now = System.currentTimeMillis()
                db.execSQL("UPDATE marks SET id = lower(hex(randomblob(16))), created_ms = ?, updated_ms = ? WHERE id IS NULL", arrayOf<Any>(now, now))
            }
        }
        if (oldVersion < 6) {
            db.execSQL("ALTER TABLE segments ADD COLUMN side INTEGER")
            // Labels made by the first upgrade step above already have the column.
            if (oldVersion >= 2) db.execSQL("ALTER TABLE labels ADD COLUMN parties INTEGER")
        }
        if (oldVersion < 7) db.execSQL("ALTER TABLE jobs ADD COLUMN number TEXT")
        if (oldVersion < 8) createDictionary(db)
        if (oldVersion < 9) createTasks(db)
        if (oldVersion < 10) createPrints(db)
        // Tasks made by the step above already have the column.
        if (oldVersion in 9..10) db.execSQL("ALTER TABLE tasks ADD COLUMN about TEXT")
        if (oldVersion < 12) createTaskItems(db)
        if (oldVersion in 9..12) {
            db.execSQL("ALTER TABLE tasks ADD COLUMN state TEXT")
            db.execSQL("ALTER TABLE tasks ADD COLUMN dir TEXT")
            // What the user already ticked was clearly theirs to do; the rest is offered again.
            db.execSQL("UPDATE tasks SET state = 'accepted' WHERE done = 1")
        }
        if (oldVersion < 14) createTrash(db)
        if (oldVersion < 15) {
            db.execSQL("DROP TABLE IF EXISTS search")
            createSearch(db)
            db.rawQuery("SELECT DISTINCT key FROM segments", null).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }.forEach { index(db, it) }
        }
        if (oldVersion < 16) createTopics(db)
        // Tasks made by createTasks at version 9 or later already have the column once it is in createTasks.
        if (oldVersion in 9..16) db.execSQL("ALTER TABLE tasks ADD COLUMN doubt INTEGER NOT NULL DEFAULT 0")
        if (oldVersion in 9..17) db.execSQL("ALTER TABLE tasks ADD COLUMN done_hint TEXT")
        if (oldVersion in 9..18) {
            db.execSQL("ALTER TABLE tasks ADD COLUMN edits TEXT")
            db.execSQL("ALTER TABLE tasks ADD COLUMN quote TEXT")
            db.execSQL("ALTER TABLE tasks ADD COLUMN quote_at_ms INTEGER")
        }
        if (oldVersion in 9..19) {
            listOf("body TEXT", "pinned INTEGER NOT NULL DEFAULT 0", "topic TEXT", "numbers TEXT", "voices TEXT", "changed TEXT")
                .forEach { db.execSQL("ALTER TABLE tasks ADD COLUMN $it") }
        }
        // Labels made by the first upgrade step above already have the column.
        if (oldVersion in 2..20) db.execSQL("ALTER TABLE labels ADD COLUMN peer TEXT")
        if (oldVersion in 12..19) {
            db.execSQL("ALTER TABLE task_items ADD COLUMN id TEXT")
            db.execSQL("ALTER TABLE task_items ADD COLUMN updated_ms INTEGER NOT NULL DEFAULT 0")
            db.execSQL("ALTER TABLE task_items ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
            db.execSQL("UPDATE task_items SET id = lower(hex(randomblob(16))) WHERE id IS NULL")
        }
    }

    /** Topics as the Mac has them too, and which topic each record is on, by the key its tasks use. */
    private fun createTopics(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS topics (
                id TEXT PRIMARY KEY, name TEXT NOT NULL, people TEXT NOT NULL, archived INTEGER NOT NULL,
                deleted INTEGER NOT NULL, updated_ms INTEGER NOT NULL, pending INTEGER NOT NULL)""",
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS record_topics (key TEXT PRIMARY KEY, topic TEXT, suggested TEXT, updated_ms INTEGER NOT NULL, pending INTEGER NOT NULL)")
    }

    fun topics(): List<Topic> =
        readableDatabase.rawQuery("SELECT id, name, people, archived, deleted, updated_ms, pending FROM topics", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val people = runCatching { JSONArray(c.getString(2)) }.getOrDefault(JSONArray())
                    add(
                        Topic(
                            c.getString(0), c.getString(1), (0 until people.length()).mapNotNull { people.optJSONObject(it) }.map(Topic.Person::parse),
                            archived = c.getInt(3) != 0, deleted = c.getInt(4) != 0, updatedMs = c.getLong(5), pending = c.getInt(6) != 0,
                        ),
                    )
                }
            }
        }

    fun putTopics(topics: Collection<Topic>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            topics.forEach { t ->
                db.insertWithOnConflict("topics", null, ContentValues().apply {
                    put("id", t.id)
                    put("name", t.name)
                    put("people", JSONArray(t.people.map { it.toJson() }).toString())
                    put("archived", if (t.archived) 1 else 0)
                    put("deleted", if (t.deleted) 1 else 0)
                    put("updated_ms", t.updatedMs)
                    put("pending", if (t.pending) 1 else 0)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** The Mac took this version of the topic; a newer change made meanwhile stays to be sent. */
    fun topicSent(id: String, updatedMs: Long) {
        writableDatabase.execSQL("UPDATE topics SET pending = 0 WHERE id = ? AND updated_ms = ?", arrayOf<Any>(id, updatedMs))
    }

    fun recordTopics(): Map<String, RecordTopic> =
        readableDatabase.rawQuery("SELECT key, topic, suggested, updated_ms, pending FROM record_topics", null).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    put(c.getString(0), RecordTopic(c.getString(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) != 0))
                }
            }
        }

    fun putRecordTopic(entry: RecordTopic) {
        writableDatabase.insertWithOnConflict("record_topics", null, ContentValues().apply {
            put("key", entry.key)
            put("topic", entry.topic)
            put("suggested", entry.suggested)
            put("updated_ms", entry.updatedMs)
            put("pending", if (entry.pending) 1 else 0)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** A change made here meanwhile stays pending; otherwise the row takes the topic the Mac settled on. */
    fun recordTopicSent(key: String, updatedMs: Long, macTopic: String?) {
        writableDatabase.execSQL(
            "UPDATE record_topics SET pending = 0, topic = ? WHERE key = ? AND updated_ms = ?",
            arrayOf<Any?>(macTopic, key, updatedMs),
        )
    }

    /** The words of a transcript and, in the same order, their bases, so a search finds the other forms of a word. */
    private fun createSearch(db: SQLiteDatabase) {
        db.execSQL("CREATE VIRTUAL TABLE search USING fts4(key, body, stems, notindexed=key)")
    }

    /**
     * Calls the user put in the trash: their text stays until the files are gone for good. [scope] is "here",
     * "everywhere", or "offloaded" for a call taken off the phone for good that the Mac still has.
     */
    private fun createTrash(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS trash (key TEXT PRIMARY KEY, trashed_ms INTEGER NOT NULL, scope TEXT NOT NULL)")
        // Deletions and restorations the Mac has not been told about yet, by the call's file name.
        db.execSQL("CREATE TABLE IF NOT EXISTS mac_ops (key TEXT PRIMARY KEY, deleted INTEGER NOT NULL, updated_ms INTEGER NOT NULL)")
    }

    data class MacOp(val key: String, val deleted: Boolean, val updatedMs: Long)

    fun macOps(): List<MacOp> =
        readableDatabase.rawQuery("SELECT key, deleted, updated_ms FROM mac_ops", null).use { c ->
            buildList { while (c.moveToNext()) add(MacOp(c.getString(0), c.getInt(1) != 0, c.getLong(2))) }
        }

    fun putMacOps(keys: Collection<String>, deleted: Boolean, atMs: Long) {
        keys.forEach { key ->
            writableDatabase.insertWithOnConflict("mac_ops", null, ContentValues().apply {
                put("key", key)
                put("deleted", if (deleted) 1 else 0)
                put("updated_ms", atMs)
            }, SQLiteDatabase.CONFLICT_REPLACE)
        }
    }

    /** The Mac took [op]; a newer change made meanwhile stays to be sent. */
    fun macOpSent(op: MacOp) {
        writableDatabase.delete("mac_ops", "key = ? AND updated_ms = ?", arrayOf(op.key, op.updatedMs.toString()))
    }

    data class TrashEntry(val key: String, val trashedMs: Long, val scope: String) {
        val everywhere: Boolean get() = scope == SCOPE_EVERYWHERE
        val offloaded: Boolean get() = scope == SCOPE_OFFLOADED
    }

    fun trash(): Map<String, TrashEntry> =
        readableDatabase.rawQuery("SELECT key, trashed_ms, scope FROM trash", null).use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), TrashEntry(c.getString(0), c.getLong(1), c.getString(2))) }
        }

    fun putTrash(keys: Collection<String>, scope: String, atMs: Long) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            keys.forEach { key ->
                db.insertWithOnConflict("trash", null, ContentValues().apply {
                    put("key", key)
                    put("trashed_ms", atMs)
                    put("scope", scope)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun dropTrash(keys: Collection<String>) {
        keys.forEach { writableDatabase.delete("trash", "key = ?", arrayOf(it)) }
    }

    private fun createTaskItems(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS task_items (task_id TEXT NOT NULL, idx INTEGER NOT NULL, text TEXT NOT NULL,
                done INTEGER NOT NULL DEFAULT 0, id TEXT, updated_ms INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0,
                PRIMARY KEY (task_id, idx))""",
        )
    }

    /** Items of every task; removed ones only with [withDeleted], for the Mac to learn of them. */
    fun taskItems(withDeleted: Boolean = false): Map<String, List<Task.Item>> =
        readableDatabase.rawQuery(
            "SELECT task_id, idx, text, done, id, updated_ms, deleted FROM task_items" + (if (withDeleted) "" else " WHERE deleted = 0") + " ORDER BY task_id, idx",
            null,
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(c.getString(0) to Task.Item(c.getInt(1), c.getString(2), c.getInt(3) != 0, c.getString(4).orEmpty(), c.getLong(5), c.getInt(6) != 0))
                }
            }
        }.groupBy({ it.first }, { it.second })

    /** Writes the whole list of [taskId] in its order, removed items included. */
    fun replaceItems(taskId: String, items: List<Task.Item>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("task_items", "task_id = ?", arrayOf(taskId))
            items.forEachIndexed { i, it ->
                db.execSQL(
                    "INSERT INTO task_items (task_id, idx, text, done, id, updated_ms, deleted) VALUES (?, ?, ?, ?, ?, ?, ?)",
                    arrayOf<Any>(taskId, i, it.text, if (it.done) 1 else 0, it.id, it.updatedMs, if (it.deleted) 1 else 0),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Items for a task that has none yet; a list the user already ticked stays as it is. */
    fun addItemsIfNone(taskId: String, texts: List<String>) {
        val db = writableDatabase
        val has = db.rawQuery("SELECT 1 FROM task_items WHERE task_id = ? LIMIT 1", arrayOf(taskId)).use { it.moveToFirst() }
        if (has) return
        texts.forEachIndexed { i, t ->
            db.execSQL("INSERT INTO task_items (task_id, idx, text, id) VALUES (?, ?, ?, lower(hex(randomblob(16))))", arrayOf<Any>(taskId, i, t))
        }
    }

    private fun createPrints(db: SQLiteDatabase) {
        // An empty vector marks a call that gives no print: mixed channels, too little speech, several people.
        db.execSQL("CREATE TABLE IF NOT EXISTS voice_prints (key TEXT PRIMARY KEY, number TEXT, vector BLOB NOT NULL, seconds REAL NOT NULL)")
    }

    fun putPrint(key: String, number: String?, vector: FloatArray, seconds: Double) {
        val bytes = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { vector.forEach { putFloat(it) } }.array()
        writableDatabase.insertWithOnConflict("voice_prints", null, ContentValues().apply {
            put("key", key)
            put("number", number)
            put("vector", bytes)
            put("seconds", seconds)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun prints(): List<VoicePrint> =
        readableDatabase.rawQuery("SELECT key, number, vector, seconds FROM voice_prints WHERE length(vector) > 0", null).use { c ->
            buildList {
                while (c.moveToNext()) {
                    val buffer = ByteBuffer.wrap(c.getBlob(2)).order(ByteOrder.LITTLE_ENDIAN)
                    add(VoicePrint(c.getString(0), c.getString(1), FloatArray(buffer.remaining() / 4) { buffer.float }, c.getDouble(3)))
                }
            }
        }

    /** Finished calls with a known number that were not looked at for a voice print yet. */
    fun jobsWithoutPrint(): List<TranscriptJob> {
        val have = readableDatabase.rawQuery("SELECT key FROM voice_prints", null).use { c -> buildSet { while (c.moveToNext()) add(c.getString(0)) } }
        return jobs().filter { it.state == JobState.Done && it.number != null && it.key !in have }
    }

    /** Numbers for jobs queued before the queue kept them. */
    fun fillNumbers(numbers: Map<String, String>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            numbers.forEach { (key, number) -> db.execSQL("UPDATE jobs SET number = ? WHERE key = ? AND number IS NULL", arrayOf(number, key)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun createTasks(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS tasks (id TEXT PRIMARY KEY, key TEXT NOT NULL, source TEXT NOT NULL, who TEXT,
                what TEXT NOT NULL, due_date TEXT, due_time TEXT, at_ms INTEGER, done INTEGER NOT NULL DEFAULT 0,
                deleted INTEGER NOT NULL DEFAULT 0, updated_ms INTEGER NOT NULL DEFAULT 0, pending INTEGER NOT NULL DEFAULT 0,
                record TEXT, title TEXT, date_ms INTEGER, about TEXT, state TEXT, dir TEXT, doubt INTEGER NOT NULL DEFAULT 0, done_hint TEXT,
                edits TEXT, quote TEXT, quote_at_ms INTEGER, body TEXT, pinned INTEGER NOT NULL DEFAULT 0, topic TEXT, numbers TEXT, voices TEXT,
                changed TEXT)""",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS tasks_key ON tasks (key)")
        // Calls the phone has looked through for days and hours, so each transcript is read once.
        db.execSQL("CREATE TABLE IF NOT EXISTS task_scans (key TEXT PRIMARY KEY)")
    }

    fun tasks(): List<Task> =
        readableDatabase.rawQuery(
            "SELECT id, key, source, who, what, due_date, due_time, at_ms, done, deleted, updated_ms, pending, record, title, date_ms, about, state, dir, doubt, done_hint, edits, quote, quote_at_ms, body, pinned, topic, numbers, voices, changed FROM tasks",
            null,
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        Task(
                            id = c.getString(0),
                            key = c.getString(1),
                            source = when (c.getString(2)) {
                                "mac" -> Task.Source.Mac
                                "own" -> Task.Source.Own
                                else -> Task.Source.Phone
                            },
                            who = c.getString(3),
                            what = c.getString(4),
                            dueDate = c.getString(5)?.let { runCatching { LocalDate.parse(it) }.getOrNull() },
                            dueTime = c.getString(6)?.let { runCatching { LocalTime.parse(it) }.getOrNull() },
                            atMs = if (c.isNull(7)) null else c.getLong(7),
                            done = c.getInt(8) != 0,
                            deleted = c.getInt(9) != 0,
                            updatedMs = c.getLong(10),
                            pending = c.getInt(11) != 0,
                            record = c.getString(12),
                            title = c.getString(13),
                            dateMs = if (c.isNull(14)) null else c.getLong(14),
                            about = c.getString(15),
                            state = if (c.getString(16) == "accepted") Task.State.Accepted else Task.State.Suggested,
                            dir = c.getString(17)?.let { d -> Task.Dir.entries.firstOrNull { it.name.equals(d, ignoreCase = true) } },
                            doubt = c.getInt(18) != 0,
                            doneHint = Task.DoneHint.parse(c.getString(19)),
                            edits = c.getString(20)?.split(',')?.filter { it.isNotBlank() }?.toSet().orEmpty(),
                            quote = c.getString(21),
                            quoteAtMs = if (c.isNull(22)) null else c.getLong(22),
                            body = c.getString(23).orEmpty(),
                            pinned = c.getInt(24) != 0,
                            topic = c.getString(25),
                            numbers = c.getString(26)?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
                            voices = c.getString(27)?.split(',')?.filter { it.isNotBlank() }.orEmpty(),
                            changed = c.getString(28)?.let { json ->
                                runCatching { JSONObject(json).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } } }.getOrNull()
                            }.orEmpty(),
                        ),
                    )
                }
            }
        }

    /** Writes [tasks] over the ones with the same ids. */
    fun putTasks(tasks: List<Task>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            tasks.forEach { t ->
                db.insertWithOnConflict("tasks", null, ContentValues().apply {
                    put("id", t.id)
                    put("key", t.key)
                    put("source", t.source.name.lowercase())
                    put("who", t.who)
                    put("what", t.what)
                    put("due_date", t.dueDate?.toString())
                    put("due_time", t.dueTime?.toString())
                    if (t.atMs == null) putNull("at_ms") else put("at_ms", t.atMs)
                    put("done", if (t.done) 1 else 0)
                    put("deleted", if (t.deleted) 1 else 0)
                    put("updated_ms", t.updatedMs)
                    put("pending", if (t.pending) 1 else 0)
                    put("record", t.record)
                    put("title", t.title)
                    if (t.dateMs == null) putNull("date_ms") else put("date_ms", t.dateMs)
                    put("about", t.about)
                    put("state", t.state.name.lowercase())
                    put("dir", t.dir?.name?.lowercase())
                    put("doubt", if (t.doubt) 1 else 0)
                    put("done_hint", t.doneHint?.toJson())
                    put("edits", t.edits.takeIf { it.isNotEmpty() }?.joinToString(","))
                    put("quote", t.quote)
                    if (t.quoteAtMs == null) putNull("quote_at_ms") else put("quote_at_ms", t.quoteAtMs)
                    put("body", t.body.ifEmpty { null })
                    put("pinned", if (t.pinned) 1 else 0)
                    put("topic", t.topic)
                    put("numbers", t.numbers.takeIf { it.isNotEmpty() }?.joinToString(","))
                    put("voices", t.voices.takeIf { it.isNotEmpty() }?.joinToString(","))
                    put("changed", t.changed.takeIf { it.isNotEmpty() }?.let { JSONObject(it).toString() })
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Finished transcripts the phone has not looked through for tasks yet. */
    fun unscannedForTasks(): List<String> =
        readableDatabase.rawQuery(
            "SELECT j.key FROM jobs j LEFT JOIN task_scans s ON s.key = j.key WHERE j.state = ? AND s.key IS NULL",
            arrayOf(JobState.Done.ordinal.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    /** Every transcript gets read for tasks again, after the way of reading them changed. */
    fun forgetTaskScans() {
        writableDatabase.delete("task_scans", null, null)
    }

    fun markScannedForTasks(key: String) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO task_scans (key) VALUES (?)", arrayOf(key))
    }

    private fun createDictionary(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS dictionary (key TEXT PRIMARY KEY, word TEXT NOT NULL, stem TEXT NOT NULL,
                kind TEXT NOT NULL, source TEXT NOT NULL, created_ms INTEGER NOT NULL, updated_ms INTEGER NOT NULL,
                deleted INTEGER NOT NULL DEFAULT 0)""",
        )
    }

    /** [withDeleted] for the Mac, so a word deleted here is deleted there too. */
    fun dictionary(withDeleted: Boolean = false): List<DictionaryWord> =
        readableDatabase.rawQuery(
            "SELECT key, word, stem, kind, source, created_ms, updated_ms, deleted FROM dictionary" +
                (if (withDeleted) "" else " WHERE deleted = 0") + " ORDER BY key",
            null,
        ).use { c ->
            buildList {
                while (c.moveToNext()) {
                    add(
                        DictionaryWord(
                            key = c.getString(0),
                            word = c.getString(1),
                            stem = c.getString(2),
                            kind = DictionaryWord.Kind.entries.firstOrNull { it.wire == c.getString(3) } ?: DictionaryWord.Kind.Term,
                            source = DictionaryWord.Source.entries.firstOrNull { it.wire == c.getString(4) } ?: DictionaryWord.Source.Manual,
                            createdMs = c.getLong(5),
                            updatedMs = c.getLong(6),
                            deleted = c.getInt(7) != 0,
                        ),
                    )
                }
            }
        }

    /** Writes [words] over the entries with the same keys. */
    fun putWords(words: List<DictionaryWord>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            words.forEach { w ->
                db.insertWithOnConflict("dictionary", null, ContentValues().apply {
                    put("key", w.key)
                    put("word", w.word)
                    put("stem", w.stem)
                    put("kind", w.kind.wire)
                    put("source", w.source.wire)
                    put("created_ms", w.createdMs)
                    put("updated_ms", w.updatedMs)
                    put("deleted", if (w.deleted) 1 else 0)
                }, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun createMarks(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS marks (key TEXT NOT NULL, at_ms INTEGER NOT NULL, note TEXT,
                id TEXT, created_ms INTEGER NOT NULL DEFAULT 0, updated_ms INTEGER NOT NULL DEFAULT 0, deleted INTEGER NOT NULL DEFAULT 0)""",
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS marks_key ON marks (key)")
    }

    /** [withDeleted] for the Mac, so a mark deleted here is deleted there too. */
    fun marks(key: String, withDeleted: Boolean = false): List<Mark> =
        readableDatabase.rawQuery(
            "SELECT at_ms, note, id, created_ms, updated_ms, deleted FROM marks WHERE key = ?" +
                (if (withDeleted) "" else " AND deleted = 0") + " ORDER BY at_ms",
            arrayOf(key),
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(Mark(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getLong(4), c.getInt(5) != 0))
            }
        }

    /** [atMs] when the edit was made elsewhere (the Mac), so the same change does not look newer here. */
    fun updateMark(id: String, note: String?, atMs: Long = System.currentTimeMillis()) {
        writableDatabase.execSQL(
            "UPDATE marks SET note = ?, updated_ms = ? WHERE id = ?",
            arrayOf<Any?>(note?.trim()?.takeIf(String::isNotEmpty), atMs, id),
        )
    }

    fun deleteMark(id: String, atMs: Long = System.currentTimeMillis()) {
        writableDatabase.execSQL("UPDATE marks SET deleted = 1, updated_ms = ? WHERE id = ?", arrayOf<Any>(atMs, id))
    }

    fun addMarks(key: String, marks: List<Mark>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            marks.forEach {
                db.execSQL(
                    "INSERT INTO marks (key, at_ms, note, id, created_ms, updated_ms, deleted) VALUES (?, ?, ?, ?, ?, ?, 0)",
                    arrayOf<Any?>(key, it.atMs, it.note?.takeIf(String::isNotBlank), it.id, it.createdMs, it.updatedMs),
                )
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun setTitle(key: String, title: String?) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO labels (key) VALUES (?)", arrayOf(key))
        writableDatabase.execSQL("UPDATE labels SET title = ? WHERE key = ?", arrayOf<Any?>(title?.takeIf { it.isNotBlank() }, key))
    }

    fun setParties(key: String, parties: Int) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO labels (key) VALUES (?)", arrayOf(key))
        writableDatabase.execSQL("UPDATE labels SET parties = ? WHERE key = ?", arrayOf<Any>(parties, key))
    }

    fun setPeer(key: String, peer: String) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO labels (key) VALUES (?)", arrayOf(key))
        writableDatabase.execSQL("UPDATE labels SET peer = ? WHERE key = ?", arrayOf<Any>(peer, key))
    }

    private fun createLabels(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE IF NOT EXISTS labels (
                key TEXT PRIMARY KEY, spam INTEGER, reasons TEXT, spam_at INTEGER NOT NULL DEFAULT 0,
                user_spam INTEGER, starred INTEGER NOT NULL DEFAULT 0, title TEXT, parties INTEGER, peer TEXT)""",
        )
    }

    fun labels(): Map<String, CallLabel> =
        readableDatabase.rawQuery("SELECT key, spam, reasons, spam_at, user_spam, starred, title, parties, peer FROM labels", null).use { c ->
            buildMap {
                while (c.moveToNext()) {
                    val key = c.getString(0)
                    put(
                        key,
                        CallLabel(
                            key = key,
                            spam = !c.isNull(1) && c.getInt(1) == 1,
                            reasons = c.getString(2)?.split('\n')?.filter { it.isNotEmpty() }.orEmpty(),
                            spamAtMs = c.getLong(3),
                            userSpam = if (c.isNull(4)) null else c.getInt(4) == 1,
                            starred = c.getInt(5) == 1,
                            title = c.getString(6),
                            parties = if (c.isNull(7)) null else c.getInt(7),
                            peer = c.getString(8),
                        ),
                    )
                }
            }
        }

    /** Keys of finished transcripts the spam rules have not looked at yet. */
    fun unjudged(): List<String> =
        readableDatabase.rawQuery(
            "SELECT j.key FROM jobs j LEFT JOIN labels l ON l.key = j.key WHERE j.state = ? AND l.spam IS NULL",
            arrayOf(JobState.Done.ordinal.toString()),
        ).use { c -> buildList { while (c.moveToNext()) add(c.getString(0)) } }

    fun transcriptText(key: String): String =
        readableDatabase.rawQuery("SELECT text FROM segments WHERE key = ? ORDER BY start_ms, idx", arrayOf(key)).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }.joinToString(" ")

    fun setSpamVerdict(key: String, spam: Boolean, reasons: List<String>) {
        val db = writableDatabase
        db.execSQL("INSERT OR IGNORE INTO labels (key) VALUES (?)", arrayOf(key))
        db.execSQL(
            "UPDATE labels SET spam = ?, reasons = ?, spam_at = ? WHERE key = ?",
            arrayOf<Any>(if (spam) 1 else 0, reasons.joinToString("\n"), System.currentTimeMillis(), key),
        )
    }

    fun setUserSpam(key: String, spam: Boolean) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO labels (key) VALUES (?)", arrayOf(key))
        writableDatabase.execSQL("UPDATE labels SET user_spam = ? WHERE key = ?", arrayOf<Any>(if (spam) 1 else 0, key))
    }

    fun setStarred(key: String, starred: Boolean) {
        writableDatabase.execSQL("INSERT OR IGNORE INTO labels (key) VALUES (?)", arrayOf(key))
        writableDatabase.execSQL("UPDATE labels SET starred = ? WHERE key = ?", arrayOf<Any>(if (starred) 1 else 0, key))
    }

    /** Adds calls to the queue; calls already queued or done stay as they are unless [force], which starts over. */
    fun enqueue(key: String, parts: List<String>, durationSec: Double, force: Boolean, number: String? = null) {
        // A job being worked on would keep appending to a reset transcript and end up with only its tail.
        if (force && jobState(key) == JobState.Running) return
        if (force) {
            deleteText(writableDatabase, key)
            writableDatabase.delete("task_scans", "key = ?", arrayOf(key))
            writableDatabase.delete("tasks", "key = ? AND source = 'phone' AND done = 0 AND deleted = 0 AND (state IS NULL OR state != 'accepted')", arrayOf(key))
        }
        val values = ContentValues().apply {
            put("key", key)
            put("parts", parts.joinToString("\n"))
            put("duration_sec", durationSec)
            put("state", JobState.Queued.ordinal)
            put("progress", 0f)
            putNull("error")
            put("attempts", 0)
            // Calls requested from a screen go before the backlog.
            put("priority", if (force) 1 else 0)
            put("updated_ms", System.currentTimeMillis())
            put("number", number)
        }
        val conflict = if (force) SQLiteDatabase.CONFLICT_REPLACE else SQLiteDatabase.CONFLICT_IGNORE
        writableDatabase.insertWithOnConflict("jobs", null, values, conflict)
    }

    fun jobs(): List<TranscriptJob> = readableDatabase.query("jobs", null, null, null, null, null, "priority DESC, updated_ms").use { c ->
        buildList {
            while (c.moveToNext()) {
                add(
                    TranscriptJob(
                        key = c.getString(c.getColumnIndexOrThrow("key")),
                        parts = c.getString(c.getColumnIndexOrThrow("parts")).split('\n'),
                        durationSec = c.getDouble(c.getColumnIndexOrThrow("duration_sec")),
                        state = JobState.entries[c.getInt(c.getColumnIndexOrThrow("state"))],
                        progress = c.getFloat(c.getColumnIndexOrThrow("progress")),
                        error = c.getString(c.getColumnIndexOrThrow("error"))?.let { runCatching { JobError.valueOf(it) }.getOrNull() },
                        attempts = c.getInt(c.getColumnIndexOrThrow("attempts")),
                        number = c.getString(c.getColumnIndexOrThrow("number")),
                    ),
                )
            }
        }
    }

    private fun jobState(key: String): JobState? =
        readableDatabase.rawQuery("SELECT state FROM jobs WHERE key = ?", arrayOf(key)).use { c ->
            if (c.moveToFirst()) JobState.entries[c.getInt(0)] else null
        }

    /** Takes the oldest queued job and marks it running. */
    fun takeNext(): TranscriptJob? {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val job = jobs().firstOrNull { it.state == JobState.Queued } ?: return null
            db.update("jobs", ContentValues().apply {
                put("state", JobState.Running.ordinal)
                put("attempts", job.attempts + 1)
                put("updated_ms", System.currentTimeMillis())
            }, "key = ?", arrayOf(job.key))
            db.setTransactionSuccessful()
            return job.copy(state = JobState.Running, attempts = job.attempts + 1)
        } finally {
            db.endTransaction()
        }
    }

    /**
     * A job left running means the process died mid-way. Retry once, then give up so a model
     * that crashes on one file does not crash on every start.
     */
    fun recoverInterrupted(maxAttempts: Int) {
        jobs().filter { it.state == JobState.Running }.forEach { job ->
            if (job.attempts >= maxAttempts) {
                fail(job.key, JobError.Crashed)
            } else {
                setState(job.key, JobState.Queued)
            }
            log.w { "job left running, attempts=${job.attempts}" }
        }
    }

    fun setState(key: String, state: JobState) {
        writableDatabase.update("jobs", ContentValues().apply {
            put("state", state.ordinal)
            put("updated_ms", System.currentTimeMillis())
        }, "key = ?", arrayOf(key))
    }

    /** Queues a stopped or failed job ahead of the backlog, keeping its segments: the run continues after them. */
    fun resume(key: String) {
        writableDatabase.execSQL(
            "UPDATE jobs SET state = ?, error = NULL, attempts = 0, priority = 1, updated_ms = ? WHERE key = ? AND state != ?",
            arrayOf<Any>(JobState.Queued.ordinal, System.currentTimeMillis(), key, JobState.Running.ordinal),
        )
    }

    /** Puts back a job that was stopped on purpose; that attempt does not count. */
    fun requeue(key: String) {
        writableDatabase.execSQL(
            "UPDATE jobs SET state = ?, attempts = MAX(attempts - 1, 0), updated_ms = ? WHERE key = ?",
            arrayOf<Any>(JobState.Queued.ordinal, System.currentTimeMillis(), key),
        )
    }

    fun setProgress(key: String, progress: Float) {
        writableDatabase.update("jobs", ContentValues().apply { put("progress", progress) }, "key = ?", arrayOf(key))
    }

    fun fail(key: String, error: JobError) {
        writableDatabase.update("jobs", ContentValues().apply {
            put("state", JobState.Failed.ordinal)
            put("error", error.name)
            put("updated_ms", System.currentTimeMillis())
        }, "key = ?", arrayOf(key))
    }

    /** Saved as soon as recognised, so a stopped job resumes after the last saved segment. */
    fun appendSegment(key: String, index: Int, segment: Segment) {
        writableDatabase.insertWithOnConflict("segments", null, ContentValues().apply {
            put("key", key)
            put("idx", index)
            put("start_ms", segment.startMs)
            put("end_ms", segment.endMs)
            put("text", segment.text)
            put("words", Words.encode(segment.words))
            if (segment.side == null) putNull("side") else put("side", segment.side.ordinal)
        }, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** Stores a transcript made elsewhere as a finished job, in one go: the queue never sees it half-written. */
    fun saveDone(key: String, parts: List<String>, durationSec: Double, segments: List<Segment>) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            enqueue(key, parts, durationSec, force = true)
            segments.forEachIndexed { i, s -> appendSegment(key, i, s) }
            finish(key)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Indexes the saved segments for search and marks the job done. */
    fun finish(key: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            index(db, key)
            db.update("jobs", ContentValues().apply {
                put("state", JobState.Done.ordinal)
                put("progress", 1f)
                putNull("error")
                put("updated_ms", System.currentTimeMillis())
            }, "key = ?", arrayOf(key))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** In time order: the sides of a split call are recognised one after the other and saved in that order. */
    private fun index(db: SQLiteDatabase, key: String) {
        val body = db.rawQuery("SELECT text FROM segments WHERE key = ? ORDER BY idx", arrayOf(key)).use { c ->
            buildList { while (c.moveToNext()) add(c.getString(0)) }
        }.joinToString(" ")
        db.delete("search", "key = ?", arrayOf(key))
        db.insertOrThrow("search", null, ContentValues().apply {
            put("key", key)
            put("body", SearchText.normalize(body))
            put("stems", SearchText.stems(body))
        })
    }

    /**
     * Puts [text] in place of the word at [wordMs] in [segment]; empty [text] drops the word. Either way the word
     * counts as checked: the other model's variant goes. A finished transcript is indexed again.
     */
    fun correctWord(key: String, segment: Segment, wordMs: Long, text: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val rows = db.rawQuery(
                "SELECT idx, words, side FROM segments WHERE key = ? AND start_ms = ?",
                arrayOf(key, segment.startMs.toString()),
            ).use { c -> buildList { while (c.moveToNext()) if ((if (c.isNull(2)) null else c.getInt(2)) == segment.side?.ordinal) add(c.getInt(0) to c.getString(1)) } }
            val (idx, encoded) = rows.firstOrNull() ?: return
            val words = Words.decode(encoded).mapNotNull { w ->
                when {
                    w.startMs != wordMs -> w
                    text.isBlank() -> null
                    else -> Word(w.startMs, text.trim())
                }
            }
            db.update("segments", ContentValues().apply {
                put("words", Words.encode(words))
                put("text", words.joinToString(" ") { it.text })
            }, "key = ? AND idx = ?", arrayOf(key, idx.toString()))
            if (jobState(key) == JobState.Done) index(db, key)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun transcript(key: String): List<Segment> =
        readableDatabase.query("segments", arrayOf("start_ms", "end_ms", "words", "side"), "key = ?", arrayOf(key), null, null, "start_ms, idx").use { c ->
            buildList {
                while (c.moveToNext()) {
                    val side = if (c.isNull(3)) null else Side.entries.getOrNull(c.getInt(3))
                    add(Segment(c.getLong(0), c.getLong(1), Words.decode(c.getString(2)), side))
                }
            }
        }

    /** A line of text for every transcribed call, for the list: the first one long enough to say something, else the first. */
    fun previews(): Map<String, String> = buildMap {
        // SQLite takes the bare column from the row that holds the minimum.
        val first = "SELECT key, text, MIN(start_ms) FROM segments"
        readableDatabase.rawQuery("$first WHERE length(text) >= $PREVIEW_MIN_CHARS GROUP BY key", null).use { c ->
            while (c.moveToNext()) put(c.getString(0), c.getString(1))
        }
        readableDatabase.rawQuery("$first GROUP BY key", null).use { c ->
            while (c.moveToNext()) putIfAbsent(c.getString(0), c.getString(1))
        }
    }

    /** Keys of calls whose transcript has every word of [input], in any of its forms. */
    fun search(input: String): Set<String> = buildSet {
        for (match in SearchText.queries(input)) {
            readableDatabase.rawQuery("SELECT key FROM search WHERE search MATCH ?", arrayOf(match)).use { c ->
                while (c.moveToNext()) add(c.getString(0))
            }
        }
    }

    fun delete(key: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            deleteText(db, key)
            db.delete("jobs", "key = ?", arrayOf(key))
            db.delete("tasks", "key = ?", arrayOf(key))
            db.delete("task_scans", "key = ?", arrayOf(key))
            db.delete("voice_prints", "key = ?", arrayOf(key))
            db.delete("labels", "key = ?", arrayOf(key))
            db.delete("marks", "key = ?", arrayOf(key))
            db.delete("trash", "key = ?", arrayOf(key))
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun deleteText(db: SQLiteDatabase, key: String) {
        db.delete("segments", "key = ?", arrayOf(key))
        db.delete("search", "key = ?", arrayOf(key))
    }

    companion object {
        const val SCOPE_HERE = "here"
        const val SCOPE_EVERYWHERE = "everywhere"
        const val SCOPE_OFFLOADED = "offloaded"
        const val SCOPE_LOCAL = "local"
        val log = Logger("TranscriptStore")
    }
}

private const val PREVIEW_MIN_CHARS = 25
