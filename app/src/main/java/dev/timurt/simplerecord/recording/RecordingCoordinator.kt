package dev.timurt.simplerecord.recording

import android.content.Context
import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.CallDetector
import dev.timurt.simplerecord.detection.CallEvent
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.policy.CaptureDecider
import dev.timurt.simplerecord.recording.policy.CaptureDecision
import dev.timurt.simplerecord.recording.policy.SkipReason
import dev.timurt.simplerecord.recording.service.RecordingNotifications
import dev.timurt.simplerecord.recording.service.RecordingService
import dev.timurt.simplerecord.recording.session.RecordingSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Turns call activity into session commands, with the plan decided once per activity. Started once from App. */
class RecordingCoordinator(
    private val context: Context,
    private val detector: CallDetector,
    private val session: RecordingSession,
    private val scope: CoroutineScope,
    private val notifications: RecordingNotifications,
    private val decider: CaptureDecider,
    /** True only the first time it is asked. */
    private val firstMessengerNotice: suspend () -> Boolean,
) {
    private var job: Job? = null

    fun start() {
        if (job != null) return
        job = scope.launch {
            detector.events.collect { event ->
                when (event) {
                    is CallEvent.ActivityStarted -> onStarted(event.call)
                    CallEvent.ActivityEnded -> session.stop()
                    is CallEvent.Ignored -> onIgnored(event.call)
                }
            }
        }
        log.i { "coordinator listening for calls" }
    }

    private suspend fun onStarted(call: CallInfo) {
        when (val decision = decider.decide(call.route)) {
            is CaptureDecision.Record -> {
                log.i { "plan=${decision.plan} route=${call.route}" + (decision.note?.let { " ($it)" } ?: "") }
                RecordingService.start(context)
                session.start(call, decision.plan)
            }
            // The tracker asked the same decider a moment ago: only a settings change in between gets here.
            is CaptureDecision.Skip -> log.w { "call not recorded: settings changed as it started (${decision.reason})" }
        }
    }

    private suspend fun onIgnored(call: CallInfo) {
        val reason = (decider.decide(call.route) as? CaptureDecision.Skip)?.reason
        log.i { "call not recorded: route=${call.route} app=${call.app} reason=$reason" }
        if (reason == SkipReason.NeedsAndroid14 && firstMessengerNotice()) notifications.showMessengerNeedsAndroid14()
    }

    private companion object {
        val log = Logger("Coordinator")
    }
}
