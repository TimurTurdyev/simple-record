package dev.timurt.simplerecord.detection

import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.core.logging.maskNumber
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class DetectionMode { InCall, PhoneState }

interface CallDetector {
    val events: SharedFlow<CallEvent>
}

/** Collects events from whichever detection component is enabled. Call from the main thread. */
class CallEvents(isTracked: (CallInfo) -> Boolean = { true }) : CallDetector {
    private val _events = MutableSharedFlow<CallEvent>(
        extraBufferCapacity = 16,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    override val events: SharedFlow<CallEvent> = _events.asSharedFlow()

    private val _muted = MutableStateFlow<Boolean?>(null)
    /** The user muted the microphone in the call; null when the detection mode cannot tell. */
    val muted: StateFlow<Boolean?> = _muted.asStateFlow()

    fun setMuted(on: Boolean?) {
        if (_muted.value == on) return
        _muted.value = on
        log.d { "muted=$on" }
    }

    val tracker = CallActivityTracker(isTracked) { event ->
        when (event) {
            is CallEvent.ActivityStarted ->
                log.i { "call activity started: ${event.call.direction} ${event.call.route} ${maskNumber(event.call.number)}" }
            CallEvent.ActivityEnded -> log.i { "call activity ended" }
            is CallEvent.Ignored -> log.i { "call not tracked: ${event.call.route} app=${event.call.app}" }
        }
        _events.tryEmit(event)
    }

    private companion object {
        val log = Logger("CallEvents")
    }
}
