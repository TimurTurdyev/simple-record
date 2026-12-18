package dev.timurt.simplerecord.recording.session

import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.output.RecordingFile

sealed interface RecordingState {
    data object Idle : RecordingState

    data class Starting(val call: CallInfo, val part: Int) : RecordingState

    data class Recording(val call: CallInfo, val file: RecordingFile, val sinceMs: Long, val part: Int) : RecordingState

    data class Stopping(val call: CallInfo) : RecordingState

    /** [retryInMs] is null when the session gave up until the call ends. */
    data class Failed(val call: CallInfo, val failure: RecordingFailure, val retryInMs: Long?) : RecordingState
}

sealed interface RecordingFailure {
    val retryable: Boolean

    data class ShellUnavailable(val reason: String) : RecordingFailure {
        override val retryable get() = false
    }

    data class Storage(val message: String) : RecordingFailure {
        override val retryable get() = false
    }

    data class CaptureEnded(val reason: String) : RecordingFailure {
        override val retryable get() = true
    }

    data class CaptureError(val message: String) : RecordingFailure {
        override val retryable get() = true
    }

    data class WriteError(val message: String) : RecordingFailure {
        override val retryable get() = true
    }

    data object StartTimeout : RecordingFailure {
        override val retryable get() = true
    }
}
