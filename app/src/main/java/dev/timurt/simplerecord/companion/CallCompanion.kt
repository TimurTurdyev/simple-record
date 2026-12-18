package dev.timurt.simplerecord.companion

import dev.timurt.simplerecord.core.logging.Logger
import dev.timurt.simplerecord.detection.CallDetector
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallEvent
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.session.RecordingState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Makes the Mac a second screen for a call: when a call starts it gets the number, then the file and the moment
 * recording began, so notes typed there land on the right second; when the call ends it gets the files.
 */
class CallCompanion(
    private val detector: CallDetector,
    private val state: StateFlow<RecordingState>,
    /** The contact's name for a number, or null. */
    private val nameOf: suspend (String) -> String?,
    /** Delivers one event to the Mac; false when it did not take it. See MacSync.callEvent. */
    private val send: suspend (path: String, body: JSONObject) -> Boolean,
    private val scope: CoroutineScope,
    /** A readable name for a messenger's package, or null. */
    private val appName: (String) -> String? = { null },
) {
    private class Live(val id: String, val call: CallInfo, val contact: String?) {
        val files = ArrayList<String>()
        var recordingMs: Long? = null
    }

    @Volatile private var live: Live? = null

    // One at a time and in order: a start must not overtake its own end.
    private val outbox = Channel<Pair<String, JSONObject>>(Channel.UNLIMITED)

    fun start() {
        scope.launch {
            for ((path, body) in outbox) {
                if (!send(path, body)) log.d { "Mac did not take $path" }
            }
        }
        scope.launch {
            detector.events.collect { event ->
                when (event) {
                    is CallEvent.ActivityStarted -> {
                        val call = event.call
                        val contact = call.number?.let { nameOf(it) } ?: call.peer
                        val l = Live("${call.startedAtMs}-${call.number ?: "hidden"}", call, contact)
                        live = l
                        outbox.trySend("/call/start" to startBody(l))
                    }
                    CallEvent.ActivityEnded -> live?.let { l ->
                        live = null
                        outbox.trySend("/call/end" to JSONObject().put("call_id", l.id).put("ended_ms", System.currentTimeMillis()).put("files", JSONArray(l.files)))
                    }
                    is CallEvent.Ignored -> Unit
                }
            }
        }
        scope.launch {
            state.collect { s ->
                val l = live ?: return@collect
                if (s !is RecordingState.Recording || s.file.name in l.files) return@collect
                l.files += s.file.name
                if (l.recordingMs == null) l.recordingMs = s.sinceMs
                // The same call again, now with the file and when its recording began.
                outbox.trySend("/call/start" to startBody(l))
            }
        }
    }

    private fun startBody(l: Live): JSONObject = JSONObject()
        .put("call_id", l.id)
        .put("number", l.call.number ?: JSONObject.NULL)
        .put("direction", when (l.call.direction) { CallDirection.Incoming -> "in"; CallDirection.Outgoing -> "out"; else -> JSONObject.NULL })
        .put("started_ms", l.call.startedAtMs)
        .put("contact", l.contact ?: JSONObject.NULL)
        .put("file", l.files.firstOrNull() ?: JSONObject.NULL)
        .put("recording_ms", l.recordingMs ?: JSONObject.NULL)
        .put("app", l.call.app?.let(appName) ?: JSONObject.NULL)

    private companion object {
        val log = Logger("CallCompanion")
    }
}
