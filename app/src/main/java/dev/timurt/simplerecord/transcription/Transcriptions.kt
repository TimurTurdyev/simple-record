package dev.timurt.simplerecord.transcription

import dev.timurt.simplerecord.core.model.Mark
import dev.timurt.simplerecord.core.model.RecordTopic
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.model.Topic
import android.content.Context
import android.net.Uri
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.transcription.data.CallLabel
import dev.timurt.simplerecord.transcription.data.JobState
import dev.timurt.simplerecord.transcription.data.TranscriptJob
import dev.timurt.simplerecord.transcription.data.DictionaryMerge
import dev.timurt.simplerecord.transcription.data.DictionaryWord
import dev.timurt.simplerecord.transcription.data.TranscriptStore
import dev.timurt.simplerecord.transcription.engine.Segment
import dev.timurt.simplerecord.transcription.engine.Word
import dev.timurt.simplerecord.transcription.model.SpeechModel
import dev.timurt.simplerecord.transcription.voice.VoicePrint
import dev.timurt.simplerecord.transcription.run.TranscriptionEvents
import dev.timurt.simplerecord.transcription.run.TranscriptionJob
import dev.timurt.simplerecord.transcription.run.TranscriptionService
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext
import org.json.JSONArray

/** The app's side of transcription: model, queue and transcripts. The work itself runs in the `:asr` process. */
class Transcriptions(private val context: Context, private val dispatchers: AppDispatchers) {
    private val store = TranscriptStore(context)
    val model = SpeechModel(context)
    /** The second build: more words heard, see SpeechModel.PLAIN. Optional; transcripts get better with it. */
    val plainModel = SpeechModel(context, SpeechModel.PLAIN)
    /** Voice prints of callers, for telling whether a known number speaks with its usual voice. Optional. */
    val voiceModel = SpeechModel(context, SpeechModel.VOICE)
    private val local = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    sealed interface ModelState {
        data object Missing : ModelState
        data class Importing(val readBytes: Long) : ModelState
        data class Downloading(val readBytes: Long, val totalBytes: Long) : ModelState
        data object Installed : ModelState
    }

    private val _modelState = MutableStateFlow(if (model.isInstalled()) ModelState.Installed else ModelState.Missing)
    val modelState: StateFlow<ModelState> = _modelState.asStateFlow()

    /** Fires on any change of the queue or transcripts, from either process. */
    val changes: Flow<Unit> = merge(TranscriptionEvents.changes(context), local).onStart { emit(Unit) }

    suspend fun importModel(uris: List<Uri>): SpeechModel.ImportResult = withContext(dispatchers.io) {
        _modelState.value = ModelState.Importing(0)
        var last = 0L
        val result = model.import(uris) { read ->
            if (read - last >= PROGRESS_STEP) {
                last = read
                _modelState.value = ModelState.Importing(read)
            }
        }
        _modelState.value = if (model.isInstalled()) ModelState.Installed else ModelState.Missing
        result
    }

    private val _plainState = MutableStateFlow(if (plainModel.isInstalled()) ModelState.Installed else ModelState.Missing)
    val plainState: StateFlow<ModelState> = _plainState.asStateFlow()

    private val _voiceState = MutableStateFlow(if (voiceModel.isInstalled()) ModelState.Installed else ModelState.Missing)
    val voiceState: StateFlow<ModelState> = _voiceState.asStateFlow()

    suspend fun downloadVoiceModel(): SpeechModel.ImportResult = withContext(dispatchers.io) {
        val result = fetch(voiceModel, _voiceState)
        // Prints for the calls already transcribed are made by the next pass of the queue.
        if (result == SpeechModel.ImportResult.Done) TranscriptionService.start(context)
        result
    }

    suspend fun deleteVoiceModel() = withContext(dispatchers.io) {
        voiceModel.delete()
        _voiceState.value = ModelState.Missing
    }

    suspend fun voicePrints(): List<VoicePrint> = withContext(dispatchers.io) { store.prints() }

    suspend fun fillNumbers(numbers: Map<String, String>) = withContext(dispatchers.io) { store.fillNumbers(numbers) }

    /** Downloads the second build alone, for a phone that already has the first. */
    suspend fun downloadPlainModel(): SpeechModel.ImportResult = withContext(dispatchers.io) { fetch(plainModel, _plainState) }

