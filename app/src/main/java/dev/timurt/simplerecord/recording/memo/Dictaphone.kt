package dev.timurt.simplerecord.recording.memo

import dev.timurt.simplerecord.core.model.Mark
import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.capture.CaptureConfig
import dev.timurt.simplerecord.recording.capture.MicCapture
import dev.timurt.simplerecord.recording.output.RecordingFile
import dev.timurt.simplerecord.recording.output.RecordingOutputs
import dev.timurt.simplerecord.recording.session.RecordingSession
import dev.timurt.simplerecord.recording.session.RecordingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Voice notes: the call recording machinery with the microphone as its source. A call takes the mic,
 * so a ringing or active call pauses the note.
 */
class Dictaphone(
    outputs: RecordingOutputs,
    dispatchers: AppDispatchers,
    private val scope: CoroutineScope,
    callState: StateFlow<RecordingState>,
    private val onStart: (task: String?) -> Unit,
    fakeMic: () -> java.io.File? = { null },
    /** Gets the finished note, or null when nothing was kept. Runs after the session is idle again. */
    private val onFinished: suspend (Note?) -> Unit,
) {
    /** [key] is the first part's file name; [marks] are in ms of the note; [task] is the task it was recorded into. */
    data class Note(val key: String, val parts: List<String>, val durationMs: Long, val marks: List<Mark>, val task: String? = null)

    val mic = MicCapture(dispatchers, fakeMic)

    private val _marks = MutableStateFlow<List<Mark>>(emptyList())
    val marks: StateFlow<List<Mark>> = _marks.asStateFlow()

    private val _lastKey = MutableStateFlow<String?>(null)
    /** Key of the note that just ended, for the screen to open it. */
    val lastKey: StateFlow<String?> = _lastKey.asStateFlow()

    private val _task = MutableStateFlow<String?>(null)
    /** The task the note now recorded goes into; null for a note of its own. */
    val task: StateFlow<String?> = _task.asStateFlow()

    val session = RecordingSession(
        capture = mic,
        outputs = outputs,
        dispatchers = dispatchers,
        scope = scope,
        // A microphone carries more than a phone line; past 48 kbit/s speech gains nothing.
        config = CaptureConfig(bitRate = 48_000),
        onCallFinished = { _, kept, _ -> finished(kept) },
    )

    init {
        scope.launch {
            callState.collect { call ->
                if (call !is RecordingState.Idle && session.state.value !is RecordingState.Idle && !mic.paused.value) {
                    log.i { "call started, note paused" }
                    mic.setPaused(true)
                }
            }
        }
    }

    /** The ended note was saved or thrown away; the recorder no longer asks about it. */
    fun settle() {
        _lastKey.value = null
    }

    suspend fun start(task: String? = null) {
        _marks.value = emptyList()
        _lastKey.value = null
        _task.value = task
        mic.reset()
        onStart(task)
        session.start(CallInfo(number = null, direction = CallDirection.Memo, startedAtMs = System.currentTimeMillis()))
    }

    suspend fun stop() = session.stop()

    fun togglePause() = mic.setPaused(!mic.paused.value)

    /** Marks this moment of the note; returns its time, to attach a text to it. */
    fun mark(): Long {
        val at = mic.recordedMs.value
        _marks.update { it + Mark(at) }
        log.d { "mark at ${at / 1000} s" }
        return at
    }

    fun removeMark(atMs: Long) {
        _marks.update { list -> list.filterNot { it.atMs == atMs } }
    }

    fun setNote(atMs: Long, text: String) {
        _marks.update { list -> list.map { if (it.atMs == atMs) it.copy(note = text.trim().ifEmpty { null }, updatedMs = System.currentTimeMillis()) else it } }
    }

    private fun finished(kept: List<RecordingFile>) {
        val note = kept.firstOrNull()?.let { Note(it.name, kept.map(RecordingFile::location), mic.recordedMs.value, _marks.value, _task.value) }
        // A task's voice note stays on the task's page; the recorder has nothing to ask about it.
        if (note != null) {
            if (note.task == null) _lastKey.value = note.key
            log.i { "note saved: ${kept.size} part(s), ${note.marks.size} mark(s)" }
        }
        scope.launch { onFinished(note) }
    }

    private companion object {
        val log = Logger("Dictaphone")
    }
}
