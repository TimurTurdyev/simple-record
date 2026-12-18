package dev.timurt.simplerecord.recording.session

import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.shell.ShellUnavailableException
import dev.timurt.simplerecord.core.storage.StorageException
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.capture.AudioCapture
import dev.timurt.simplerecord.recording.capture.CaptureConfig
import dev.timurt.simplerecord.recording.capture.CaptureEndedException
import dev.timurt.simplerecord.recording.policy.CapturePlan
import dev.timurt.simplerecord.recording.output.RecordingOutputs
import dev.timurt.simplerecord.recording.output.RecordingWriteException
import dev.timurt.simplerecord.recording.output.RecordingWriter
import dev.timurt.simplerecord.recording.output.RecordingFile
import dev.timurt.simplerecord.recording.capture.AudioPacket
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private class StartTimeoutException : Exception("no audio within the start timeout")

/** Sees every captured packet; must never throw into the recording or block it. */
interface PacketObserver {
    /** A call activity starts recording with [plan]. */
    fun onStart(call: CallInfo, plan: CapturePlan) {}

    fun onPacket(packet: AudioPacket)

    /** The call is over; drop any state. */
    fun onStop()
}

/**
 * The only source of truth about recording. Owns one call activity at a time:
 * start -> record -> on interruption retry into a continuation file -> stop.
 */