    private fun fetch(m: SpeechModel, state: MutableStateFlow<ModelState>): SpeechModel.ImportResult {
        downloadCancelled = false
        state.value = ModelState.Downloading(0, 0)
        var last = 0L
        log.i { "model download started" }
        val result = m.download(
            onProgress = { read, total ->
                // The next source starts again from zero.
                if (read < last || read - last >= PROGRESS_STEP || read == total) {
                    last = read
                    state.value = ModelState.Downloading(read, total)
                }
            },
            isCancelled = { downloadCancelled },
        )
        state.value = if (m.isInstalled()) ModelState.Installed else ModelState.Missing
        return result
    }

    @Volatile private var downloadCancelled = false

    /** Both builds: the punctuated one first, transcription works as soon as it is in. */
    suspend fun downloadModel(): SpeechModel.ImportResult = withContext(dispatchers.io) {
        val result = fetch(model, _modelState)
        if (result == SpeechModel.ImportResult.Done && !plainModel.isInstalled() && !downloadCancelled) fetch(plainModel, _plainState)
        result
    }

    fun cancelDownload() {
        downloadCancelled = true
    }

    suspend fun deleteModel() = withContext(dispatchers.io) {
        model.delete()
        plainModel.delete()
        _modelState.value = ModelState.Missing
        _plainState.value = ModelState.Missing
    }

    suspend fun jobs(): Map<String, TranscriptJob> = withContext(dispatchers.io) { store.jobs().associateBy { it.key } }

    suspend fun previews(): Map<String, String> = withContext(dispatchers.io) { store.previews() }

    suspend fun transcript(key: String): List<Segment> = withContext(dispatchers.io) { store.transcript(key) }

    /** The user's reading of a word; with [remember] it goes to the dictionary, so later calls spell it right. */
    suspend fun correctWord(key: String, segment: Segment, word: Word, text: String, remember: Boolean) = withContext(dispatchers.io) {
        store.correctWord(key, segment, word.startMs, text)
        if (remember && text.isNotBlank()) addWords(text.trim { !it.isLetterOrDigit() }, DictionaryWord.Source.Edit)
        local.tryEmit(Unit)
    }

    suspend fun labels(): Map<String, CallLabel> = withContext(dispatchers.io) { store.labels() }

    /** A spam decision for one transcript; [reasons] are shown to the user. */
    data class SpamMark(val spam: Boolean, val reasons: List<String>)

    /** Labels transcripts the rules have not seen yet; [judge] gets the key, the text and the call length. */
    suspend fun judgeNew(judge: suspend (key: String, text: String, callMs: Long) -> SpamMark) = withContext(dispatchers.io) {
        val keys = store.unjudged()
        if (keys.isEmpty()) return@withContext
        val jobs = store.jobs().associateBy { it.key }
        var spam = 0
        for (key in keys) {
            val callMs = ((jobs[key]?.durationSec ?: 0.0) * 1000).toLong()
            val mark = judge(key, store.transcriptText(key), callMs)
            store.setSpamVerdict(key, mark.spam, mark.reasons)
            if (mark.spam) spam++
        }
        log.i { "judged ${keys.size} call(s), $spam look like spam" }
        local.tryEmit(Unit)
    }

    suspend fun setSpam(key: String, spam: Boolean) = withContext(dispatchers.io) {
        store.setUserSpam(key, spam)
        local.tryEmit(Unit)
    }

    suspend fun setStarred(key: String, starred: Boolean) = withContext(dispatchers.io) {
        store.setStarred(key, starred)
        local.tryEmit(Unit)
    }

    suspend fun setTitle(key: String, title: String?) = withContext(dispatchers.io) {
        store.setTitle(key, title)
        local.tryEmit(Unit)
    }

    suspend fun marks(key: String, withDeleted: Boolean = false): List<Mark> = withContext(dispatchers.io) { store.marks(key, withDeleted) }

    suspend fun updateMark(id: String, note: String?, atMs: Long = System.currentTimeMillis()) = withContext(dispatchers.io) {
        store.updateMark(id, note, atMs)
        local.tryEmit(Unit)
    }

    suspend fun deleteMark(id: String, atMs: Long = System.currentTimeMillis()) = withContext(dispatchers.io) {
        store.deleteMark(id, atMs)
        local.tryEmit(Unit)
    }

