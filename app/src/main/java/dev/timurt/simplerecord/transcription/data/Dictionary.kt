package dev.timurt.simplerecord.transcription.data

import dev.timurt.simplerecord.transcription.engine.Hotwords
import org.json.JSONObject

/**
 * A word to recognise as written: a name or a term. The format is shared with the Mac, which keeps the same list.
 * [key] is the word in lower case with е for ё; [word] keeps the proper spelling, so capitals come from it.
 * [stem] is computed where the entry was made and travels as it is, so both devices listen for the same thing.
 * A deleted word stays as an entry with [deleted], so the deletion reaches the other device.
 */
data class DictionaryWord(
    val key: String,
    val word: String,
    val stem: String,
    val kind: Kind,
    val source: Source,
    val createdMs: Long,
    val updatedMs: Long,
    val deleted: Boolean = false,
) {
    enum class Kind(val wire: String) { Name("name"), Term("term") }

    enum class Source(val wire: String) { Contact("contact"), Calendar("calendar"), Edit("edit"), Manual("manual"), Voice("voice") }

    fun toJson(): JSONObject = JSONObject()
        .put("key", key).put("word", word).put("stem", stem).put("kind", kind.wire).put("source", source.wire)
        .put("created_ms", createdMs).put("updated_ms", updatedMs).put("deleted", deleted)

    companion object {
        /** An entry from the Mac; one with a field missing or unknown is skipped rather than guessed. */
        fun fromJson(o: JSONObject): DictionaryWord? = runCatching {
            DictionaryWord(
                key = o.getString("key"),
                word = o.getString("word"),
                stem = o.getString("stem"),
                kind = Kind.entries.first { it.wire == o.getString("kind") },
                source = Source.entries.first { it.wire == o.getString("source") },
                createdMs = o.getLong("created_ms"),
                updatedMs = o.getLong("updated_ms"),
                deleted = o.optBoolean("deleted", false),
            )
        }.getOrNull()

        /** A new entry for [word]: a capital letter makes it a name. */
        fun of(word: String, source: Source, nowMs: Long = System.currentTimeMillis()): DictionaryWord {
            val w = word.trim()
            return DictionaryWord(
                key = Hotwords.normalize(w),
                word = w,
                stem = Hotwords.stem(w),
                kind = if (w.firstOrNull()?.isUpperCase() == true) Kind.Name else Kind.Term,
                source = source,
                createdMs = nowMs,
                updatedMs = nowMs,
            )
        }
    }
}

object DictionaryMerge {
    /**
     * One entry per key from both lists: the later [DictionaryWord.updatedMs] wins, a deletion wins a tie.
     * A word deleted by mistake comes back as soon as it is added again, since that entry is newer.
     */
    fun merge(own: List<DictionaryWord>, other: List<DictionaryWord>): List<DictionaryWord> =
        (own + other).groupBy { it.key }.values.map { entries ->
            entries.maxWith(compareBy<DictionaryWord> { it.updatedMs }.thenBy { it.deleted })
        }.sortedBy { it.key }
}