class RecordingSession(
    private val capture: AudioCapture,
    private val outputs: RecordingOutputs,
    private val dispatchers: AppDispatchers,
    private val scope: CoroutineScope,
    private val config: CaptureConfig = CaptureConfig(),
    private val now: () -> Long = System::currentTimeMillis,
    private val observer: PacketObserver? = null,
    /** Runs after the last file of a call is closed and before the session reports idle. */
    private val onCallFinished: suspend (call: CallInfo, files: List<RecordingFile>, callMs: Long) -> Unit = { _, _, _ -> },
) {
    private val _state = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    private val transitions = Mutex()
    private var job: Job? = null
    private val keptFiles = ArrayList<RecordingFile>()

    /** [plan] is the call's capture; the dictaphone's own capture has none and takes the default. */
    suspend fun start(call: CallInfo, plan: CapturePlan = config.plan) = transitions.withLock {
        val current = _state.value
        if (current !is RecordingState.Idle) {
            log.w { "start ignored in ${current.name}" }
            return@withLock
        }
        move(RecordingState.Starting(call, part = 1))
        synchronized(keptFiles) { keptFiles.clear() }
        runCatching { observer?.onStart(call, plan) }.onFailure { log.w(it) { "packet observer failed to start" } }
        job = scope.launch(dispatchers.io) { run(call, config.copy(plan = plan)) }
    }

    suspend fun stop() = transitions.withLock {
        val running = job ?: run {
            log.d { "stop ignored in ${_state.value.name}" }
            return@withLock
        }
        val call = callOf(_state.value)
        call?.let { move(RecordingState.Stopping(it)) }
        running.cancelAndJoin()
        job = null
        runCatching { observer?.onStop() }.onFailure { log.w(it) { "packet observer failed to stop" } }
        if (call != null) {
            val files = synchronized(keptFiles) { keptFiles.toList() }
            runCatching { onCallFinished(call, files, now() - call.startedAtMs) }
                .onFailure { log.e(it) { "after-call step failed" } }
        }
        move(RecordingState.Idle)
    }

    private suspend fun run(call: CallInfo, capture: CaptureConfig) {
        var part = 1
        var failuresInRow = 0
        while (currentCoroutineContext().isActive) {
            val attempt = recordOnce(call, capture, part)
            if (attempt.keptFile) part++
            failuresInRow = if (attempt.recordedMs >= STABLE_RECORDING_MS) 1 else failuresInRow + 1

            val failure = attempt.failure
            if (!failure.retryable || failuresInRow > RETRY_DELAYS_MS.size) {
                log.e { "giving up until the call ends: $failure (failures in a row: $failuresInRow)" }
                publish(RecordingState.Failed(call, failure, retryInMs = null))
                awaitCancellation()
            }
            val wait = RETRY_DELAYS_MS[failuresInRow - 1]
            log.w { "recording interrupted: $failure, retry ${failuresInRow}/${RETRY_DELAYS_MS.size} in ${wait}ms" }
            publish(RecordingState.Failed(call, failure, retryInMs = wait))
            delay(wait)
        }
    }

    private class Attempt(val failure: RecordingFailure, val keptFile: Boolean, val recordedMs: Long)

    private suspend fun recordOnce(call: CallInfo, captureConfig: CaptureConfig, part: Int): Attempt {
        publish(RecordingState.Starting(call, part))
        var writer: RecordingWriter? = null
        var recordingSince = 0L
        val failure = try {
            writer = outputs.open(call, part)
            coroutineScope {
                val watchdog = launch {
                    delay(START_TIMEOUT_MS)
                    throw StartTimeoutException()
                }
                capture.open(captureConfig).collect { packet ->
                    writer.write(packet)
                    observer?.let { o -> runCatching { o.onPacket(packet) }.onFailure { log.w(it) { "packet observer failed" } } }
                    if (!packet.isConfig && recordingSince == 0L) {
                        watchdog.cancel()
                        recordingSince = now()
                        publish(RecordingState.Recording(call, writer.file, recordingSince, part))
                    }
                }
            }
            RecordingFailure.CaptureEnded("stream completed")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            classify(e)
        } finally {
            writer?.let { w ->
                withContext(NonCancellable) {
                    runCatching { outputs.close(w) }
                        .onSuccess { kept -> kept?.let { synchronized(keptFiles) { keptFiles += it } } }
                        .onFailure { log.e(it) { "close failed" } }
                }
            }
        }
        val kept = writer != null && writer.mediaPackets > 0
        val recordedMs = if (recordingSince == 0L) 0L else now() - recordingSince
        return Attempt(failure, kept, recordedMs)
    }

    private fun classify(e: Exception): RecordingFailure = when (e) {
        is CaptureEndedException -> RecordingFailure.CaptureEnded(e.reason)
        is ShellUnavailableException -> RecordingFailure.ShellUnavailable(e.message.orEmpty())
        is StorageException -> RecordingFailure.Storage(e.message.orEmpty())
        is RecordingWriteException -> RecordingFailure.WriteError(e.message.orEmpty())
        is StartTimeoutException -> RecordingFailure.StartTimeout
        else -> RecordingFailure.CaptureError("${e.javaClass.simpleName}: ${e.message}")
    }.also { log.w(e) { "attempt failed: $it" } }

    /** State changes from the worker are dropped once [stop] cancelled it. */
    private suspend fun publish(next: RecordingState) {
        if (!currentCoroutineContext().isActive) return
        move(next)
    }

    private fun move(next: RecordingState) {
        val prev = _state.value
        if (prev == next) return
        _state.value = next
        log.i { "${prev.name} -> ${next.name}${describe(next)}" }
    }

    private fun callOf(state: RecordingState): CallInfo? = when (state) {
        is RecordingState.Starting -> state.call
        is RecordingState.Recording -> state.call
        is RecordingState.Stopping -> state.call
        is RecordingState.Failed -> state.call
        RecordingState.Idle -> null
    }

    private fun describe(state: RecordingState) = when (state) {
        is RecordingState.Starting -> " part=${state.part}"
        is RecordingState.Recording -> " file=${state.file.name}"
        is RecordingState.Failed -> " ${state.failure} retryIn=${state.retryInMs}"
        else -> ""
    }

    // Spelled out: a release build renames the classes.
    private val RecordingState.name get() = when (this) {
        RecordingState.Idle -> "Idle"
        is RecordingState.Starting -> "Starting"
        is RecordingState.Recording -> "Recording"
        is RecordingState.Stopping -> "Stopping"
        is RecordingState.Failed -> "Failed"
    }

    companion object {
        private val log = Logger("RecordingSession")
        const val START_TIMEOUT_MS = 15_000L
        const val STABLE_RECORDING_MS = 30_000L
        val RETRY_DELAYS_MS = listOf(1_000L, 2_000L, 4_000L)
    }
}
