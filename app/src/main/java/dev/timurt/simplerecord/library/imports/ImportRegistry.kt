package dev.timurt.simplerecord.library.imports

import dev.timurt.simplerecord.core.logging.Logger
import org.json.JSONObject
import java.io.File

/** Which foreign files were already looked at, so a second run imports nothing twice. Blocking: use on IO. */
class ImportRegistry(private val file: File) {
    enum class Outcome { Imported, Skipped, Failed }

    data class Entry(val outcome: Outcome, val attempts: Int)

    data class Summary(val atMs: Long, val found: Int, val imported: Int, val skipped: Int, val failed: Int)

    private var entries: MutableMap<String, Entry>? = null
    var last: Summary? = null
        private set

    @Synchronized
    fun load() {
        if (entries != null) return
        val map = LinkedHashMap<String, Entry>()
        runCatching {
            if (!file.exists()) return@runCatching
            val root = JSONObject(file.readText())
            val files = root.optJSONObject("files") ?: JSONObject()
            for (key in files.keys()) {
                val o = files.getJSONObject(key)
                map[key] = Entry(Outcome.valueOf(o.getString("outcome")), o.optInt("attempts", 1))
            }
            root.optJSONObject("last")?.let { o ->
                last = Summary(o.getLong("at"), o.getInt("found"), o.getInt("imported"), o.getInt("skipped"), o.getInt("failed"))
            }
        }.onFailure { log.w(it) { "import registry unreadable, starting over" } }
        entries = map
    }

    /** Whether the file needs no more work: done, skipped for good, or failed too often. */
    @Synchronized
    fun settled(key: String): Boolean {
        val entry = entries().get(key) ?: return false
        return entry.outcome != Outcome.Failed || entry.attempts >= MAX_ATTEMPTS
    }

    /** Counts a try before the work, so a file that ends the process is not tried forever. */
    @Synchronized
    fun attempt(key: String) {
        val map = entries()
        val attempts = (map[key]?.attempts ?: 0) + 1
        map.remove(key)
        map[key] = Entry(Outcome.Failed, attempts)
        while (map.size > MAX_ENTRIES) map.remove(map.keys.first())
    }

    @Synchronized
    fun record(key: String, outcome: Outcome) {
        val map = entries()
        map[key] = Entry(outcome, map[key]?.attempts ?: 1)
    }

    /** Writes the entries out; [summary] marks a finished run. */
    @Synchronized
    fun save(summary: Summary? = null) {
        summary?.let { last = it }
        val files = JSONObject()
        entries().forEach { (key, e) -> files.put(key, JSONObject().put("outcome", e.outcome.name).put("attempts", e.attempts)) }
        val root = JSONObject().put("files", files)
        last?.let { s ->
            root.put(
                "last",
                JSONObject().put("at", s.atMs).put("found", s.found).put("imported", s.imported)
                    .put("skipped", s.skipped).put("failed", s.failed),
            )
        }
        runCatching { file.writeText(root.toString()) }.onFailure { log.w(it) { "import registry not saved" } }
    }

    private fun entries(): MutableMap<String, Entry> {
        load()
        return entries!!
    }

    private companion object {
        val log = Logger("Import")
        const val MAX_ATTEMPTS = 3
        const val MAX_ENTRIES = 5_000
    }
}
