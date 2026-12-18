package dev.timurt.simplerecord.core.model

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom

/**
 * A thread of conversations: a project, a deal, a family matter. Records and their tasks belong to it; the
 * people on it link the calls of several numbers and the Mac's meetings. Both devices may change it; the later
 * change wins, and on a tie a deletion does.
 */
data class Topic(
    val id: String,
    val name: String,
    val people: List<Person> = emptyList(),
    val archived: Boolean = false,
    val deleted: Boolean = false,
    val updatedMs: Long = 0,
    /** Changed here and not yet taken by the Mac. */
    val pending: Boolean = false,
) {
    /** Someone on the topic: a name and their numbers, as the participants of a record; a tombstone when [deleted]. */
    data class Person(val name: String, val numbers: List<String> = emptyList(), val deleted: Boolean = false, val updatedMs: Long = 0) {
        /**
         * The same person on both devices, by the Mac's rule: numbers decide when both have them; otherwise two full names
         * match only whole, and a single name matches the first word of a full one ("Мария" is "Мария Иванова").
         */
        fun same(other: Person): Boolean =
            if (numbers.isNotEmpty() && other.numbers.isNotEmpty()) numbers.any { n -> other.numbers.any { lastDigits(it) == lastDigits(n) } }
            else sameName(name, other.name)

        /** The later version of the same person, with the numbers of both. */
        fun merge(other: Person): Person {
            val winner = if (other.updatedMs > updatedMs || other.updatedMs == updatedMs && other.deleted) other else this
            return winner.copy(numbers = (winner.numbers + numbers + other.numbers).distinctBy(::lastDigits))
        }

        fun toJson(): JSONObject = JSONObject().put("name", name).put("numbers", JSONArray(numbers)).put("deleted", deleted).put("updated_ms", updatedMs)

        companion object {
            private fun words(name: String) = name.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }

            private fun sameName(a: String, b: String): Boolean {
                val x = words(a)
                val y = words(b)
                if (x.isEmpty() || y.isEmpty()) return false
                return if (x.size > 1 && y.size > 1) x == y else x.first() == y.first()
            }

            fun parse(o: JSONObject): Person {
                val numbers = o.optJSONArray("numbers")
                return Person(o.optString("name"), (0 until (numbers?.length() ?: 0)).map { numbers!!.optString(it) }.filter(String::isNotBlank), o.optBoolean("deleted"), o.optLong("updated_ms"))
            }
        }
    }

    val active: Boolean get() = !deleted && !archived

    fun toJson(): JSONObject = JSONObject()
        .put("id", id).put("name", name).put("people", JSONArray(people.map { it.toJson() }))
        .put("archived", archived).put("deleted", deleted).put("updated_ms", updatedMs)

    /**
     * This topic with the people of a record just put on it, so the next call with them is proposed here; null when
     * nobody new. Someone taken off the topic stays off, someone known by name only gets the record's numbers.
     */
    fun withPeople(newcomers: List<Person>, now: Long): Topic? {
        var changed = false
        val out = people.toMutableList()
        for (p in newcomers) {
            if (p.name.isBlank() && p.numbers.isEmpty()) continue
            val i = out.indexOfFirst { it.same(p) }
            if (i < 0) {
                out += p.copy(deleted = false, updatedMs = now)
                changed = true
                continue
            }
            val known = out[i]
            val numbers = (known.numbers + p.numbers).distinctBy(::lastDigits)
            if (!known.deleted && numbers.size > known.numbers.size) {
                out[i] = known.copy(numbers = numbers, updatedMs = now)
                changed = true
            }
        }
        return if (changed) copy(people = out) else null
    }

    /** This topic with the Mac's copy folded in: the later version as a whole, the people one by one. */
    fun merge(remote: Topic): Topic {
        val theirs = remote.updatedMs > updatedMs || remote.updatedMs == updatedMs && remote.deleted && !deleted
        val base = if (theirs) remote.copy(pending = false) else this
        return base.copy(people = mergePeople(people, remote.people))
    }

    companion object {
        const val PREFIX = "t-"

        fun newId(): String = PREFIX + ByteArray(6).also { SecureRandom().nextBytes(it) }.joinToString("") { "%02x".format(it) }

        fun parse(o: JSONObject): Topic? {
            val id = o.optString("id").takeIf { it.isNotBlank() } ?: return null
            val list = o.optJSONArray("people")
            return Topic(
                id = id,
                name = o.optString("name"),
                people = (0 until (list?.length() ?: 0)).mapNotNull { list!!.optJSONObject(it) }.map(Person::parse),
                archived = o.optBoolean("archived"),
                deleted = o.optBoolean("deleted"),
                updatedMs = o.optLong("updated_ms"),
            )
        }

        fun parseAll(list: JSONArray): List<Topic> = (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let(::parse) }

        /** Each person once: the later of the two versions, a deletion on a tie; the rest of both lists stays. */
        fun mergePeople(mine: List<Person>, theirs: List<Person>): List<Person> {
            val out = mine.toMutableList()
            for (p in theirs) {
                val i = out.indexOfFirst { it.same(p) }
                if (i < 0) out += p else out[i] = out[i].merge(p)
            }
            return out
        }

        fun lastDigits(number: String): String = number.filter(Char::isDigit).takeLast(10)

        /** The one living topic someone with [number] is on; null when none or several are, then the Mac decides by the words. */
        fun byNumber(topics: List<Topic>, number: String?): Topic? {
            val digits = number?.let(::lastDigits)?.takeIf { it.length >= MIN_DIGITS } ?: return null
            return topics.filter { t -> t.active && t.people.any { p -> !p.deleted && p.numbers.any { lastDigits(it) == digits } } }.singleOrNull()
        }

        // Short service numbers would match too much.
        private const val MIN_DIGITS = 7
    }
}

/** Which topic a record is on, by the key its tasks use, and the one the Mac proposes until the user decides. */
data class RecordTopic(
    val key: String,
    val topic: String?,
    /** The Mac's proposal; an empty string once the user turned it down, so it does not come back. */
    val suggested: String?,
    val updatedMs: Long = 0,
    val pending: Boolean = false,
) {
    val proposal: String? get() = suggested?.takeIf { it.isNotEmpty() && topic == null }

    companion object {
        /**
         * The Mac's state of a record folded into [local]; null when there is nothing to keep. A placement made here
         * and not sent yet stays: [macMs] moves with any change to the record, and only the Mac's answer to the
         * placement says whose is later. A proposal turned down here stays turned down.
         */
        fun fromMac(local: RecordTopic?, key: String, topic: String?, suggested: String?, macMs: Long): RecordTopic? {
            val proposal = if (local?.suggested == "") "" else suggested
            return when {
                local == null -> if (topic != null || proposal != null) RecordTopic(key, topic, proposal, macMs) else null
                local.pending -> local.copy(suggested = proposal)
                else -> RecordTopic(key, topic, proposal, macMs)
            }
        }
    }
}
