package dev.timurt.simplerecord.library.ui

import android.content.Context
import dev.timurt.simplerecord.core.model.RecordTopic
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.transcription.voice.VoiceCheck
import dev.timurt.simplerecord.macsync.MarkSync
import dev.timurt.simplerecord.ui.shortTitle
import dev.timurt.simplerecord.core.text.formatPhone
import dev.timurt.simplerecord.tasks.Quotes
import dev.timurt.simplerecord.macsync.summarySection
import dev.timurt.simplerecord.macsync.MacCard
import dev.timurt.simplerecord.macsync.MacRecord
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.core.model.Mark
import android.content.Intent
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.timurt.simplerecord.AppContainer
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.library.data.DeleteResult
import dev.timurt.simplerecord.library.data.CallDeleter
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.library.data.Recording
import dev.timurt.simplerecord.library.player.PlayerController
import dev.timurt.simplerecord.library.player.Waveform
import dev.timurt.simplerecord.library.player.WaveformLoader
import dev.timurt.simplerecord.recording.session.RecordingState
import dev.timurt.simplerecord.recording.memo.DictaphoneService
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.mapLatest
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.data.TranscriptJob
import dev.timurt.simplerecord.transcription.data.JobState
import dev.timurt.simplerecord.transcription.data.CallLabel
import dev.timurt.simplerecord.library.data.CallFilter
import dev.timurt.simplerecord.transcription.data.TranscriptStore
import dev.timurt.simplerecord.library.data.personOf
import dev.timurt.simplerecord.library.data.monthCounts
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.transcription.engine.Word
import kotlinx.coroutines.Job
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.stats.CallPiece
import dev.timurt.simplerecord.stats.Stats
import dev.timurt.simplerecord.stats.StatsCalculator
import dev.timurt.simplerecord.stats.StatsPeriod
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class LibraryViewModel(private val container: AppContainer) : ViewModel() {
    private val repository = container.recordings
    val player = PlayerController(container.context, viewModelScope)
    private val waves = WaveformLoader(container.context, container.dispatchers)

    data class Playback(val speed: Float = 1f, val skipSilence: Boolean = false)

    val playback: StateFlow<Playback> = container.settings.settings
        .map { Playback(it.playbackSpeed, it.skipSilence) }
        .distinctUntilChanged()
        .stateIn(viewModelScope, SharingStarted.Eagerly, Playback())

    init {
        viewModelScope.launch { playback.collect { player.setPlayback(it.speed, it.skipSilence) } }
    }

    fun setPlayback(value: Playback) = viewModelScope.launch { container.settings.setPlayback(value.speed, value.skipSilence) }

    /** Loads the wave and hands its pauses to the player for skipping. */
    suspend fun wave(call: CallEntry): Waveform? =
        waves.load(call.key, call.parts.map { it.uri }, call.durationMs)?.also { player.setSilences(call.key, it.silences()) }

    suspend fun marks(call: CallEntry, withDeleted: Boolean = false): List<Mark> = container.transcriptions.marks(call.transcriptKey, withDeleted)

    /**
     * The Mac's card, with the phone's marks brought up to it: captions and deletions made on the Mac win when
     * they are newer, as the Mac does the other way round.
     */
    suspend fun macCard(call: CallEntry): MacCard? {
        val card = container.macSync.card(call.transcriptKey) ?: return null
        val t = container.transcriptions
        for (change in MarkSync.changes(t.marks(call.transcriptKey), card)) {
            when (change) {
                is MarkSync.Change.Delete -> t.deleteMark(change.id)
                is MarkSync.Change.Caption -> t.updateMark(change.id, change.text, change.atMs)
            }
        }
        return card
    }

    /** Edits a note the Mac made: it becomes the phone's too, under the same id, and goes back with the next pass. */
    fun editMacNote(call: CallEntry, id: String, atMs: Long?, text: String?, delete: Boolean) = viewModelScope.launch {
        val t = container.transcriptions
        t.addMarks(call.transcriptKey, listOf(Mark(atMs ?: 0, text?.trim()?.ifEmpty { null }, id)))
        if (delete) t.deleteMark(id)
        container.macSync.syncSoon()
    }

    fun updateMark(id: String, note: String?) = viewModelScope.launch {
        container.transcriptions.updateMark(id, note)
        container.macSync.syncSoon()
    }

    fun deleteMark(id: String) = viewModelScope.launch {
        container.transcriptions.deleteMark(id)
        container.macSync.syncSoon()
    }

    fun addMark(call: CallEntry, atMs: Long) = viewModelScope.launch { container.transcriptions.addMarks(call.transcriptKey, listOf(Mark(atMs))) }

    private val _recordings = MutableStateFlow<List<Recording>?>(null)
    /** Null until the first load finishes. */
    val recordings: StateFlow<List<Recording>?> = _recordings.asStateFlow()

    private var loadJob: Job? = null

    /** Calls taken off the phone but kept on the Mac, by file name: in the trash here, or gone from it for good. */
    private val _offPhone = MutableStateFlow<Set<String>>(emptySet())
    private val _contactNames = MutableStateFlow<Map<String, String>>(emptyMap())

    /**
     * Names by number: the contact's, or else the name a topic or the Mac knows the number by, so a caller missing
     * from the contacts is not just digits.
     */
    val names: StateFlow<Map<String, String>> = combine(
        _contactNames, _recordings, container.topicBook.topics, container.macSync.records?.everything ?: flowOf(emptyList()),
    ) { contacts, recs, topics, mac ->
        val known = HashMap<String, String>()
        mac.forEach { r -> r.people.filter { it.name.isNotBlank() }.forEach { p -> p.numbers.forEach { known[lastDigits(it)] = p.name } } }
        topics.forEach { t -> t.people.filter { !it.deleted && it.name.isNotBlank() }.forEach { p -> p.numbers.forEach { known[lastDigits(it)] = p.name } } }
        val numbers = recs.orEmpty().mapNotNull { it.info?.number }.toSet()
        contacts + numbers.filter { it !in contacts }.mapNotNull { n -> known[lastDigits(n)]?.let { n to it } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    fun setQuery(text: String) {
        _query.value = text
        // An answer belongs to the words it was asked with.
        if (_asked.value?.question != text.trim()) _asked.value = null
    }

    /** A question to the Mac about past conversations and where it stands. */
    sealed interface Asked {
        val question: String
        data class Thinking(override val question: String) : Asked
        data class Done(override val question: String, val result: MacSync.Ask) : Asked
    }

    private val _asked = MutableStateFlow<Asked?>(null)
    val asked: StateFlow<Asked?> = _asked.asStateFlow()

    fun ask(question: String) {
        val q = question.trim().takeIf { it.isNotEmpty() } ?: return
        _asked.value = Asked.Thinking(q)
        viewModelScope.launch {
            val result = container.macSync.ask(q)
            if (_asked.value?.question == q) _asked.value = Asked.Done(q, result)
        }
    }

    private val _jobs = MutableStateFlow<Map<String, TranscriptJob>>(emptyMap())
    /** Transcription state by [CallEntry.transcriptKey]. */
    val jobs: StateFlow<Map<String, TranscriptJob>> = _jobs.asStateFlow()

    private val _previews = MutableStateFlow<Map<String, String>>(emptyMap())
    /** First phrase of each transcript by [CallEntry.transcriptKey]. */
    val previews: StateFlow<Map<String, String>> = _previews.asStateFlow()

    val modelInstalled: StateFlow<Boolean> = container.transcriptions.modelState
        .map { it == Transcriptions.ModelState.Installed }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    private val textHits: StateFlow<Set<String>> = _query.debounce(SEARCH_DEBOUNCE_MS)
        .combine(container.transcriptions.changes) { q, _ -> q }
        .mapLatest { q -> if (q.isBlank()) emptySet() else container.transcriptions.search(q) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    private val _filter = MutableStateFlow(CallFilter())
    val filter: StateFlow<CallFilter> = _filter.asStateFlow()

    /** Calls per month over all recordings, for the period sheet. */
    val months: StateFlow<List<Pair<YearMonth, Int>>> = _recordings
        .map { list -> list?.let { monthCounts(CallEntry.from(it), ZoneId.systemDefault()) }.orEmpty() }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setFilter(filter: CallFilter) {
        _filter.value = filter
    }

    private val _labels = MutableStateFlow<Map<String, CallLabel>>(emptyMap())
    /** Spam and starred marks by [CallEntry.transcriptKey]. */
    val labels: StateFlow<Map<String, CallLabel>> = _labels.asStateFlow()

    private data class Search(
        val query: String,
        val hits: Set<String>,
        val filter: CallFilter,
        val jobs: Map<String, TranscriptJob>,
        val labels: Map<String, CallLabel>,
        val hideSpam: Boolean,
    )

    private val search = combine(
        combine(_query, textHits, _filter, ::Triple),
        _jobs,
        _labels,
        container.settings.settings.map { it.hideSpam }.distinctUntilChanged(),
    ) { (q, hits, filter), jobs, labels, hideSpam -> Search(q, hits, filter, jobs, labels, hideSpam) }

    val topics: StateFlow<List<Topic>> = container.topicBook.topics
    val recordTopics: StateFlow<Map<String, RecordTopic>> = container.topicBook.records

    init {
        viewModelScope.launch { container.topicBook.load() }
        // Which records are voice notes of tasks, before the list first shows them.
        viewModelScope.launch { container.taskBook.refresh() }
    }

    /** The list shows calls, not files: parts of one call are one entry. */
    val calls: StateFlow<List<CallEntry>?> = combine(_recordings, names, search, recordTopics, container.taskBook.voices) { list, names, s, placed, voices ->
        val range = s.filter.range(System.currentTimeMillis(), ZoneId.systemDefault())
        list?.let { CallEntry.from(it) }?.filter { call ->
            val key = call.transcriptKey
            // A task's voice note is heard on the task's page.
            if (key in voices) return@filter false
            val label = s.labels[key]
            s.filter.matches(
                call, range,
                transcribed = s.jobs[key]?.state == JobState.Done,
                spam = label?.isSpam == true,
                starred = label?.starred == true,
                hideSpam = s.hideSpam,
            ) &&
                (matches(call, names, s.query) || key in s.hits)
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val macEverything = container.macSync.records?.everything ?: flowOf(emptyList())

    /** The Mac's own records under the same search, period, person and topic; filters only calls have leave them out. */
    val macRecords: StateFlow<List<MacRecord>> = combine(
        combine(macEverything, _offPhone, ::Pair), _recordings, names, search, recordTopics,
    ) { (all, offPhone), recs, names, s, placed ->
        val f = s.filter
        if (f.memos == true || f.direction != null || f.interruptedOnly || f.spamOnly || f.starredOnly) return@combine emptyList()
        val range = f.range(System.currentTimeMillis(), ZoneId.systemDefault())
        val q = s.query.trim()
        val calls = recs?.let { CallEntry.from(it) }.orEmpty()
        val people = peopleByNumber(calls, names)
        // A call the phone sent shows from the Mac once the user took it off the phone only.
        val here = calls.map { it.transcriptKey }.toSet()
        val list = all.filter { r -> r.file == null || (r.file in offPhone && r.file !in here) }
        list.filter { r ->
            (range == null || r.recordedMs in range) &&
                (q.isEmpty() || r.title.contains(q, ignoreCase = true) || r.people.any { it.name.contains(q, ignoreCase = true) })
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every call, spam out of sight as the settings say, whatever the search and filters of the list of records. */
    val everyCall: StateFlow<List<CallEntry>> = combine(
        _recordings, _labels, container.settings.settings.map { it.hideSpam }.distinctUntilChanged(), container.taskBook.voices,
    ) { list, labels, hideSpam, voices ->
        list?.let { CallEntry.from(it) }.orEmpty().filter { !(hideSpam && labels[it.transcriptKey]?.isSpam == true) && it.transcriptKey !in voices }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The Mac's own records: its meetings, and calls kept only on the Mac. */
    val macOwn: StateFlow<List<MacRecord>> = combine(macEverything, _offPhone, _recordings) { all, offPhone, recs ->
        val here = recs?.let { CallEntry.from(it) }.orEmpty().map { it.transcriptKey }.toSet()
        all.filter { r -> r.file == null || (r.file in offPhone && r.file !in here) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The Mac's own records [person] was on, by number or by name. */
    fun macRecordsWith(person: String): List<MacRecord> {
        val people = peopleByNumber(everyCall.value, names.value)
        return macOwn.value.filter { person in macPeople(it, people) }
    }

    /** Records on each topic and when the latest was, the Mac's own included. */
    val topicStats: StateFlow<Map<String, TopicStat>> = combine(recordTopics, _recordings, macEverything) { placed, list, mac ->
        val at = buildMap {
            list?.let { CallEntry.from(it) }.orEmpty().forEach { put(it.transcriptKey, it.startMs) }
            mac.forEach { put(topicKey(it), it.recordedMs) }
        }
        placed.values.filter { it.topic != null }.groupBy { it.topic!! }.mapValues { (_, entries) -> TopicStat(entries.size, entries.maxOf { at[it.key] ?: 0L }) }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** The key a Mac record's tasks and topic use: the phone's file name, or the meeting's id. */
    fun topicKey(r: MacRecord): String = r.file?.takeIf { it.isNotBlank() } ?: (Task.MEETING + r.id)

    fun setRecordTopic(key: String, topic: String?) {
        viewModelScope.launch {
            container.topicBook.setRecordTopic(key, topic, peopleOf(key))
            container.macSync.syncSoon()
        }
    }

    /** What was said around each suggested task, by the task's id: from the phone's transcript, or the Mac's kept record. */
    suspend fun quotes(tasks: List<Task>): Map<String, String> {
        val lines = HashMap<String, List<Quotes.Line>>()
        suspend fun linesOf(key: String): List<Quotes.Line> = lines.getOrPut(key) {
            if (key.startsWith(Task.MEETING)) {
                container.macSync.cachedRecord(key.removePrefix(Task.MEETING))?.segments.orEmpty().map { Quotes.Line(it.startMs, listOf(Quotes.Piece(it.startMs, it.text))) }
            } else {
                container.transcriptions.transcript(key).map { seg -> Quotes.Line(seg.startMs, seg.words.map { Quotes.Piece(it.startMs, it.text) }) }
            }
        }
        // The Mac's own choice of words comes first; the phone's transcript stands in where the Mac sent none.
        return tasks.mapNotNull { t ->
            val quote = t.quote?.takeIf { it.isNotBlank() } ?: t.atMs?.let { at -> Quotes.around(linesOf(t.key), at) }
            quote?.let { t.id to it }
        }.toMap()
    }

    /** The records of a topic, newest first: when each was and with whom. */
    fun topicRecords(keys: Collection<String>): List<TopicRecord> {
        val calls = _recordings.value?.let { CallEntry.from(it) }.orEmpty().associateBy { it.transcriptKey }
        return keys.mapNotNull { key ->
            if (key.startsWith(Task.MEETING)) {
                macRecordOf(key.removePrefix(Task.MEETING))?.let { TopicRecord(key, it.recordedMs, shortTitle(it.title)) }
            } else {
                calls[key]?.let { c -> TopicRecord(key, c.startMs, c.info?.number?.let { n -> names.value[n] ?: formatPhone(n) }) }
            }
        }.sortedByDescending { it.atMs }
    }

    /**
     * What the newest summarized record of a topic agreed on and left open, from the Mac's summary; [keys] newest
     * first. The Mac's answer is kept, so this works away from it too.
     */
    suspend fun topicSummary(keys: List<String>): TopicSummary? {
        for (key in keys.take(TOPIC_SUMMARY_LOOKBACK)) {
            val id = if (key.startsWith(Task.MEETING)) key.removePrefix(Task.MEETING) else container.macSync.records?.idOf(key) ?: continue
            val detail = container.macSync.record(id) ?: continue
            val agreed = summarySection(detail.summary, "Договорились")
            val open = summarySection(detail.summary, "Не решили")
            if (agreed.isNotEmpty() || open.isNotEmpty()) return TopicSummary(detail.record.recordedMs, agreed, open)
        }
        return null
    }

    /** Who else was on a record: the other side of a call, or the people of a Mac meeting. */
    private fun peopleOf(key: String): List<Topic.Person> {
        if (key.startsWith(Task.MEETING)) {
            return macRecordOf(key.removePrefix(Task.MEETING))?.people.orEmpty().map { Topic.Person(it.name, it.numbers) }
        }
        val number = _recordings.value?.let { CallEntry.from(it) }?.firstOrNull { it.transcriptKey == key }?.info?.number ?: return emptyList()
        return listOf(Topic.Person(names.value[number].orEmpty(), listOf(number)))
    }

    fun dismissTopicSuggestion(key: String) {
        viewModelScope.launch { container.topicBook.dismissSuggestion(key) }
    }

    /** A new topic; with [forKey] the record goes straight onto it. */
    fun createTopic(name: String, forKey: String? = null) {
        viewModelScope.launch {
            val topic = container.topicBook.create(name) ?: return@launch
            if (forKey != null) container.topicBook.setRecordTopic(forKey, topic.id, peopleOf(forKey))
            container.macSync.syncSoon()
        }
    }

    fun renameTopic(id: String, name: String) {
        viewModelScope.launch {
            container.topicBook.rename(id, name)
            container.macSync.syncSoon()
        }
    }

    fun archiveTopic(id: String, archived: Boolean) {
        viewModelScope.launch {
            container.topicBook.setArchived(id, archived)
            container.macSync.syncSoon()
        }
    }

    fun deleteTopic(id: String) {
        viewModelScope.launch {
            container.topicBook.delete(id)
            container.macSync.syncSoon()
        }
    }

    fun mergeTopic(id: String, into: String) {
        viewModelScope.launch {
            container.topicBook.merge(id, into)
            container.macSync.syncSoon()
        }
    }

    /** Someone on a topic by name; their numbers come from the contacts so the Mac knows them too. */
    fun setTopicPerson(id: String, name: String, on: Boolean) {
        viewModelScope.launch {
            val numbers = names.value.filterValues { it == name }.keys.toList()
            container.topicBook.setPerson(id, Topic.Person(name, numbers), on)
            container.macSync.syncSoon()
        }
    }

    /** The phone's people by the last ten digits of their numbers: a number on the Mac may be written another way. */
    private fun peopleByNumber(calls: List<CallEntry>, names: Map<String, String>): Map<String, String> =
        calls.mapNotNull { c -> c.info?.number?.let { n -> personOf(c, names)?.let { lastDigits(n) to it } } }.toMap() +
            names.mapKeys { lastDigits(it.key) }

    /** Who of the phone's people was on a Mac record: by any of their numbers, otherwise by the name. */
    fun macPeople(record: MacRecord, people: Map<String, String>): Set<String> =
        record.people.flatMap { p -> p.numbers.mapNotNull { people[lastDigits(it)] }.ifEmpty { listOfNotNull(p.name.takeIf(String::isNotBlank)) } }.toSet()

    private fun lastDigits(number: String): String = number.filter(Char::isDigit).takeLast(10)

    suspend fun macRecord(id: String) = container.macSync.record(id)

    /** The Mac's id of a call the phone sent, once the Mac has made its record of it. */
    fun macRecordOf(id: String): MacRecord? = container.macSync.records?.everything?.value?.firstOrNull { it.id == id }

    fun macRecordId(call: CallEntry): String? = container.macSync.records?.idOf(call.transcriptKey)

    /** False when the Mac runs without a text model, so its slow work cannot be asked for. */
    val macTextModel: StateFlow<Boolean?> = container.macSync.textModel

    /**
     * Asks the Mac for its slow work on a record: [work] is "review" (its suggestions read again) or "summary".
     * The result comes with a later sync, which is asked for after a while.
     */
    fun askMac(recordId: String, work: String, onResult: (Boolean) -> Unit) {
        viewModelScope.launch {
            val ok = container.macSync.callEvent("/records/" + android.net.Uri.encode(recordId) + "/" + work, org.json.JSONObject().put("updated_ms", System.currentTimeMillis()))
            onResult(ok)
            if (ok) {
                kotlinx.coroutines.delay(MAC_WORK_SYNC_MS)
                container.macSync.syncSoon()
            }
        }
    }

    suspend fun setMacRecordPeople(id: String, add: List<String>, remove: List<String>) = container.macSync.setRecordPeople(id, add, remove)

    suspend fun macRecordAudio(id: String, sizes: List<Long>, onProgress: (Float) -> Unit) = container.macSync.recordAudio(id, sizes, onProgress)

    /** Paired with a Mac that still accepts this phone. */
    val macLinked: StateFlow<Boolean> = container.macSync.store.link
        .map { it != null && !it.revoked }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** A few calls in, a one-time word that a computer can transcribe them; not for a phone that was ever paired. */
    val desktopHint: StateFlow<Boolean> = combine(
        everyCall, container.macSync.store.link, container.settings.settings.map { it.desktopHintDone }.distinctUntilChanged(),
    ) { calls, link, done ->
        !done && link == null && calls.count { it.info?.direction != CallDirection.Memo } >= DESKTOP_HINT_AFTER_CALLS
    }.distinctUntilChanged().stateIn(viewModelScope, SharingStarted.Eagerly, false)

    fun dismissDesktopHint() = viewModelScope.launch { container.settings.setDesktopHintDone() }

    suspend fun macTranscript(call: CallEntry) = container.macSync.transcript(call.transcriptKey)

    /** Looks a call up by the file name of its first part, regardless of filters. */
    fun callByName(name: String): CallEntry? = _recordings.value?.let { CallEntry.from(it) }?.firstOrNull { it.first.fileName == name }

    val tasks = container.taskBook.tasks

    /** Whether the other side spoke with the voice its number had before, or with someone else's; null when unknown. */
    suspend fun voiceVerdict(call: CallEntry): VoiceCheck.Verdict? {
        val all = container.transcriptions.voicePrints()
        val own = all.firstOrNull { it.key == call.transcriptKey } ?: return null
        return VoiceCheck.verdict(own, all)
    }

    /** Calls by the key their transcript and tasks use. */
    val callsByTranscript: StateFlow<Map<String, CallEntry>> = _recordings
        .map { list -> list?.let { CallEntry.from(it) }.orEmpty().associateBy { it.transcriptKey } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    /** How long each record is, by the key its tasks use; the Mac's records included. */
    val durations: StateFlow<Map<String, Long>> = combine(_recordings, macEverything) { list, mac ->
        buildMap {
            list?.let { CallEntry.from(it) }.orEmpty().forEach { put(it.transcriptKey, it.durationMs ?: 0L) }
            mac.forEach { put(topicKey(it), it.durationMs) }
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyMap())

    fun refreshTasks() {
        viewModelScope.launch { container.taskBook.refresh() }
    }

    fun setTaskDone(task: Task, done: Boolean) {
        viewModelScope.launch {
            container.taskBook.setDone(task, done)
            if (task.source == Task.Source.Mac || task.own) container.macSync.syncSoon()
        }
    }

    /**
     * Removes a task. Its voice notes go with it, here and on the Mac, only with [dropVoices], asked of the user;
     * otherwise they stay as records of their own.
     */
    fun hideTask(task: Task, dropVoices: Boolean = false) {
        viewModelScope.launch {
            container.taskBook.delete(task)
            val calls = callsByTranscript.value
            if (dropVoices) task.voices.mapNotNull(calls::get).forEach { container.callDeleter.delete(it, CallDeleter.Scope.Everywhere) }
            if (task.source == Task.Source.Mac || task.own) container.macSync.syncSoon()
        }
    }

    fun acceptTask(task: Task) {
        viewModelScope.launch {
            container.taskBook.accept(task)
            if (task.source == Task.Source.Mac) container.macSync.syncSoon()
        }
    }

    fun setTaskDue(task: Task, date: LocalDate?, time: LocalTime? = null) {
        viewModelScope.launch {
            container.taskBook.setDue(task, date, time)
            if (task.source == Task.Source.Mac || task.own) container.macSync.syncSoon()
        }
    }

    /** What the note page holds, written as the user types; a Mac task's new title goes to the Mac. */
    fun saveNote(id: String, title: String, body: String, items: List<Task.Item>) {
        viewModelScope.launch {
            container.taskBook.save(id, title, body, items)
            if (id.startsWith("mac:")) container.macSync.syncSoon()
        }
    }

    fun createNote(id: String, who: String? = null, numbers: List<String> = emptyList()) {
        viewModelScope.launch { container.taskBook.create(id, who, numbers) }
    }

    /** The page is left: the last words are written, and a note left empty is not kept. */
    fun leaveNote(id: String, title: String, body: String, items: List<Task.Item>) {
        viewModelScope.launch {
            container.taskBook.save(id, title, body, items)
            container.taskBook.dropIfBlank(id)
            if (!id.startsWith("phone:")) container.macSync.syncSoon()
        }
    }

    fun setTaskPinned(task: Task, pinned: Boolean) {
        viewModelScope.launch {
            container.taskBook.setPinned(task, pinned)
            if (task.own) container.macSync.syncSoon()
        }
    }

    fun setTaskPerson(task: Task, name: String?, numbers: List<String>) {
        viewModelScope.launch {
            container.taskBook.setPerson(task, name, numbers)
            container.macSync.syncSoon()
        }
    }

    fun setTaskTopic(task: Task, topic: String?) {
        viewModelScope.launch {
            container.taskBook.setTopic(task, topic)
            container.macSync.syncSoon()
        }
    }

    /** Voice notes recorded into tasks: file key to task id. */
    val noteVoices: StateFlow<Map<String, String>> = container.taskBook.voices

    val dictaphoneState = container.dictaphone.session.state
    val dictaphoneTask = container.dictaphone.task
    val dictaphoneMs = container.dictaphone.mic.recordedMs
    val dictaphonePaused = container.dictaphone.mic.paused
    val liveText = container.liveText.state

    /** Records a voice note into [task]; the caller has the microphone permission. */
    fun startVoice(task: String) = viewModelScope.launch {
        if (container.dictaphone.session.state.value !is RecordingState.Idle) return@launch
        container.dictaphone.start(task)
        DictaphoneService.start(container.context)
    }

    fun stopVoice() = viewModelScope.launch { container.dictaphone.stop() }

    /** The note [id] is on screen and puts the phrases dictated into it at its cursor itself. */
    fun openDictation(id: String) = container.noteDictation.open(id)

    fun closeDictation(id: String) = container.noteDictation.close(id)

    /** The phrases dictated into [id] the note has not put in yet. */
    fun takeDictated(id: String): List<Segment> = container.noteDictation.take(id, container.liveText.state.value.lines)

    fun toggleVoicePause() = container.dictaphone.togglePause()

    fun setTaskWhat(task: Task, what: String) {
        viewModelScope.launch {
            container.taskBook.setWhat(task, what)
            if (task.source == Task.Source.Mac) container.macSync.syncSoon()
        }
    }

    fun call(key: String): CallEntry? = _recordings.value?.let { CallEntry.from(it) }?.firstOrNull { it.key == key }

    fun setSpam(call: CallEntry, spam: Boolean) = viewModelScope.launch { container.transcriptions.setSpam(call.transcriptKey, spam) }

    fun setTitle(call: CallEntry, title: String?) = viewModelScope.launch { container.transcriptions.setTitle(call.transcriptKey, title) }

    fun setStarred(call: CallEntry, starred: Boolean) = viewModelScope.launch { container.transcriptions.setStarred(call.transcriptKey, starred) }

    fun transcribe(call: CallEntry) = viewModelScope.launch { container.transcriptions.transcribeNow(call.audio()) }

    fun transcribeRest(call: CallEntry) = viewModelScope.launch { container.transcriptions.resumeNow(call.transcriptKey) }

    suspend fun transcript(call: CallEntry): List<Segment> = container.transcriptions.transcript(call.transcriptKey)

    suspend fun correctWord(call: CallEntry, segment: Segment, word: Word, text: String, remember: Boolean) {
        container.transcriptions.correctWord(call.transcriptKey, segment, word, text, remember)
        if (remember) container.macSync.syncSoon()
    }

    fun cue(call: CallEntry, positionMs: Long) =
        player.cue(call.key, call.parts.map { it.uri }, call.parts.map { it.durationMs }, positionMs)

    fun playFrom(call: CallEntry, positionMs: Long) =
        player.playFrom(call.key, call.parts.map { it.uri }, call.parts.map { it.durationMs }, positionMs)

    fun loop(call: CallEntry, range: LongRange) = player.loop(call.key, call.parts.map { it.uri }, call.parts.map { it.durationMs }, range)

    fun endLoop() = player.endLoop()

    private fun matches(call: CallEntry, names: Map<String, String>, query: String): Boolean {
        val q = query.trim()
        if (q.isEmpty()) return true
        val number = call.info?.number.orEmpty()
        val name = names[number].orEmpty()
        val digits = q.filter(Char::isDigit)
        // "8916..." and "+7916..." are the same Russian number.
        val numberDigits = number.filter(Char::isDigit)
        return name.contains(q, ignoreCase = true) ||
            (digits.length >= 3 && (numberDigits.contains(digits) || numberDigits.contains(digits.removePrefix("8"))))
    }

    private val _period = MutableStateFlow(StatsPeriod.Week)
    val period: StateFlow<StatsPeriod> = _period.asStateFlow()

    val stats: StateFlow<Stats?> = combine(_recordings, _period) { list, period ->
        list?.let { recordings ->
            val pieces = recordings.map {
                CallPiece(it.sortTimeMs, it.info?.number, it.info?.direction ?: CallDirection.Unknown, it.durationMs, it.sizeBytes)
            }
            StatsCalculator.compute(pieces, period, System.currentTimeMillis())
        }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun setPeriod(period: StatsPeriod) {
        _period.value = period
    }

    init {
        reload()
        val recording = combine(container.session.state, container.dictaphone.session.state) { call, memo ->
            call !is RecordingState.Idle || memo !is RecordingState.Idle
        }.stateIn(viewModelScope, SharingStarted.Eagerly, false)
        viewModelScope.launch {
            var wasActive = false
            recording.collect { active ->
                if (wasActive && !active) reload()
                wasActive = active
            }
        }
        viewModelScope.launch {
            // The file being recorded fires changes as it grows; the end of the recording reloads anyway.
            repository.mediaChanges().debounce(CHANGE_DEBOUNCE_MS).collect { if (!recording.value) reload() }
        }
        viewModelScope.launch {
            container.transcriptions.changes.debounce(CHANGE_DEBOUNCE_MS).collect {
                _jobs.value = container.transcriptions.jobs()
                _previews.value = container.transcriptions.previews()
                _labels.value = container.transcriptions.labels()
            }
        }
        viewModelScope.launch {
            container.settings.settings.map { it.folder }.distinctUntilChanged().drop(1).collect { reload() }
        }
    }

    fun reload() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            val list = repository.list()
            _recordings.value = list
            launch {
                container.callDeleter.sweep()
                _trash.value = container.callDeleter.trashed()
                _offPhone.value = container.transcriptions.trash()
                    .filterValues { it.scope == TranscriptStore.SCOPE_HERE || it.offloaded }.keys
            }
            _contactNames.value = container.contacts.names(list.mapNotNull { it.info?.number }.toSet())
            list.filter { it.durationMs == null }.forEach { rec ->
                val duration = repository.duration(rec) ?: return@forEach
                _recordings.update { current -> current?.map { if (it.uri == rec.uri) it.copy(durationMs = duration) else it } }
            }
        }
    }

    private val _selected = MutableStateFlow<Set<String>>(emptySet())
    /** Keys of calls picked with a long press; empty when not selecting. */
    val selected: StateFlow<Set<String>> = _selected.asStateFlow()

    fun toggleSelected(call: CallEntry) = _selected.update { if (call.key in it) it - call.key else it + call.key }

    fun selectAll(calls: List<CallEntry>) = _selected.update { calls.map { it.key }.toSet() }

    fun clearSelection() {
        _selected.value = emptySet()
    }

    private fun selectedCalls(): List<CallEntry> {
        val keys = _selected.value
        return _recordings.value?.let { CallEntry.from(it) }.orEmpty().filter { it.key in keys }
    }

    private var waitingConsent: List<CallEntry> = emptyList()
    private var waitingEverywhere = false

    /** Into the trash; [everywhere] also on the Mac. */
    suspend fun deleteSelected(everywhere: Boolean): CallDeleter.Batch {
        val calls = selectedCalls()
        if (calls.any { it.key == player.state.value.key }) player.stop()
        val batch = container.callDeleter.deleteAll(calls, scopeOf(everywhere))
        waitingConsent = batch.waiting
        waitingEverywhere = everywhere
        _selected.value = emptySet()
        reload()
        return batch
    }

    /** After the system delete dialog; [granted] when the user agreed. */
    fun onDeleteConsent(granted: Boolean) = viewModelScope.launch {
        container.callDeleter.finishConsented(waitingConsent, scopeOf(waitingEverywhere), granted)
        waitingConsent = emptyList()
        reload()
    }

    suspend fun sendToMac(calls: List<CallEntry>): MacSync.SendOutcome = container.macSync.sendNow(calls.flatMap { it.parts })

    suspend fun sendSelectedToMac(): MacSync.SendOutcome = sendToMac(selectedCalls()).also { _selected.value = emptySet() }

    fun shareSelectedIntent(): Intent? {
        val uris = selectedCalls().flatMap { c -> c.parts.map { it.uri } }
        if (uris.isEmpty()) return null
        _selected.value = emptySet()
        val send = Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
        return Intent.createChooser(send.setType("audio/ogg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
    }

    suspend fun delete(call: CallEntry, everywhere: Boolean): DeleteResult {
        if (player.state.value.key == call.key) player.stop()
        val result = container.callDeleter.delete(call, scopeOf(everywhere))
        if (result == DeleteResult.Deleted) _recordings.update { list -> list?.filterNot { r -> call.parts.any { it.uri == r.uri } } }
        if (result is DeleteResult.NeedsConsent) {
            waitingConsent = listOf(call)
            waitingEverywhere = everywhere
        }
        return result
    }

    /** Deleted only from the phone, the Mac keeps the call and the phone shows its copy. */
    private fun scopeOf(everywhere: Boolean) = if (everywhere) CallDeleter.Scope.Everywhere else CallDeleter.Scope.Here

    private val _trash = MutableStateFlow<List<CallDeleter.TrashedCall>>(emptyList())
    val trash: StateFlow<List<CallDeleter.TrashedCall>> = _trash.asStateFlow()
    private var waitingRestore: List<CallEntry> = emptyList()
    private var waitingPurge: List<CallEntry> = emptyList()

    fun loadTrash() = viewModelScope.launch { _trash.value = container.callDeleter.trashed() }

    suspend fun restore(calls: List<CallEntry>): CallDeleter.Batch =
        container.callDeleter.restore(calls).also {
            waitingRestore = it.waiting
            _trash.value = container.callDeleter.trashed()
            reload()
        }

    suspend fun purge(calls: List<CallEntry>): CallDeleter.Batch =
        container.callDeleter.purge(calls).also {
            waitingPurge = it.waiting
            _trash.value = container.callDeleter.trashed()
        }

    /** After the system dialog for the trash: [granted] when the user agreed. */
    fun onTrashConsent(granted: Boolean) = viewModelScope.launch {
        if (granted) {
            container.callDeleter.finishRestored(waitingRestore)
            container.callDeleter.finishPurged(waitingPurge)
        }
        waitingRestore = emptyList()
        waitingPurge = emptyList()
        _trash.value = container.callDeleter.trashed()
        reload()
    }

    /** Converts the call to M4A for apps and phones that do not open OGG; takes a few seconds per call. */
    suspend fun shareAsM4aIntent(call: CallEntry): Intent {
        val file = container.m4aExport.export(call)
        val uri = FileProvider.getUriForFile(container.context, "${container.context.packageName}.files", file)
        val send = Intent(Intent.ACTION_SEND).setType("audio/mp4").putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, null)
    }

    fun shareIntent(call: CallEntry): Intent {
        log.i { "sharing call with ${call.parts.size} part(s)" }
        val send = if (call.parts.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, call.first.uri)
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(call.parts.map { it.uri }))
        }
        return Intent.createChooser(send.setType("audio/ogg").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), null)
    }

    fun toggle(call: CallEntry) = player.toggle(call.key, call.parts.map { it.uri }, call.parts.map { it.durationMs })

    override fun onCleared() {
        player.stop()
    }

    private companion object {
        // The Mac's closer look takes a few minutes; the first pull of its result comes after this.
        const val MAC_WORK_SYNC_MS = 3 * 60_000L
        val log = Logger("LibraryViewModel")
        const val CHANGE_DEBOUNCE_MS = 500L
        const val SEARCH_DEBOUNCE_MS = 250L
        const val DESKTOP_HINT_AFTER_CALLS = 5
        // A summary older than the last few records says little about where the topic is now.
        const val TOPIC_SUMMARY_LOOKBACK = 3
    }
}