    suspend fun addMarks(key: String, marks: List<Mark>) = withContext(dispatchers.io) {
        if (marks.isNotEmpty()) store.addMarks(key, marks)
    }

    private val _dictionary = MutableStateFlow<List<DictionaryWord>>(emptyList())
    /** The user's words, without deleted ones; call [loadDictionary] once to fill it. */
    val dictionary: StateFlow<List<DictionaryWord>> = _dictionary.asStateFlow()

    suspend fun loadDictionary() = withContext(dispatchers.io) { _dictionary.value = store.dictionary() }

    /** Adds what the user typed: each word on its own, so case forms of every one are caught. */
    suspend fun addWords(text: String, source: DictionaryWord.Source = DictionaryWord.Source.Manual) = withContext(dispatchers.io) {
        val now = System.currentTimeMillis()
        val words = text.split(Regex("[\\s,;]+")).map { it.trim('.', '!', '?', '"') }.filter { it.length >= 2 }
            .map { DictionaryWord.of(it, source, now) }.distinctBy { it.key }
        store.putWords(words)
        _dictionary.value = store.dictionary()
    }

    suspend fun removeWord(key: String) = withContext(dispatchers.io) {
        store.dictionary(withDeleted = true).firstOrNull { it.key == key }?.let {
            store.putWords(listOf(it.copy(deleted = true, updatedMs = System.currentTimeMillis())))
        }
        _dictionary.value = store.dictionary()
    }

    /** The whole list with deletions, for the Mac. */
    suspend fun dictionaryJson(): JSONArray = withContext(dispatchers.io) { JSONArray(store.dictionary(withDeleted = true).map { it.toJson() }) }

    /** Takes the list after the Mac merged it with its own; a change made here meanwhile still wins by its time. */
    suspend fun mergeDictionary(other: JSONArray) = withContext(dispatchers.io) {
        val words = (0 until other.length()).mapNotNull { other.optJSONObject(it)?.let(DictionaryWord::fromJson) }
        store.putWords(DictionaryMerge.merge(store.dictionary(withDeleted = true), words))
        _dictionary.value = store.dictionary()
    }

    suspend fun tasks(): List<Task> = withContext(dispatchers.io) { store.tasks() }

    suspend fun taskItems(withDeleted: Boolean = false): Map<String, List<Task.Item>> = withContext(dispatchers.io) { store.taskItems(withDeleted) }

    suspend fun replaceTaskItems(taskId: String, items: List<Task.Item>) = withContext(dispatchers.io) { store.replaceItems(taskId, items) }

    suspend fun addItemsIfNone(taskId: String, texts: List<String>) = withContext(dispatchers.io) { store.addItemsIfNone(taskId, texts) }



    suspend fun putTasks(tasks: List<Task>) = withContext(dispatchers.io) { if (tasks.isNotEmpty()) store.putTasks(tasks) }

    suspend fun unscannedForTasks(): List<String> = withContext(dispatchers.io) { store.unscannedForTasks() }

    suspend fun forgetTaskScans() = withContext(dispatchers.io) { store.forgetTaskScans() }

    suspend fun markScannedForTasks(key: String) = withContext(dispatchers.io) { store.markScannedForTasks(key) }

    suspend fun setParties(key: String, parties: Int) = withContext(dispatchers.io) { store.setParties(key, parties) }

    suspend fun setPeer(key: String, peer: String) = withContext(dispatchers.io) { store.setPeer(key, peer) }

    suspend fun transcriptText(key: String): String = withContext(dispatchers.io) { store.transcriptText(key) }

    suspend fun search(query: String): Set<String> = withContext(dispatchers.io) {
        runCatching { store.search(query) }.onFailure { log.w(it) { "search failed" } }.getOrDefault(emptySet())
    }

    /** What the queue needs to know about a call: [key] is the file name of its first part. */
    /** [number] lets the run listen for the contact's name. */
    data class CallAudio(val key: String, val parts: List<String>, val durationSec: Double, val number: String? = null)

