package dev.timurt.simplerecord.detection.voip

import dev.timurt.simplerecord.core.shell.VoipCall
import dev.timurt.simplerecord.detection.CallActivityTracker
import dev.timurt.simplerecord.detection.CallDirection
import dev.timurt.simplerecord.detection.CallEvent
import dev.timurt.simplerecord.detection.CallInfo
import dev.timurt.simplerecord.detection.CallPhase
import dev.timurt.simplerecord.detection.CallRoute
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class VoipCallSourceTest {
    private val events = mutableListOf<CallEvent>()
    private val tracker = CallActivityTracker { events += it }
    private val shell = Channel<VoipCall>(Channel.UNLIMITED)

    private fun TestScope.source() = VoipCallSource(shell.receiveAsFlow(), tracker, backgroundScope).also { it.start() }

    private fun TestScope.send(started: Boolean) {
        shell.trySend(VoipCall(started, "com.whatsapp", 1L))
        runCurrent()
    }

    @Test
    fun `a call the shell stops repeating ends by itself`() = runTest {
        source()
        send(started = true)
        advanceTimeBy(20_000)
        send(started = true)
        advanceTimeBy(30_000)
        assertEquals(0, events.count { it == CallEvent.ActivityEnded })
        advanceTimeBy(10_000)
        assertEquals(1, events.count { it == CallEvent.ActivityEnded })
    }

    @Test
    fun `a call Telecom reports too stays with Telecom until the shell says it ended`() = runTest {
        source()
        val meet = CallInfo(null, CallDirection.Outgoing, 1L, CallRoute.Messenger, "com.whatsapp")
        tracker.update("telecom", meet, CallPhase.Active)
        send(started = true)
        tracker.remove("telecom")
        // The shell holds the call a few seconds longer and may repeat it in between.
        send(started = true)
        send(started = false)
        assertEquals(listOf(CallEvent.ActivityStarted(meet), CallEvent.ActivityEnded), events)
    }
}
