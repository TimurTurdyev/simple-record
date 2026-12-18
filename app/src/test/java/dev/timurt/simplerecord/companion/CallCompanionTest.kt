package dev.timurt.simplerecord.companion

import dev.timurt.simplerecord.detection.CallDetector
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallEvent
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.output.RecordingFile
import dev.timurt.simplerecord.recording.session.RecordingState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CallCompanionTest {
    private val events = MutableSharedFlow<CallEvent>(extraBufferCapacity = 8)
    private val detector = object : CallDetector { override val events = this@CallCompanionTest.events }
    private val state = MutableStateFlow<RecordingState>(RecordingState.Idle)
    private val sent = ArrayList<Pair<String, JSONObject>>()
    private val call = CallInfo("+79990001122", CallDirection.Outgoing, 1_000L)

    @Test
    fun `start, then the file and recording time, then the end, in that order`() = runTest(UnconfinedTestDispatcher()) {
        val scope = kotlinx.coroutines.CoroutineScope(coroutineContext + kotlinx.coroutines.Job())
        CallCompanion(detector, state, { "Олег" }, { path, body -> sent += path to body; true }, scope).start()
        events.emit(CallEvent.ActivityStarted(call))
        state.value = RecordingState.Starting(call, 1)
        state.value = RecordingState.Recording(call, RecordingFile("content://x", "2026-10-22_10-00-00_out_+79990001122.ogg"), 3_500L, 1)
        events.emit(CallEvent.ActivityEnded)
        scope.cancel()

        assertEquals(listOf("/call/start", "/call/start", "/call/end"), sent.map { it.first })
        val (first, second, end) = sent.map { it.second }
        assertEquals("Олег", first.getString("contact"))
        assertEquals("out", first.getString("direction"))
        assertEquals(true, first.isNull("file"))
        assertEquals(first.getString("call_id"), second.getString("call_id"))
        assertEquals("2026-10-22_10-00-00_out_+79990001122.ogg", second.getString("file"))
        assertEquals(3_500L, second.getLong("recording_ms"))
        assertEquals(first.getString("call_id"), end.getString("call_id"))
        assertEquals(1, end.getJSONArray("files").length())
    }
}