    /** Transcribes one call now, in the foreground; again if it was done or failed. Call from a visible screen. */
    suspend fun transcribeNow(call: CallAudio) {
        withContext(dispatchers.io) { store.enqueue(call.key, call.parts, call.durationSec, force = true, number = call.number) }
        log.i { "transcription requested for a call with ${call.parts.size} part(s)" }
        local.tryEmit(Unit)
        TranscriptionService.start(context)
    }

    /** Continues a transcript that stopped part way, in the foreground. Call from a visible screen. */
    suspend fun resumeNow(key: String) {
        withContext(dispatchers.io) { store.resume(key) }
        log.i { "transcription resumed" }
        local.tryEmit(Unit)
        TranscriptionService.start(context)
    }

    /** Saves the transcript made while the note was recorded; the queue then has nothing to do for it. */
    suspend fun saveLive(call: CallAudio, segments: List<Segment>) = withContext(dispatchers.io) {
        store.saveDone(call.key, call.parts, call.durationSec, segments)
        log.i { "live transcript saved, ${segments.size} segments" }
        local.tryEmit(Unit)
        TranscriptionEvents.sendJobDone(context)
    }

    /** Queues calls never transcribed for the charging job, or for a run right away when [now]. */
    suspend fun queueMissing(calls: List<CallAudio>, now: Boolean = false) {
        if (!model.isInstalled()) return
        val added = withContext(dispatchers.io) {
            val known = store.jobs().map { it.key }.toSet()
            calls.filter { it.key !in known }.onEach { store.enqueue(it.key, it.parts, it.durationSec, force = false, number = it.number) }.size
        }
        val pending = withContext(dispatchers.io) { store.jobs().count { it.state == JobState.Queued } }
        log.d { "queued $added new call(s), $pending waiting" }
        if (added > 0) local.tryEmit(Unit)
        if (pending > 0) {
            TranscriptionJob.schedule(context)
            if (now) TranscriptionJob.scheduleSoon(context)
        }
    }

    fun cancelCharging() = TranscriptionJob.cancel(context)

    suspend fun delete(key: String) = withContext(dispatchers.io) {
        store.delete(key)
        local.tryEmit(Unit)
    }

    suspend fun trash() = withContext(dispatchers.io) { store.trash() }

    /** [scope] is one of the TranscriptStore SCOPE_ values. */
    suspend fun putTrash(keys: Collection<String>, scope: String, atMs: Long = System.currentTimeMillis()) = withContext(dispatchers.io) {
        store.putTrash(keys, scope, atMs)
        local.tryEmit(Unit)
    }

    /** The call is gone from the phone for good and stays on the Mac; the phone shows the Mac's copy. */
    suspend fun markOffloaded(keys: Collection<String>) = withContext(dispatchers.io) {
        store.putTrash(keys, TranscriptStore.SCOPE_OFFLOADED, System.currentTimeMillis())
    }

    suspend fun macOps() = withContext(dispatchers.io) { store.macOps() }

    suspend fun putMacOps(keys: Collection<String>, deleted: Boolean, atMs: Long = System.currentTimeMillis()) =
        withContext(dispatchers.io) { store.putMacOps(keys, deleted, atMs) }

    suspend fun macOpSent(op: TranscriptStore.MacOp) = withContext(dispatchers.io) { store.macOpSent(op) }

    suspend fun dropTrash(keys: Collection<String>) = withContext(dispatchers.io) {
        store.dropTrash(keys)
        local.tryEmit(Unit)
    }

    suspend fun topics(): List<Topic> = withContext(dispatchers.io) { store.topics() }

    suspend fun putTopics(topics: Collection<Topic>) = withContext(dispatchers.io) { if (topics.isNotEmpty()) store.putTopics(topics) }

    suspend fun topicSent(id: String, updatedMs: Long) = withContext(dispatchers.io) { store.topicSent(id, updatedMs) }

    suspend fun recordTopics(): Map<String, RecordTopic> = withContext(dispatchers.io) { store.recordTopics() }

    suspend fun putRecordTopic(entry: RecordTopic) = withContext(dispatchers.io) { store.putRecordTopic(entry) }

    suspend fun recordTopicSent(key: String, updatedMs: Long, macTopic: String?) =
        withContext(dispatchers.io) { store.recordTopicSent(key, updatedMs, macTopic) }

    companion object {
        private val log = Logger("Transcriptions")
        private const val PROGRESS_STEP = 1L * 1024 * 1024
    }
}
