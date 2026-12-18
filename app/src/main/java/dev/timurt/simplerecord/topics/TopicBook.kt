package dev.timurt.simplerecord.topics

import android.content.Context
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.model.RecordTopic
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.transcription.Transcriptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * The topics and which record is on which, kept with the Mac. A change made here is marked pending until the
 * Mac takes it; the Mac's changes come in through [take] and [takeRecords] and the later one wins.
 */
class TopicBook(context: Context, private val transcriptions: Transcriptions) : MacSync.TopicBook {
    private val prefs = context.getSharedPreferences("topics", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val _topics = MutableStateFlow<List<Topic>>(emptyList())
    /** Not deleted, archived included. */
    val topics: StateFlow<List<Topic>> = _topics.asStateFlow()
    private val _records = MutableStateFlow<Map<String, RecordTopic>>(emptyMap())
    /** By the key the record's tasks use. */
    val records: StateFlow<Map<String, RecordTopic>> = _records.asStateFlow()

    suspend fun load() = lock.withLock { publish() }

    suspend fun create(name: String, people: List<Topic.Person> = emptyList()): Topic? = lock.withLock {
        val clean = name.trim().takeIf { it.isNotEmpty() } ?: return@withLock null
        val now = System.currentTimeMillis()
        val topic = Topic(Topic.newId(), clean, people.map { it.copy(updatedMs = now) }, updatedMs = now, pending = true)
        transcriptions.putTopics(listOf(topic))
        publish()
        topic
    }

    suspend fun rename(id: String, name: String) = change(id) { it.copy(name = name.trim().ifEmpty { it.name }) }

    suspend fun setArchived(id: String, archived: Boolean) = change(id) { it.copy(archived = archived) }

    /** Adds someone to the topic or takes them off; a person off a topic stays as a tombstone for the Mac. */
    suspend fun setPerson(id: String, person: Topic.Person, on: Boolean) = change(id) { t ->
        val now = System.currentTimeMillis()
        val entry = person.copy(deleted = !on, updatedMs = now)
        val i = t.people.indexOfFirst { it.same(person) }
        t.copy(people = if (i < 0) t.people + entry else t.people.toMutableList().also { it[i] = entry })
    }

    /** Deletes a topic; its records are left on no topic. */
    suspend fun delete(id: String) = lock.withLock {
        relink(id, null)
        edit(id) { it.copy(deleted = true) }
        publish()
    }

    /** Moves every record and person of [id] onto [into] and deletes [id]; the Mac follows the placements, sent first. */
    suspend fun merge(id: String, into: String) = lock.withLock {
        if (id == into) return@withLock
        val source = transcriptions.topics().firstOrNull { it.id == id } ?: return@withLock
        relink(id, into)
        edit(into) { it.copy(people = Topic.mergePeople(it.people, source.people.filter { p -> !p.deleted })) }
        edit(id) { it.copy(deleted = true) }
        publish()
    }

    /**
     * Puts a record on [topic], or with null off any; a proposal for it is settled either way. The record's [people]
     * join the topic, so their next call is proposed for it.
     */
    suspend fun setRecordTopic(key: String, topic: String?, people: List<Topic.Person> = emptyList()) = lock.withLock {
        val now = System.currentTimeMillis()
        transcriptions.putRecordTopic(RecordTopic(key, topic, suggested = "", updatedMs = now, pending = true))
        if (topic != null) {
            transcriptions.topics().firstOrNull { it.id == topic }?.withPeople(people, now)?.let {
                transcriptions.putTopics(listOf(it.copy(updatedMs = now, pending = true)))
            }
        }
        publish()
    }

    /** A proposal for a record turned down, the Mac's or the phone's own: it is not shown again. */
    suspend fun dismissSuggestion(key: String) = lock.withLock {
        val entry = transcriptions.recordTopics()[key] ?: RecordTopic(key, null, null)
        transcriptions.putRecordTopic(entry.copy(suggested = ""))
        publish()
    }

    private suspend fun change(id: String, edit: (Topic) -> Topic) = lock.withLock {
        edit(id, edit)
        publish()
    }

    private suspend fun edit(id: String, edit: (Topic) -> Topic) {
        val topic = transcriptions.topics().firstOrNull { it.id == id } ?: return
        transcriptions.putTopics(listOf(edit(topic).copy(updatedMs = System.currentTimeMillis(), pending = true)))
    }

    private suspend fun relink(from: String, to: String?) {
        val now = System.currentTimeMillis()
        transcriptions.recordTopics().values.filter { it.topic == from }.forEach {
            transcriptions.putRecordTopic(it.copy(topic = to, suggested = "", updatedMs = now, pending = true))
        }
    }

    override suspend fun pulledUntil(): Long = prefs.getLong(PULLED, 0)

    override suspend fun setPulledUntil(macMs: Long) = prefs.edit().putLong(PULLED, macMs).apply()

    override suspend fun pendingTopics(): List<Topic> = transcriptions.topics().filter { it.pending }

    override suspend fun topicSent(topic: Topic) = lock.withLock { transcriptions.topicSent(topic.id, topic.updatedMs) }

    override suspend fun take(topics: List<Topic>) = lock.withLock {
        if (topics.isEmpty()) return@withLock
        val mine = transcriptions.topics().associateBy { it.id }
        transcriptions.putTopics(topics.map { remote -> mine[remote.id]?.merge(remote) ?: remote })
        // A record on a topic the Mac has deleted meanwhile is left on none here too.
        val gone = topics.filter { it.deleted }.map { it.id }.toSet()
        val now = System.currentTimeMillis()
        transcriptions.recordTopics().values.filter { it.topic in gone }.forEach {
            transcriptions.putRecordTopic(it.copy(topic = null, updatedMs = now, pending = false))
        }
        publish()
    }

    override suspend fun pendingRecords(): List<MacSync.RecordTopicOp> =
        transcriptions.recordTopics().values.filter { it.pending }.map { MacSync.RecordTopicOp(it.key, it.topic, it.updatedMs) }

    override suspend fun recordSent(op: MacSync.RecordTopicOp, macTopic: String?) = lock.withLock {
        transcriptions.recordTopicSent(op.key, op.updatedMs, macTopic)
        publish()
    }

    override suspend fun takeRecords(states: List<MacSync.RecordTopicState>) = lock.withLock {
        if (states.isEmpty()) return@withLock
        val mine = transcriptions.recordTopics()
        for (s in states) RecordTopic.fromMac(mine[s.key], s.key, s.topic, s.suggested, s.updatedMs)?.let { transcriptions.putRecordTopic(it) }
        publish()
    }

    private suspend fun publish() {
        _topics.value = transcriptions.topics().filter { !it.deleted }.sortedBy { it.name.lowercase() }
        _records.value = transcriptions.recordTopics()
    }

    private companion object {
        val log = Logger("TopicBook")
        const val PULLED = "pulled_until"
    }
}
