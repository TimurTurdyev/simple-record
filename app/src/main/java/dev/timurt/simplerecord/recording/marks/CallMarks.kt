package dev.timurt.simplerecord.recording.marks

import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.model.Mark
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.session.RecordingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Marks set while a call is recorded. The call's files are not known until it ends, so the marks wait here
 * and are handed over with [take]. Times count from the moment the recording of the call started.
 */
class CallMarks(state: StateFlow<RecordingState>, scope: CoroutineScope) {
    private val _marks = MutableStateFlow<List<Mark>>(emptyList())
    val marks: StateFlow<List<Mark>> = _marks.asStateFlow()

    @Volatile private var call: CallInfo? = null
    @Volatile private var startMs = 0L

    init {
        scope.launch {
            state.collect { s ->
                val current = when (s) {
                    is RecordingState.Starting -> s.call
                    is RecordingState.Recording -> s.call
                    else -> null
                } ?: return@collect
                if (current != call) {
                    call = current
                    startMs = 0
                    _marks.value = emptyList()
                }
                if (s is RecordingState.Recording && startMs == 0L) startMs = s.sinceMs
            }
        }
    }

    /** Where the recording is now, or null when nothing is being recorded yet. */
    fun nowMs(): Long? = startMs.takeIf { it > 0 }?.let { System.currentTimeMillis() - it }

    /** Marks this moment; returns its time, to attach a note to it later. */
    fun add(note: String? = null): Long? {
        val at = nowMs() ?: return null
        _marks.update { it + Mark(at, note) }
        log.d { "mark at ${at / 1000} s" }
        return at
    }

    fun setNote(atMs: Long, note: String) {
        _marks.update { list -> list.map { if (it.atMs == atMs) it.copy(note = note.trim().ifEmpty { null }, updatedMs = System.currentTimeMillis()) else it } }
    }

    fun remove(atMs: Long) {
        _marks.update { list -> list.filterNot { it.atMs == atMs } }
    }

    /** The marks of the call that just ended, for its files; the list starts empty for the next call. */
    fun take(): List<Mark> {
        val list = _marks.value
        _marks.value = emptyList()
        call = null
        startMs = 0
        return list
    }

    private companion object {
        val log = Logger("CallMarks")
    }
}
