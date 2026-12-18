package dev.timurt.simplerecord.recording.session

import dev.timurt.simplerecord.core.dispatchers.AppDispatchers
import dev.timurt.simplerecord.core.shell.ShellUnavailableException
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.recording.capture.AudioCapture
import dev.timurt.simplerecord.recording.capture.AudioPacket
import dev.timurt.simplerecord.recording.capture.CaptureConfig
import dev.timurt.simplerecord.recording.capture.CaptureEndedException
import dev.timurt.simplerecord.recording.output.FinishResult
import dev.timurt.simplerecord.recording.output.RecordingFile
import dev.timurt.simplerecord.recording.output.RecordingOutputs
import dev.timurt.simplerecord.recording.output.RecordingWriteException
import dev.timurt.simplerecord.recording.output.RecordingWriter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RecordingSessionTest {

    private val call = CallInfo("+70000000000", CallDirection.Incoming, 0L)
    private val config = AudioPacket(byteArrayOf(1), 0, isConfig = true, isKeyFrame = false)
    private fun media(pts: Long) = AudioPacket(byteArrayOf(2), pts, isConfig = false, isKeyFrame = true)

    /** Each open() takes the next scripted behaviour; the last one repeats. */
    private class ScriptedCapture(vararg val scripts: suspend kotlinx.coroutines.flow.FlowCollector<AudioPacket>.() -> Unit) : AudioCapture {
        var opens = 0
        override fun open(config: CaptureConfig): Flow<AudioPacket> {
            val script = scripts[minOf(opens, scripts.lastIndex)]
            opens++
            return flow { script() }
        }
    }

    private class FakeWriter(override val file: RecordingFile, val failOnWrite: Boolean) : RecordingWriter {
        override var mediaPackets = 0L
        var finished = false
        override fun write(packet: AudioPacket) {
            if (failOnWrite && !packet.isConfig) throw RecordingWriteException("disk full")
            if (!packet.isConfig) mediaPackets++
        }
        override fun finish(): FinishResult {
            finished = true
            return FinishResult(mediaPackets, 0)
        }
    }

    private class FakeOutputs(val failWrites: Boolean = false, val openError: Exception? = null) : RecordingOutputs {
        val opened = mutableListOf<FakeWriter>()
        val kept = mutableListOf<String>()
        val deleted = mutableListOf<String>()
        override suspend fun open(call: CallInfo, part: Int): RecordingWriter {
            openError?.let { throw it }
            return FakeWriter(RecordingFile("content://test/part$part", "part$part"), failWrites).also { opened += it }
        }
        override fun close(writer: RecordingWriter): RecordingFile? {
            (writer as FakeWriter).finish()
            return if (writer.mediaPackets > 0) writer.file.also { kept += it.name } else null.also { deleted += writer.file.name }
        }
    }

    private fun TestScope.session(
        capture: AudioCapture,
        outputs: RecordingOutputs,
        onCallFinished: suspend (CallInfo, List<RecordingFile>, Long) -> Unit = { _, _, _ -> },
    ): RecordingSession {
        val dispatcher = StandardTestDispatcher(testScheduler)
        return RecordingSession(
            capture = capture,
            outputs = outputs,
            dispatchers = AppDispatchers(dispatcher, dispatcher, dispatcher),
            scope = backgroundScope,
            now = { testScheduler.currentTime },
            onCallFinished = onCallFinished,
        )
    }

    private val endless: suspend kotlinx.coroutines.flow.FlowCollector<AudioPacket>.() -> Unit = {
        emit(config)
        var pts = 0L
        while (true) {
            emit(media(pts))
            pts += 20_000
            delay(20)
        }
    }

    @Test
    fun `start record stop keeps one file and returns to idle`() = runTest {
        val outputs = FakeOutputs()
        val session = session(ScriptedCapture(endless), outputs)
        session.start(call)
        advanceTimeBy(1_000)
        assertTrue(session.state.value is RecordingState.Recording)
        session.stop()
        assertEquals(RecordingState.Idle, session.state.value)
        assertEquals(listOf("part1"), outputs.kept)
        assertTrue(outputs.opened.single().finished)
    }

    @Test
    fun `stop while starting leaves no file`() = runTest {
        val outputs = FakeOutputs()
        val session = session(ScriptedCapture({ awaitCancellation() }), outputs)
        session.start(call)
        runCurrent()
        assertTrue(session.state.value is RecordingState.Starting)
        session.stop()
        assertEquals(RecordingState.Idle, session.state.value)
        assertEquals(listOf("part1"), outputs.deleted)
        assertTrue(outputs.kept.isEmpty())
    }

    @Test
    fun `interrupted capture is reported and continues in the next part`() = runTest {
        val outputs = FakeOutputs()
        val breaksOnce: suspend kotlinx.coroutines.flow.FlowCollector<AudioPacket>.() -> Unit = {
            emit(config)
            emit(media(0))
            delay(100)
            throw CaptureEndedException("process-exited", "killed")
        }
        val capture = ScriptedCapture(breaksOnce, endless)
        val session = session(capture, outputs)
        session.start(call)
        advanceTimeBy(150)
        val failed = session.state.value as RecordingState.Failed
        assertEquals(RecordingFailure.CaptureEnded("process-exited"), failed.failure)
        assertEquals(1_000L, failed.retryInMs)

        advanceTimeBy(1_500)
        val recording = session.state.value as RecordingState.Recording
        assertEquals(2, recording.part)
        session.stop()
        assertEquals(listOf("part1", "part2"), outputs.kept)
    }

    @Test
    fun `three quick failures in a row give up until stop`() = runTest {
        val outputs = FakeOutputs()
        val alwaysBreaks: suspend kotlinx.coroutines.flow.FlowCollector<AudioPacket>.() -> Unit = {
            emit(config)
            emit(media(0))
            throw CaptureEndedException("stream-eof", "closed")
        }
        val capture = ScriptedCapture(alwaysBreaks)
        val session = session(capture, outputs)
        session.start(call)
        advanceTimeBy(60_000)
        val failed = session.state.value as RecordingState.Failed
        assertEquals(null, failed.retryInMs)
        assertEquals(4, capture.opens)
        session.stop()
        assertEquals(RecordingState.Idle, session.state.value)
    }

    @Test
    fun `no audio within the timeout fails and the empty file is deleted`() = runTest {
        val outputs = FakeOutputs()
        val session = session(ScriptedCapture({ emit(config); awaitCancellation() }), outputs)
        session.start(call)
        advanceTimeBy(RecordingSession.START_TIMEOUT_MS + 10)
        val failed = session.state.value as RecordingState.Failed
        assertEquals(RecordingFailure.StartTimeout, failed.failure)
        assertEquals(listOf("part1"), outputs.deleted)
        session.stop()
    }

    @Test
    fun `write error is a retryable failure`() = runTest {
        val outputs = FakeOutputs(failWrites = true)
        val session = session(ScriptedCapture(endless), outputs)
        session.start(call)
        advanceTimeBy(100)
        val failed = session.state.value as RecordingState.Failed
        assertTrue(failed.failure is RecordingFailure.WriteError)
        assertEquals(1_000L, failed.retryInMs)
        session.stop()
    }

    @Test
    fun `missing shell process is not retried`() = runTest {
        val session = session(
            ScriptedCapture({ throw ShellUnavailableException("not running") }),
            FakeOutputs(),
        )
        session.start(call)
        advanceTimeBy(100)
        val failed = session.state.value as RecordingState.Failed
        assertEquals(RecordingFailure.ShellUnavailable("not running"), failed.failure)
        assertEquals(null, failed.retryInMs)
        session.stop()
    }

    @Test
    fun `second start while recording is ignored`() = runTest {
        val outputs = FakeOutputs()
        val capture = ScriptedCapture(endless)
        val session = session(capture, outputs)
        session.start(call)
        advanceTimeBy(500)
        session.start(call.copy(number = "+71111111111"))
        advanceTimeBy(500)
        assertEquals(1, capture.opens)
        assertEquals(call, (session.state.value as RecordingState.Recording).call)
        session.stop()
    }

    @Test
    fun `after-call step sees every kept part before the session goes idle`() = runTest {
        val outputs = FakeOutputs()
        var seen: List<String>? = null
        var stateDuringStep: RecordingState? = null
        lateinit var session: RecordingSession
        session = session(ScriptedCapture(oneSecondThenEnd, endless), outputs) { _, files, _ ->
            seen = files.map { it.name }
            stateDuringStep = session.state.value
        }
        session.start(call)
        advanceTimeBy(10_000)
        session.stop()
        assertEquals(listOf("part1", "part2"), seen)
        assertTrue("files are handled before idle, so sync never sees them", stateDuringStep is RecordingState.Stopping)
        assertEquals(RecordingState.Idle, session.state.value)
    }

    private val oneSecondThenEnd: suspend kotlinx.coroutines.flow.FlowCollector<AudioPacket>.() -> Unit = {
        emit(config)
        repeat(50) {
            emit(media(it * 20_000L))
            delay(20)
        }
    }
}
