package dev.timurt.simplerecord.aftercall

import dev.timurt.simplerecord.core.model.Mark
import dev.timurt.simplerecord.tasks.TaskBook
import dev.timurt.simplerecord.core.model.Task
import dev.timurt.simplerecord.core.model.Topic
import dev.timurt.simplerecord.recording.marks.CallMarks
import android.content.Context
import dev.timurt.simplerecord.R
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.text.displayName
import dev.timurt.simplerecord.core.storage.RecordingFiles
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.detection.voip.AppNames
import dev.timurt.simplerecord.library.data.CallDeleter
import dev.timurt.simplerecord.library.data.CallEntry
import dev.timurt.simplerecord.library.data.ContactsLookup
import dev.timurt.simplerecord.library.data.DeleteResult
import dev.timurt.simplerecord.library.data.RecordingName
import dev.timurt.simplerecord.library.data.RecordingsRepository
import dev.timurt.simplerecord.library.labels.Deadlines
import dev.timurt.simplerecord.library.labels.SpamRules
import dev.timurt.simplerecord.library.notify.CallCard
import dev.timurt.simplerecord.macsync.MacSync
import dev.timurt.simplerecord.recording.output.RecordingFile
import dev.timurt.simplerecord.recording.session.RecordingState
import dev.timurt.simplerecord.settings.data.Settings
import dev.timurt.simplerecord.settings.data.SettingsRepository
import dev.timurt.simplerecord.library.imports.ImportKind
import dev.timurt.simplerecord.library.imports.ImportRegistry
import dev.timurt.simplerecord.library.imports.ImportSource
import dev.timurt.simplerecord.library.imports.RecordingImporter
import dev.timurt.simplerecord.transcription.Transcriptions
import dev.timurt.simplerecord.transcription.data.JobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDateTime

/**
 * Everything that happens to a call once it is recorded: short calls dropped, the card, the transcription
 * queue, sending to the Mac, spam marks and their cleanup.
 */
class AfterCall(
    private val context: Context,
    private val settings: SettingsRepository,
    private val contacts: ContactsLookup,
    private val files: RecordingFiles,
    private val recordings: RecordingsRepository,
    private val transcriptions: Transcriptions,
    private val deleter: CallDeleter,
    private val callCard: CallCard,
    private val macSync: MacSync,
    private val sessionState: StateFlow<RecordingState>,
    private val callMarks: CallMarks,
    private val parties: () -> Int,
    private val scope: CoroutineScope,
    /** Living topics, for the card to offer the one the caller is on. */
    private val topics: () -> List<Topic> = { emptyList() },
    private val tasks: TaskBook? = null,
    private val importer: RecordingImporter? = null,
) {
    /** [app] and [peer] name a messenger call, which has no number to name it by. */
    private class Pending(
        val key: String, val number: String?, val callMs: Long, val marks: List<Mark>, val parties: Int, val app: String?, val peer: String?,
    )

    @Volatile private var pending: Pending? = null

    /**
     * Session hook: runs under the session lock before it reports idle, so the queue and the Mac never see
     * a dropped call. Kept short on purpose; the card waits for idle.
     */
    suspend fun onCallFinished(call: CallInfo, kept: List<RecordingFile>, callMs: Long) {
        val marks = callMarks.take()
        if (kept.isEmpty() || dropIfShort(call, kept, callMs)) return
        pending = Pending(kept.first().name, call.number, callMs, marks, parties(), call.app?.let { AppNames.of(context, it) }, call.peer)
    }

    @OptIn(FlowPreview::class)
    fun start() {
        scope.launch {
            var wasActive = false
            sessionState.collect { state ->
                val active = state !is RecordingState.Idle
                if (wasActive && !active) afterIdle()
                wasActive = active
            }
        }
        scope.launch {
            transcriptions.changes.debounce(JUDGE_DEBOUNCE_MS).collect { onTranscriptDone() }
        }
        // The Mac's suggestions for a call come minutes after it; the card still in the shade shows them.
        tasks?.let { book ->
            scope.launch {
                book.arrived.collect { key ->
                    val card = callCard.current ?: return@collect
                    if (card.key == key && System.currentTimeMillis() - card.shownMs <= CARD_TASKS_MS) refreshCard()
                }
            }
        }
        scope.launch {
            settings.settings.map { it.transcribeOnCharging }.distinctUntilChanged().collect { on ->
                if (on) queueTranscriptions() else transcriptions.cancelCharging()
            }
        }
    }

    /** A transcript is ready: mark it and fill the card in. */
    suspend fun onTranscriptDone() {
        judgeAndClean()
        refreshCard()
    }

    /**
     * Queues calls without a transcript; worked by the `:asr` process on the charger, or right away after
     * a call when [afterCall] and the setting allows it.
     */
    suspend fun queueTranscriptions(afterCall: Boolean = false) {
        val s = settings.current()
        val now = afterCall && s.transcribeAfterCall
        if (!s.transcribeOnCharging && !now) return
        runCatching {
            val calls = CallEntry.from(recordings.list())
            transcriptions.fillNumbers(calls.mapNotNull { c -> c.info?.number?.let { c.transcriptKey to it } }.toMap())
            transcriptions.queueMissing(calls.map { it.audio() }, now)
        }
            .onFailure { log.w(it) { "cannot queue calls for transcription" } }
    }

    private suspend fun afterIdle() {
        pending?.let { p ->
            pending = null
            transcriptions.addMarks(p.key, p.marks)
            if (p.parties > 1) transcriptions.setParties(p.key, p.parties)
            // The title reaches the Mac with the file even when it missed the call itself.
            if (p.app != null && p.number == null && transcriptions.labels()[p.key]?.title == null) transcriptions.setTitle(p.key, p.app)
            if (p.peer != null && p.number == null) transcriptions.setPeer(p.key, p.peer)
            val name = if (p.number == null) p.peer ?: p.app ?: title(null) else title(p.number)
            if (settings.current().afterCallCard) callCard.show(CallCard.Shown(p.key, name, p.callMs, Topic.byNumber(topics(), p.number)))
        }
        queueTranscriptions(afterCall = true)
        macSync.syncSoon()
        scheduleImport(IMPORT_AFTER_CALL_MS)
    }

    /**
     * The dialer finishes its file after the call; the job waits for that and runs even if the app is gone by then.
     * [replace] false keeps a job already scheduled or running: the one that started the app would stop itself.
     */
    suspend fun scheduleImport(delayMs: Long, replace: Boolean = true) {
        val s = settings.current()
        if (importer == null || !s.importAuto || (s.importFolder == null && s.importMemoFolder == null)) return
        ImportJob.schedule(context, delayMs, replace)
    }

    private val _importing = MutableStateFlow(false)

    /** True while a run is on, whoever started it: the screen shows it even when reopened. */
    val importing: StateFlow<Boolean> = _importing.asStateFlow()

    /** Imports from the chosen folders now; new files go to the transcription queue and the Mac like our own. */
    suspend fun importForeign(): ImportRegistry.Summary? = try {
        _importing.value = true
        runImport()
    } finally {
        _importing.value = false
    }

    /** What the originals in the chosen folders take; null when no folder is chosen. */
    suspend fun importSourcesSize(): Long? {
        val sources = importSources(settings.current())
        return if (sources.isEmpty()) null else importer?.sourcesSize(sources)
    }

    private fun importSources(s: Settings) = listOfNotNull(
        s.importFolder?.let { ImportSource(it, ImportKind.Calls) },
        s.importMemoFolder?.let { ImportSource(it, ImportKind.Memos) },
    )

    private suspend fun runImport(): ImportRegistry.Summary? {
        val s = settings.current()
        val sources = importSources(s)
        if (sources.isEmpty()) return null
        // The dialer recorded the short call we dropped: it must not come back through the import.
        val summary = importer?.run(sources, s.importDeleteOriginals) { call, durationMs -> isUnwantedShort(call.number, durationMs) } ?: return null
        if (summary.imported > 0) {
            queueTranscriptions(afterCall = true)
            macSync.syncSoon()
        }
        return summary
    }

    /** Returns true when the call was dropped. */
    private suspend fun dropIfShort(call: CallInfo, kept: List<RecordingFile>, callMs: Long): Boolean {
        if (!isUnwantedShort(call.number, callMs)) return false
        kept.forEach { files.delete(it.uri) }
        log.i { "short call (${callMs / 1000} s) not kept, ${kept.size} file(s) deleted" }
        return true
    }

    /** A short call the settings do not keep. A number that may be a contact is always kept. */
    private suspend fun isUnwantedShort(number: String?, callMs: Long): Boolean {
        val s = settings.current()
        if (s.skipShortCallsSec <= 0 || callMs >= s.skipShortCallsSec * 1000L) return false
        if (s.skipShortUnknownOnly && number != null) {
            when (contacts.isContact(number)) {
                false -> Unit
                true -> return false
                null -> {
                    log.i { "short call kept: contacts cannot be checked" }
                    return false
                }
            }
        }
        return true
    }

    private suspend fun refreshCard() {
        val card = callCard.current ?: return
        val suggestions = tasks?.tasks?.value?.count { it.key == card.key && it.state == Task.State.Suggested && !it.done && !it.doubt } ?: 0
        if (transcriptions.jobs()[card.key]?.state != JobState.Done) {
            if (suggestions > 0) callCard.show(card, suggestions = suggestions)
            return
        }
        val label = transcriptions.labels()[card.key] ?: return
        val text = if (label.isSpam) {
            context.getString(R.string.label_spam_because, label.reasons.joinToString(", "))
        } else {
            transcriptions.transcriptText(card.key).take(CARD_TEXT_CHARS).ifBlank { context.getString(R.string.transcript_empty) }
        }
        val deadline = if (label.isSpam) null else Deadlines.find(transcriptions.transcript(card.key).map { it.text }, LocalDateTime.now()).firstOrNull()
        callCard.show(card, text, label.isSpam, deadline, suggestions)
    }

    /**
     * Marks new transcripts. Hiding needs little evidence because it is undone with one tap; deleting needs
     * contacts to be readable and either the user's own mark or two strong phrases.
     */
    private suspend fun judgeAndClean() {
        runCatching {
            transcriptions.judgeNew { key, text, callMs ->
                val name = RecordingName.parse(key)
                // A voice note is the user's own words, never spam.
                if (name?.direction == CallDirection.Memo) return@judgeNew Transcriptions.SpamMark(false, emptyList())
                val number = name?.number
                val known = number?.let { contacts.isContact(it) } == true
                val verdict = SpamRules.judge(text, known, callMs)
                Transcriptions.SpamMark(verdict.spam, verdict.reasons)
            }
            if (!settings.current().deleteSpam || !contacts.granted()) return@runCatching
            val cutoff = System.currentTimeMillis() - SPAM_KEEP_MS
            val stale = transcriptions.labels().values.filter {
                it.isSpam && !it.starred && it.spamAtMs in 1 until cutoff && (it.userSpam == true || SpamRules.confident(it.reasons))
            }.map { it.key }.toSet()
            if (stale.isEmpty()) return@runCatching
            var removed = 0
            for (call in CallEntry.from(recordings.list())) {
                if (call.transcriptKey !in stale) continue
                val number = call.info?.number
                if (number != null && contacts.isContact(number) != false) continue
                if (deleter.delete(call, CallDeleter.Scope.Local) == DeleteResult.Deleted) removed++
            }
            log.i { "spam older than a week removed: $removed call(s)" }
        }.onFailure { log.w(it) { "spam cleanup failed" } }
    }

    private suspend fun title(number: String?): String =
        displayName(number, number?.let { contacts.names(listOf(it)) }.orEmpty(), context.getString(R.string.unknown_number))

    private companion object {
        val log = Logger("AfterCall")
        const val SPAM_KEEP_MS = 7L * 24 * 60 * 60 * 1000
        const val CARD_TEXT_CHARS = 300
        const val JUDGE_DEBOUNCE_MS = 2_000L
        const val IMPORT_AFTER_CALL_MS = 30_000L
        // Suggestions arriving later than this belong to the task list, not to a card long gone from view.
        const val CARD_TASKS_MS = 60 * 60_000L
    }
}
